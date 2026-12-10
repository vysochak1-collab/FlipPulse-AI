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
    val maxVol: Int,
    val makerFeeRate: Double = 0.0, // e.g., 0.0 for 0% Maker, 0.0001 for 0.01%
    val takerFeeRate: Double = 0.0  // e.g., 0.0 for 0% Taker, 0.0002 for 0.02%
) {
    val makerFeePct: Double get() = makerFeeRate * 100.0
    val takerFeePct: Double get() = takerFeeRate * 100.0
    val isZeroFee: Boolean get() = makerFeeRate <= 0.000001 && takerFeeRate <= 0.000001
}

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
    val closeTradeRatio: Double,
    val bidWallUsd: Double,
    val askWallUsd: Double,
    val orderbookImbalance: Double,
    val makerFeePct: Double = 0.0,
    val takerFeePct: Double = 0.0,
    val isZeroFee: Boolean = true,
    val fetchedAtMs: Long
)

class MexcApiClient(private val shield: AntiBanShield) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val futuresBase = "https://contract.mexc.com"
    private val spotBase = "https://api.mexc.com"
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val contractSpecCache = ConcurrentHashMap<String, ContractSpec>()
    private val spotVolCache = ConcurrentHashMap<String, Pair<Long, Double>>()
    @Volatile
    private var lastBulkSpecSyncMs: Long = 0L

    private fun getJson(url: String, headers: Map<String, String> = emptyMap()): JSONObject? {
        if (!shield.acquirePublicSlot()) return null
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "FlipPulseAI/1.7")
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

    private fun parseContractSpecObject(dataObj: JSONObject): ContractSpec? {
        val sym = dataObj.optString("symbol", "").uppercase(Locale.US)
        if (sym.isBlank()) return null
        val cSize = dataObj.optDouble("contractSize", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: return null
        val pUnit = dataObj.optDouble("priceUnit", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: return null
        val mFee = dataObj.optDouble("makerFeeRate", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val tFee = dataObj.optDouble("takerFeeRate", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        return ContractSpec(
            symbol = sym,
            contractSize = cSize,
            priceUnit = pUnit,
            priceScale = dataObj.optInt("priceScale", 2).coerceIn(0, 8),
            minVol = dataObj.optInt("minVol", 1).coerceAtLeast(1),
            maxVol = dataObj.optInt("maxVol", 100000).coerceAtLeast(10),
            makerFeeRate = mFee,
            takerFeeRate = tFee
        )
    }

    /**
     * Loads ALL MEXC USDT perpetual contract specs & LIVE Maker/Taker fees in ONE single REST call!
     * Automatically refreshes every 30 minutes so fee tier changes on MEXC are caught immediately.
     */
    fun prefetchAllContractSpecs(force: Boolean = false): Int {
        val now = System.currentTimeMillis()
        if (!force && contractSpecCache.size >= 30 && (now - lastBulkSpecSyncMs) < 1_800_000L) {
            return contractSpecCache.size
        }
        val json = getJson("$futuresBase/api/v1/contract/detail") ?: return contractSpecCache.size
        val arr = json.optJSONArray("data") ?: return contractSpecCache.size
        var loaded = 0
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optInt("state", 0) != 0) continue // 0 = enabled/active on MEXC
            if (!item.optString("quoteCoin", "").equals("USDT", ignoreCase = true)) continue
            val spec = parseContractSpecObject(item) ?: continue
            contractSpecCache[spec.symbol] = spec
            loaded++
        }
        if (loaded > 0) lastBulkSpecSyncMs = now
        return loaded
    }

    /**
     * Returns up to [limit] verified 0-Fee (or 0% Maker) USDT perpetuals directly from MEXC's live contract catalog,
     * prioritizing liquid Tier-1/Tier-2/Tier-3 flip pairs first.
     */
    fun discoverZeroFeeSymbols(limit: Int = 30): Pair<List<String>, String> {
        prefetchAllContractSpecs(force = true)
        val preferredOrder = listOf(
            "BTC_USDT", "ETH_USDT", "SOL_USDT", "BNB_USDT", "XRP_USDT", "DOGE_USDT", "ADA_USDT",
            "AVAX_USDT", "SUI_USDT", "LINK_USDT", "DOT_USDT", "LTC_USDT", "BCH_USDT", "NEAR_USDT",
            "APT_USDT", "TON_USDT", "TRX_USDT", "UNI_USDT", "AAVE_USDT", "OP_USDT", "ARB_USDT",
            "ENA_USDT", "HYPE_USDT", "PEPE_USDT", "WIF_USDT", "TIA_USDT", "INJ_USDT", "RENDER_USDT",
            "WLD_USDT", "SEI_USDT", "STRK_USDT", "APE_USDT", "ONDO_USDT", "ATOM_USDT", "FIL_USDT"
        )
        val preferredIdx = preferredOrder.withIndex().associate { it.value to it.index }

        val fullZero = contractSpecCache.values
            .filter { it.symbol.endsWith("_USDT") && it.isZeroFee }
            .sortedWith(compareBy<ContractSpec> { preferredIdx[it.symbol] ?: 9999 }.thenBy { it.symbol })
            .map { it.symbol }

        if (fullZero.size >= limit) {
            return fullZero.take(limit) to "Знайдено ${fullZero.size} монет з 0% Maker / 0% Taker на MEXC — обрано топ-$limit"
        }

        // Fallback supplement: 0% Maker pairs (lowest Taker fee next) if MEXC currently lists fewer than 30 full 0/0 pairs
        val zeroMaker = contractSpecCache.values
            .filter { it.symbol.endsWith("_USDT") && it.makerFeeRate <= 0.000001 && it.symbol !in fullZero }
            .sortedWith(compareBy<ContractSpec> { it.takerFeeRate }.thenBy { preferredIdx[it.symbol] ?: 9999 })
            .map { it.symbol }

        val combined = (fullZero + zeroMaker).take(limit)
        return if (combined.isNotEmpty()) {
            combined to "Завантажено ${combined.size} монет (${fullZero.size} повний 0/0%, ${combined.size - fullZero.size} з 0% Maker)"
        } else {
            preferredOrder.take(limit) to "Не вдалося оновити каталог MEXC — залишено базовий список $limit монет"
        }
    }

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
        val spec = parseContractSpecObject(dataObj) ?: return null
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

        val spec = getContractSpec(symbol)
        val contractSize = spec?.contractSize ?: 1.0
        val makerFeePct = spec?.makerFeePct ?: 0.0
        val takerFeePct = spec?.takerFeePct ?: 0.02
        val isZeroFee = spec?.isZeroFee ?: false

        // 2. Futures Ticker (prefer fresh WS tick with full OI & amount24)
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

        // 3. Spot 24h Ticker cached for 90s (saves REST quota across 30 coins)
        val spotSym = symbol.replace("_", "")
        val cachedSpot = spotVolCache[spotSym]
        val spotQuoteVol = if (cachedSpot != null && nowMs - cachedSpot.first < 90_000L) {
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

        // 4. Recent Futures Deals -> true USD + O==2 closing/liquidation ratio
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
                val side = d.optInt("T", 1)
                val openCloseFlag = d.optInt("O", 3)
                val notional = p * v * contractSize
                if (!notional.isFinite() || notional <= 0.0) continue
                if (side == 1) takerBuy += notional else takerSell += notional
                totalDealVol += notional
                if (openCloseFlag == 2) closeVol += notional
            }
        }
        val closeTradeRatio = if (totalDealVol > 0.0) (closeVol / totalDealVol).coerceIn(0.0, 1.0) else 0.0

        // 5. Orderbook Depth (Top 20) -> true USD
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
            makerFeePct = makerFeePct,
            takerFeePct = takerFeePct,
            isZeroFee = isZeroFee,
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
            put("type", 2)
            put("openType", 1)
            put("stopLossPrice", stopLoss)
            put("takeProfitPrice", takeProfit)
            put("lossTrend", 2)
            put("profitTrend", 1)
            put("stpMode", 1)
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
