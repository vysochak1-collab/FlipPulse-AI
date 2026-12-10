package com.flippulse.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

class FlipMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null

    private lateinit var store: SecureKeyStore
    private lateinit var db: FlipDatabase
    private lateinit var shield: AntiBanShield
    private lateinit var api: MexcApiClient
    private lateinit var ai: FlipAiEngine
    private lateinit var telegram: TelegramNotifier
    private lateinit var updater: GitHubUpdater
    private lateinit var floatingHud: FloatingHudOverlay
    private lateinit var wsStream: MexcWsStream
    private lateinit var pcBridge: PcBridgeServer

    private val snapshots = ConcurrentHashMap<String, MarketSnapshot>()
    private val signals = ConcurrentHashMap<String, FlipSignal>()
    private val liveLogs = CopyOnWriteArrayList<JSONObject>()

    // STRICTLY SEPARATED LISTS (persisted in SQLite FlipDatabase!)
    private val openRealTrades = CopyOnWriteArrayList<JSONObject>()
    private val closedRealTrades = CopyOnWriteArrayList<JSONObject>()
    private val watchingLimits = CopyOnWriteArrayList<JSONObject>()
    private val openSimTrades = CopyOnWriteArrayList<JSONObject>()
    private val closedSimTrades = CopyOnWriteArrayList<JSONObject>()

    private val realLock = Any()
    private val watchLock = Any()
    private val simLock = Any()

    private val priorityQueue = ConcurrentLinkedQueue<String>()
    private val lastPriorityQueuedMs = ConcurrentHashMap<String, Long>()
    private val lastPrepareAlertMs = ConcurrentHashMap<String, Long>()
    private val lastTradeAdviceAlertMs = ConcurrentHashMap<String, Pair<String, Long>>()
    private val tradeAlertRepeatCount = ConcurrentHashMap<String, Int>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var lastFgNotifUpdateMs: Long = 0L

    @Volatile
    var btcContext: BtcContext = BtcContext()
    @Volatile
    var currentBotStage: String = "Ініціалізація FlipPulse v2.0..."
    @Volatile
    var isScanning: Boolean = true
    @Volatile
    private var forceActiveRefresh: Boolean = false
    @Volatile
    private var wakeScanLoop: Boolean = false
    @Volatile
    private var cachedSettings: JSONObject = SecureKeyStore.defaultSettings()
    @Volatile
    private var cachedDbStats: JSONObject = JSONObject()
    @Volatile
    private var cachedRealStats: JSONObject = JSONObject()
    @Volatile
    private var lastDbCacheRefreshMs: Long = 0L
    @Volatile
    private var lastHudTickMs: Long = 0L

    private fun fmt(v: Double, dec: Int = 4): String =
        if (v.isFinite()) "%.${dec}f".format(Locale.US, v) else "0.0"

    private fun safe(v: Double): Double = if (v.isFinite()) v else 0.0

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = SecureKeyStore(applicationContext)
        cachedSettings = store.loadSettings()
        db = FlipDatabase(applicationContext)
        shield = AntiBanShield(store)
        api = MexcApiClient(shield)
        ai = FlipAiEngine(store, db)
        telegram = TelegramNotifier()
        updater = GitHubUpdater(applicationContext)
        floatingHud = FloatingHudOverlay(applicationContext)

        // Restore persistent SQLite state (real trades & active limits survive restarts!)
        openRealTrades.addAll(db.loadRealTrades("OPEN", 50))
        closedRealTrades.addAll(db.loadRealTrades("CLOSED", 100))
        watchingLimits.addAll(db.loadActiveWatchingLimits())
        openSimTrades.addAll(db.loadSimTrades("OPEN", 30))
        closedSimTrades.addAll(db.loadSimTrades("CLOSED", 50))
        try {
            cachedDbStats = db.getStatsJson()
            cachedRealStats = db.getRealStatsSummary()
            lastDbCacheRefreshMs = System.currentTimeMillis()
        } catch (_: Exception) {
            refreshDbCachesAsync(force = true)
        }

        createNotificationChannels()

        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIF_FOREGROUND_ID,
            buildForegroundNotification("FlipPulse v2.0: реальний моніторинг MEXC..."),
            fgType
        )

        wsStream = MexcWsStream(
            onTick = { tick -> handleLiveWsTick(tick) },
            onStatus = { connected, msg -> addLog(if (connected) "SYSTEM" else "WARN", msg) }
        )
        syncWsWatchlist(store.loadSettings())
        wsStream.start()
        registerNetworkRecoveryCallback()

        pcBridge = PcBridgeServer(
            context = applicationContext,
            port = 8787,
            stateProvider = { getUiStateJson() },
            actionHandler = { action, sym -> handlePcAction(action, sym) },
            onLog = { msg -> addLog("SYSTEM", msg) }
        )
        if (store.loadSettings().optBoolean("pcBridgeEnabled", true)) {
            pcBridge.start()
        }

        addLog("SYSTEM", "FlipPulse AI v${BuildConfig.VERSION_NAME} запущено · SQLite: ${openRealTrades.size} реал. угод, ${watchingLimits.size} ліміток")
        startScanLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        scanJob?.cancel()
        unregisterNetworkRecoveryCallback()
        try { wsStream.stop() } catch (_: Exception) {}
        try { pcBridge.stop() } catch (_: Exception) {}
        try { floatingHud.hide() } catch (_: Exception) {}
        try { db.close() } catch (_: Exception) {}
        scope.cancel()
    }

    private fun handlePcAction(action: String, sym: String): Pair<Boolean, String> {
        return when (action) {
            "TAKE_REAL" -> takeRealTradeFromSignal(sym, 0.0)
            "WATCH_LIMIT" -> addWatchingLimitFromSignal(sym, 0.0)
            else -> false to "Невідома дія: $action"
        }
    }

    private fun syncWsWatchlist(settings: JSONObject) {
        val list = settings.optString("watchlist", "BTC_USDT,ETH_USDT,SOL_USDT,HYPE_USDT")
            .split(",")
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        // Always subscribe WebSocket to symbols with open real trades or active watched limits!
        for (t in openRealTrades) list.add(t.optString("symbol"))
        for (w in watchingLimits) list.add(w.optString("symbol"))
        list.add("BTC_USDT")
        wsStream.updateWatchlist(list)
        // Evict symbols removed from watchlist so memory stays bounded across 7+ days
        snapshots.keys.retainAll(list)
        signals.keys.retainAll(list)
        ai.retainSymbols(list)
        api.pruneStaleCaches(list)
    }

    private fun handleLiveWsTick(tick: LiveTick) {
        val sym = tick.symbol
        val now = tick.updatedAtMs
        // FIX v2.0.1: Read volatile in-memory settings (eliminates 54,000+ JSON parses/hr on WS thread!)
        val settings = cachedSettings

        // 1. Live freshness refresh on existing signal
        signals[sym]?.let { existing ->
            val maxDrift = settings.optDouble("maxEntryDriftPct", 0.25)
            val maxChase = settings.optDouble("maxChaseRatio", 0.42)
            val ttl = settings.optLong("signalTtlSec", 45L)
            val updated = ai.refreshSignalWithLiveTick(existing, tick.lastPrice, now, maxDrift, maxChase, ttl)
            signals[sym] = updated
            if (floatingHud.isShowing && sym == settings.optString("activeSymbol", "BTC_USDT") && (now - lastHudTickMs) >= 1500L) {
                lastHudTickMs = now
                floatingHud.showOrUpdate(updated)
            }
        }

        // 2. Live REAL TRADE monitoring (DB writes dispatched asynchronously off WS thread)
        if (openRealTrades.any { it.optString("symbol") == sym }) {
            monitorRealTradesForSymbol(sym, tick.lastPrice, settings)
        }

        // 3. Live WATCHING LIMIT monitoring
        if (watchingLimits.any { it.optString("symbol") == sym }) {
            monitorWatchingLimitsForSymbol(sym, tick.lastPrice, settings)
        }

        // 4. Isolated Simulator monitoring (ONLY if explicitly enabled)
        if (settings.optBoolean("simModeEnabled", false) && openSimTrades.any { it.optString("symbol") == sym }) {
            checkIsolatedSimPositions(sym, tick.lastPrice)
        }

        // 5. Priority deep-scan trigger (FIX v2.0.1: sets wakeScanLoop, NEVER overwrites forceActiveRefresh!)
        val hasPriorityTrack = openRealTrades.any { it.optString("symbol") == sym } ||
            watchingLimits.any { it.optString("symbol") == sym }
        if (isScanning && (hasPriorityTrack || ai.isTickNearLiquidityPool(sym, tick.lastPrice))) {
            val minGap = if (hasPriorityTrack) 6_000L else 10_000L
            val lastQueued = lastPriorityQueuedMs[sym] ?: 0L
            if (now - lastQueued > minGap) {
                lastPriorityQueuedMs[sym] = now
                if (!priorityQueue.contains(sym)) {
                    priorityQueue.offer(sym)
                    wakeScanLoop = true
                }
            }
        }
    }

    private fun startScanLoop() {
        scanJob?.cancel()
        scanJob = scope.launch {
            try {
                currentBotStage = "Завантаження реальних контрактів і комісій MEXC..."
                val loaded = api.prefetchAllContractSpecs()
                if (loaded > 0) addLog("SYSTEM", "Завантажено $loaded контрактів MEXC (живі комісії + тіки)")
            } catch (_: Exception) {
            }
            var idx = 0
            while (isActive) {
                if (!isScanning) {
                    currentBotStage = "Сканер на паузі"
                    delay(1000)
                    continue
                }
                val settings = cachedSettings
                val activeSym = settings.optString("activeSymbol", "BTC_USDT")
                val tf = settings.optString("timeframe", "Min5")
                val btcCorrOn = settings.optBoolean("btcCorrEnabled", true)
                val btcExempt = settings.optString("btcCorrExempt", "HYPE_USDT")
                val minScore = settings.optInt("minAiScore", 74)
                val maxDrift = settings.optDouble("maxEntryDriftPct", 0.25)
                val maxChase = settings.optDouble("maxChaseRatio", 0.42)
                val watchlist = settings.optString("watchlist", "BTC_USDT,ETH_USDT,SOL_USDT,HYPE_USDT")
                    .split(",")
                    .map { it.trim().uppercase(Locale.US) }
                    .filter { it.isNotEmpty() }
                    .ifEmpty { listOf("BTC_USDT") }

                if (idx > 0 && idx % 600 == 0) {
                    try { api.prefetchAllContractSpecs() } catch (_: Exception) {}
                }

                // Periodic cleanup of stale alert cooldown maps (prevents long-uptime memory growth)
                if (idx > 0 && idx % 300 == 0) {
                    val nowClean = System.currentTimeMillis()
                    val cutoff = nowClean - 3_600_000L
                    lastPrepareAlertMs.entries.removeIf { it.value < cutoff }
                    lastTradeAdviceAlertMs.entries.removeIf { it.value.second < cutoff }
                    if (openRealTrades.isEmpty()) tradeAlertRepeatCount.clear()
                    lastPriorityQueuedMs.entries.removeIf { it.value < cutoff }
                    // Auto-archive expired watching limits 15 min after TTL so zombie watches never clog 7-day scanning!
                    synchronized(watchLock) {
                        val staleWatches = watchingLimits.filter { w ->
                            val exp = w.optLong("expiresAt", Long.MAX_VALUE)
                            nowClean > exp + 900_000L
                        }
                        for (sw in staleWatches) {
                            watchingLimits.remove(sw)
                            sw.put("status", "EXPIRED")
                            val copyW = JSONObject(sw.toString())
                            scope.launch { db.upsertWatchingLimit(copyW) }
                        }
                        if (staleWatches.isNotEmpty()) {
                            addLog("SYSTEM", "Авто-архівовано ${staleWatches.size} прострочених ліміток (>15хв після TTL)")
                            refreshDbCachesAsync(force = true)
                        }
                    }
                    if (idx % 3600 == 0) {
                        scope.launch { db.pruneOldHistory() }
                    }
                }

                // FIX v2.0.1: Only poll priorityQueue when we are ACTUALLY scanning it (ZERO dropped priority scans!)
                wakeScanLoop = false
                val btcStale = btcCorrOn && (System.currentTimeMillis() - btcContext.updatedAtMs > 45_000L)
                val uninitializedSym = watchlist.firstOrNull { !snapshots.containsKey(it) }

                var prioritySym: String? = null
                val sym = when {
                    forceActiveRefresh -> {
                        forceActiveRefresh = false
                        activeSym
                    }
                    priorityQueue.isNotEmpty() -> {
                        prioritySym = priorityQueue.poll()
                        prioritySym ?: activeSym
                    }
                    btcStale && activeSym != "BTC_USDT" -> "BTC_USDT"
                    uninitializedSym != null && idx % 4 != 0 -> uninitializedSym
                    idx % 3 == 0 -> activeSym
                    else -> watchlist[idx % watchlist.size]
                }
                idx++

                try {
                    currentBotStage = if (prioritySym != null) {
                        "⚡ Пріоритетний скан $sym (угода/лімітка/ліквідність)..."
                    } else {
                        "Реальний аналіз $sym ($tf) · L2-50 + 1h HTF..."
                    }
                    val snap = api.fetchMarketSnapshot(sym, tf, wsStream.liveTicks[sym])
                    if (snap != null) {
                        snapshots[sym] = snap
                        if (sym == "BTC_USDT") {
                            btcContext = ai.computeBtcContext(snap)
                        }

                        val rr = settings.optDouble("rrTarget", 2.0)
                        val sig = ai.analyze(
                            snapshot = snap,
                            rrTarget = rr,
                            btcCtx = btcContext,
                            btcCorrEnabled = btcCorrOn,
                            btcExemptCsv = btcExempt,
                            minAiScore = minScore,
                            maxEntryDriftPct = maxDrift,
                            maxChaseRatio = maxChase,
                            depositUsdt = settings.optDouble("accountBalanceUsdt", 500.0),
                            riskPerTradePct = settings.optDouble("riskPerTradePct", 2.0),
                            maxSafeLeverage = settings.optInt("maxSafeLeverage", 20),
                            maxMarginSharePct = settings.optDouble("maxMarginSharePct", 25.0),
                            zeroFeeOnlyFilter = settings.optBoolean("zeroFeeOnlyFilter", false),
                            minAtrPct = settings.optDouble("minAtrPct", 0.16),
                            maxSpreadPct = settings.optDouble("maxSpreadPct", 0.085),
                            fundingGuardEnabled = settings.optBoolean("fundingGuardEnabled", true),
                            weekendGuardEnabled = settings.optBoolean("weekendGuardEnabled", true),
                            maxAtrPct = settings.optDouble("maxAtrPct", 1.80),
                            toxicQuarantineEnabled = settings.optBoolean("toxicQuarantineEnabled", true),
                            defensiveRiskEnabled = settings.optBoolean("defensiveRiskEnabled", true),
                            rolling7dPnlPct = computeRolling7dPnlPct(settings),
                            intradaySessionGuardEnabled = settings.optBoolean("intradaySessionGuardEnabled", true)
                        )
                        signals[sym] = sig

                        // Update real trades, watching limits, and optional isolated simulator
                        monitorRealTradesForSymbol(sym, snap.lastPrice, settings)
                        monitorWatchingLimitsForSymbol(sym, snap.lastPrice, settings)
                        if (settings.optBoolean("simModeEnabled", false)) {
                            checkIsolatedSimPositions(sym, snap.lastPrice)
                        }

                        evaluateSignalAction(sig, settings)

                        if (sym == activeSym && floatingHud.isShowing) {
                            floatingHud.showOrUpdate(sig)
                        }
                        if (sym == activeSym || prioritySym != null) {
                            currentBotStage = "$sym · ${sig.regime} · AI=${sig.aiScore}% · HTF=${sig.htfBias} · BTC=${btcContext.bias}"
                        }
                    } else {
                        currentBotStage = "Очікування безпечного слоту Anti-Ban ($sym)..."
                    }
                } catch (e: Exception) {
                    addLog("WARN", "Помилка скану $sym: ${e.message?.take(60)}")
                }

                maybeUpdateForegroundNotification()
                val waitMs = if (priorityQueue.isNotEmpty()) 1400L else (2200L + (idx % 3) * 250L)
                val chunks = (waitMs / 250L).toInt().coerceAtLeast(1)
                for (c in 0 until chunks) {
                    if (forceActiveRefresh || wakeScanLoop || !isActive) break
                    delay(250L)
                }
            }
        }
    }

    // ==================== REAL USER TRADES ("✅ ВЗЯВ УГОДУ") ====================

    fun takeRealTradeFromSignal(symbol: String, customEntryPrice: Double = 0.0): Pair<Boolean, String> {
        val st = store.loadSettings()
        val sym = symbol.trim().uppercase(Locale.US).ifBlank { st.optString("activeSymbol", "BTC_USDT") }
        val sig = signals[sym] ?: return false to "Ще немає даних по $sym — зачекай 2 секунди"
        val dir = when {
            sig.direction == "LONG" || sig.direction == "SHORT" -> sig.direction
            sig.prepareSide == "LONG" || sig.prepareSide == "SHORT" -> sig.prepareSide
            else -> return false to "По $sym зараз немає напрямку фліпу (SCAN). Обери монету з сигналом!"
        }
        val entry = if (customEntryPrice > 0.0) customEntryPrice else (if (sig.entryPrice > 0.0) sig.entryPrice else sig.livePrice)
        if (entry <= 0.0) return false to "Немає актуальної ціни для $sym"

        val isLong = dir == "LONG"
        val rr = st.optDouble("rrTarget", 2.0)
        val sl = if (sig.stopLoss > 0.0 && ((isLong && sig.stopLoss < entry) || (!isLong && sig.stopLoss > entry))) {
            sig.stopLoss
        } else {
            val minSl = if (sym in setOf("BTC_USDT", "ETH_USDT", "BNB_USDT", "TRX_USDT")) 0.005 else 0.0065
            if (isLong) entry * (1.0 - minSl) else entry * (1.0 + minSl)
        }
        val slDist = abs(entry - sl)
        val tp1 = if (isLong) entry + slDist * (rr * 0.6) else entry - slDist * (rr * 0.6)
        val tp2 = if (isLong) entry + slDist * rr else entry - slDist * rr
        val plan = ai.computePositionPlan(
            depositUsdt = st.optDouble("accountBalanceUsdt", 500.0),
            riskPerTradePct = st.optDouble("riskPerTradePct", 2.0),
            entryPrice = entry,
            stopLoss = sl,
            tp1 = tp1,
            tp2 = tp2,
            isLong = isLong,
            maxUserLeverage = st.optInt("maxSafeLeverage", 20),
            maxMarginSharePct = st.optDouble("maxMarginSharePct", 25.0),
            makerFeePct = sig.makerFeePct,
            takerFeePct = sig.takerFeePct
        )

        synchronized(realLock) {
            if (openRealTrades.any { it.optString("symbol") == sym }) {
                return false to "Реальна угода по $sym вже відслідковується!"
            }
            val trade = JSONObject().apply {
                put("id", "real_${System.currentTimeMillis()}")
                put("symbol", sym)
                put("direction", dir)
                put("entryPrice", safe(entry))
                put("stopLoss", safe(sl))
                put("initialSl", safe(sl))
                put("tp1", safe(tp1))
                put("tp2", safe(tp2))
                put("marginUsdt", safe(plan.marginUsdt))
                put("notionalUsdt", safe(plan.notionalUsdt))
                put("leverage", plan.recommendedLeverage)
                put("aiScore", sig.aiScore)
                put("grade", sig.grade)
                put("status", "OPEN")
                put("beMoved", false)
                put("currentPrice", safe(sig.livePrice.takeIf { it > 0.0 } ?: entry))
                put("pnlUsdt", 0.0)
                put("pnlPct", 0.0)
                put("rMultiple", 0.0)
                put("adviceCode", "HOLD")
                put("adviceText", "🟢 Угоду взято в супровід · AI стежить за ордерфлоу")
                put("features", JSONArray(sig.features.map { safe(it) }))
                put("openedAt", System.currentTimeMillis())
                put("closedAt", 0L)
            }
            openRealTrades.add(0, trade)
            db.upsertRealTrade(trade)
        refreshDbCachesAsync(force = true)
            refreshDbCachesAsync(force = true)
        }
        // Automatically close any active watch on this symbol since user entered!
        cancelWatchingBySymbol(sym, "TAKEN")
        syncWsWatchlist(st)
        addLog("LIVE", "✅ ВЗЯТО РЕАЛЬНУ УГОДУ: $sym $dir @ ${fmt(entry)} | SL ${fmt(sl)} | TP2 ${fmt(tp2)} (${plan.recommendedLeverage}x)")
        sendTelegramTradeIfEnabled("✅ Взято реальну угоду", sym, dir, "Вхід: ${fmt(entry)} | SL: ${fmt(sl)} | TP2: ${fmt(tp2)} | ${plan.recommendedLeverage}x ($${fmt(plan.marginUsdt, 2)})", st)
        return true to "Реальну угоду $sym $dir зафіксовано у сховищі!"
    }

    fun markRealTradeBreakeven(tradeId: String): Boolean {
        synchronized(realLock) {
            val t = openRealTrades.firstOrNull { it.optString("id") == tradeId } ?: return false
            val isLong = t.optString("direction") == "LONG"
            val entry = t.optDouble("entryPrice", 0.0)
            val bePrice = if (isLong) entry * 1.0003 else entry * 0.9997
            t.put("stopLoss", safe(bePrice))
            t.put("beMoved", true)
            t.put("adviceCode", "HOLD")
            t.put("adviceText", "🛡 Стоп у безубитку (${fmt(bePrice)}) — тримаємо до TP2")
            db.upsertRealTrade(t)
            addLog("SIGNAL", "🛡 ${t.optString("symbol")}: стоп переведено в безубиток (${fmt(bePrice)})")
            return true
        }
    }

    fun closeRealTrade(tradeId: String, reason: String, customExitPrice: Double = 0.0): Boolean {
        val trade = synchronized(realLock) {
            val found = openRealTrades.firstOrNull { it.optString("id") == tradeId } ?: return false
            openRealTrades.remove(found)
            found
        }
        val sym = trade.optString("symbol")
        val liveP = wsStream.liveTicks[sym]?.lastPrice ?: snapshots[sym]?.lastPrice ?: trade.optDouble("currentPrice", trade.optDouble("entryPrice"))
        val exitP = if (customExitPrice > 0.0) customExitPrice else liveP
        val isLong = trade.optString("direction") == "LONG"
        val entry = trade.optDouble("entryPrice", exitP)
        val initSl = trade.optDouble("initialSl", trade.optDouble("stopLoss", entry))
        val slDist = abs(entry - initSl).coerceAtLeast(entry * 0.001)
        val rawMove = if (isLong) exitP - entry else entry - exitP
        val rMult = rawMove / slDist
        val notional = trade.optDouble("notionalUsdt", 100.0)
        val pnlUsdt = notional * (rawMove / entry.coerceAtLeast(1e-8))
        val pnlPct = (rawMove / entry.coerceAtLeast(1e-8)) * 100.0 * trade.optInt("leverage", 5)
        val isWin = rawMove > 0.0

        trade.put("status", "CLOSED")
        trade.put("exitPrice", safe(exitP))
        trade.put("currentPrice", safe(exitP))
        trade.put("closeReason", reason)
        trade.put("pnlUsdt", safe(pnlUsdt))
        trade.put("pnlPct", safe(pnlPct))
        trade.put("rMultiple", safe(rMult))
        trade.put("closedAt", System.currentTimeMillis())

        db.upsertRealTrade(trade)
        refreshDbCachesAsync(force = true)
        closedRealTrades.add(0, trade)
        if (closedRealTrades.size > 100) closedRealTrades.removeAt(closedRealTrades.size - 1)

        // Train AI ONLY on verified REAL trade outcomes!
        val fArr = trade.optJSONArray("features")
        if (fArr != null && fArr.length() == 14) {
            val feats = DoubleArray(14) { fArr.optDouble(it, 0.5) }
            ai.learnFromOutcome(feats, isWin, rMult, sym)
        }

        val st = store.loadSettings()
        val bal = st.optDouble("accountBalanceUsdt", 500.0).coerceAtLeast(10.0)
        shield.recordDailyPnlDelta((pnlUsdt / bal) * 100.0, st.optDouble("dailyKillSwitchPct", 3.0))

        val summary = "Закрито РЕАЛ $sym ($reason): ${if (pnlUsdt >= 0) "+" else ""}${fmt(pnlUsdt, 2)}$ (${if (rMult >= 0) "+" else ""}${fmt(rMult, 2)}R) · ШІ навчився!"
        addLog(if (isWin) "WIN" else "LOSS", summary)
        sendTelegramTradeIfEnabled(if (isWin) "✅ Реальна угода в ПЛЮС" else "❌ Реальна угода закрита", sym, trade.optString("direction"), summary, st)
        return true
    }

    private fun monitorRealTradesForSymbol(symbol: String, price: Double, settings: JSONObject) {
        if (!price.isFinite() || price <= 0.0) return
        val sig = signals[symbol]
        val now = System.currentTimeMillis()
        synchronized(realLock) {
            for (t in openRealTrades) {
                if (t.optString("symbol") != symbol) continue
                val isLong = t.optString("direction") == "LONG"
                val entry = t.optDouble("entryPrice", price)
                val initSl = t.optDouble("initialSl", t.optDouble("stopLoss", entry))
                val slDist = abs(entry - initSl).coerceAtLeast(entry * 0.001)
                val rawMove = if (isLong) price - entry else entry - price
                val rMult = rawMove / slDist
                val notional = t.optDouble("notionalUsdt", 100.0)
                val pnlUsdt = notional * (rawMove / entry.coerceAtLeast(1e-8))
                val pnlPct = (rawMove / entry.coerceAtLeast(1e-8)) * 100.0 * t.optInt("leverage", 5)

                val advice = ai.evaluateRealTrade(t, price, sig, btcContext)
                t.put("currentPrice", safe(price))
                t.put("pnlUsdt", safe(pnlUsdt))
                t.put("pnlPct", safe(pnlPct))
                t.put("rMultiple", safe(rMult))
                t.put("adviceCode", advice.code)
                t.put("adviceText", "${advice.label}: ${advice.reason}")

                // Alert user on important state changes (cooldown 60s per same code)
                if (advice.code in setOf("MOVE_BE", "PARTIAL_50", "EXIT_NOW", "TP2_HIT", "SL_RISK")) {
                    val tid = t.optString("id")
                    val prev = lastTradeAdviceAlertMs[tid]
                    val alertKey = "${tid}_${advice.code}"
                    val repeats = tradeAlertRepeatCount[alertKey] ?: 0
                    val maxRepeats = if (advice.code == "SL_RISK" || advice.code == "TP2_HIT") 3 else 5
                    if (repeats < maxRepeats && (prev == null || prev.first != advice.code || (now - prev.second) > 120_000L)) {
                        lastTradeAdviceAlertMs[tid] = advice.code to now
                        tradeAlertRepeatCount[alertKey] = repeats + 1
                        val snapCopy = JSONObject(t.toString())
                        scope.launch { db.upsertRealTrade(snapCopy); refreshDbCachesAsync(force = true) }
                        val alertMsg = "$symbol (${t.optString("direction")}): ${advice.reason}"
                        addLog(if (advice.code == "EXIT_NOW" || advice.code == "SL_RISK") "WARN" else "SIGNAL", "${advice.label} · $alertMsg")
                        if (settings.optBoolean("notificationsEnabled", true)) {
                            sendSignalNotification("${advice.label} · $symbol", alertMsg)
                        }
                        sendTelegramTradeIfEnabled(advice.label, symbol, t.optString("direction"), alertMsg, settings)
                    }
                }
            }
        }
    }

    // ==================== WATCHING LIMITS ("⏳ ОЧІКУЮ / ЛІМІТКА") ====================

    fun addWatchingLimitFromSignal(symbol: String, customLimitPrice: Double = 0.0): Pair<Boolean, String> {
        val st = store.loadSettings()
        val sym = symbol.trim().uppercase(Locale.US).ifBlank { st.optString("activeSymbol", "BTC_USDT") }
        val sig = signals[sym] ?: return false to "Ще немає даних по $sym — зачекай 2 секунди"
        if (sig.isDeadCoin) return false to "💀 $sym — мертва монета, краще не ставити лімітку!"

        val dir = when {
            sig.direction == "LONG" || sig.direction == "SHORT" -> sig.direction
            sig.prepareSide == "LONG" || sig.prepareSide == "SHORT" -> sig.prepareSide
            else -> if (abs(sig.livePrice - sig.swingLow) <= abs(sig.swingHigh - sig.livePrice)) "LONG" else "SHORT"
        }
        val isLong = dir == "LONG"
        val limitP = when {
            customLimitPrice > 0.0 -> customLimitPrice
            sig.entryPrice > 0.0 -> sig.entryPrice
            isLong && sig.swingLow > 0.0 -> sig.swingLow
            !isLong && sig.swingHigh > 0.0 -> sig.swingHigh
            else -> sig.livePrice
        }
        if (limitP <= 0.0) return false to "Немає ціни для лімітки по $sym"

        val rr = st.optDouble("rrTarget", 2.0)
        val minSl = if (sym in setOf("BTC_USDT", "ETH_USDT", "BNB_USDT", "TRX_USDT")) 0.005 else 0.0065
        val sl = if (sig.stopLoss > 0.0 && ((isLong && sig.stopLoss < limitP) || (!isLong && sig.stopLoss > limitP))) {
            sig.stopLoss
        } else {
            if (isLong) limitP * (1.0 - minSl) else limitP * (1.0 + minSl)
        }
        val slDist = abs(limitP - sl)
        val tp1 = if (isLong) limitP + slDist * (rr * 0.6) else limitP - slDist * (rr * 0.6)
        val tp2 = if (isLong) limitP + slDist * rr else limitP - slDist * rr
        val plan = ai.computePositionPlan(
            depositUsdt = st.optDouble("accountBalanceUsdt", 500.0),
            riskPerTradePct = st.optDouble("riskPerTradePct", 2.0),
            entryPrice = limitP,
            stopLoss = sl,
            tp1 = tp1,
            tp2 = tp2,
            isLong = isLong,
            maxUserLeverage = st.optInt("maxSafeLeverage", 20),
            maxMarginSharePct = st.optDouble("maxMarginSharePct", 25.0),
            makerFeePct = sig.makerFeePct,
            takerFeePct = sig.takerFeePct
        )

        val ttlMin = st.optInt("limitWatchTtlMin", 20).coerceIn(5, 180)
        val now = System.currentTimeMillis()
        val initWall = if (isLong) sig.bidWallUsd else sig.askWallUsd

        // FIX v2.0.1: Mark any existing watching limit on this symbol as REPLACED in SQLite (no ghost rows on restart!)
        cancelWatchingBySymbol(sym, "REPLACED")
        val initDistPct = if (sig.livePrice > 0.0) (abs(sig.livePrice - limitP) / sig.livePrice) * 100.0 else 0.0
        synchronized(watchLock) {
            val watch = JSONObject().apply {
                put("id", "watch_$now")
                put("symbol", sym)
                put("direction", dir)
                put("limitPrice", safe(limitP))
                put("stopLoss", safe(sl))
                put("tp1", safe(tp1))
                put("tp2", safe(tp2))
                put("initWallUsd", safe(initWall))
                put("curWallUsd", safe(initWall))
                put("marginUsdt", safe(plan.marginUsdt))
                put("notionalUsdt", safe(plan.notionalUsdt))
                put("leverage", plan.recommendedLeverage)
                put("aiScore", sig.aiScore)
                put("verdict", "WAIT")
                put("verdictReason", "⏳ Очікуємо підхід до ${fmt(limitP)} (TTL ${ttlMin}хв)")
                put("distPct", safe(initDistPct))
                put("initPrice", safe(sig.livePrice))
                put("minDistPct", safe(initDistPct))
                put("createdAt", now)
                put("expiresAt", now + ttlMin * 60_000L)
                put("status", "ACTIVE")
                put("lastNotifiedVerdict", "")
                put("features", JSONArray(sig.features.map { safe(it) }))
            }
            watchingLimits.add(0, watch)
            db.upsertWatchingLimit(watch)
            refreshDbCachesAsync(force = true)
        }
        syncWsWatchlist(st)
        addLog("SIGNAL", "⏳ ОЧІКУЮ $sym $dir @ ${fmt(limitP)} (TTL ${ttlMin}хв) — бот попередить: ЗАХОДИТИ чи ВІДМІНА")
        return true to "Поставлено на супровід: $sym $dir @ ${fmt(limitP)} (TTL ${ttlMin}хв)"
    }

    fun convertWatchToRealTrade(watchId: String): Pair<Boolean, String> {
        val w = synchronized(watchLock) {
            watchingLimits.firstOrNull { it.optString("id") == watchId }
        } ?: return false to "Лімітку не знайдено"
        return takeRealTradeFromSignal(w.optString("symbol"), w.optDouble("limitPrice", 0.0))
    }

    fun cancelWatchingLimit(watchId: String): Boolean {
        synchronized(watchLock) {
            val w = watchingLimits.firstOrNull { it.optString("id") == watchId } ?: return false
            watchingLimits.remove(w)
            w.put("status", "CANCELLED")
            db.upsertWatchingLimit(w)
            addLog("SYSTEM", "❌ Знято очікування/лімітку по ${w.optString("symbol")}")
            return true
        }
    }

    private fun cancelWatchingBySymbol(symbol: String, finalStatus: String) {
        synchronized(watchLock) {
            val matched = watchingLimits.filter { it.optString("symbol") == symbol }
            for (w in matched) {
                watchingLimits.remove(w)
                w.put("status", finalStatus)
                db.upsertWatchingLimit(w)
            }
        }
    }

    private fun monitorWatchingLimitsForSymbol(symbol: String, price: Double, settings: JSONObject) {
        if (!price.isFinite() || price <= 0.0) return
        val sig = signals[symbol]
        val now = System.currentTimeMillis()
        synchronized(watchLock) {
            for (w in watchingLimits) {
                if (w.optString("symbol") != symbol) continue
                val v = ai.evaluateWatchingLimit(w, price, sig, btcContext, now)
                val isLong = w.optString("direction") == "LONG"
                val curWall = if (sig != null) (if (isLong) sig.bidWallUsd else sig.askWallUsd) else w.optDouble("curWallUsd", 0.0)

                w.put("verdict", v.verdict)
                w.put("verdictReason", v.reason)
                w.put("distPct", safe(v.distPct))
                w.put("remainingSec", v.remainingSec)
                w.put("curWallUsd", safe(curWall))

                val prevNotified = w.optString("lastNotifiedVerdict", "")
                if (v.verdict != "WAIT" && v.verdict != prevNotified) {
                    w.put("lastNotifiedVerdict", v.verdict)
                    val wCopy = JSONObject(w.toString())
                    scope.launch { db.upsertWatchingLimit(wCopy); refreshDbCachesAsync(force = true) }
                    val title = if (v.verdict == "ENTER_NOW") "🟢 ЗАХОДЬ ЗАРАЗ · $symbol" else "🔴 ВІДМІНА — ЗНІМАЙ ЛІМІТКУ · $symbol"
                    addLog(if (v.verdict == "ENTER_NOW") "LIVE" else "WARN", "$title: ${v.reason}")
                    if (settings.optBoolean("notificationsEnabled", true)) {
                        sendSignalNotification(title, v.reason)
                    }
                    sendTelegramTradeIfEnabled(title, symbol, w.optString("direction"), v.reason, settings)
                }
            }
        }
    }

    // ==================== LIVE SIGNAL EVALUATION (STRICT ANTI-FOMO) ====================

    private suspend fun evaluateSignalAction(sig: FlipSignal, settings: JSONObject) {
        // NEVER fire alerts on dead coins!
        if (sig.isDeadCoin) return
        val marketType = settings.optString("marketType", "FUTURES")

        // Stage 1 PREPARE (only if enabled & high enough setup context)
        if (sig.signalStage == "PREPARE" && settings.optBoolean("prepareAlertEnabled", true)) {
            val now = System.currentTimeMillis()
            val lastPrep = lastPrepareAlertMs[sig.symbol] ?: 0L
            if (now - lastPrep >= 120_000L) {
                lastPrepareAlertMs[sig.symbol] = now
                val prepMsg = "ПІДГОТОВКА: ${sig.symbol} (${sig.prepareSide}) за ${fmt(sig.distanceToSweepPct, 2)}% від пулу ${fmt(sig.sweepLevel)}"
                addLog("SIGNAL", prepMsg)
                if (settings.optBoolean("notificationsEnabled", true)) {
                    sendSignalNotification("🟡 ПІДГОТОВКА: ${sig.symbol}", prepMsg)
                }
                sendTelegramPrepareIfEnabled(sig, marketType, settings)
            }
            return
        }

        // Stage 2 Confirmed ENTER signal — must be FRESH!
        if (sig.signalStage != "ENTER" || sig.freshnessStatus != "FRESH") return

        // Isolated Simulator (ONLY if explicitly turned ON in tab 3 — completely decoupled from real signals!)
        if (settings.optBoolean("simModeEnabled", false)) {
            openIsolatedSimTrade(sig)
        }

        if (openRealTrades.any { it.optString("symbol") == sig.symbol }) return

        val mode = settings.optString("mode", "ZERO_FEE_SAFE")
        val isLive = mode == "LIVE_API"

        val decision = shield.canPlaceOrder(sig.symbol, sig.expectedMovePct, settings, isLive, sig.direction)
        if (!decision.allowed) {
            addLog("SHIELD", "${sig.symbol} ${sig.direction} (${sig.aiScore}%) заблоковано: ${decision.reason}")
            return
        }

        if (mode == "ZERO_FEE_SAFE") {
            shield.recordOrderPlaced(sig.symbol, "sig_${sig.timestampMs}", sig.direction)
            val msg = "ФЛІП ${sig.direction} ${sig.symbol} [АКТУАЛЬНО] | AI ${sig.aiScore}% (${sig.grade}) | Вхід ${fmt(sig.entryPrice)} | SL ${fmt(sig.stopLoss)} | TP2 ${fmt(sig.takeProfit2)}"
            addLog("LIVE", msg)
            if (settings.optBoolean("notificationsEnabled", true)) {
                sendSignalNotification("🟢 ФЛІП ЗАРАЗ: ${sig.symbol} ${sig.direction}", msg)
            }
            sendTelegramSignalIfEnabled(sig, mode, marketType, settings)
            return
        }

        if (mode == "LIVE_API") {
            val key = store.getApiKey()
            val sec = store.getApiSecret()
            if (key.isBlank() || sec.isBlank()) {
                addLog("ERROR", "Live API увімкнено, але ключі MEXC не задано!")
                return
            }
            delay(decision.recommendedDelayMs)
            val liveAfterJitter = wsStream.liveTicks[sig.symbol]?.lastPrice ?: sig.livePrice
            val refreshed = ai.refreshSignalWithLiveTick(
                sig, liveAfterJitter, System.currentTimeMillis(),
                settings.optDouble("maxEntryDriftPct", 0.25),
                settings.optDouble("maxChaseRatio", 0.42),
                settings.optLong("signalTtlSec", 45L)
            )
            if (refreshed.freshnessStatus != "FRESH") {
                addLog("WARN", "${sig.symbol}: ціна втекла під час Jitter — ордер скасовано")
                return
            }
            val plan = sig.positionPlan
            val lev = plan.recommendedLeverage.coerceIn(1, 20)
            val notional = plan.notionalUsdt.coerceAtLeast(5.0)
            val (ok, msg) = if (marketType == "SPOT") {
                api.placeSpotMakerOrder(key, sec, sig.symbol, sig.direction == "LONG", sig.entryPrice, (plan.marginUsdt / sig.entryPrice).coerceAtLeast(0.0001))
            } else {
                api.placeFuturesPostOnlyOrder(key, sec, sig.symbol, sig.direction == "LONG", sig.entryPrice, notional, lev, sig.stopLoss, sig.takeProfit2)
            }
            addLog(if (ok) "LIVE" else "ERROR", "${sig.symbol} ${sig.direction}: $msg")
            if (ok) {
                takeRealTradeFromSignal(sig.symbol, sig.entryPrice)
                sendTelegramSignalIfEnabled(sig, "LIVE_API", marketType, settings)
            }
        }
    }

    // ==================== ISOLATED SIMULATOR (COMPLETELY SEPARATE FROM REAL TRADING) ====================

    private fun openIsolatedSimTrade(sig: FlipSignal) {
        synchronized(simLock) {
            if (openSimTrades.any { it.optString("symbol") == sig.symbol }) return
            val sim = JSONObject().apply {
                put("id", "sim_${System.currentTimeMillis()}")
                put("symbol", sig.symbol)
                put("direction", sig.direction)
                put("entryPrice", safe(sig.entryPrice))
                put("stopLoss", safe(sig.stopLoss))
                put("initialSl", safe(sig.stopLoss))
                put("tp1", safe(sig.takeProfit1))
                put("tp2", safe(sig.takeProfit2))
                put("leverage", sig.positionPlan.recommendedLeverage)
                put("aiScore", sig.aiScore)
                put("filled", false)
                put("beMoved", false)
                put("currentPrice", safe(sig.livePrice))
                put("pnlPct", 0.0)
                put("rMultiple", 0.0)
                put("status", "OPEN")
                put("openedAt", System.currentTimeMillis())
                put("closedAt", 0L)
            }
            openSimTrades.add(0, sim)
            db.upsertSimTrade(sim)
        }
    }

    private fun checkIsolatedSimPositions(symbol: String, price: Double) {
        if (!price.isFinite() || price <= 0.0) return
        val now = System.currentTimeMillis()
        synchronized(simLock) {
            val iter = openSimTrades.toList()
            for (s in iter) {
                if (s.optString("symbol") != symbol) continue
                val isLong = s.optString("direction") == "LONG"
                val entry = s.optDouble("entryPrice", price)
                s.put("currentPrice", safe(price))

                if (!s.optBoolean("filled", false)) {
                    val touched = (isLong && price <= entry) || (!isLong && price >= entry)
                    val ageSec = (now - s.optLong("openedAt", now)) / 1000L
                    if (touched) {
                        s.put("filled", true)
                        db.upsertSimTrade(s)
                    } else if (ageSec > 180L) {
                        openSimTrades.remove(s)
                        s.put("status", "CANCELLED")
                        db.upsertSimTrade(s)
                    }
                    continue
                }

                val tp1 = s.optDouble("tp1")
                val tp2 = s.optDouble("tp2")
                if (!s.optBoolean("beMoved", false) && ((isLong && price >= tp1) || (!isLong && price <= tp1))) {
                    s.put("stopLoss", safe(if (isLong) entry * 1.0003 else entry * 0.9997))
                    s.put("beMoved", true)
                }
                val sl = s.optDouble("stopLoss")
                val closeReason = when {
                    isLong && price <= sl -> if (s.optBoolean("beMoved")) "BE" else "SL"
                    isLong && price >= tp2 -> "TP2"
                    !isLong && price >= sl -> if (s.optBoolean("beMoved")) "BE" else "SL"
                    !isLong && price <= tp2 -> "TP2"
                    else -> null
                }
                val initSl = s.optDouble("initialSl", sl)
                val slDist = abs(entry - initSl).coerceAtLeast(entry * 0.001)
                val rawMove = if (isLong) price - entry else entry - price
                val rMult = rawMove / slDist
                val pnlPct = (rawMove / entry) * 100.0 * s.optInt("leverage", 5)
                s.put("pnlPct", safe(pnlPct))
                s.put("rMultiple", safe(rMult))

                if (closeReason != null) {
                    openSimTrades.remove(s)
                    s.put("status", "CLOSED")
                    s.put("exitPrice", safe(price))
                    s.put("closeReason", closeReason)
                    s.put("closedAt", now)
                    db.upsertSimTrade(s)
                    closedSimTrades.add(0, s)
                    if (closedSimTrades.size > 50) closedSimTrades.removeAt(closedSimTrades.size - 1)
                }
            }
        }
    }

    fun clearSimulatorHistory() {
        synchronized(simLock) {
            openSimTrades.clear()
            closedSimTrades.clear()
            db.clearSimTrades()
        }
        addLog("SYSTEM", "Історію окремого симулятора очищено")
    }

    // ==================== UI STATE SERIALIZATION ====================

    fun getUiStateJson(): String {
        val settings = store.loadSettings()
        val activeSym = settings.optString("activeSymbol", "BTC_USDT")
        val activeSnap = snapshots[activeSym]
        val activeSig = signals[activeSym]
        val nowMs = System.currentTimeMillis()
        val maxDrift = settings.optDouble("maxEntryDriftPct", 0.25)
        val maxChase = settings.optDouble("maxChaseRatio", 0.42)
        val ttlSec = settings.optLong("signalTtlSec", 45L)
        val depUsdt = settings.optDouble("accountBalanceUsdt", 500.0)
        val riskPct = settings.optDouble("riskPerTradePct", 2.0)
        val maxSafeLev = settings.optInt("maxSafeLeverage", 20)
        val maxMarginPct = settings.optDouble("maxMarginSharePct", 25.0)

        val candlesJson = JSONArray()
        if (activeSnap != null) {
            val liveTick = wsStream.liveTicks[activeSym]
            for (i in activeSnap.candles.indices) {
                val c = activeSnap.candles[i]
                val isLast = i == activeSnap.candles.size - 1
                val closeP = if (isLast && liveTick != null) liveTick.lastPrice else c.close
                val highP = if (isLast && liveTick != null) maxOf(c.high, liveTick.lastPrice) else c.high
                val lowP = if (isLast && liveTick != null) minOf(c.low, liveTick.lastPrice) else c.low
                candlesJson.put(JSONObject().apply {
                    put("t", c.time); put("o", safe(c.open)); put("h", safe(highP))
                    put("l", safe(lowP)); put("c", safe(closeP)); put("v", safe(c.volume))
                })
            }
        }

        // Refresh watching limits live countdown
        val watchArr = JSONArray()
        synchronized(watchLock) {
            for (w in watchingLimits) {
                val sym = w.optString("symbol")
                val lp = wsStream.liveTicks[sym]?.lastPrice ?: snapshots[sym]?.lastPrice ?: w.optDouble("limitPrice")
                val v = ai.evaluateWatchingLimit(w, lp, signals[sym], btcContext, nowMs)
                w.put("verdict", v.verdict)
                w.put("verdictReason", v.reason)
                w.put("distPct", safe(v.distPct))
                w.put("remainingSec", v.remainingSec)
                w.put("livePrice", safe(lp))
                watchArr.put(w)
            }
        }

        val realOpenArr = JSONArray()
        synchronized(realLock) { for (t in openRealTrades) realOpenArr.put(t) }
        val realClosedArr = JSONArray()
        for (t in closedRealTrades.take(40)) realClosedArr.put(t)

        val simOpenArr = JSONArray()
        synchronized(simLock) { for (s in openSimTrades) simOpenArr.put(s) }
        val simClosedArr = JSONArray()
        for (s in closedSimTrades.take(30)) simClosedArr.put(s)

        val stageRank = mapOf("ENTER" to 3, "PREPARE" to 2, "SCAN" to 1)
        val sortedRadar = signals.values.map { sig ->
            val lp = wsStream.liveTicks[sig.symbol]?.lastPrice ?: sig.livePrice
            val refreshed = ai.refreshSignalWithLiveTick(sig, lp, nowMs, maxDrift, maxChase, ttlSec)
            val isL = if (refreshed.direction != "NEUTRAL") refreshed.direction == "LONG" else refreshed.prepareSide == "LONG"
            val defMode = settings.optBoolean("defensiveRiskEnabled", true) && ai.isDefensiveMode(computeRolling7dPnlPct(settings))
            val fp = ai.computePositionPlan(depUsdt, riskPct, refreshed.entryPrice, refreshed.stopLoss, refreshed.takeProfit1, refreshed.takeProfit2, isL, maxSafeLev, maxMarginPct, refreshed.makerFeePct, refreshed.takerFeePct, defMode)
            refreshed.copy(positionPlan = fp)
        }.sortedWith(
            compareBy<FlipSignal> { if (it.isDeadCoin) 1 else 0 }
                .thenByDescending { if (it.freshnessStatus == "FRESH") 4 else (stageRank[it.signalStage] ?: 0) }
                .thenByDescending { it.aiScore }
        )

        val radarArr = JSONArray()
        for (s in sortedRadar) radarArr.put(s.toJson())

        val logsArr = JSONArray()
        for (l in liveLogs.take(40)) logsArr.put(l)

        val ghOwner = settings.optString("githubOwner", BuildConfig.GITHUB_OWNER)
        val ghRepo = settings.optString("githubRepo", BuildConfig.DEFAULT_GITHUB_REPO)
        val activeLivePrice = wsStream.liveTicks[activeSym]?.lastPrice ?: activeSnap?.lastPrice ?: 0.0
        val freshActiveSig = activeSig?.let {
            val r = ai.refreshSignalWithLiveTick(it, activeLivePrice, nowMs, maxDrift, maxChase, ttlSec)
            val isL = if (r.direction != "NEUTRAL") r.direction == "LONG" else r.prepareSide == "LONG"
            val defModeAct = settings.optBoolean("defensiveRiskEnabled", true) && ai.isDefensiveMode(computeRolling7dPnlPct(settings))
            val fp = ai.computePositionPlan(depUsdt, riskPct, r.entryPrice, r.stopLoss, r.takeProfit1, r.takeProfit2, isL, maxSafeLev, maxMarginPct, r.makerFeePct, r.takerFeePct, defModeAct)
            r.copy(positionPlan = fp)
        }

        return JSONObject().apply {
            put("appVersion", BuildConfig.VERSION_NAME)
            put("botStage", currentBotStage)
            put("isScanning", isScanning)
            put("wsConnected", wsStream.isConnected)
            put("pcBridgeRunning", pcBridge.isRunning)
            put("pcBridgeUrl", pcBridge.getUrl())
            put("canDrawOverlay", floatingHud.canDraw())
            put("overlayShowing", floatingHud.isShowing)
            put("settings", settings)
            put("hasApiKeys", store.hasApiCredentials())
            put("hasTelegram", store.hasTelegramCredentials())
            put("btcContext", btcContext.toJson())
            put("updater", updater.getStatusJson(ghOwner, ghRepo, store.hasGithubToken()))
            put("shield", shield.toJson(settings))
            put("aiMemory", ai.exportMemoryJson())
            refreshDbCachesAsync(force = false)
            put("dbStats", cachedDbStats)
            put("realStats", cachedRealStats)
            put("activeSymbol", activeSym)
            put("candles", candlesJson)
            put("oiHistory", JSONArray(ai.getOiHistory(activeSym).map { safe(it) }))
            put("takerHistory", JSONArray(ai.getTakerHistory(activeSym).map { safe(it) }))
            if (freshActiveSig != null) put("activeSignal", freshActiveSig.toJson())
            if (activeSnap != null) {
                put("snapshotMeta", JSONObject().apply {
                    put("lastPrice", safe(activeLivePrice))
                    put("openInterest", safe(activeSnap.openInterest))
                    put("fundingRate", safe(activeSnap.fundingRate))
                    put("futuresSpotRatio", safe(activeSnap.futuresSpotRatio))
                    put("spotAvailable", activeSnap.spotAvailable)
                    put("spreadPct", safe(activeSnap.spreadPct))
                    put("dealsPerMin", safe(activeSnap.dealsPerMin))
                    put("maxBidWallUsd", safe(activeSnap.maxBidWallUsd))
                    put("maxBidWallPrice", safe(activeSnap.maxBidWallPrice))
                    put("maxAskWallUsd", safe(activeSnap.maxAskWallUsd))
                    put("maxAskWallPrice", safe(activeSnap.maxAskWallPrice))
                    put("obImbalance", safe(activeSnap.orderbookImbalance))
                    put("fetchedAtMs", activeSnap.fetchedAtMs)
                })
            }
            put("realOpenTrades", realOpenArr)
            put("realClosedTrades", realClosedArr)
            put("watchingLimits", watchArr)
            put("simOpenTrades", simOpenArr)
            put("simClosedTrades", simClosedArr)
            put("deadCoinsCount", sortedRadar.count { it.isDeadCoin })
            put("radar", radarArr)
            put("logs", logsArr)
        }.toString()
    }

    // ==================== HELPERS & BRIDGES ====================

    fun updateSettings(rawJson: String): Boolean {
        return try {
            val prev = store.loadSettings()
            val obj = JSONObject(rawJson)
            if (obj.optString("githubOwner", "").isBlank()) obj.put("githubOwner", BuildConfig.GITHUB_OWNER)
            store.saveSettings(obj)
            cachedSettings = obj
            syncWsWatchlist(obj)

            val wantBridge = obj.optBoolean("pcBridgeEnabled", true)
            if (wantBridge && !pcBridge.isRunning) pcBridge.start()
            else if (!wantBridge && pcBridge.isRunning) pcBridge.stop()

            if (prev.optString("timeframe") != obj.optString("timeframe")) {
                snapshots.clear()
                signals.clear()
                forceActiveRefresh = true
            } else if (prev.optString("activeSymbol") != obj.optString("activeSymbol")) {
                forceActiveRefresh = true
            }
            addLog("SYSTEM", "Оновлено: пара=${obj.optString("activeSymbol")} (${obj.optString("timeframe")}), симулятор=${obj.optBoolean("simModeEnabled", false)}")
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun sendTelegramPrepareIfEnabled(sig: FlipSignal, marketType: String, settings: JSONObject) {
        if (!settings.optBoolean("tgSignalsEnabled", true) || !store.hasTelegramCredentials()) return
        scope.launch { telegram.sendPrepareWarning(store.getTelegramToken(), store.getTelegramChatId(), sig, marketType) }
    }

    private fun sendTelegramSignalIfEnabled(sig: FlipSignal, mode: String, marketType: String, settings: JSONObject) {
        if (!settings.optBoolean("tgSignalsEnabled", true) || !store.hasTelegramCredentials()) return
        scope.launch { telegram.sendFlipSignal(store.getTelegramToken(), store.getTelegramChatId(), sig, mode, marketType) }
    }

    private fun sendTelegramTradeIfEnabled(title: String, symbol: String, dir: String, details: String, settings: JSONObject) {
        if (!settings.optBoolean("tgTradesEnabled", true) || !store.hasTelegramCredentials()) return
        scope.launch { telegram.sendTradeEvent(store.getTelegramToken(), store.getTelegramChatId(), title, symbol, dir, details) }
    }

    fun saveApiCredentials(key: String, secret: String) {
        store.saveApiCredentials(key, secret)
        addLog("SYSTEM", "Ключі MEXC зашифровано (AES-256-GCM)")
    }

    fun clearApiCredentials() {
        store.clearApiCredentials()
        addLog("SYSTEM", "Ключі MEXC видалено")
    }

    fun testApiCredentials(key: String, secret: String, marketType: String): Pair<Boolean, String> {
        val res = api.testApiConnection(key.ifBlank { store.getApiKey() }, secret.ifBlank { store.getApiSecret() }, marketType)
        addLog(if (res.first) "SYSTEM" else "WARN", res.second)
        return res
    }

    fun saveTelegramCredentials(token: String, chatId: String) {
        store.saveTelegramCredentials(token, chatId)
        addLog("SYSTEM", "Telegram-бот збережено (AES-256-GCM)")
    }

    fun clearTelegramCredentials() {
        store.clearTelegramCredentials()
        addLog("SYSTEM", "Дані Telegram видалено")
    }

    fun testTelegram(token: String, chatId: String): Pair<Boolean, String> {
        val res = telegram.sendHtmlMessage(
            token.ifBlank { store.getTelegramToken() },
            chatId.ifBlank { store.getTelegramChatId() },
            "✅ <b>FlipPulse AI v${BuildConfig.VERSION_NAME}</b> підключено!\nРеальні угоди, контроль ліміток (ЧЕКАТИ / ЗАХОДИТИ / ВІДМІНА) та анти-фомо активні."
        )
        addLog(if (res.first) "SYSTEM" else "WARN", res.second)
        return res
    }

    fun sendTelegramReportNow(): Pair<Boolean, String> {
        val st = store.loadSettings()
        val top = signals.values.filter { !it.isDeadCoin }.sortedByDescending { it.aiScore }
        val res = telegram.sendStatusReport(
            store.getTelegramToken(), store.getTelegramChatId(),
            st.optString("mode", "ZERO_FEE_SAFE"), btcContext.bias,
            ai.exportMemoryJson(), openRealTrades.size, shield.dailyPnlPct, top
        )
        addLog(if (res.first) "SYSTEM" else "WARN", res.second)
        return res
    }

    fun saveGithubToken(token: String) { store.saveGithubToken(token); addLog("SYSTEM", "GitHub Token збережено") }
    fun clearGithubToken() { store.clearGithubToken(); addLog("SYSTEM", "GitHub Token видалено") }

    fun checkForAppUpdate(): JSONObject {
        val st = store.loadSettings()
        val info = updater.checkLatestRelease(
            st.optString("githubOwner", BuildConfig.GITHUB_OWNER),
            st.optString("githubRepo", BuildConfig.DEFAULT_GITHUB_REPO),
            store.getGithubToken()
        )
        addLog(if (info.ok) "SYSTEM" else "WARN", "OTA: ${info.message}")
        return info.toJson()
    }

    fun downloadAndInstallAppUpdate(forceReinstall: Boolean = false) {
        val st = store.loadSettings()
        scope.launch {
            val (ok, msg) = updater.downloadAndInstallAsync(
                st.optString("githubOwner", BuildConfig.GITHUB_OWNER),
                st.optString("githubRepo", BuildConfig.DEFAULT_GITHUB_REPO),
                store.getGithubToken(), forceReinstall
            )
            addLog(if (ok) "LIVE" else "WARN", "OTA: $msg")
        }
    }

    fun autoLoadZeroFeeWatchlist(): Pair<Boolean, String> {
        val (syms, msg) = api.discoverZeroFeeSymbols(30)
        if (syms.isEmpty()) return false to msg
        val st = store.loadSettings()
        st.put("watchlist", syms.joinToString(","))
        store.saveSettings(st)
        cachedSettings = st
        syncWsWatchlist(st)
        addLog("SYSTEM", msg)
        return true to msg
    }

    fun showFloatingHudForSymbol(symbol: String): Boolean {
        if (!floatingHud.canDraw()) return false
        val st = store.loadSettings()
        val sym = symbol.ifBlank { st.optString("activeSymbol", "BTC_USDT") }
        val baseSig = signals[sym] ?: signals.values.firstOrNull { !it.isDeadCoin }
        val freshSig = baseSig?.let { s ->
            val isL = if (s.direction != "NEUTRAL") s.direction == "LONG" else s.prepareSide == "LONG"
            val plan = ai.computePositionPlan(
                st.optDouble("accountBalanceUsdt", 500.0), st.optDouble("riskPerTradePct", 2.0),
                s.entryPrice, s.stopLoss, s.takeProfit1, s.takeProfit2, isL,
                st.optInt("maxSafeLeverage", 20), st.optDouble("maxMarginSharePct", 25.0),
                s.makerFeePct, s.takerFeePct
            )
            s.copy(positionPlan = plan)
        }
        floatingHud.showOrUpdate(freshSig)
        return true
    }

    fun hideFloatingHud() { floatingHud.hide() }
    fun canShowOverlay(): Boolean = floatingHud.canDraw()
    fun isOverlayShowing(): Boolean = floatingHud.isShowing

    fun resetKillSwitch() { shield.resetKillSwitch(); addLog("SHIELD", "Kill-Switch скинуто вручну") }
    fun importAiMemory(raw: String): Boolean {
        val ok = ai.importMemoryJson(raw)
        if (ok) addLog("SYSTEM", "Пам'ять ШІ (14 індикаторів) імпортовано")
        return ok
    }
    private fun refreshDbCachesAsync(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastDbCacheRefreshMs) < 15_000L) return
        lastDbCacheRefreshMs = now
        scope.launch {
            try {
                cachedDbStats = db.getStatsJson()
                cachedRealStats = db.getRealStatsSummary()
            } catch (_: Exception) {
            }
        }
    }

    fun toggleScanning(): Boolean {
        isScanning = !isScanning
        addLog("SYSTEM", if (isScanning) "Сканер запущено" else "Сканер на паузі")
        return isScanning
    }

    private fun addLog(level: String, message: String) {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        val entry = JSONObject().apply {
            put("time", fmt.format(Date()))
            put("level", level)
            put("msg", message)
        }
        liveLogs.add(0, entry)
        if (liveLogs.size > 80) liveLogs.removeAt(liveLogs.size - 1)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL_FG, "FlipPulse Фоновий моніторинг", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_SIGNALS, "FlipPulse Реальні Сигнали та Супровід", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        }
    }

    private fun computeRolling7dPnlPct(settings: JSONObject): Double {
        val dep = settings.optDouble("accountBalanceUsdt", 500.0).coerceAtLeast(10.0)
        val pnl7d = cachedRealStats.optDouble("pnl7dUsd", 0.0)
        return (pnl7d / dep) * 100.0
    }

    private fun registerNetworkRecoveryCallback() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    wsStream.forceImmediateReconnect()
                    forceActiveRefresh = true
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkRecoveryCallback() {
        try {
            val cb = networkCallback ?: return
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(cb)
            networkCallback = null
        } catch (_: Exception) {
        }
    }

    private fun maybeUpdateForegroundNotification() {
        val now = System.currentTimeMillis()
        if (now - lastFgNotifUpdateMs < 60_000L) return
        lastFgNotifUpdateMs = now
        try {
            val wsState = if (wsStream.isConnected) "WS LIVE" else "REST"
            val text = "$wsState · Реал. угод: ${openRealTrades.size} · Ліміток: ${watchingLimits.size} · BTC: ${btcContext.bias}"
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_FOREGROUND_ID, buildForegroundNotification(text))
        } catch (_: Exception) {
        }
    }

    private fun buildForegroundNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_FG)
            .setContentTitle("FlipPulse AI v${BuildConfig.VERSION_NAME} активний")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun sendSignalNotification(title: String, body: String) {
        val pi = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notif = NotificationCompat.Builder(this, CHANNEL_SIGNALS)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify((System.currentTimeMillis() % 10000).toInt() + 100, notif)
    }

    companion object {
        private const val CHANNEL_FG = "flippulse_fg"
        private const val CHANNEL_SIGNALS = "flippulse_signals"
        private const val NOTIF_FOREGROUND_ID = 1001

        @Volatile
        var instance: FlipMonitorService? = null
    }
}
