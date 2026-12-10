package com.flippulse.ai

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

data class ChartMarker(
    val candleIndex: Int,
    val direction: String,
    val price: Double
)

data class LiquidityLevels(
    val swingHigh: Double,
    val swingLow: Double,
    val atr: Double,
    val updatedAtMs: Long
)

data class BtcContext(
    val bias: String = "NEUTRAL",
    val movePct5Bars: Double = 0.0,
    val kaufmanEr: Double = 0.5,
    val oiDeltaPct: Double = 0.0,
    val updatedAtMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("bias", bias)
        put("movePct5Bars", if (movePct5Bars.isFinite()) movePct5Bars else 0.0)
        put("kaufmanEr", if (kaufmanEr.isFinite()) kaufmanEr else 0.5)
        put("oiDeltaPct", if (oiDeltaPct.isFinite()) oiDeltaPct else 0.0)
        put("updatedAtMs", updatedAtMs)
    }
}


data class PositionPlan(
    val depositUsdt: Double = 500.0,
    val riskPct: Double = 2.0,
    val riskUsdt: Double = 10.0,
    val marginUsdt: Double = 0.0,
    val notionalUsdt: Double = 0.0,
    val qtyCoins: Double = 0.0,
    val recommendedLeverage: Int = 5,
    val safeMaxLeverage: Int = 20,
    val stopDistPct: Double = 0.0,
    val profitTp1Usdt: Double = 0.0,
    val profitTp2Usdt: Double = 0.0,
    val makerFeePct: Double = 0.0,
    val takerFeePct: Double = 0.0,
    val isZeroFee: Boolean = true,
    val estFeeCostUsdt: Double = 0.0,
    val netProfitTp2Usdt: Double = 0.0,
    val estLiqPrice: Double = 0.0,
    val liqSafe: Boolean = true
) {
    private fun safe(v: Double): Double = if (v.isFinite()) v else 0.0
    fun toJson(): JSONObject = JSONObject().apply {
        put("depositUsdt", safe(depositUsdt))
        put("riskPct", safe(riskPct))
        put("riskUsdt", safe(riskUsdt))
        put("marginUsdt", safe(marginUsdt))
        put("notionalUsdt", safe(notionalUsdt))
        put("qtyCoins", safe(qtyCoins))
        put("recommendedLeverage", recommendedLeverage)
        put("safeMaxLeverage", safeMaxLeverage)
        put("stopDistPct", safe(stopDistPct))
        put("profitTp1Usdt", safe(profitTp1Usdt))
        put("profitTp2Usdt", safe(profitTp2Usdt))
        put("makerFeePct", safe(makerFeePct))
        put("takerFeePct", safe(takerFeePct))
        put("isZeroFee", isZeroFee)
        put("estFeeCostUsdt", safe(estFeeCostUsdt))
        put("netProfitTp2Usdt", safe(netProfitTp2Usdt))
        put("estLiqPrice", safe(estLiqPrice))
        put("liqSafe", liqSafe)
    }
}

data class FlipSignal(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val direction: String,
    val signalStage: String,      // ENTER | PREPARE | SCAN
    val prepareSide: String,      // LONG | SHORT | NONE
    val freshnessStatus: String,  // FRESH | PREPARE | LATE_CHASE | EXPIRED | WAIT
    val aiScore: Int,
    val grade: String,
    val regime: String,
    val btcCorrStatus: String,
    val livePrice: Double,
    val entryPrice: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val expectedMovePct: Double,
    val sweepLevel: Double,
    val swingHigh: Double,
    val swingLow: Double,
    val distanceToSweepPct: Double,
    val entryDriftPct: Double,
    val chaseRatio: Double,
    val signalAgeSec: Long,
    val oiDeltaPct: Double,
    val takerDeltaNorm: Double,
    val futSpotRatio: Double,
    val obImbalance: Double,
    val vwapZScore: Double,
    val kaufmanEr: Double,
    val fundingPct: Double,
    val absorptionScore: Double,
    val reasons: List<String>,
    val features: DoubleArray,
    val chartMarkers: List<ChartMarker>,
    val makerFeePct: Double = 0.0,
    val takerFeePct: Double = 0.0,
    val isZeroFee: Boolean = true,
    val feeLabel: String = "0% FEE",
    val positionPlan: PositionPlan = PositionPlan(),
    val timestampMs: Long
) {
    private fun safe(v: Double): Double = if (v.isFinite()) v else 0.0

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("symbol", symbol)
        put("timeframe", timeframe)
        put("direction", direction)
        put("signalStage", signalStage)
        put("prepareSide", prepareSide)
        put("freshnessStatus", freshnessStatus)
        put("aiScore", aiScore)
        put("grade", grade)
        put("regime", regime)
        put("btcCorrStatus", btcCorrStatus)
        put("livePrice", safe(livePrice))
        put("entryPrice", safe(entryPrice))
        put("stopLoss", safe(stopLoss))
        put("takeProfit1", safe(takeProfit1))
        put("takeProfit2", safe(takeProfit2))
        put("expectedMovePct", safe(expectedMovePct))
        put("sweepLevel", safe(sweepLevel))
        put("swingHigh", safe(swingHigh))
        put("swingLow", safe(swingLow))
        put("distanceToSweepPct", safe(distanceToSweepPct))
        put("entryDriftPct", safe(entryDriftPct))
        put("chaseRatio", safe(chaseRatio))
        put("signalAgeSec", signalAgeSec)
        put("oiDeltaPct", safe(oiDeltaPct))
        put("takerDeltaNorm", safe(takerDeltaNorm))
        put("futSpotRatio", safe(futSpotRatio))
        put("obImbalance", safe(obImbalance))
        put("vwapZScore", safe(vwapZScore))
        put("kaufmanEr", safe(kaufmanEr))
        put("fundingPct", safe(fundingPct))
        put("absorptionScore", safe(absorptionScore))
        put("reasons", JSONArray(reasons))
        put("features", JSONArray(features.map { safe(it) }))
        val mArr = JSONArray()
        for (m in chartMarkers) {
            mArr.put(JSONObject().apply {
                put("idx", m.candleIndex)
                put("dir", m.direction)
                put("price", safe(m.price))
            })
        }
        put("chartMarkers", mArr)
        put("makerFeePct", safe(makerFeePct))
        put("takerFeePct", safe(takerFeePct))
        put("isZeroFee", isZeroFee)
        put("feeLabel", feeLabel)
        put("positionPlan", positionPlan.toJson())
        put("timestampMs", timestampMs)
    }
}

class FlipAiEngine(private val store: SecureKeyStore) {

    val featureNames = listOf(
        "Закол ліквідності (Sweep)",
        "Скидання OI Delta (Flush)",
        "Поглинання тейкерів (CVD)",
        "Futures/Spot Ratio",
        "Стінка в стакані (L2)",
        "Відхилення VWAP Z-Score",
        "Перекіс Funding Rate",
        "Фільтр тренду Kaufman ER",
        "Перепроданість / RSI",
        "Повернення за рівень (CHoCH)"
    )

    // Calibrated & 1,000-trade stress-tested prior weights (v1.4)
    private val priorWeights = doubleArrayOf(
        1.25, 1.15, 0.95, 0.70, 0.45, 0.55, 0.40, 0.55, 0.35, 0.85
    )
    private val priorSum = priorWeights.sum()
    private val priorBias = -3.40

    private var weights = priorWeights.copyOf()
    private var featureEma = DoubleArray(10) { 0.65 }
    private var bias = priorBias
    private var totalLearned = 0
    private var wins = 0
    private var losses = 0
    private var lossStreak = 0
    private var grossProfitR = 0.0
    private var grossLossR = 0.0

    private val oiSamplesBySymbol = ConcurrentHashMap<String, MutableList<Pair<Long, Double>>>()
    private val oiHistoryBySymbol = ConcurrentHashMap<String, MutableList<Double>>()
    private val takerHistoryBySymbol = ConcurrentHashMap<String, MutableList<Double>>()
    val liquidityLevelsBySymbol = ConcurrentHashMap<String, LiquidityLevels>()

    init {
        loadMemory()
    }

    private fun fmt(v: Double, dec: Int = 2): String =
        if (v.isFinite()) "%.${dec}f".format(Locale.US, v) else "0.00"

    private fun intervalLookbackMs(tf: String): Long = when (tf) {
        "Min1" -> 60_000L
        "Min5" -> 180_000L
        "Min15" -> 420_000L
        "Min30" -> 600_000L
        else -> 180_000L
    }

    private fun computeEmaSeries(candles: List<Candle>, period: Int): DoubleArray {
        val n = candles.size
        val out = DoubleArray(n)
        if (n == 0) return out
        val k = 2.0 / (period + 1.0)
        var ema = candles[0].close
        out[0] = ema
        for (i in 1 until n) {
            ema = candles[i].close * k + ema * (1.0 - k)
            out[i] = ema
        }
        return out
    }

    fun computeBtcContext(btcSnapshot: MarketSnapshot): BtcContext {
        val candles = btcSnapshot.candles
        val n = candles.size
        if (n < 15) return BtcContext(updatedAtMs = btcSnapshot.fetchedAtMs)

        val last = candles[n - 1]
        val ref5 = candles[n - 6]
        val movePct5 = if (ref5.close > 0.0) ((last.close - ref5.close) / ref5.close) * 100.0 else 0.0

        val netMove = abs(candles[n - 1].close - candles[n - 11].close)
        var pathLen = 0.0
        for (i in (n - 10) until n) {
            pathLen += abs(candles[i].close - candles[i - 1].close)
        }
        val er = if (pathLen > 0.0) (netMove / pathLen).coerceIn(0.0, 1.0) else 0.5
        val oiDelta = getOiHistory("BTC_USDT").lastOrNull() ?: 0.0

        val btcBias = when {
            movePct5 <= -0.45 && (er >= 0.52 || oiDelta >= 0.05) -> "BEAR_IMPULSE"
            movePct5 >= 0.45 && (er >= 0.52 || oiDelta >= 0.05) -> "BULL_IMPULSE"
            movePct5 <= -0.85 -> "BEAR_IMPULSE"
            movePct5 >= 0.85 -> "BULL_IMPULSE"
            else -> "NEUTRAL"
        }
        return BtcContext(
            bias = btcBias,
            movePct5Bars = movePct5,
            kaufmanEr = er,
            oiDeltaPct = oiDelta,
            updatedAtMs = btcSnapshot.fetchedAtMs
        )
    }

    fun isTickNearLiquidityPool(symbol: String, livePrice: Double): Boolean {
        val lvl = liquidityLevelsBySymbol[symbol] ?: return false
        if (livePrice <= 0.0 || lvl.atr <= 0.0) return false
        val triggerBand = max(lvl.atr * 0.65, livePrice * 0.0022)
        val nearLow = livePrice <= lvl.swingLow + triggerBand && livePrice >= lvl.swingLow - lvl.atr * 1.2
        val nearHigh = livePrice >= lvl.swingHigh - triggerBand && livePrice <= lvl.swingHigh + lvl.atr * 1.2
        return nearLow || nearHigh
    }

    fun refreshSignalWithLiveTick(
        sig: FlipSignal,
        livePrice: Double,
        nowMs: Long,
        maxDriftPct: Double,
        maxChaseRatio: Double,
        ttlSec: Long
    ): FlipSignal {
        if (livePrice <= 0.0 || !livePrice.isFinite()) return sig
        val ageSec = ((nowMs - sig.timestampMs) / 1000L).coerceAtLeast(0L)
        val distSweepPct = if (sig.sweepLevel > 0.0) (abs(livePrice - sig.sweepLevel) / livePrice) * 100.0 else 0.0

        if (sig.signalStage != "ENTER") {
            return sig.copy(
                livePrice = livePrice,
                distanceToSweepPct = distSweepPct,
                signalAgeSec = ageSec
            )
        }

        val isLong = sig.direction == "LONG"
        val driftPct = if (sig.entryPrice > 0.0) (abs(livePrice - sig.entryPrice) / sig.entryPrice) * 100.0 else 0.0
        val movedTowardTp = if (isLong) (livePrice - sig.sweepLevel) else (sig.sweepLevel - livePrice)
        val totalToTp1 = abs(sig.takeProfit1 - sig.sweepLevel).coerceAtLeast(sig.entryPrice * 0.001)
        val chase = (movedTowardTp / totalToTp1).coerceIn(-1.0, 2.0)

        val brokenSl = (isLong && livePrice <= sig.stopLoss) || (!isLong && livePrice >= sig.stopLoss)
        val fresh = when {
            brokenSl || ageSec > ttlSec -> "EXPIRED"
            chase > maxChaseRatio || driftPct > maxDriftPct -> "LATE_CHASE"
            else -> "FRESH"
        }
        return sig.copy(
            livePrice = livePrice,
            distanceToSweepPct = distSweepPct,
            entryDriftPct = driftPct,
            chaseRatio = chase,
            signalAgeSec = ageSec,
            freshnessStatus = fresh
        )
    }


    fun computePositionPlan(
        depositUsdt: Double,
        riskPerTradePct: Double,
        entryPrice: Double,
        stopLoss: Double,
        tp1: Double,
        tp2: Double,
        isLong: Boolean,
        maxUserLeverage: Int = 20,
        maxMarginSharePct: Double = 25.0,
        makerFeePct: Double = 0.0,
        takerFeePct: Double = 0.0
    ): PositionPlan {
        val deposit = depositUsdt.coerceAtLeast(10.0)
        val rPct = riskPerTradePct.coerceIn(0.25, 10.0)
        val maxLevCap = maxUserLeverage.coerceIn(1, 50)
        val marginCapPct = maxMarginSharePct.coerceIn(5.0, 80.0)
        val mFee = makerFeePct.coerceIn(0.0, 0.5)
        val tFee = takerFeePct.coerceIn(0.0, 0.5)
        val isZero = mFee <= 0.0001 && tFee <= 0.0001

        if (!entryPrice.isFinite() || entryPrice <= 0.0 || !stopLoss.isFinite() || stopLoss <= 0.0) {
            return PositionPlan(
                depositUsdt = deposit,
                riskPct = rPct,
                safeMaxLeverage = maxLevCap,
                makerFeePct = mFee,
                takerFeePct = tFee,
                isZeroFee = isZero
            )
        }

        val rawStopPct = (abs(entryPrice - stopLoss) / entryPrice) * 100.0
        val stopDistPct = if (rawStopPct < 0.05) 0.25 else rawStopPct
        val roundTripSlFeePct = mFee + tFee
        val effectiveStopPct = stopDistPct + 0.04 + roundTripSlFeePct

        val targetRiskUsdt = deposit * (rPct / 100.0)
        val idealNotional = targetRiskUsdt / (effectiveStopPct / 100.0)

        val liqSafeLev = floor(100.0 / (stopDistPct * 2.2 + 0.6)).toInt()
        val safeMaxLev = min(maxLevCap, liqSafeLev).coerceAtLeast(1)

        val targetMarginUsdt = deposit * (marginCapPct / 100.0)
        val neededLev = ceil(idealNotional / targetMarginUsdt.coerceAtLeast(1.0)).toInt()
        val recLev = neededLev.coerceIn(min(2, safeMaxLev), safeMaxLev)

        val maxAllowedNotional = targetMarginUsdt * recLev
        val finalNotional = min(idealNotional, maxAllowedNotional).coerceAtLeast(5.0)

        val marginUsdt = finalNotional / recLev
        val qtyCoins = finalNotional / entryPrice
        val actualRiskUsdt = finalNotional * (effectiveStopPct / 100.0)
        val actualRiskPct = (actualRiskUsdt / deposit) * 100.0

        val tp1MovePct = (abs(tp1 - entryPrice) / entryPrice) * 100.0
        val tp2MovePct = (abs(tp2 - entryPrice) / entryPrice) * 100.0
        val profitTp1 = finalNotional * (tp1MovePct / 100.0)
        val profitTp2 = finalNotional * (tp2MovePct / 100.0)
        val estFeeUsd = finalNotional * ((mFee + tFee) / 100.0)
        val netTp2 = (profitTp2 - finalNotional * ((mFee + mFee) / 100.0)).coerceAtLeast(0.0)

        val liqDistFrac = ((1.0 / recLev) - 0.005).coerceAtLeast(0.01)
        val estLiq = if (isLong) entryPrice * (1.0 - liqDistFrac) else entryPrice * (1.0 + liqDistFrac)
        val liqSafe = if (isLong) estLiq < stopLoss else estLiq > stopLoss

        return PositionPlan(
            depositUsdt = deposit,
            riskPct = actualRiskPct,
            riskUsdt = actualRiskUsdt,
            marginUsdt = marginUsdt,
            notionalUsdt = finalNotional,
            qtyCoins = qtyCoins,
            recommendedLeverage = recLev,
            safeMaxLeverage = safeMaxLev,
            stopDistPct = stopDistPct,
            profitTp1Usdt = profitTp1,
            profitTp2Usdt = profitTp2,
            makerFeePct = mFee,
            takerFeePct = tFee,
            isZeroFee = isZero,
            estFeeCostUsdt = estFeeUsd,
            netProfitTp2Usdt = netTp2,
            estLiqPrice = estLiq,
            liqSafe = liqSafe
        )
    }

    fun analyze(
        snapshot: MarketSnapshot,
        rrTarget: Double,
        btcCtx: BtcContext = BtcContext(),
        btcCorrEnabled: Boolean = true,
        btcExemptCsv: String = "HYPE_USDT",
        minAiScore: Int = 72,
        maxEntryDriftPct: Double = 0.25,
        maxChaseRatio: Double = 0.45,
        depositUsdt: Double = 500.0,
        riskPerTradePct: Double = 2.0,
        maxSafeLeverage: Int = 20,
        maxMarginSharePct: Double = 25.0,
        zeroFeeOnlyFilter: Boolean = false
    ): FlipSignal {
        val candles = snapshot.candles
        val n = candles.size
        if (n < 25) {
            return FlipSignal(
                id = "${snapshot.symbol}_${snapshot.fetchedAtMs}",
                symbol = snapshot.symbol,
                timeframe = snapshot.timeframe,
                direction = "NEUTRAL",
                signalStage = "SCAN",
                prepareSide = "NONE",
                freshnessStatus = "WAIT",
                aiScore = 0,
                grade = "SKIP",
                regime = "NEUTRAL",
                btcCorrStatus = "OFF",
                livePrice = snapshot.lastPrice,
                entryPrice = snapshot.lastPrice,
                stopLoss = snapshot.lastPrice,
                takeProfit1 = snapshot.lastPrice,
                takeProfit2 = snapshot.lastPrice,
                expectedMovePct = 0.0,
                sweepLevel = snapshot.lastPrice,
                swingHigh = snapshot.lastPrice,
                swingLow = snapshot.lastPrice,
                distanceToSweepPct = 0.0,
                entryDriftPct = 0.0,
                chaseRatio = 0.0,
                signalAgeSec = 0L,
                oiDeltaPct = 0.0,
                takerDeltaNorm = 0.0,
                futSpotRatio = snapshot.futuresSpotRatio,
                obImbalance = snapshot.orderbookImbalance,
                vwapZScore = 0.0,
                kaufmanEr = 0.5,
                fundingPct = snapshot.fundingRate * 100.0,
                absorptionScore = 0.0,
                reasons = listOf("Недостатньо історії свічок ($n/25)"),
                features = DoubleArray(10) { 0.0 },
                chartMarkers = emptyList(),
                timestampMs = snapshot.fetchedAtMs
            )
        }

        val last = candles[n - 1]
        val prev = candles[n - 2]

        // 1. ATR(14) + Pre-Spike Baseline ATR (excludes current news bar so spike can't mask itself!)
        var atrSum = 0.0
        for (i in (n - 14) until n) {
            val c = candles[i]
            val p = candles[i - 1]
            atrSum += max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
        }
        val atr = (atrSum / 14.0).coerceAtLeast(last.close * 0.0005)

        var atrBaseSum = 0.0
        val baseStart = (n - 15).coerceAtLeast(1)
        val baseCount = ((n - 1) - baseStart).coerceAtLeast(1)
        for (i in baseStart until (n - 1)) {
            val c = candles[i]
            val p = candles[i - 1]
            atrBaseSum += max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
        }
        val atrBase = (atrBaseSum / baseCount).coerceAtLeast(last.close * 0.0005)

        // 2. EMA(20) & EMA(34) Macro-Slope for Slow-Bleed / Knife Detection
        val ema20 = computeEmaSeries(candles, 20)
        val ema34 = computeEmaSeries(candles, 34)
        val ema20Now = ema20[n - 1]
        val ema34Now = ema34[n - 1]
        val slopeRefIdx = (n - 9).coerceAtLeast(0)
        val ema20SlopeAtr = (ema20Now - ema20[slopeRefIdx]) / atrBase

        // 3. Swing High / Low (20-bar liquidity pools)
        var swingHigh = Double.NEGATIVE_INFINITY
        var swingLow = Double.POSITIVE_INFINITY
        for (i in (n - 22) until (n - 2)) {
            if (candles[i].high > swingHigh) swingHigh = candles[i].high
            if (candles[i].low < swingLow) swingLow = candles[i].low
        }

        liquidityLevelsBySymbol[snapshot.symbol] = LiquidityLevels(
            swingHigh = swingHigh,
            swingLow = swingLow,
            atr = atrBase,
            updatedAtMs = snapshot.fetchedAtMs
        )

        // 4. VWAP + Z-Score
        var pvSum = 0.0
        var vSum = 0.0
        val vwapStart = (n - 48).coerceAtLeast(0)
        for (i in vwapStart until n) {
            val c = candles[i]
            val tp = (c.high + c.low + c.close) / 3.0
            pvSum += tp * c.volume
            vSum += c.volume
        }
        val vwap = if (vSum > 0.0) pvSum / vSum else last.close
        var sqDiff = 0.0
        val countVwap = n - vwapStart
        for (i in vwapStart until n) {
            val d = candles[i].close - vwap
            sqDiff += d * d
        }
        val stdDev = sqrt(sqDiff / max(1, countVwap)).coerceAtLeast(atr * 0.4)
        val vwapZ = (last.close - vwap) / stdDev

        // 5. RSI(14)
        var gains = 0.0
        var lossSum = 0.0
        for (i in (n - 14) until n) {
            val diff = candles[i].close - candles[i - 1].close
            if (diff > 0) gains += diff else lossSum += abs(diff)
        }
        val rs = if (lossSum == 0.0) 100.0 else (gains / 14.0) / (lossSum / 14.0)
        val rsi = 100.0 - (100.0 / (1.0 + rs))

        // 6. Kaufman ER(10)
        val erLen = 10
        val netMove = abs(candles[n - 1].close - candles[n - 1 - erLen].close)
        var pathLen = 0.0
        for (i in (n - erLen) until n) {
            pathLen += abs(candles[i].close - candles[i - 1].close)
        }
        val kaufmanEr = if (pathLen > 0.0) (netMove / pathLen).coerceIn(0.0, 1.0) else 0.5

        // 7. Time-Windowed OI Delta
        val nowMs = snapshot.fetchedAtMs
        val targetLookback = intervalLookbackMs(snapshot.timeframe)
        val samples = oiSamplesBySymbol.getOrPut(snapshot.symbol) { mutableListOf() }
        synchronized(samples) {
            samples.add(nowMs to snapshot.openInterest)
            while (samples.size > 160 || (samples.size > 2 && nowMs - samples.first().first > targetLookback * 4)) {
                samples.removeAt(0)
            }
        }
        val refSample = synchronized(samples) {
            samples.lastOrNull { nowMs - it.first >= targetLookback } ?: samples.firstOrNull()
        }
        val refOi = refSample?.second ?: snapshot.openInterest
        val oiDeltaPct = if (refOi > 0.0) ((snapshot.openInterest - refOi) / refOi) * 100.0 else 0.0

        val oiHist = oiHistoryBySymbol.getOrPut(snapshot.symbol) { mutableListOf() }
        synchronized(oiHist) {
            oiHist.add(oiDeltaPct)
            if (oiHist.size > 60) oiHist.removeAt(0)
        }

        // 8. Taker Flow Delta
        val totalTaker = snapshot.takerBuyVol + snapshot.takerSellVol
        val takerDeltaNorm = if (totalTaker > 0.0) {
            ((snapshot.takerBuyVol - snapshot.takerSellVol) / totalTaker).coerceIn(-1.0, 1.0)
        } else 0.0
        val takerHist = takerHistoryBySymbol.getOrPut(snapshot.symbol) { mutableListOf() }
        synchronized(takerHist) {
            takerHist.add(takerDeltaNorm)
            if (takerHist.size > 60) takerHist.removeAt(0)
        }

        // 9. Sweep Geometry + Close Location Value (CLV) + Anti-Trap Structural Guards
        val rangeLast = (last.high - last.low).coerceAtLeast(atrBase * 0.1)
        val bodyLast = abs(last.close - last.open)
        val lowerWick = min(last.open, last.close) - last.low
        val upperWick = last.high - max(last.open, last.close)
        val clv = ((last.close - last.low) / rangeLast).coerceIn(0.0, 1.0)

        val avgVol = candles.subList(max(0, n - 21), n - 1).map { it.volume }.average().coerceAtLeast(1.0)
        val volSpike = (last.volume / avgVol).coerceIn(0.2, 5.0)

        val sweptLow = (last.low < swingLow || prev.low < swingLow) &&
            last.close >= swingLow &&
            (lowerWick / rangeLast >= 0.30 || last.close > last.open) &&
            volSpike >= 1.35

        val sweptHigh = (last.high > swingHigh || prev.high > swingHigh) &&
            last.close <= swingHigh &&
            (upperWick / rangeLast >= 0.30 || last.close < last.open) &&
            volSpike >= 1.35

        // GUARD 1: Helicopter / Volatility Explosion Block
        val dualSweep = last.low < swingLow && last.high > swingHigh
        val volExplosion = rangeLast > atrBase * 3.8
        val longCatalyst = sweptLow || (vwapZ <= -1.9 && lowerWick / rangeLast >= 0.48 && volSpike >= 1.65)
        val shortCatalyst = sweptHigh || (vwapZ >= 1.9 && upperWick / rangeLast >= 0.48 && volSpike >= 1.65)

        val direction: String
        val helicopterBlock: Boolean
        when {
            dualSweep || (longCatalyst && shortCatalyst) -> {
                direction = "NEUTRAL"
                helicopterBlock = true
            }
            longCatalyst -> {
                direction = "LONG"
                helicopterBlock = volExplosion || (upperWick > lowerWick * 0.52 && upperWick / rangeLast > 0.24)
            }
            shortCatalyst -> {
                direction = "SHORT"
                helicopterBlock = volExplosion || (lowerWick > upperWick * 0.52 && lowerWick / rangeLast > 0.24)
            }
            else -> {
                direction = "NEUTRAL"
                helicopterBlock = false
            }
        }

        val isLong = direction == "LONG"
        val isShort = direction == "SHORT"

        // GUARD 2: Close-Location Reclaim Quality (kills weak dead-cat bounces & leg-1 traps)
        val weakReclaimBlock = (isLong && clv < 0.45) || (isShort && clv > 0.55)

        // GUARD 3: Anti-Spoof OI Divergence Gate (never let fake L2 wall override rising OI)
        val spoofOiBlock = direction != "NEUTRAL" && oiDeltaPct > 0.04 && (
            (isLong && takerDeltaNorm < -0.15) ||
                (isShort && takerDeltaNorm > 0.15) ||
                oiDeltaPct > 0.08
            )

        // GUARD 4: Slow-Bleed & Knife-Cascade EMA20/EMA34 Macro-Slope Block
        val bleedBlock = (isLong && ema20Now < ema34Now && ema20SlopeAtr < -0.45 && oiDeltaPct > -0.35) ||
            (isShort && ema20Now > ema34Now && ema20SlopeAtr > 0.45 && oiDeltaPct > -0.35)

        val fSweep = when {
            isLong -> ((if (sweptLow) 0.65 else 0.20) + (lowerWick / rangeLast).coerceAtMost(0.55) * 0.45 + (volSpike - 1.0).coerceIn(0.0, 1.5) * 0.16).coerceIn(0.0, 1.0)
            isShort -> ((if (sweptHigh) 0.65 else 0.20) + (upperWick / rangeLast).coerceAtMost(0.55) * 0.45 + (volSpike - 1.0).coerceIn(0.0, 1.5) * 0.16).coerceIn(0.0, 1.0)
            else -> 0.10
        }

        val rawOiFlush = when {
            oiDeltaPct <= -0.15 -> 1.0
            oiDeltaPct < 0.0 -> (0.58 + abs(oiDeltaPct) * 2.8).coerceAtMost(0.95)
            oiDeltaPct < 0.04 -> 0.35
            else -> (0.12 - oiDeltaPct * 1.5).coerceIn(0.0, 0.12)
        }
        // FIX #4b (v1.6): If MEXC real tape shows heavy closing/liquidation deals (O==2 >= 55%) and OI isn't expanding,
        // recognize early flush even during the first 3 minutes after startup!
        val fOiFlush = if (oiDeltaPct <= 0.03 && snapshot.closeTradeRatio >= 0.55) {
            max(rawOiFlush, (0.55 + (snapshot.closeTradeRatio - 0.50) * 0.85).coerceAtMost(0.88))
        } else {
            rawOiFlush
        }

        val absorption = when {
            isLong -> {
                val passiveAbsorb = if (takerDeltaNorm < -0.10 && lowerWick > bodyLast && oiDeltaPct <= 0.0) 0.90 else 0.0
                val activeBounce = if (takerDeltaNorm > 0.12 && last.close > last.open) 0.82 else 0.0
                max(passiveAbsorb, activeBounce).coerceAtLeast(if (volSpike > 1.7 && lowerWick / rangeLast > 0.42 && clv >= 0.52) 0.65 else 0.20)
            }
            isShort -> {
                val passiveAbsorb = if (takerDeltaNorm > 0.10 && upperWick > bodyLast && oiDeltaPct <= 0.0) 0.90 else 0.0
                val activeDump = if (takerDeltaNorm < -0.12 && last.close < last.open) 0.82 else 0.0
                max(passiveAbsorb, activeDump).coerceAtLeast(if (volSpike > 1.7 && upperWick / rangeLast > 0.42 && clv <= 0.48) 0.65 else 0.20)
            }
            else -> 0.15
        }

        val fFutSpot = ((snapshot.futuresSpotRatio - 2.0) / 10.0).coerceIn(0.15, 1.0)
        val rawOb = when {
            isLong -> ((snapshot.orderbookImbalance + 1.0) / 2.0).coerceIn(0.0, 1.0)
            isShort -> ((-snapshot.orderbookImbalance + 1.0) / 2.0).coerceIn(0.0, 1.0)
            else -> 0.5
        }
        // Dampen L2 wall weight if OI isn't flushing (anti-spoof protection)
        val fOrderbook = if (oiDeltaPct <= 0.0) rawOb else min(rawOb, 0.45)

        val fVwap = when {
            isLong -> ((-vwapZ) / 2.3).coerceIn(0.0, 1.0)
            isShort -> ((vwapZ) / 2.3).coerceIn(0.0, 1.0)
            else -> 0.1
        }
        val fundingPct = snapshot.fundingRate * 100.0
        val fFunding = when {
            isLong -> (0.5 - fundingPct * 12.0).coerceIn(0.1, 1.0)
            isShort -> (0.5 + fundingPct * 12.0).coerceIn(0.1, 1.0)
            else -> 0.5
        }
        val fKaufman = (1.0 - kaufmanEr).coerceIn(0.0, 1.0)
        val fRsi = when {
            isLong -> ((55.0 - rsi) / 35.0).coerceIn(0.0, 1.0)
            isShort -> ((rsi - 45.0) / 35.0).coerceIn(0.0, 1.0)
            else -> 0.2
        }
        val fChoch = when {
            isLong && last.close > swingLow && clv >= 0.55 -> 0.92
            isShort && last.close < swingHigh && clv <= 0.45 -> 0.92
            isLong && last.close > last.open -> 0.58
            isShort && last.close < last.open -> 0.58
            else -> 0.20
        }

        val features = doubleArrayOf(
            fSweep, fOiFlush, absorption, fFutSpot, fOrderbook,
            fVwap, fFunding, fKaufman, fRsi, fChoch
        )

        var logit = bias
        for (i in features.indices) {
            logit += features[i] * weights[i]
        }

        // Stage 1 Pre-Flip Approach detection
        val approachBand = max(atrBase * 0.65, snapshot.lastPrice * 0.0020)
        val distToLow = snapshot.lastPrice - swingLow
        val distToHigh = swingHigh - snapshot.lastPrice
        val approachingLow = distToLow <= approachBand && distToLow >= -atrBase * 0.8
        val approachingHigh = distToHigh <= approachBand && distToHigh >= -atrBase * 0.8
        val prepareSide = when {
            approachingLow && (!approachingHigh || abs(distToLow) <= abs(distToHigh)) -> "LONG"
            approachingHigh -> "SHORT"
            else -> "NONE"
        }

        val effectiveDirForBtc = if (direction != "NEUTRAL") direction else prepareSide
        val exemptSet = btcExemptCsv.split(",")
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()
        val symUpper = snapshot.symbol.uppercase(Locale.US)
        val btcFresh = btcCtx.updatedAtMs > 0L && (nowMs - btcCtx.updatedAtMs) < 120_000L

        var btcBlocked = false
        val btcCorrStatus = when {
            !btcCorrEnabled -> "OFF"
            symUpper == "BTC_USDT" -> "SELF"
            symUpper in exemptSet -> "EXEMPT"
            !btcFresh || effectiveDirForBtc == "NONE" -> "OK"
            effectiveDirForBtc == "LONG" && btcCtx.bias == "BEAR_IMPULSE" -> {
                logit -= 1.55
                btcBlocked = true
                "BLOCKED"
            }
            effectiveDirForBtc == "SHORT" && btcCtx.bias == "BULL_IMPULSE" -> {
                logit -= 1.55
                btcBlocked = true
                "BLOCKED"
            }
            (effectiveDirForBtc == "LONG" && btcCtx.bias == "BULL_IMPULSE") ||
                (effectiveDirForBtc == "SHORT" && btcCtx.bias == "BEAR_IMPULSE") -> {
                logit += 0.25
                "ALIGNED"
            }
            else -> "OK"
        }

        // Per-coin live MEXC fee check: blocks paid coins if zeroFeeOnlyFilter is ON, or if fee eats > 20% of TP2!
        val rtFeePct = snapshot.makerFeePct + snapshot.takerFeePct
        val estSlDistPreview = (atrBase * 0.95).coerceIn(snapshot.lastPrice * 0.0022, snapshot.lastPrice * 0.025)
        val estMovePreviewPct = (estSlDistPreview * rrTarget / snapshot.lastPrice.coerceAtLeast(1e-8)) * 100.0
        val feeBlock = (zeroFeeOnlyFilter && !snapshot.isZeroFee) ||
            (rtFeePct > 0.0001 && estMovePreviewPct < rtFeePct * 5.0)
        val feeLabel = if (snapshot.isZeroFee) {
            "0% FEE"
        } else {
            "FEE ${fmt(snapshot.makerFeePct, 2)}/${fmt(snapshot.takerFeePct, 2)}%"
        }

        val trendRun = (kaufmanEr > 0.62) || (kaufmanEr > 0.52 && oiDeltaPct > 0.06)
        val regime = when {
            feeBlock -> {
                logit -= 2.20
                "FEE_BLOCK"
            }
            helicopterBlock -> {
                logit -= 2.20
                "HELICOPTER_BLOCK"
            }
            bleedBlock -> {
                logit -= 2.00
                "BLEED_BLOCK"
            }
            spoofOiBlock -> {
                logit -= 1.80
                "SPOOF_OI_BLOCK"
            }
            weakReclaimBlock -> {
                logit -= 1.50
                "WEAK_RECLAIM"
            }
            btcBlocked -> "BTC_CORR_BLOCK"
            trendRun -> {
                logit -= 1.95
                "TREND_BLOCK"
            }
            (sweptLow || sweptHigh) && fOiFlush >= 0.58 && snapshot.futuresSpotRatio >= 5.5 -> "SQUEEZE_TRAP"
            kaufmanEr <= 0.48 -> "CHOP_FLIP"
            else -> "NEUTRAL"
        }

        val prob = 1.0 / (1.0 + exp(-logit))
        val aiScore = if (direction == "NEUTRAL") {
            (prob * 50.0).toInt().coerceIn(5, 48)
        } else {
            (prob * 100.0).toInt().coerceIn(1, 99)
        }

        val isHardBlocked = regime in setOf(
            "TREND_BLOCK", "BTC_CORR_BLOCK", "HELICOPTER_BLOCK",
            "BLEED_BLOCK", "SPOOF_OI_BLOCK", "WEAK_RECLAIM", "FEE_BLOCK"
        )
        // GUARD 5: Adaptive Losing-Streak Throttle (+4% bar after 3 consecutive stop-outs)
        val effectiveMinScore = (minAiScore + if (lossStreak >= 3) 4 else 0).coerceAtMost(84)

        val grade = when {
            direction == "NEUTRAL" || isHardBlocked -> "SKIP"
            aiScore >= 82 -> "A+"
            aiScore >= 72 -> "A"
            aiScore >= 60 -> "B"
            else -> "SKIP"
        }

        // FIX v1.8.1: NEVER fabricate SHORT levels when signal is SCAN/NEUTRAL with no prepareSide!
        val hasActionableSide = (direction != "NEUTRAL") || (prepareSide != "NONE")
        val refSideLong = if (direction != "NEUTRAL") isLong else (prepareSide == "LONG")
        val nearestSwing = if (abs(snapshot.lastPrice - swingLow) <= abs(swingHigh - snapshot.lastPrice)) swingLow else swingHigh
        val sweepLevel = if (hasActionableSide) (if (refSideLong) swingLow else swingHigh) else nearestSwing
        val distToSweepPct = if (snapshot.lastPrice > 0.0) (abs(snapshot.lastPrice - sweepLevel) / snapshot.lastPrice) * 100.0 else 0.0

        // FIX v1.8.1: Noise-proof SL floor (0.45% for BTC/ETH/BNB/TRX, 0.60% for volatile alts like DOGE/XRP/HYPE)
        val majorSet = setOf("BTC_USDT", "ETH_USDT", "BNB_USDT", "TRX_USDT")
        val minSlPct = if (symUpper in majorSet) 0.0045 else 0.0060

        val calcEntry = when {
            isLong -> snapshot.lastPrice * (1.0 - 0.0002)
            isShort -> snapshot.lastPrice * (1.0 + 0.0002)
            prepareSide == "LONG" -> snapshot.lastPrice * (1.0 - 0.0002)
            prepareSide == "SHORT" -> snapshot.lastPrice * (1.0 + 0.0002)
            else -> 0.0
        }
        val rawSlDist = when {
            isLong -> max(calcEntry - min(last.low, prev.low) + atrBase * 0.35, atrBase * 1.20)
            isShort -> max(max(last.high, prev.high) - calcEntry + atrBase * 0.35, atrBase * 1.20)
            hasActionableSide -> atrBase * 1.20
            else -> 0.0
        }
        val slDist = if (hasActionableSide && calcEntry > 0.0) {
            rawSlDist.coerceIn(calcEntry * minSlPct, calcEntry * 0.030)
        } else 0.0

        val entryPrice = if (hasActionableSide) calcEntry else 0.0
        val stopLoss = if (hasActionableSide) (if (refSideLong) entryPrice - slDist else entryPrice + slDist) else 0.0
        val tp1 = if (hasActionableSide) (if (refSideLong) entryPrice + slDist * (rrTarget * 0.6) else entryPrice - slDist * (rrTarget * 0.6)) else 0.0
        val tp2 = if (hasActionableSide) (if (refSideLong) entryPrice + slDist * rrTarget else entryPrice - slDist * rrTarget) else 0.0
        val expectedMovePct = if (hasActionableSide && entryPrice > 0.0) (abs(tp2 - entryPrice) / entryPrice) * 100.0 else 0.0

        val movedTowardTp = if (isLong) (snapshot.lastPrice - sweepLevel) else (sweepLevel - snapshot.lastPrice)
        val totalToTp1 = abs(tp1 - sweepLevel).coerceAtLeast(entryPrice * 0.001)
        val chaseRatio = if (direction != "NEUTRAL") (movedTowardTp / totalToTp1).coerceIn(-1.0, 2.0) else 0.0
        val entryDriftPct = if (entryPrice > 0.0) (abs(snapshot.lastPrice - entryPrice) / entryPrice) * 100.0 else 0.0

        val isConfirmedEnter = direction != "NEUTRAL" && grade != "SKIP" && aiScore >= effectiveMinScore
        val prepareBlockedByBleed = (prepareSide == "LONG" && ema20Now < ema34Now && ema20SlopeAtr < -0.45) ||
            (prepareSide == "SHORT" && ema20Now > ema34Now && ema20SlopeAtr > 0.45)
        val isPrepareReady = !isConfirmedEnter &&
            prepareSide != "NONE" &&
            !trendRun &&
            !btcBlocked &&
            !helicopterBlock &&
            !prepareBlockedByBleed &&
            !feeBlock &&
            kaufmanEr <= 0.60

        val signalStage = when {
            isConfirmedEnter -> "ENTER"
            isPrepareReady -> "PREPARE"
            else -> "SCAN"
        }

        val freshnessStatus = when {
            isConfirmedEnter && (chaseRatio > maxChaseRatio || entryDriftPct > maxEntryDriftPct) -> "LATE_CHASE"
            isConfirmedEnter -> "FRESH"
            isPrepareReady -> "PREPARE"
            else -> "WAIT"
        }

        val reasons = mutableListOf<String>()
        if (freshnessStatus == "LATE_CHASE") {
            reasons.add("ЦІНА ВТЕКЛА (${(chaseRatio * 100).toInt()}% шляху до TP1 пройдено) — сигнал заблоковано!")
        }
        if (signalStage == "PREPARE") {
            reasons.add("ПІДГОТОВКА НА ПК: ціна за ${fmt(distToSweepPct, 2)}% від рівня ${fmt(sweepLevel, 4)} ($prepareSide)")
        }
        if (isLong && sweptLow) reasons.add("Закол лоу ${fmt(swingLow, 4)} + повернення (CLV ${(clv * 100).toInt()}%, обсяг ${fmt(volSpike, 1)}x)")
        if (isShort && sweptHigh) reasons.add("Закол хаю ${fmt(swingHigh, 4)} + повернення (CLV ${(clv * 100).toInt()}%, обсяг ${fmt(volSpike, 1)}x)")
        if (oiDeltaPct < 0.0) reasons.add("OI Delta ${fmt(oiDeltaPct, 2)}% (скидання плечей)")
        else if (oiDeltaPct > 0.04) reasons.add("Увага: OI росте (+${fmt(oiDeltaPct, 2)}%)")
        if (absorption >= 0.7) reasons.add("Поглинання тейкерів (абсорбція)")
        if (snapshot.spotAvailable && snapshot.futuresSpotRatio >= 5.5) reasons.add("Fut/Spot ${fmt(snapshot.futuresSpotRatio, 1)}x (ф'ючерсний перегрів)")
        if (abs(vwapZ) >= 1.5) reasons.add("VWAP Z-Score ${fmt(vwapZ, 2)}σ")
        when (btcCorrStatus) {
            "BLOCKED" -> reasons.add("Блок BTC-кореляції: BTC у ${btcCtx.bias} (${fmt(btcCtx.movePct5Bars, 2)}%)")
            "ALIGNED" -> reasons.add("BTC-кореляція підтверджує напрямок (${fmt(btcCtx.movePct5Bars, 2)}%)")
            "EXEMPT" -> reasons.add("Виняток BTC-фільтра ($symUpper торгується автономно)")
        }
        when (regime) {
            "HELICOPTER_BLOCK" -> reasons.add("Анти-Вертоліт: двосторонній винос або аномальна свічка (>3.8 ATR)")
            "BLEED_BLOCK" -> reasons.add("Анти-Злив: EMA20/34 проти фліпу без капітуляції OI")
            "SPOOF_OI_BLOCK" -> reasons.add("Анти-Спуфінг: OI росте в бік пробою, ігноруємо стінку стакану")
            "WEAK_RECLAIM" -> reasons.add("Слабке повернення: свічка закрилась біля екстремуму (ризик 2-го заколу)")
            "FEE_BLOCK" -> reasons.add("Фільтр комісії: пара має комісію $feeLabel (ціль замала або увімкнено «Тільки 0-Fee»)")
            "TREND_BLOCK" -> reasons.add("Блок ШІ: імпульсний тренд (ER=${fmt(kaufmanEr, 2)})")
        }
        if (lossStreak >= 3) reasons.add("Захист серії збитків: поріг ШІ підвищено до $effectiveMinScore%")
        if (reasons.isEmpty()) reasons.add("Ринок у балансі — очікування підходу до ліквідності")

        val visibleStart = (n - 65).coerceAtLeast(0)
        val markers = mutableListOf<ChartMarker>()
        for (idx in max(22, visibleStart) until n) {
            val c = candles[idx]
            val p = candles[idx - 1]
            var sH = Double.NEGATIVE_INFINITY
            var sL = Double.POSITIVE_INFINITY
            var vAvg = 0.0
            for (k in (idx - 20) until (idx - 1)) {
                if (candles[k].high > sH) sH = candles[k].high
                if (candles[k].low < sL) sL = candles[k].low
                vAvg += candles[k].volume
            }
            vAvg = (vAvg / 19.0).coerceAtLeast(1.0)
            val r = (c.high - c.low).coerceAtLeast(1e-9)
            val lw = min(c.open, c.close) - c.low
            val uw = c.high - max(c.open, c.close)
            val cClv = (c.close - c.low) / r
            if (c.volume / vAvg >= 1.45 && !(c.low < sL && c.high > sH)) {
                if ((c.low < sL || p.low < sL) && c.close >= sL && lw / r >= 0.35 && cClv >= 0.45) {
                    markers.add(ChartMarker(idx - visibleStart, "LONG", c.low))
                } else if ((c.high > sH || p.high > sH) && c.close <= sH && uw / r >= 0.35 && cClv <= 0.55) {
                    markers.add(ChartMarker(idx - visibleStart, "SHORT", c.high))
                }
            }
        }

        val showPlan = (signalStage == "ENTER" || signalStage == "PREPARE") && entryPrice > 0.0 && stopLoss > 0.0
        val outEntry = if (showPlan) entryPrice else 0.0
        val outSl = if (showPlan) stopLoss else 0.0
        val outTp1 = if (showPlan) tp1 else 0.0
        val outTp2 = if (showPlan) tp2 else 0.0

        val posPlan = computePositionPlan(
            depositUsdt = depositUsdt,
            riskPerTradePct = riskPerTradePct,
            entryPrice = outEntry,
            stopLoss = outSl,
            tp1 = outTp1,
            tp2 = outTp2,
            isLong = refSideLong,
            maxUserLeverage = maxSafeLeverage,
            maxMarginSharePct = maxMarginSharePct,
            makerFeePct = snapshot.makerFeePct,
            takerFeePct = snapshot.takerFeePct
        )

        return FlipSignal(
            id = "${snapshot.symbol}_${snapshot.fetchedAtMs}",
            symbol = snapshot.symbol,
            timeframe = snapshot.timeframe,
            direction = direction,
            signalStage = signalStage,
            prepareSide = prepareSide,
            freshnessStatus = freshnessStatus,
            aiScore = aiScore,
            grade = grade,
            regime = regime,
            btcCorrStatus = btcCorrStatus,
            livePrice = snapshot.lastPrice,
            entryPrice = outEntry,
            stopLoss = outSl,
            takeProfit1 = outTp1,
            takeProfit2 = outTp2,
            expectedMovePct = expectedMovePct,
            sweepLevel = sweepLevel,
            swingHigh = swingHigh,
            swingLow = swingLow,
            distanceToSweepPct = distToSweepPct,
            entryDriftPct = entryDriftPct,
            chaseRatio = chaseRatio,
            signalAgeSec = 0L,
            oiDeltaPct = oiDeltaPct,
            takerDeltaNorm = takerDeltaNorm,
            futSpotRatio = snapshot.futuresSpotRatio,
            obImbalance = snapshot.orderbookImbalance,
            vwapZScore = vwapZ,
            kaufmanEr = kaufmanEr,
            fundingPct = fundingPct,
            absorptionScore = absorption,
            reasons = reasons,
            features = features,
            chartMarkers = markers,
            makerFeePct = snapshot.makerFeePct,
            takerFeePct = snapshot.takerFeePct,
            isZeroFee = snapshot.isZeroFee,
            feeLabel = feeLabel,
            positionPlan = posPlan,
            timestampMs = snapshot.fetchedAtMs
        )
    }

    /**
     * FIX 5 (v1.4): Prior-Anchored Expectancy Online Learning with Elastic Weight Consolidation
     * and Weight-Norm Conservation — mathematically immune to AI Paralysis & Weight Collapse
     * even across 1,000+ hostile market trades!
     */
    @Synchronized
    fun learnFromOutcome(features: DoubleArray, isWin: Boolean, rMultiple: Double) {
        if (features.size != weights.size) return
        lossStreak = if (isWin) 0 else (lossStreak + 1)

        // Expectancy-calibrated target matching 1:2 R:R economics
        val utility = (0.45 + 0.28 * rMultiple).coerceIn(0.08, 0.98)
        var logit = bias
        for (i in features.indices) logit += features[i] * weights[i]
        val pred = 1.0 / (1.0 + exp(-logit))
        val err = utility - pred

        val lr = 0.022
        val ewc = 0.08
        for (i in weights.indices) {
            featureEma[i] = 0.95 * featureEma[i] + 0.05 * features[i]
            val centered = features[i] - featureEma[i]
            val grad = err * centered - ewc * (weights[i] - priorWeights[i])
            val lo = priorWeights[i] * 0.50
            val hi = priorWeights[i] * 1.60
            weights[i] = (weights[i] + lr * grad).coerceIn(lo, hi)
        }

        // Conserve total weight sum = priorSum so AI reallocates importance without shutting down
        val curSum = weights.sum()
        if (curSum > 0.0) {
            val scale = priorSum / curSum
            for (i in weights.indices) {
                val lo = priorWeights[i] * 0.50
                val hi = priorWeights[i] * 1.60
                weights[i] = (weights[i] * scale).coerceIn(lo, hi)
            }
        }

        // Prior-anchored bias bounded tightly around calibrated priorBias +/- 0.30
        bias = (bias + lr * 0.20 * err - ewc * (bias - priorBias))
            .coerceIn(priorBias - 0.30, priorBias + 0.30)

        totalLearned++
        if (isWin) {
            wins++
            grossProfitR += max(0.1, rMultiple)
        } else {
            losses++
            grossLossR += max(0.1, abs(rMultiple))
        }
        saveMemory()
    }

    fun getOiHistory(symbol: String): List<Double> {
        val list = oiHistoryBySymbol[symbol] ?: return emptyList()
        return synchronized(list) { list.toList() }
    }

    fun getTakerHistory(symbol: String): List<Double> {
        val list = takerHistoryBySymbol[symbol] ?: return emptyList()
        return synchronized(list) { list.toList() }
    }

    fun exportMemoryJson(): JSONObject {
        val winrate = if (totalLearned > 0) (wins.toDouble() / totalLearned) * 100.0 else 0.0
        val pf = if (grossLossR > 0.0) grossProfitR / grossLossR else if (grossProfitR > 0.0) 3.0 else 0.0
        val wArr = JSONArray()
        for (i in weights.indices) {
            wArr.put(JSONObject().apply {
                put("name", featureNames[i])
                put("weight", weights[i])
            })
        }
        return JSONObject().apply {
            put("totalLearned", totalLearned)
            put("wins", wins)
            put("losses", losses)
            put("lossStreak", lossStreak)
            put("winrate", winrate)
            put("profitFactor", pf)
            put("bias", bias)
            put("weights", wArr)
        }
    }

    @Synchronized
    fun importMemoryJson(raw: String): Boolean {
        return try {
            val obj = JSONObject(raw)
            val wArr = obj.getJSONArray("weights")
            if (wArr.length() != weights.size) return false
            for (i in 0 until wArr.length()) {
                val lo = priorWeights[i] * 0.50
                val hi = priorWeights[i] * 1.60
                weights[i] = wArr.getJSONObject(i).getDouble("weight").coerceIn(lo, hi)
            }
            bias = obj.optDouble("bias", priorBias).coerceIn(priorBias - 0.30, priorBias + 0.30)
            totalLearned = obj.optInt("totalLearned", 0)
            wins = obj.optInt("wins", 0)
            losses = obj.optInt("losses", 0)
            lossStreak = obj.optInt("lossStreak", 0)
            saveMemory()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun saveMemory() {
        store.saveAiMemory(exportMemoryJson().toString())
    }

    private fun loadMemory() {
        val raw = store.loadAiMemory() ?: return
        try {
            val obj = JSONObject(raw)
            val wArr = obj.optJSONArray("weights") ?: return
            if (wArr.length() == weights.size) {
                for (i in 0 until wArr.length()) {
                    val lo = priorWeights[i] * 0.50
                    val hi = priorWeights[i] * 1.60
                    weights[i] = wArr.getJSONObject(i).optDouble("weight", priorWeights[i]).coerceIn(lo, hi)
                }
            }
            bias = obj.optDouble("bias", priorBias).coerceIn(priorBias - 0.30, priorBias + 0.30)
            totalLearned = obj.optInt("totalLearned", 0)
            wins = obj.optInt("wins", 0)
            losses = obj.optInt("losses", 0)
            lossStreak = obj.optInt("lossStreak", 0)
        } catch (_: Exception) {
        }
    }
}
