package com.flippulse.ai

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

data class LiveTick(
    val symbol: String,
    val lastPrice: Double,
    val holdVol: Double,
    val fundingRate: Double,
    val volume24: Double,
    val amount24: Double,
    val hasFullOiData: Boolean,
    val updatedAtMs: Long
)

class MexcWsStream(
    private val onTick: (LiveTick) -> Unit,
    private val onStatus: (Boolean, String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private var pingTask: ScheduledFuture<*>? = null
    private var reconnectTask: ScheduledFuture<*>? = null
    @Volatile
    private var webSocket: WebSocket? = null

    private val reconnectScheduled = AtomicBoolean(false)
    private val reconnectAttempts = AtomicInteger(0)

    @Volatile
    var isConnected: Boolean = false
    @Volatile
    var lastMessageAtMs: Long = 0L
    @Volatile
    private var stopped: Boolean = false
    @Volatile
    private var watchSet: Set<String> = emptySet()

    val liveTicks = ConcurrentHashMap<String, LiveTick>()
    private val subscribedSingleTickers = ConcurrentHashMap.newKeySet<String>()

    fun updateWatchlist(symbols: Collection<String>) {
        val next = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toMutableSet()
        next.add("BTC_USDT")
        watchSet = next
        liveTicks.keys.retainAll(next)
        subscribedSingleTickers.retainAll(next)
        val ws = webSocket
        if (isConnected && ws != null) {
            subscribeMissingSingleTickersPaced(ws)
        }
    }

    fun forceImmediateReconnect() {
        if (stopped || scheduler.isShutdown) return
        if (isConnected && (System.currentTimeMillis() - lastMessageAtMs) < 12_000L) return
        reconnectTask?.cancel(false)
        reconnectScheduled.set(false)
        reconnectAttempts.set(0)
        scheduler.execute {
            if (!stopped) connect()
        }
    }

    private fun subscribeMissingSingleTickersPaced(ws: WebSocket) {
        val missing = watchSet.filter { !subscribedSingleTickers.contains(it) }
        if (missing.isEmpty() || scheduler.isShutdown) return
        missing.forEachIndexed { idx, sym ->
            scheduler.schedule({
                if (!stopped && isConnected && webSocket === ws && subscribedSingleTickers.add(sym)) {
                    try {
                        ws.send("""{"method":"sub.ticker","param":{"symbol":"$sym"},"gzip":false}""")
                    } catch (_: Exception) {
                    }
                }
            }, (idx * 110L) + 150L, TimeUnit.MILLISECONDS)
        }
    }

    fun start() {
        stopped = false
        reconnectAttempts.set(0)
        reconnectScheduled.set(false)
        connect()
    }

    fun stop() {
        stopped = true
        isConnected = false
        pingTask?.cancel(true)
        reconnectTask?.cancel(true)
        reconnectScheduled.set(false)
        subscribedSingleTickers.clear()
        val old = webSocket
        webSocket = null
        try {
            old?.close(1000, "Stopped")
        } catch (_: Exception) {
        }
        scheduler.shutdownNow()
    }

    @Synchronized
    private fun connect() {
        if (stopped) return
        reconnectScheduled.set(false)
        pingTask?.cancel(true)
        val prev = webSocket
        webSocket = null
        if (prev != null) {
            try { prev.cancel() } catch (_: Exception) {}
        }

        val req = Request.Builder()
            .url("wss://contract.mexc.com/edge")
            .header("User-Agent", "FlipPulseAI/2.1.0")
            .build()

        val createdWs = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (stopped || webSocket !== ws) {
                    try { ws.close(1000, "Superseded") } catch (_: Exception) {}
                    return
                }
                isConnected = true
                reconnectAttempts.set(0)
                reconnectScheduled.set(false)
                lastMessageAtMs = System.currentTimeMillis()
                subscribedSingleTickers.clear()
                onStatus(true, "MEXC WebSocket підключено (${watchSet.size} пар · живий OI/Funding)")
                ws.send("""{"method":"sub.tickers","param":{},"gzip":false}""")
                subscribeMissingSingleTickersPaced(ws)
                startPing(ws)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (webSocket !== ws) return
                processRawJson(text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (webSocket !== ws) return
                val decoded = try {
                    GZIPInputStream(ByteArrayInputStream(bytes.toByteArray())).bufferedReader(Charsets.UTF_8).use { it.readText() }
                } catch (_: Exception) {
                    bytes.utf8()
                }
                processRawJson(decoded)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                // Identity check prevents cancelled stale sockets from causing duplicate reconnect storms!
                if (webSocket !== ws) return
                isConnected = false
                pingTask?.cancel(true)
                subscribedSingleTickers.clear()
                onStatus(false, "WebSocket перепідключення: ${t.message?.take(50) ?: "мережа"}")
                scheduleReconnect()
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (webSocket !== ws) return
                isConnected = false
                pingTask?.cancel(true)
                subscribedSingleTickers.clear()
                if (!stopped) scheduleReconnect()
            }
        })
        webSocket = createdWs
    }

    private fun processRawJson(text: String) {
        lastMessageAtMs = System.currentTimeMillis()
        try {
            val obj = JSONObject(text)
            val channel = obj.optString("channel", "")
            val now = System.currentTimeMillis()

            if (channel == "push.ticker") {
                val item = obj.optJSONObject("data") ?: return
                val sym = item.optString("symbol", "")
                if (sym.isEmpty()) return
                val lp = item.optDouble("lastPrice", 0.0)
                if (!lp.isFinite() || lp <= 0.0) return
                val hv = item.optDouble("holdVol", 0.0).takeIf { it.isFinite() } ?: 0.0
                val fr = item.optDouble("fundingRate", 0.0).takeIf { it.isFinite() } ?: 0.0
                val amt = item.optDouble("amount24", 0.0).takeIf { it.isFinite() } ?: 0.0
                val vol = item.optDouble("volume24", 0.0).takeIf { it.isFinite() } ?: 0.0
                val tick = LiveTick(
                    symbol = sym,
                    lastPrice = lp,
                    holdVol = hv,
                    fundingRate = fr,
                    volume24 = vol,
                    amount24 = amt,
                    hasFullOiData = hv > 0.0 && amt > 0.0,
                    updatedAtMs = now
                )
                liveTicks[sym] = tick
                onTick(tick)
                return
            }

            if (channel == "push.tickers") {
                val arr = obj.optJSONArray("data") ?: return
                val watch = watchSet
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val sym = item.optString("symbol", "")
                    if (sym.isEmpty()) continue
                    if (watch.isNotEmpty() && sym !in watch && sym != "BTC_USDT") continue
                    val lp = item.optDouble("lastPrice", 0.0)
                    if (!lp.isFinite() || lp <= 0.0) continue

                    val prev = liveTicks[sym]
                    val hvRaw = item.optDouble("holdVol", Double.NaN)
                    val frRaw = item.optDouble("fundingRate", Double.NaN)
                    val amtRaw = item.optDouble("amount24", Double.NaN)

                    val hv = if (hvRaw.isFinite() && hvRaw > 0.0) hvRaw else (prev?.holdVol ?: 0.0)
                    val fr = if (frRaw.isFinite()) frRaw else (prev?.fundingRate ?: 0.0)
                    val amt = if (amtRaw.isFinite() && amtRaw > 0.0) amtRaw else (prev?.amount24 ?: 0.0)

                    val tick = LiveTick(
                        symbol = sym,
                        lastPrice = lp,
                        holdVol = hv,
                        fundingRate = fr,
                        volume24 = item.optDouble("volume24", prev?.volume24 ?: 0.0).takeIf { it.isFinite() } ?: 0.0,
                        amount24 = amt,
                        hasFullOiData = hv > 0.0 && amt > 0.0,
                        updatedAtMs = now
                    )
                    liveTicks[sym] = tick
                    onTick(tick)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun startPing(ws: WebSocket) {
        pingTask?.cancel(true)
        pingTask = scheduler.scheduleAtFixedRate({
            try {
                if (stopped || webSocket !== ws) {
                    pingTask?.cancel(false)
                    return@scheduleAtFixedRate
                }
                val now = System.currentTimeMillis()
                if (isConnected && lastMessageAtMs > 0L && (now - lastMessageAtMs) > 45_000L) {
                    isConnected = false
                    pingTask?.cancel(false)
                    subscribedSingleTickers.clear()
                    webSocket = null // Detach BEFORE cancel() so onFailure() does not double-schedule!
                    onStatus(false, "WebSocket Watchdog: тиша > 45с, чисте перепідключення...")
                    try { ws.cancel() } catch (_: Exception) {}
                    scheduleReconnect()
                    return@scheduleAtFixedRate
                }
                if (isConnected) {
                    ws.send("""{"method":"ping"}""")
                }
            } catch (_: Exception) {
            }
        }, 15, 15, TimeUnit.SECONDS)
    }

    private fun scheduleReconnect() {
        if (stopped || scheduler.isShutdown) return
        if (!reconnectScheduled.compareAndSet(false, true)) return
        val attempt = reconnectAttempts.getAndIncrement().coerceAtMost(4)
        // Capped exponential backoff: 4s -> 8s -> 16s -> 32s -> 60s
        val delaySec = when (attempt) {
            0 -> 4L
            1 -> 8L
            2 -> 16L
            3 -> 32L
            else -> 60L
        }
        reconnectTask = scheduler.schedule({
            if (!stopped) connect()
        }, delaySec, TimeUnit.SECONDS)
    }
}
