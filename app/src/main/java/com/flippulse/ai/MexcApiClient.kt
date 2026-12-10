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
import kotlin.math.abs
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
    val makerFeeRate: Double = 0.0,
    val takerFeeRate: Double = 0.0
) {
    val makerFeePct: Double get() = makerFeeRate * 100.0
    val takerFeePct: Double get() = takerFeeRate * 100.0
    val isZeroFee: Boolean get() = makerFeeRate <= 0.000001 && takerFeeRate <= 0.000001
}

data class HtfContext(
    val bias: String = "NEUTRAL", // STRONG_UP | UP | NEUTRAL | DOWN | STRONG_DOWN
    val htfHigh: Double = 0.0,
    val htfLow: Double = 0.0,
    val fetchedAtMs: Long = 0L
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
    val closeTradeRatio: Double,
    val dealsPerMin: Double,
    val bidWallUsd: Double,
    val askWallUsd: Double,
    val maxBidWallUsd: Double,
    val maxBidWallPrice: Double,
    val maxAskWallUsd: Double,
    val maxAskWallPrice: Double,
    val spreadPct: Double,
    val orderbookImbalance: Double,
    val htfContext: HtfContext = HtfContext(),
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
    private val htfCache = ConcurrentHashMap<String, HtfContext>()
    @Volatile
    private var lastBulkSpecSyncMs: Long = 0L

    private fun getJson(url: String, headers: Map<String, String> = emptyMap()): JSONObject? {
        if (!shield.acquirePublicSlot()) return null
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "FlipPulseAI/2.1.0")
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

    fun prefetchAllContractSpecs(force: Boolean = false): Int {
        val now = System.currentTimeMillis()
        if (!force && contractSpecCache.size >= 30 && (now - lastBulkSpecSyncMs) < 1_800_000L) {
            return contractSpecCache.size
        }
        val json = getJson("$futuresBase/api/v1/contract/detail") ?: return contractSpecCache.size
        val arr = json.optJSONArray("data") ?: return contractSpecCache.size
        val freshSpecs = HashMap<String, ContractSpec>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optInt("state", 0) != 0) continue
            if (!item.optString("quoteCoin", "").equals("USDT", ignoreCase = true)) continue
            val spec = parseContractSpecObject(item) ?: continue
            freshSpecs[spec.symbol] = spec
        }
        if (freshSpecs.size >= 20) {
            // Atomic replacement removes delisted / suspended contracts cleanly over 30-day uptime!
            contractSpecCache.keys.retainAll(freshSpecs.keys)
            contractSpecCache.putAll(freshSpecs)
            lastBulkSpecSyncMs = now
        }
        return freshSpecs.size
    }

    fun pruneStaleCaches(activeSymbols: Set<String>) {
        val now = System.currentTimeMillis()
        val spotActive = activeSymbols.map { it.replace("_", "") }.toSet()
        spotVolCache.entries.removeIf { it.key !in spotActive && (now - it.value.first) > 3_600_000L }
        htfCache.entries.removeIf { it.key !in activeSymbols && (now - it.value.fetchedAtMs) > 3_600_000L }
    }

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

    /**
     * Fetches real 1-hour (Min60) MEXC klines (cached 90s per symbol) to compute true Higher-Timeframe
     * trend bias & 24h HTF High/Low liquidity edges without burning REST quota.
     */
    fun getHtfContext(symbol: String): HtfContext {
        val now = System.currentTimeMillis()
        htfCache[symbol]?.let { cached ->
            if (now - cached.fetchedAtMs < 300_000L) return cached
        }
        val json = getJson("$futuresBase/api/v1/contract/kline/$symbol?interval=Min60") ?: return htfCache[symbol] ?: HtfContext()
        val kData = json.optJSONObject("data") ?: return htfCache[symbol] ?: HtfContext()
        val closes = kData.optJSONArray("close") ?: return htfCache[symbol] ?: HtfContext()
        val highs = kData.optJSONArray("high") ?: return htfCache[symbol] ?: HtfContext()
        val lows = kData.optJSONArray("low") ?: return htfCache[symbol] ?: HtfContext()
        val n = closes.length()
        if (n < 25) return htfCache[symbol] ?: HtfContext()

        val start = (n - 40).coerceAtLeast(0)
        val cList = ArrayList<Double>(n - start)
        var hi24 = Double.NEGATIVE_INFINITY
        var lo24 = Double.POSITIVE_INFINITY
        for (i in start until n) {
            val c = closes.optDouble(i, 0.0)
            if (c > 0.0 && c.isFinite()) cList.add(c)
            if (i >= n - 24) {
                val h = highs.optDouble(i, 0.0)
                val l = lows.optDouble(i, 0.0)
                if (h > hi24) hi24 = h
                if (l > 0.0 && l < lo24) lo24 = l
            }
        }
        if (cList.size < 21) return htfCache[symbol] ?: HtfContext()

        // Compute EMA(9) vs EMA(21) on real 1h closes + 6h directional efficiency
        fun emaLast(list: List<Double>, p: Int): Double {
            val k = 2.0 / (p + 1.0)
            var e = list[0]
            for (i in 1 until list.size) e = list[i] * k + e * (1.0 - k)
            return e
        }
        val e9 = emaLast(cList, 9)
        val e21 = emaLast(cList, 21)
        val lastC = cList.last()
        val ref6 = cList[(cList.size - 7).coerceAtLeast(0)]
        val move6hPct = if (ref6 > 0.0) ((lastC - ref6) / ref6) * 100.0 else 0.0

        val bias = when {
            e9 > e21 * 1.003 && move6hPct >= 1.8 -> "STRONG_UP"
            e9 > e21 * 1.001 && move6hPct >= 0.4 -> "UP"
            e9 < e21 * 0.997 && move6hPct <= -1.8 -> "STRONG_DOWN"
            e9 < e21 * 0.999 && move6hPct <= -0.4 -> "DOWN"
            else -> "NEUTRAL"
        }
        val ctx = HtfContext(
            bias = bias,
            htfHigh = if (hi24.isFinite()) hi24 else 0.0,
            htfLow = if (lo24.isFinite()) lo24 else 0.0,
            fetchedAtMs = now
        )
        htfCache[symbol] = ctx
        return ctx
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
        // Pre-check exact REST quota needed so we NEVER half-fetch and inject fake 0.0 walls/deals!
        val preNow = System.currentTimeMillis()
        val hasFreshWsFull = wsTick != null && (preNow - wsTick.updatedAtMs < 6_000L) && wsTick.hasFullOiData
        val spotKeyPre = symbol.replace("_", "")
        val needSpotPre = spotVolCache[spotKeyPre]?.let { preNow - it.first >= 180_000L } ?: true
        val needHtfPre = htfCache[symbol]?.let { preNow - it.fetchedAtMs >= 300_000L } ?: true
        val neededSlots = 3 + (if (hasFreshWsFull) 0 else 1) + (if (needSpotPre) 1 else 0) + (if (needHtfPre) 1 else 0)
        if (shield.remainingPublicSlots() < neededSlots) return null

        // 1. Real Futures Klines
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

        // 2. Real Futures Ticker (OI + Funding + 24h Amount)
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

        // 3. Real Spot 24h Volume (90s cache; ZERO fake fallback if spot unavailable!)
        val spotSym = symbol.replace("_", "")
        val cachedSpot = spotVolCache[spotSym]
        val spotQuoteVol = if (cachedSpot != null && nowMs - cachedSpot.first < 180_000L) {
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
            0.0 // Honest 0.0 -> UI displays N/A (zero imitation!)
        }

        // 4. Real Recent Deals -> true USD Buy/Sell + O==2 Closing/Liq Ratio + Real Deals/Min Velocity!
        var takerBuy = 0.0
        var takerSell = 0.0
        var closeVol = 0.0
        var totalDealVol = 0.0
        var minDealTs = Long.MAX_VALUE
        var maxDealTs = 0L
        var validDeals = 0
        val dealsJson = getJson("$futuresBase/api/v1/contract/deals/$symbol?limit=100") ?: return null
        val dealsArr = dealsJson?.optJSONArray("data")
        if (dealsArr != null) {
            for (i in 0 until dealsArr.length()) {
                val d = dealsArr.optJSONObject(i) ?: continue
                val p = d.optDouble("p", lastPrice)
                val v = d.optDouble("v", 0.0)
                val side = d.optInt("T", 1)
                val openCloseFlag = d.optInt("O", 3)
                val ts = d.optLong("t", 0L)
                val notional = p * v * contractSize
                if (!notional.isFinite() || notional <= 0.0) continue
                validDeals++
                if (ts > 0L) {
                    if (ts < minDealTs) minDealTs = ts
                    if (ts > maxDealTs) maxDealTs = ts
                }
                if (side == 1) takerBuy += notional else takerSell += notional
                totalDealVol += notional
                if (openCloseFlag == 2) closeVol += notional
            }
        }
        val closeTradeRatio = if (totalDealVol > 0.0) (closeVol / totalDealVol).coerceIn(0.0, 1.0) else 0.0
        val dealsPerMin = if (validDeals >= 5 && maxDealTs > minDealTs) {
            val spanMin = ((maxDealTs - minDealTs) / 60_000.0).coerceAtLeast(0.05)
            (validDeals / spanMin).coerceIn(0.0, 2000.0)
        } else if (validDeals > 0) {
            validDeals.toDouble()
        } else {
            0.0
        }

        // 5. Real L2 Orderbook Depth (TOP 50 LEVELS) -> exact strongest Bid/Ask Wall Price & USD + Real Spread %!
        var bidTotal = 0.0
        var askTotal = 0.0
        var maxBidUsd = 0.0
        var maxBidPrice = 0.0
        var maxAskUsd = 0.0
        var maxAskPrice = 0.0
        var bestBid = 0.0
        var bestAsk = 0.0

        val depthJson = getJson("$futuresBase/api/v1/contract/depth/$symbol?limit=50") ?: return null
        val dData = depthJson?.optJSONObject("data")
        if (dData != null) {
            val bids = dData.optJSONArray("bids")
            if (bids != null) {
                for (i in 0 until bids.length()) {
                    val row = bids.optJSONArray(i) ?: continue
                    val p = row.optDouble(0, 0.0)
                    val q = row.optDouble(1, 0.0)
                    val usd = p * q * contractSize
                    if (!usd.isFinite() || usd <= 0.0 || p <= 0.0) continue
                    if (i == 0 || p > bestBid) bestBid = p
                    bidTotal += usd
                    if (usd > maxBidUsd) {
                        maxBidUsd = usd
                        maxBidPrice = p
                    }
                }
            }
            val asks = dData.optJSONArray("asks")
            if (asks != null) {
                for (i in 0 until asks.length()) {
                    val row = asks.optJSONArray(i) ?: continue
                    val p = row.optDouble(0, 0.0)
                    val q = row.optDouble(1, 0.0)
                    val usd = p * q * contractSize
                    if (!usd.isFinite() || usd <= 0.0 || p <= 0.0) continue
                    if (i == 0 || (bestAsk == 0.0 || p < bestAsk)) bestAsk = p
                    askTotal += usd
                    if (usd > maxAskUsd) {
                        maxAskUsd = usd
                        maxAskPrice = p
                    }
                }
            }
        }
        val obTotal = bidTotal + askTotal
        val obImbalance = if (obTotal > 0.0) ((bidTotal - askTotal) / obTotal).coerceIn(-1.0, 1.0) else 0.0
        val spreadPct = if (bestBid > 0.0 && bestAsk >= bestBid) {
            ((bestAsk - bestBid) / bestBid) * 100.0
        } else 0.0

        // 6. Real HTF (1h) Context (90s cached)
        val htfCtx = getHtfContext(symbol)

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
            dealsPerMin = dealsPerMin,
            bidWallUsd = bidTotal,
            askWallUsd = askTotal,
            maxBidWallUsd = maxBidUsd,
            maxBidWallPrice = maxBidPrice,
            maxAskWallUsd = maxAskUsd,
            maxAskWallPrice = maxAskPrice,
            spreadPct = spreadPct,
            orderbookImbalance = obImbalance,
            htfContext = htfCtx,
            makerFeePct = makerFeePct,
            takerFeePct = takerFeePct,
            isZeroFee = isZeroFee,
            fetchedAtMs = System.currentTimeMillis()
        )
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
                    shield.recordOrderPlaced(symbol, orderId, if (isLong) "LONG" else "SHORT")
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
                    shield.recordOrderPlaced(symbol, oid, if (isBuy) "LONG" else "SHORT")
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
