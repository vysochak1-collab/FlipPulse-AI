package com.flippulse.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToLong

data class Candle(
    val time: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val amount: Double
)

data class ContractSpec(
    val symbol: String,
    val contractSize: Double,
    val priceUnit: Double,
    val priceScale: Int,
    val minVol: Int,
    val maxVol: Int
)

data class MarketSnapshot(
    val symbol: String,
    val timeframe: String,
    val candles: List<Candle>,
    val lastPrice: Double,
    val openInterest: Double,
    val fundingRate: Double,
    val futuresAmount24h: Double,
    val spotQuoteVol24h: Double,
    val futuresSpotRatio: Double,
    val spotAvailable: Boolean,
    val takerBuyVol: Double,
    val takerSellVol: Double,
    val closeTradeRatio: Double, // Real MEXC deals O==2 (position-closing / liquidation ratio!)
    val bidWallUsd: Double,
    val askWallUsd: Double,
    val orderbookImbalance: Double,
    val fetchedAtMs: Long
)

class MexcApiClient(private val shield: AntiBanShield) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val futuresBase = "https://contract.mexc.com"
    private val spotBase = "https://api.mexc.com"
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val contractSpecCache = ConcurrentHashMap<String, ContractSpec>()
    private val spotVolCache = ConcurrentHashMap<String, Pair<Long, Double>>()

    private fun getJson(url: String, headers: Map<String, String> = emptyMap()): JSONObject? {
        if (!shield.acquirePublicSlot()) return null
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "FlipPulseAI/1.6")
            .get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        return try {
            client.newCall(builder.build()).execute().use { resp ->
                val body = resp.body?.string() ?: return null
                if (!resp.isSuccessful) return null
                JSONObject(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * FIX #5 (v1.6): Fetches official MEXC contract metadata, supporting both JSONObject and JSONArray responses.
     * NEVER caches fallback defaults on network failure so DOGE/XRP/SOL never get wrong BTC tick sizes!
     */
    fun getContractSpec(symbol: String): ContractSpec? {
        contractSpecCache[symbol]?.let { return it }
        val json = getJson("$futuresBase/api/v1/contract/detail?symbol=$symbol") ?: return null
        val dataObj: JSONObject? = json.optJSONObject("data") ?: run {
            val arr = json.optJSONArray("data")
            var found: JSONObject? = null
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (item.optString("symbol").equals(symbol, ignoreCase = true)) {
                        found = item
                        break
                    }
                }
            }
            found
        }
        if (dataObj == null) return null

        val spec = ContractSpec(
            symbol = symbol,
            contractSize = dataObj.optDouble("contractSize", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: return null,
            priceUnit = dataObj.optDouble("priceUnit", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: return null,
            priceScale = dataObj.optInt("priceScale", 2).coerceIn(0, 8),
            minVol = dataObj.optInt("minVol", 1).coerceAtLeast(1),
            maxVol = dataObj.optInt("maxVol", 100000).coerceAtLeast(10)
        )
        contractSpecCache[symbol] = spec
        return spec
    }

    fun roundToTick(price: Double, spec: ContractSpec): Double {
        if (!price.isFinite() || price <= 0.0) return 0.0
        val ticks = (price / spec.priceUnit).roundToLong()
        val raw = ticks * spec.priceUnit
        return BigDecimal.valueOf(raw).setScale(spec.priceScale, RoundingMode.HALF_UP).toDouble()
    }

    fun computeFuturesContracts(notionalUsdt: Double, entryPrice: Double, spec: ContractSpec): Int {
        if (entryPrice <= 0.0 || spec.contractSize <= 0.0) return spec.minVol
        val contractNotional = entryPrice * spec.contractSize
        val rawContracts = (notionalUsdt / contractNotional).toInt()
        return rawContracts.coerceIn(spec.minVol, spec.maxVol)
    }

    fun fetchMarketSnapshot(symbol: String, interval: String, wsTick: LiveTick? = null): MarketSnapshot? {
        // 1. Futures Klines
        val klineUrl = "$futuresBase/api/v1/contract/kline/$symbol?interval=$interval"
        val klineJson = getJson(klineUrl) ?: return null
        val kData = klineJson.optJSONObject("data") ?: return null
        val times = kData.optJSONArray("time") ?: return null
        val opens = kData.optJSONArray("open") ?: return null
        val highs = kData.optJSONArray("high") ?: return null
        val lows = kData.optJSONArray("low") ?: return null
        val closes = kData.optJSONArray("close") ?: return null
        val vols = kData.optJSONArray("vol") ?: return null
        val amounts = kData.optJSONArray("amount")

        val total = times.length()
        if (total < 30) return null
        val startIdx = (total - 120).coerceAtLeast(0)
        val candles = ArrayList<Candle>(total - startIdx)
        for (i in startIdx until total) {
            val o = opens.optDouble(i, 0.0)
            val h = highs.optDouble(i, 0.0)
            val l = lows.optDouble(i, 0.0)
            val c = closes.optDouble(i, 0.0)
            val v = vols.optDouble(i, 0.0)
            if (c <= 0.0 || !c.isFinite()) continue
            candles.add(
                Candle(
                    time = times.optLong(i),
                    open = o,
                    high = h,
                    low = l,
                    close = c,
                    volume = v.coerceAtLeast(0.0),
                    amount = amounts?.optDouble(i, v * c) ?: (v * c)
                )
            )
        }
        if (candles.size < 25) return null

        // Contract spec for accurate USD conversion of MEXC contract volumes (cached once per symbol)
        val contractSize = getContractSpec(symbol)?.contractSize ?: 1.0

        // 2. FIX #1b (v1.6): Only skip REST ticker if WebSocket tick has FULL live OI & amount24!
        val nowMs = System.currentTimeMillis()
        val freshWs = wsTick?.takeIf { nowMs - it.updatedAtMs < 6_000L && it.lastPrice > 0.0 }
        val lastPrice: Double
        val openInterest: Double
        val fundingRate: Double
        val futuresAmt24h: Double

        if (freshWs != null && freshWs.hasFullOiData) {
            lastPrice = freshWs.lastPrice
            openInterest = freshWs.holdVol
            fundingRate = freshWs.fundingRate
            futuresAmt24h = freshWs.amount24
        } else {
            val tickerJson = getJson("$futuresBase/api/v1/contract/ticker?symbol=$symbol")
            val tData = tickerJson?.optJSONObject("data")
            val restPrice = tData?.optDouble("lastPrice", candles.last().close)
                ?.takeIf { it.isFinite() && it > 0.0 } ?: candles.last().close
            lastPrice = freshWs?.lastPrice ?: restPrice
            openInterest = tData?.optDouble("holdVol", 0.0)?.takeIf { it.isFinite() } ?: (freshWs?.holdVol ?: 0.0)
            fundingRate = tData?.optDouble("fundingRate", 0.0)?.takeIf { it.isFinite() } ?: (freshWs?.fundingRate ?: 0.0)
            futuresAmt24h = tData?.optDouble("amount24", 0.0)?.takeIf { it.isFinite() } ?: (freshWs?.amount24 ?: 0.0)
        }

        val lastC = candles.last()
        candles[candles.size - 1] = lastC.copy(
            close = lastPrice,
            high = maxOf(lastC.high, lastPrice),
            low = minOf(lastC.low, lastPrice)
        )

        // 3. Spot 24h Ticker cached for 60s
        val spotSym = symbol.replace("_", "")
        val cachedSpot = spotVolCache[spotSym]
        val spotQuoteVol = if (cachedSpot != null && nowMs - cachedSpot.first < 60_000L) {
            cachedSpot.second
        } else {
            val spotJson = getJson("$spotBase/api/v3/ticker/24hr?symbol=$spotSym")
            val v = spotJson?.optString("quoteVolume", "0")?.toDoubleOrNull() ?: 0.0
            spotVolCache[spotSym] = nowMs to v
            v
        }
        val spotAvailable = spotQuoteVol > 10_000.0 && futuresAmt24h > 0.0
        val futSpotRatio = if (spotAvailable) {
            (futuresAmt24h / spotQuoteVol).coerceIn(0.1, 50.0)
        } else {
            3.5
        }

        // 4. FIX #4 (v1.6): Recent Futures Deals -> true USD (p * v * contractSize) + real O==2 close/liquidation ratio!
        var takerBuy = 0.0
        var takerSell = 0.0
        var closeVol = 0.0
        var totalDealVol = 0.0
        val dealsJson = getJson("$futuresBase/api/v1/contract/deals/$symbol?limit=100")
        val dealsArr = dealsJson?.optJSONArray("data")
        if (dealsArr != null) {
            for (i in 0 until dealsArr.length()) {
                val d = dealsArr.optJSONObject(i) ?: continue
                val p = d.optDouble("p", lastPrice)
                val v = d.optDouble("v", 0.0)
                val side = d.optInt("T", 1) // 1 = buy, 2 = sell
                val openCloseFlag = d.optInt("O", 3) // 1 = both open, 2 = closing/liquidation, 3 = other
                val notional = p * v * contractSize
                if (!notional.isFinite() || notional <= 0.0) continue
                if (side == 1) takerBuy += notional else takerSell += notional
                totalDealVol += notional
                if (openCloseFlag == 2) closeVol += notional
            }
        }
        val closeTradeRatio = if (totalDealVol > 0.0) (closeVol / totalDealVol).coerceIn(0.0, 1.0) else 0.0

        // 5. Orderbook Depth (Top 20 levels) -> true USD using contractSize
        var bidWall = 0.0
        var askWall = 0.0
        val depthJson = getJson("$futuresBase/api/v1/contract/depth/$symbol?limit=20")
        val dData = depthJson?.optJSONObject("data")
        if (dData != null) {
            bidWall = sumBookUsd(dData.optJSONArray("bids"), contractSize)
            askWall = sumBookUsd(dData.optJSONArray("asks"), contractSize)
        }
        val obTotal = bidWall + askWall
        val obImbalance = if (obTotal > 0.0) ((bidWall - askWall) / obTotal).coerceIn(-1.0, 1.0) else 0.0

        return MarketSnapshot(
            symbol = symbol,
            timeframe = interval,
            candles = candles,
            lastPrice = lastPrice,
            openInterest = openInterest,
            fundingRate = fundingRate,
            futuresAmount24h = futuresAmt24h,
            spotQuoteVol24h = spotQuoteVol,
            futuresSpotRatio = futSpotRatio,
            spotAvailable = spotAvailable,
            takerBuyVol = takerBuy,
            takerSellVol = takerSell,
            closeTradeRatio = closeTradeRatio,
            bidWallUsd = bidWall,
            askWallUsd = askWall,
            orderbookImbalance = obImbalance,
            fetchedAtMs = System.currentTimeMillis()
        )
    }

    private fun sumBookUsd(arr: JSONArray?, contractSize: Double): Double {
        if (arr == null) return 0.0
        var sum = 0.0
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: continue
            val price = row.optDouble(0, 0.0)
            val qtyContracts = row.optDouble(1, 0.0)
            val prod = price * qtyContracts * contractSize
            if (prod.isFinite() && prod > 0.0) sum += prod
        }
        return sum
    }

    private fun hmacSha256Hex(secret: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val bytes = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun testApiConnection(apiKey: String, apiSecret: String, marketType: String): Pair<Boolean, String> {
        if (apiKey.isBlank() || apiSecret.isBlank()) {
            return false to "Введіть API Key та API Secret (або спочатку збережіть їх)"
        }
        return if (marketType == "SPOT") {
            val ts = System.currentTimeMillis()
            val query = "recvWindow=5000&timestamp=$ts"
            val sig = hmacSha256Hex(apiSecret, query)
            val req = Request.Builder()
                .url("$spotBase/api/v3/account?$query&signature=$sig")
                .header("X-MEXC-APIKEY", apiKey)
                .get()
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: ""
                    if (resp.isSuccessful) {
                        true to "MEXC Spot API підключено успішно (Read/Trade перевірено)"
                    } else {
                        false to "Spot API помилка (${resp.code}): ${body.take(120)}"
                    }
                }
            } catch (e: Exception) {
                false to "Помилка з'єднання: ${e.message}"
            }
        } else {
            val ts = System.currentTimeMillis().toString()
            val sig = hmacSha256Hex(apiSecret, "$apiKey$ts")
            val req = Request.Builder()
                .url("$futuresBase/api/v1/private/account/assets")
                .header("ApiKey", apiKey)
                .header("Request-Time", ts)
                .header("Signature", sig)
                .header("Recv-Window", "5000")
                .get()
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: ""
                    val ok = resp.isSuccessful && body.contains("\"success\":true")
                    if (ok) {
                        true to "MEXC Futures API підключено успішно (KYC Futures API активний)"
                    } else {
                        false to "Futures API відповідь (${resp.code}): ${body.take(140)}"
                    }
                }
            } catch (e: Exception) {
                false to "Помилка з'єднання: ${e.message}"
            }
        }
    }

    /**
     * FIX #2 & #5 (v1.6): Uses official MEXC Futures endpoint POST /api/v1/private/order/create
     * and aborts safely if real contract metadata cannot be verified.
     */
    fun placeFuturesPostOnlyOrder(
        apiKey: String,
        apiSecret: String,
        symbol: String,
        isLong: Boolean,
        rawPrice: Double,
        notionalUsdt: Double,
        leverage: Int,
        rawStopLoss: Double,
        rawTakeProfit: Double
    ): Pair<Boolean, String> {
        val spec = getContractSpec(symbol)
            ?: return false to "Безпечна зупинка: не вдалося отримати специфікацію контракту $symbol з MEXC"

        val price = roundToTick(rawPrice, spec)
        val stopLoss = roundToTick(rawStopLoss, spec)
        val takeProfit = roundToTick(rawTakeProfit, spec)
        val volContracts = computeFuturesContracts(notionalUsdt, price, spec)

        val ts = System.currentTimeMillis().toString()
        val bodyJson = JSONObject().apply {
            put("symbol", symbol)
            put("price", price)
            put("vol", volContracts)
            put("leverage", leverage.coerceIn(1, 20))
            put("side", if (isLong) 1 else 3)
            put("type", 2) // 2 = Post-Only (Maker Only)
            put("openType", 1) // 1 = Isolated margin
            put("stopLossPrice", stopLoss)
            put("takeProfitPrice", takeProfit)
            put("lossTrend", 2)
            put("profitTrend", 1)
            put("stpMode", 1) // Self-Trade Prevention
        }.toString()

        val sig = hmacSha256Hex(apiSecret, "$apiKey$ts$bodyJson")
        val req = Request.Builder()
            .url("$futuresBase/api/v1/private/order/create")
            .header("ApiKey", apiKey)
            .header("Request-Time", ts)
            .header("Signature", sig)
            .header("Recv-Window", "5000")
            .header("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(jsonMedia))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: ""
                val parsed = try { JSONObject(raw) } catch (_: Exception) { null }
                if (resp.isSuccessful && parsed?.optBoolean("success", false) == true) {
                    val orderId = parsed.optString("data", "ok")
                    shield.recordOrderPlaced(symbol, orderId)
                    true to "Post-Only Futures #$orderId (${volContracts} контр. @ $price) виставлено"
                } else {
                    false to "Відмова MEXC Futures (${resp.code}): ${raw.take(140)}"
                }
            }
        } catch (e: Exception) {
            false to "Помилка ордера: ${e.message}"
        }
    }

    fun placeSpotMakerOrder(
        apiKey: String,
        apiSecret: String,
        symbol: String,
        isBuy: Boolean,
        price: Double,
        quantity: Double
    ): Pair<Boolean, String> {
        val spotSym = symbol.replace("_", "")
        val priceDec = when {
            price >= 1000.0 -> 2
            price >= 10.0 -> 3
            price >= 1.0 -> 4
            else -> 6
        }
        val qtyDec = when {
            quantity >= 100.0 -> 1
            quantity >= 1.0 -> 3
            else -> 5
        }
        val params = TreeMap<String, String>()
        params["symbol"] = spotSym
        params["side"] = if (isBuy) "BUY" else "SELL"
        params["type"] = "LIMIT_MAKER"
        params["quantity"] = "%.${qtyDec}f".format(Locale.US, quantity)
        params["price"] = "%.${priceDec}f".format(Locale.US, price)
        params["recvWindow"] = "5000"
        params["timestamp"] = System.currentTimeMillis().toString()

        val query = params.entries.joinToString("&") { "${it.key}=${it.value}" }
        val sig = hmacSha256Hex(apiSecret, query)
        val req = Request.Builder()
            .url("$spotBase/api/v3/order?$query&signature=$sig")
            .header("X-MEXC-APIKEY", apiKey)
            .post("".toRequestBody(null))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: ""
                if (resp.isSuccessful) {
                    val oid = try { JSONObject(raw).optString("orderId", "spot_ok") } catch (_: Exception) { "spot_ok" }
                    shield.recordOrderPlaced(symbol, oid)
                    true to "Spot LIMIT_MAKER #$oid виставлено"
                } else {
                    false to "Відмова MEXC Spot (${resp.code}): ${raw.take(140)}"
                }
            }
        } catch (e: Exception) {
            false to "Помилка Spot ордера: ${e.message}"
        }
    }
}
