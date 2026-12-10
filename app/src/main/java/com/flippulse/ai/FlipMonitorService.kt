package com.flippulse.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
    private lateinit var shield: AntiBanShield
    private lateinit var api: MexcApiClient
    private lateinit var ai: FlipAiEngine
    private lateinit var telegram: TelegramNotifier
    private lateinit var updater: GitHubUpdater
    private lateinit var wsStream: MexcWsStream
    private lateinit var pcBridge: PcBridgeServer
    private lateinit var floatingHud: FloatingHudOverlay

    private val snapshots = ConcurrentHashMap<String, MarketSnapshot>()
    private val signals = ConcurrentHashMap<String, FlipSignal>()
    private val liveLogs = CopyOnWriteArrayList<JSONObject>()
    private val activePositions = CopyOnWriteArrayList<JSONObject>()
    private val closedTrades = CopyOnWriteArrayList<JSONObject>()
    private val positionLock = Any()

    // Real-time WebSocket Priority Queue: jumps any coin touching its sweep zone to the FRONT (< 1s!)
    private val priorityQueue = ConcurrentLinkedQueue<String>()
    private val lastPriorityQueuedMs = ConcurrentHashMap<String, Long>()
    private val lastPrepareAlertMs = ConcurrentHashMap<String, Long>()

    @Volatile
    var btcContext: BtcContext = BtcContext()
    @Volatile
    var currentBotStage: String = "Ініціалізація сканера..."
    @Volatile
    var isScanning: Boolean = true
    @Volatile
    private var forceActiveRefresh: Boolean = false

    private fun fmt(v: Double, dec: Int = 4): String =
        if (v.isFinite()) "%.${dec}f".format(Locale.US, v) else "0.0"

    private fun safe(v: Double): Double = if (v.isFinite()) v else 0.0

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = SecureKeyStore(applicationContext)
        shield = AntiBanShield()
        api = MexcApiClient(shield)
        ai = FlipAiEngine(store)
        telegram = TelegramNotifier()
        updater = GitHubUpdater(applicationContext)
        floatingHud = FloatingHudOverlay(applicationContext)
        loadSavedTrades()
        createNotificationChannels()

        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIF_FOREGROUND_ID,
            buildForegroundNotification("WebSocket + 0-Fee радар MEXC активний..."),
            fgType
        )

        // Start official public MEXC WebSocket stream (all coins live in < 1s, 0 REST quota!)
        wsStream = MexcWsStream(
            onTick = { tick -> handleLiveWsTick(tick) },
            onStatus = { connected, msg ->
                addLog(if (connected) "SYSTEM" else "WARN", msg)
            }
        )
        syncWsWatchlist(store.loadSettings())
        wsStream.start()

        // Start optional local Wi-Fi PC Bridge server on port 8787
        pcBridge = PcBridgeServer(
            context = applicationContext,
            port = 8787,
            stateProvider = { getUiStateJson() },
            onLog = { msg -> addLog("SYSTEM", msg) }
        )
        if (store.loadSettings().optBoolean("pcBridgeEnabled", true)) {
            pcBridge.start()
        }

        addLog("SYSTEM", "FlipPulse AI v${BuildConfig.VERSION_NAME} запущено. WS + PC Bridge + 2-Stage Радар")
        startScanLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        scanJob?.cancel()
        try { wsStream.stop() } catch (_: Exception) {}
        try { pcBridge.stop() } catch (_: Exception) {}
        try { floatingHud.hide() } catch (_: Exception) {}
        scope.cancel()
    }

    private fun syncWsWatchlist(settings: JSONObject) {
        val list = settings.optString("watchlist", "BTC_USDT,ETH_USDT,SOL_USDT,HYPE_USDT")
            .split(",")
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
        wsStream.updateWatchlist(list)
    }

    /**
     * Runs on every WebSocket price tick (< 1s):
     * 1) Updates live price & freshness/drift of any existing signal immediately
     * 2) Checks open positions immediately
     * 3) If ANY watchlist coin enters its liquidity approach/sweep zone, puts it into priorityQueue
     *    for instant deep scan instead of waiting 60+ seconds!
     */
    private fun handleLiveWsTick(tick: LiveTick) {
        val sym = tick.symbol
        val now = tick.updatedAtMs
        val settings = store.loadSettings()

        // 1. Live freshness refresh on existing signal
        signals[sym]?.let { existing ->
            val maxDrift = settings.optDouble("maxEntryDriftPct", 0.25)
            val maxChase = settings.optDouble("maxChaseRatio", 0.42)
            val ttl = settings.optLong("signalTtlSec", 45L)
            signals[sym] = ai.refreshSignalWithLiveTick(existing, tick.lastPrice, now, maxDrift, maxChase, ttl)
        }

        // 2. Live position PnL/SL/TP/BE monitoring on WebSocket ticks
        if (activePositions.any { it.optString("symbol") == sym }) {
            checkOpenPositions(sym, tick.lastPrice, settings)
        }

        // 3. Priority trigger when price enters liquidity pool zone
        if (isScanning && ai.isTickNearLiquidityPool(sym, tick.lastPrice)) {
            val lastQueued = lastPriorityQueuedMs[sym] ?: 0L
            if (now - lastQueued > 8_000L) {
                lastPriorityQueuedMs[sym] = now
                if (!priorityQueue.contains(sym)) {
                    priorityQueue.offer(sym)
                    forceActiveRefresh = true
                }
            }
        }
    }

    private fun startScanLoop() {
        scanJob?.cancel()
        scanJob = scope.launch {
            // 1 single REST call loads contractSize, tick sizes, and LIVE Maker/Taker fees for all MEXC USDT pairs!
            try {
                currentBotStage = "Завантаження тарифів та контрактів MEXC (1 запит)..."
                val loaded = api.prefetchAllContractSpecs()
                if (loaded > 0) addLog("SYSTEM", "Завантажено $loaded контрактів MEXC з живими комісіями")
            } catch (_: Exception) {
            }
            var idx = 0
            while (isActive) {
                if (!isScanning) {
                    currentBotStage = "Сканер на паузі"
                    delay(1000)
                    continue
                }
                val settings = store.loadSettings()
                val activeSym = settings.optString("activeSymbol", "BTC_USDT")
                val tf = settings.optString("timeframe", "Min5")
                val btcCorrOn = settings.optBoolean("btcCorrEnabled", true)
                val btcExempt = settings.optString("btcCorrExempt", "HYPE_USDT")
                val minScore = settings.optInt("minAiScore", 72)
                val maxDrift = settings.optDouble("maxEntryDriftPct", 0.25)
                val maxChase = settings.optDouble("maxChaseRatio", 0.42)
                val watchlist = settings.optString("watchlist", "BTC_USDT,ETH_USDT,SOL_USDT,HYPE_USDT")
                    .split(",")
                    .map { it.trim().uppercase(Locale.US) }
                    .filter { it.isNotEmpty() }
                    .ifEmpty { listOf("BTC_USDT") }

                // Refresh bulk MEXC fee catalog every ~30 min automatically
                if (idx > 0 && idx % 600 == 0) {
                    try { api.prefetchAllContractSpecs() } catch (_: Exception) {}
                }

                val prioritySym = priorityQueue.poll()
                val btcStale = btcCorrOn && (System.currentTimeMillis() - btcContext.updatedAtMs > 45_000L)
                // During startup warmup, prioritize uninitialized watchlist coins so all 30 liquidity pools warm up in ~60s!
                val uninitializedSym = watchlist.firstOrNull { !snapshots.containsKey(it) }

                val sym = when {
                    forceActiveRefresh -> {
                        forceActiveRefresh = false
                        activeSym
                    }
                    prioritySym != null -> prioritySym
                    btcStale && activeSym != "BTC_USDT" -> "BTC_USDT"
                    uninitializedSym != null && idx % 4 != 0 -> uninitializedSym
                    idx % 3 == 0 -> activeSym
                    else -> watchlist[idx % watchlist.size]
                }
                idx++

                try {
                    currentBotStage = if (prioritySym != null) {
                        "⚡ Пріоритетний скан $sym (підхід до рівня ліквідності)..."
                    } else {
                        "Сканування $sym ($tf) · WS=${if (wsStream.isConnected) "LIVE" else "REST"}..."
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
                            zeroFeeOnlyFilter = settings.optBoolean("zeroFeeOnlyFilter", false)
                        )
                        signals[sym] = sig

                        checkOpenPositions(sym, snap.lastPrice, settings)
                        evaluateSignalAction(sig, settings)

                        if (sym == activeSym && floatingHud.isShowing) {
                            floatingHud.showOrUpdate(sig)
                        }
                        if (sym == activeSym || prioritySym != null) {
                            currentBotStage = "$sym · ${sig.signalStage} (${sig.freshnessStatus}) · AI=${sig.aiScore}% · BTC=${btcContext.bias}"
                        }
                    } else {
                        currentBotStage = "Очікування безпечного слоту Anti-Ban ($sym)..."
                    }
                } catch (e: Exception) {
                    addLog("WARN", "Помилка скану $sym: ${e.message?.take(60)}")
                }

                // Faster yet Anti-Ban safe pacing (WS + Spot cache cut REST calls by 40%!)
                val waitMs = if (priorityQueue.isNotEmpty()) 900L else (2100L + (idx % 3) * 250L)
                val chunks = (waitMs / 250L).toInt().coerceAtLeast(1)
                for (c in 0 until chunks) {
                    if (forceActiveRefresh || priorityQueue.isNotEmpty() || !isActive) break
                    delay(250L)
                }
            }
        }
    }

    private suspend fun evaluateSignalAction(sig: FlipSignal, settings: JSONObject) {
        val marketType = settings.optString("marketType", "FUTURES")

        // STAGE 1: Early PREPARE warning (20-90s ahead so trader can open coin on PC!)
        if (sig.signalStage == "PREPARE" && settings.optBoolean("prepareAlertEnabled", true)) {
            val now = System.currentTimeMillis()
            val lastPrep = lastPrepareAlertMs[sig.symbol] ?: 0L
            if (now - lastPrep >= 90_000L) {
                lastPrepareAlertMs[sig.symbol] = now
                val prepMsg = "ПІДГОТОВКА НА ПК: ${sig.symbol} (${sig.prepareSide}) за ${fmt(sig.distanceToSweepPct, 2)}% від рівня ${fmt(sig.sweepLevel)}"
                addLog("SIGNAL", prepMsg)
                if (settings.optBoolean("notificationsEnabled", true)) {
                    sendSignalNotification("🟡 ПІДГОТОВКА: ${sig.symbol}", prepMsg)
                }
                sendTelegramPrepareIfEnabled(sig, marketType, settings)
            }
            return
        }

        // STAGE 2: Confirmed ENTER signal — must pass Freshness/Chase-Drift Guard!
        if (sig.signalStage != "ENTER") return
        if (sig.freshnessStatus != "FRESH") {
            addLog("WARN", "${sig.symbol} ${sig.direction} пропущено: ${sig.freshnessStatus} (дрейф ${fmt(sig.entryDriftPct, 2)}%, chase ${(sig.chaseRatio * 100).toInt()}%)")
            return
        }
        if (activePositions.any { it.optString("symbol") == sig.symbol }) return

        val mode = settings.optString("mode", "ZERO_FEE_SAFE")
        val isLive = mode == "LIVE_API"

        val decision = shield.canPlaceOrder(sig.symbol, sig.expectedMovePct, settings, isLive, sig.direction)
        if (!decision.allowed) {
            addLog("SHIELD", "${sig.symbol} ${sig.direction} (${sig.aiScore}%) заблоковано: ${decision.reason}")
            return
        }

        if (mode == "ZERO_FEE_SAFE") {
            shield.recordOrderPlaced(sig.symbol, "sig_${sig.timestampMs}", sig.direction)
            val msg = "ФЛІП ${sig.direction} ${sig.symbol} [АКТУАЛЬНО] | AI ${sig.aiScore}% (${sig.grade}) | Вхід ${fmt(sig.entryPrice)} | TP ${fmt(sig.takeProfit2)}"
            addLog("LIVE", msg)
            if (settings.optBoolean("notificationsEnabled", true)) {
                sendSignalNotification("🟢 ФЛІП ЗАРАЗ: ${sig.symbol} ${sig.direction}", msg)
            }
            sendTelegramSignalIfEnabled(sig, mode, marketType, settings)
            return
        }

        if (mode == "PAPER_AUTO") {
            delay(decision.recommendedDelayMs)
            openPaperPosition(sig, settings)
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
            currentBotStage = "Анти-Бан затримка ${decision.recommendedDelayMs}мс перед Post-Only..."
            delay(decision.recommendedDelayMs)

            // Re-check freshness after jitter delay!
            val liveAfterJitter = wsStream.liveTicks[sig.symbol]?.lastPrice ?: sig.livePrice
            val refreshed = ai.refreshSignalWithLiveTick(
                sig, liveAfterJitter, System.currentTimeMillis(),
                settings.optDouble("maxEntryDriftPct", 0.25),
                settings.optDouble("maxChaseRatio", 0.42),
                settings.optLong("signalTtlSec", 45L)
            )
            if (refreshed.freshnessStatus != "FRESH") {
                addLog("WARN", "${sig.symbol}: ціна втекла під час Jitter (${refreshed.freshnessStatus}) — ордер скасовано")
                return
            }

            val plan = sig.positionPlan
            val lev = plan.recommendedLeverage.coerceIn(1, 20)
            val notional = plan.notionalUsdt.coerceAtLeast(5.0)

            val (ok, msg) = if (marketType == "SPOT") {
                val qty = (plan.marginUsdt / sig.entryPrice).coerceAtLeast(0.0001)
                api.placeSpotMakerOrder(key, sec, sig.symbol, sig.direction == "LONG", sig.entryPrice, qty)
            } else {
                api.placeFuturesPostOnlyOrder(
                    apiKey = key,
                    apiSecret = sec,
                    symbol = sig.symbol,
                    isLong = sig.direction == "LONG",
                    rawPrice = sig.entryPrice,
                    notionalUsdt = notional,
                    leverage = lev,
                    rawStopLoss = sig.stopLoss,
                    rawTakeProfit = sig.takeProfit2
                )
            }
            addLog(if (ok) "LIVE" else "ERROR", "${sig.symbol} ${sig.direction}: $msg")
            if (ok) {
                openPaperPosition(sig, settings, isLiveTracked = true)
                if (settings.optBoolean("notificationsEnabled", true)) {
                    sendSignalNotification("MEXC Post-Only Відкрито: ${sig.symbol}", msg)
                }
                sendTelegramSignalIfEnabled(sig, "LIVE_API", marketType, settings)
            }
        }
    }

    private fun sendTelegramPrepareIfEnabled(sig: FlipSignal, marketType: String, settings: JSONObject) {
        if (!settings.optBoolean("tgSignalsEnabled", true) || !store.hasTelegramCredentials()) return
        val token = store.getTelegramToken()
        val chatId = store.getTelegramChatId()
        scope.launch {
            val (ok, res) = telegram.sendPrepareWarning(token, chatId, sig, marketType)
            if (!ok) addLog("WARN", res)
        }
    }

    private fun sendTelegramSignalIfEnabled(sig: FlipSignal, mode: String, marketType: String, settings: JSONObject) {
        if (!settings.optBoolean("tgSignalsEnabled", true) || !store.hasTelegramCredentials()) return
        val token = store.getTelegramToken()
        val chatId = store.getTelegramChatId()
        scope.launch {
            val (ok, res) = telegram.sendFlipSignal(token, chatId, sig, mode, marketType)
            if (!ok) addLog("WARN", res)
        }
    }

    private fun sendTelegramTradeIfEnabled(title: String, symbol: String, dir: String, details: String, settings: JSONObject) {
        if (!settings.optBoolean("tgTradesEnabled", true) || !store.hasTelegramCredentials()) return
        val token = store.getTelegramToken()
        val chatId = store.getTelegramChatId()
        scope.launch {
            telegram.sendTradeEvent(token, chatId, title, symbol, dir, details)
        }
    }

    fun openPaperPosition(
        sig: FlipSignal,
        settings: JSONObject,
        isLiveTracked: Boolean = false,
        instantFill: Boolean = false
    ) {
        synchronized(positionLock) {
            if (activePositions.any { it.optString("symbol") == sig.symbol }) return
            val plan = sig.positionPlan
            val pos = JSONObject().apply {
                put("id", "pos_${System.currentTimeMillis()}")
                put("symbol", sig.symbol)
                put("direction", sig.direction)
                put("entryPrice", safe(sig.entryPrice))
                put("stopLoss", safe(sig.stopLoss))
                put("initialSl", safe(sig.stopLoss))
                put("tp1", safe(sig.takeProfit1))
                put("tp2", safe(sig.takeProfit2))
                put("beMoved", false)
                put("filled", isLiveTracked || instantFill)
                put("riskUsdt", safe(plan.marginUsdt.takeIf { it > 0.0 } ?: settings.optDouble("riskUsdt", 25.0)))
                put("leverage", plan.recommendedLeverage.coerceIn(1, 50))
                put("aiScore", sig.aiScore)
                put("grade", sig.grade)
                put("isLive", isLiveTracked)
                put("features", JSONArray(sig.features.map { safe(it) }))
                put("openedAt", System.currentTimeMillis())
                put("currentPrice", safe(sig.livePrice.takeIf { it > 0.0 } ?: sig.entryPrice))
                put("pnlPct", 0.0)
            }
            activePositions.add(pos)
            shield.recordOrderPlaced(sig.symbol, pos.optString("id"), sig.direction)
            val tag = if (isLiveTracked) "LIVE" else if (instantFill) "PAPER" else "LIMIT"
            val verb = if (pos.optBoolean("filled")) "Відкрито" else "Виставлено Maker-ліміт"
            addLog(
                if (isLiveTracked) "LIVE" else "PAPER",
                "[$tag] $verb ${sig.direction} ${sig.symbol} (${plan.recommendedLeverage}x) @ ${fmt(sig.entryPrice)} | SL ${fmt(sig.stopLoss)} | TP ${fmt(sig.takeProfit2)}"
            )
        }
    }

    private fun checkOpenPositions(symbol: String, price: Double, settings: JSONObject) {
        if (!price.isFinite() || price <= 0.0) return
        val toClose = mutableListOf<Pair<JSONObject, String>>()
        val nowMs = System.currentTimeMillis()

        synchronized(positionLock) {
            val toCancel = mutableListOf<JSONObject>()
            for (pos in activePositions) {
                if (pos.optString("symbol") != symbol) continue
                val isLong = pos.optString("direction") == "LONG"
                val entry = pos.optDouble("entryPrice")
                pos.put("currentPrice", safe(price))

                // Realistic Paper Maker Limit fill check (avoids fake instant fills if price ran away!)
                if (!pos.optBoolean("filled", true)) {
                    val touched = (isLong && price <= entry) || (!isLong && price >= entry)
                    val driftAwayPct = if (isLong) ((price - entry) / entry) * 100.0 else ((entry - price) / entry) * 100.0
                    val ageSec = (nowMs - pos.optLong("openedAt", nowMs)) / 1000L
                    if (touched) {
                        pos.put("filled", true)
                        addLog("PAPER", "Maker-ліміт $symbol виконано @ ${fmt(entry)}")
                    } else if (driftAwayPct > 0.35 || ageSec > 180L) {
                        toCancel.add(pos)
                    }
                    continue
                }

                val tp1 = pos.optDouble("tp1")
                val tp2 = pos.optDouble("tp2")
                val lev = pos.optInt("leverage", 5)

                val rawPct = if (isLong) ((price - entry) / entry) * 100.0 else ((entry - price) / entry) * 100.0
                pos.put("pnlPct", safe(rawPct * lev))

                if (!pos.optBoolean("beMoved", false)) {
                    val hitTp1 = (isLong && price >= tp1) || (!isLong && price <= tp1)
                    if (hitTp1) {
                        val bePrice = if (isLong) entry * 1.0003 else entry * 0.9997
                        pos.put("stopLoss", safe(bePrice))
                        pos.put("beMoved", true)
                        val beMsg = "$symbol досяг TP1 — стоп переведено в безубиток (${fmt(bePrice)})"
                        addLog("SIGNAL", beMsg)
                        sendTelegramTradeIfEnabled("TP1 → Безубиток (BE)", symbol, pos.optString("direction"), beMsg, settings)
                    }
                }

                val curSl = pos.optDouble("stopLoss")
                if (isLong && price <= curSl) toClose.add(pos to if (pos.optBoolean("beMoved")) "BE" else "SL")
                else if (isLong && price >= tp2) toClose.add(pos to "TP2")
                else if (!isLong && price >= curSl) toClose.add(pos to if (pos.optBoolean("beMoved")) "BE" else "SL")
                else if (!isLong && price <= tp2) toClose.add(pos to "TP2")
            }

            for (cPos in toCancel) {
                if (activePositions.remove(cPos)) {
                    addLog("WARN", "Maker-ліміт ${cPos.optString("symbol")} скасовано (ціна пішла без заповнення)")
                }
            }
        }

        for ((pos, reason) in toClose) {
            closePosition(pos, price, reason, settings)
        }
    }

    fun closePositionManually(posId: String): Boolean {
        val pos = synchronized(positionLock) {
            activePositions.firstOrNull { it.optString("id") == posId }
        } ?: return false
        if (!pos.optBoolean("filled", true)) {
            synchronized(positionLock) {
                if (activePositions.remove(pos)) {
                    addLog("PAPER", "Скасовано очікуючий ліміт ${pos.optString("symbol")}")
                    return true
                }
            }
            return false
        }
        val sym = pos.optString("symbol")
        val price = wsStream.liveTicks[sym]?.lastPrice ?: snapshots[sym]?.lastPrice ?: pos.optDouble("currentPrice")
        closePosition(pos, price, "MANUAL", store.loadSettings())
        return true
    }

    private fun closePosition(pos: JSONObject, exitPrice: Double, reason: String, settings: JSONObject) {
        // FIX #3 (v1.6): Atomic remove prevents WebSocket + REST + Manual double-close / double-PnL!
        val removed = synchronized(positionLock) { activePositions.remove(pos) }
        if (!removed) return
        val isLong = pos.optString("direction") == "LONG"
        val entry = pos.optDouble("entryPrice")
        val initSl = pos.optDouble("initialSl", pos.optDouble("stopLoss"))
        val slDist = abs(entry - initSl).coerceAtLeast(entry * 0.001)
        val rawMove = if (isLong) exitPrice - entry else entry - exitPrice
        val rMult = rawMove / slDist
        val lev = pos.optInt("leverage", 5)
        val pnlPct = (rawMove / entry) * 100.0 * lev
        val isWin = rawMove > 0

        val fArr = pos.optJSONArray("features")
        if (fArr != null) {
            val feats = DoubleArray(fArr.length()) { fArr.optDouble(it, 0.5) }
            ai.learnFromOutcome(feats, isWin, rMult)
        }

        val riskUsdt = pos.optDouble("riskUsdt", 25.0)
        val balanceUsdt = settings.optDouble("accountBalanceUsdt", 500.0).coerceAtLeast(10.0)
        val pnlUsdt = riskUsdt * (pnlPct / 100.0)
        val accountDeltaPct = (pnlUsdt / balanceUsdt) * 100.0
        shield.recordDailyPnlDelta(accountDeltaPct, settings.optDouble("dailyKillSwitchPct", 3.0))

        val closed = JSONObject(pos.toString()).apply {
            put("exitPrice", safe(exitPrice))
            put("closeReason", reason)
            put("pnlPct", safe(pnlPct))
            put("rMultiple", safe(rMult))
            put("closedAt", System.currentTimeMillis())
        }
        closedTrades.add(0, closed)
        if (closedTrades.size > 100) closedTrades.removeAt(closedTrades.size - 1)
        saveTrades()

        val summary = "Закрито ${pos.optString("symbol")} ($reason): ${fmt(pnlPct, 2)}% (${fmt(rMult, 2)}R) · ШІ оновив ваги"
        addLog(if (isWin) "WIN" else "LOSS", summary)
        sendTelegramTradeIfEnabled(
            if (isWin) "✅ Фліп закрито в плюс" else "❌ Фліп закрито",
            pos.optString("symbol"),
            pos.optString("direction"),
            summary,
            settings
        )
    }

    fun forceManualPaperEntry(symbol: String): Boolean {
        val sig = signals[symbol] ?: return false
        if (sig.direction == "NEUTRAL") return false
        openPaperPosition(sig, store.loadSettings(), isLiveTracked = false, instantFill = true)
        return true
    }

    fun getUiStateJson(): String {
        val settings = store.loadSettings()
        val activeSym = settings.optString("activeSymbol", "BTC_USDT")
        val activeSnap = snapshots[activeSym]
        val activeSig = signals[activeSym]
        val nowMs = System.currentTimeMillis()
        val maxDrift = settings.optDouble("maxEntryDriftPct", 0.25)
        val maxChase = settings.optDouble("maxChaseRatio", 0.42)
        val ttlSec = settings.optLong("signalTtlSec", 45L)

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
                    put("t", c.time)
                    put("o", safe(c.open))
                    put("h", safe(highP))
                    put("l", safe(lowP))
                    put("c", safe(closeP))
                    put("v", safe(c.volume))
                })
            }
        }

        // Refresh freshness ages before serializing radar so PC & phone always see exact live validity
        val stageRank = mapOf("ENTER" to 3, "PREPARE" to 2, "SCAN" to 1)
        val depUsdt = settings.optDouble("accountBalanceUsdt", 500.0)
        val riskPct = settings.optDouble("riskPerTradePct", 2.0)
        val maxSafeLev = settings.optInt("maxSafeLeverage", 20)
        val maxMarginPct = settings.optDouble("maxMarginSharePct", 25.0)

        val sortedRadar = signals.values.map { sig ->
            val lp = wsStream.liveTicks[sig.symbol]?.lastPrice ?: sig.livePrice
            val refreshed = ai.refreshSignalWithLiveTick(sig, lp, nowMs, maxDrift, maxChase, ttlSec)
            val isL = if (refreshed.direction != "NEUTRAL") refreshed.direction == "LONG" else refreshed.prepareSide == "LONG"
            val freshPlan = ai.computePositionPlan(depUsdt, riskPct, refreshed.entryPrice, refreshed.stopLoss, refreshed.takeProfit1, refreshed.takeProfit2, isL, maxSafeLev, maxMarginPct, refreshed.makerFeePct, refreshed.takerFeePct)
            refreshed.copy(positionPlan = freshPlan)
        }.sortedWith(
            compareByDescending<FlipSignal> { if (it.freshnessStatus == "FRESH") 4 else (stageRank[it.signalStage] ?: 0) }
                .thenByDescending { it.aiScore }
        )

        val radarArr = JSONArray()
        for (s in sortedRadar) radarArr.put(s.toJson())

        val logsArr = JSONArray()
        for (l in liveLogs.take(40)) logsArr.put(l)

        val posArr = JSONArray()
        for (p in activePositions) posArr.put(p)

        val histArr = JSONArray()
        for (t in closedTrades.take(30)) histArr.put(t)

        val ghOwner = settings.optString("githubOwner", BuildConfig.GITHUB_OWNER)
        val ghRepo = settings.optString("githubRepo", BuildConfig.DEFAULT_GITHUB_REPO)
        val activeLivePrice = wsStream.liveTicks[activeSym]?.lastPrice ?: activeSnap?.lastPrice ?: 0.0
        val freshActiveSig = activeSig?.let {
            val r = ai.refreshSignalWithLiveTick(it, activeLivePrice, nowMs, maxDrift, maxChase, ttlSec)
            val isL = if (r.direction != "NEUTRAL") r.direction == "LONG" else r.prepareSide == "LONG"
            val fp = ai.computePositionPlan(depUsdt, riskPct, r.entryPrice, r.stopLoss, r.takeProfit1, r.takeProfit2, isL, maxSafeLev, maxMarginPct, r.makerFeePct, r.takerFeePct)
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
                    put("takerBuyVol", safe(activeSnap.takerBuyVol))
                    put("takerSellVol", safe(activeSnap.takerSellVol))
                    put("bidWallUsd", safe(activeSnap.bidWallUsd))
                    put("askWallUsd", safe(activeSnap.askWallUsd))
                    put("obImbalance", safe(activeSnap.orderbookImbalance))
                    put("fetchedAtMs", activeSnap.fetchedAtMs)
                })
            }
            put("zeroFeeCount", sortedRadar.count { it.isZeroFee })
            put("paidFeeCount", sortedRadar.count { !it.isZeroFee })
            put("radar", radarArr)
            put("logs", logsArr)
            put("activePositions", posArr)
            put("closedTrades", histArr)
        }.toString()
    }

    fun updateSettings(rawJson: String): Boolean {
        return try {
            val prev = store.loadSettings()
            val obj = JSONObject(rawJson)
            if (obj.optString("githubOwner", "").isBlank()) {
                obj.put("githubOwner", BuildConfig.GITHUB_OWNER)
            }
            store.saveSettings(obj)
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
            addLog("SYSTEM", "Оновлено: режим=${obj.optString("mode")}, пара=${obj.optString("activeSymbol")} (${obj.optString("timeframe")})")
            true
        } catch (_: Exception) {
            false
        }
    }

    fun saveApiCredentials(key: String, secret: String) {
        store.saveApiCredentials(key, secret)
        addLog("SYSTEM", "Ключі MEXC зашифровано через Android KeyStore (AES-256-GCM)")
    }

    fun clearApiCredentials() {
        store.clearApiCredentials()
        addLog("SYSTEM", "Ключі MEXC видалено з пристрою")
    }

    fun testApiCredentials(key: String, secret: String, marketType: String): Pair<Boolean, String> {
        val useKey = key.ifBlank { store.getApiKey() }
        val useSec = secret.ifBlank { store.getApiSecret() }
        val res = api.testApiConnection(useKey, useSec, marketType)
        addLog(if (res.first) "SYSTEM" else "WARN", res.second)
        return res
    }

    fun saveTelegramCredentials(token: String, chatId: String) {
        store.saveTelegramCredentials(token, chatId)
        addLog("SYSTEM", "Telegram-бот підключено та зашифровано (AES-256-GCM)")
    }

    fun clearTelegramCredentials() {
        store.clearTelegramCredentials()
        addLog("SYSTEM", "Дані Telegram-бота видалено")
    }

    fun testTelegram(token: String, chatId: String): Pair<Boolean, String> {
        val t = token.ifBlank { store.getTelegramToken() }
        val c = chatId.ifBlank { store.getTelegramChatId() }
        val res = telegram.sendHtmlMessage(
            t, c,
            "✅ <b>FlipPulse AI v${BuildConfig.VERSION_NAME}</b> підключено до Telegram!\nУвімкнено 2-етапні сигнали (🟡 ПІДГОТОВКА → 🟢 ФЛІП ЗАРАЗ) з кнопками 1-клік входу на ПК."
        )
        addLog(if (res.first) "SYSTEM" else "WARN", res.second)
        return res
    }

    fun sendTelegramReportNow(): Pair<Boolean, String> {
        val settings = store.loadSettings()
        val top = signals.values.sortedByDescending { it.aiScore }
        val res = telegram.sendStatusReport(
            botToken = store.getTelegramToken(),
            chatId = store.getTelegramChatId(),
            mode = settings.optString("mode", "ZERO_FEE_SAFE"),
            btcBias = btcContext.bias,
            aiMemory = ai.exportMemoryJson(),
            activePositionsCount = activePositions.size,
            dailyPnlPct = shield.dailyPnlPct,
            topRadar = top
        )
        addLog(if (res.first) "SYSTEM" else "WARN", res.second)
        return res
    }

    fun saveGithubToken(token: String) {
        store.saveGithubToken(token)
        addLog("SYSTEM", "GitHub Token (для приватного репо) зашифровано")
    }

    fun clearGithubToken() {
        store.clearGithubToken()
        addLog("SYSTEM", "GitHub Token видалено")
    }

    fun checkForAppUpdate(): JSONObject {
        val st = store.loadSettings()
        val owner = st.optString("githubOwner", BuildConfig.GITHUB_OWNER)
        val repo = st.optString("githubRepo", BuildConfig.DEFAULT_GITHUB_REPO)
        val info = updater.checkLatestRelease(owner, repo, store.getGithubToken())
        addLog(if (info.ok) "SYSTEM" else "WARN", "OTA: ${info.message}")
        return info.toJson()
    }

    fun downloadAndInstallAppUpdate(forceReinstall: Boolean = false) {
        val st = store.loadSettings()
        val owner = st.optString("githubOwner", BuildConfig.GITHUB_OWNER)
        val repo = st.optString("githubRepo", BuildConfig.DEFAULT_GITHUB_REPO)
        scope.launch {
            val (ok, msg) = updater.downloadAndInstall(owner, repo, store.getGithubToken(), forceReinstall)
            addLog(if (ok) "LIVE" else "WARN", "OTA: $msg")
        }
    }

    fun resetKillSwitch() {
        shield.resetKillSwitch()
        addLog("SHIELD", "Денний Kill-Switch скинуто вручну")
    }

    fun importAiMemory(raw: String): Boolean {
        val ok = ai.importMemoryJson(raw)
        if (ok) addLog("SYSTEM", "Пам'ять ШІ успішно імпортовано")
        return ok
    }

    fun autoLoadZeroFeeWatchlist(): Pair<Boolean, String> {
        val (syms, msg) = api.discoverZeroFeeSymbols(30)
        if (syms.isEmpty()) return false to msg
        val st = store.loadSettings()
        st.put("watchlist", syms.joinToString(","))
        store.saveSettings(st)
        syncWsWatchlist(st)
        addLog("SYSTEM", msg)
        return true to msg
    }

    fun showFloatingHudForSymbol(symbol: String): Boolean {
        if (!floatingHud.canDraw()) return false
        val st = store.loadSettings()
        val sym = symbol.ifBlank { st.optString("activeSymbol", "BTC_USDT") }
        val baseSig = signals[sym] ?: signals.values.maxByOrNull { it.aiScore }
        val freshSig = baseSig?.let { s ->
            val isL = if (s.direction != "NEUTRAL") s.direction == "LONG" else s.prepareSide == "LONG"
            val plan = ai.computePositionPlan(
                depositUsdt = st.optDouble("accountBalanceUsdt", 500.0),
                riskPerTradePct = st.optDouble("riskPerTradePct", 2.0),
                entryPrice = s.entryPrice,
                stopLoss = s.stopLoss,
                tp1 = s.takeProfit1,
                tp2 = s.takeProfit2,
                isLong = isL,
                maxUserLeverage = st.optInt("maxSafeLeverage", 20),
                maxMarginSharePct = st.optDouble("maxMarginSharePct", 25.0),
                makerFeePct = s.makerFeePct,
                takerFeePct = s.takerFeePct
            )
            s.copy(positionPlan = plan)
        }
        floatingHud.showOrUpdate(freshSig)
        return true
    }

    fun hideFloatingHud() {
        floatingHud.hide()
    }

    fun canShowOverlay(): Boolean = floatingHud.canDraw()

    fun isOverlayShowing(): Boolean = floatingHud.isShowing

    fun toggleScanning(): Boolean {
        isScanning = !isScanning
        addLog("SYSTEM", if (isScanning) "Сканер запущено" else "Сканер поставлено на паузу")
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

    private fun loadSavedTrades() {
        try {
            val arr = JSONArray(store.loadTradesJson())
            for (i in 0 until arr.length()) {
                closedTrades.add(arr.getJSONObject(i))
            }
        } catch (_: Exception) {
        }
    }

    private fun saveTrades() {
        val arr = JSONArray()
        for (t in closedTrades.take(100)) arr.put(t)
        store.saveTradesJson(arr.toString())
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val fgChannel = NotificationChannel(
                CHANNEL_FG,
                "FlipPulse AI Фоновий моніторинг",
                NotificationManager.IMPORTANCE_LOW
            )
            val sigChannel = NotificationChannel(
                CHANNEL_SIGNALS,
                "FlipPulse Сигнали Фліпу",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
            }
            nm.createNotificationChannel(fgChannel)
            nm.createNotificationChannel(sigChannel)
        }
    }

    private fun buildForegroundNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_FG)
            .setContentTitle("FlipPulse AI v${BuildConfig.VERSION_NAME} активний")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun sendSignalNotification(title: String, body: String) {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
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
