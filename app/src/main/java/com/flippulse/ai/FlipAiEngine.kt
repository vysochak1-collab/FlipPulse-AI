package com.flippulse.ai

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class ChartMarker(
    val candleIndex: Int,
    val direction: String,
    val price: Double
)

data class VolumeProfileData(
    val poc: Double = 0.0,
    val valPrice: Double = 0.0,
    val vahPrice: Double = 0.0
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

data class TradeAdvice(
    val code: String,     // HOLD | MOVE_BE | PARTIAL_50 | EXIT_NOW | TP2_HIT | SL_RISK
    val label: String,
    val reason: String
)

data class LimitVerdict(
    val verdict: String,  // WAIT | ENTER_NOW | CANCEL
    val reason: String,
    val distPct: Double,
    val remainingSec: Long
)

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
    val liqSafe: Boolean = true,
    val defensiveHalfRisk: Boolean = false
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
        put("defensiveHalfRisk", defensiveHalfRisk)
    }
}

data class FlipSignal(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val direction: String,
    val signalStage: String,      // ENTER | PREPARE | SCAN
    val prepareSide: String,      // LONG | SHORT | NONE
    val freshnessStatus: String,  // FRESH | PREPARE | LATE_CHASE | EXPIRED | DEAD | WAIT
    val isDeadCoin: Boolean,
    val aiScore: Int,
    val grade: String,
    val regime: String,
    val htfBias: String,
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
    val vpPoc: Double,
    val vpVal: Double,
    val vpVah: Double,
    val bidWallPrice: Double,
    val bidWallUsd: Double,
    val askWallPrice: Double,
    val askWallUsd: Double,
    val spreadPct: Double,
    val atrPct: Double,
    val dealsPerMin: Double,
    val closeTradeRatio: Double,
    val distanceToSweepPct: Double,
    val entryDriftPct: Double,
    val chaseRatio: Double,
    val signalAgeSec: Long,
    val oiDeltaPct: Double,
    val takerDeltaNorm: Double,
    val futSpotRatio: Double,
    val spotAvailable: Boolean,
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
        put("isDeadCoin", isDeadCoin)
        put("aiScore", aiScore)
        put("grade", grade)
        put("regime", regime)
        put("htfBias", htfBias)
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
        put("vpPoc", safe(vpPoc))
        put("vpVal", safe(vpVal))
        put("vpVah", safe(vpVah))
        put("bidWallPrice", safe(bidWallPrice))
        put("bidWallUsd", safe(bidWallUsd))
        put("askWallPrice", safe(askWallPrice))
        put("askWallUsd", safe(askWallUsd))
        put("spreadPct", safe(spreadPct))
        put("atrPct", safe(atrPct))
        put("dealsPerMin", safe(dealsPerMin))
        put("closeTradeRatio", safe(closeTradeRatio))
        put("distanceToSweepPct", safe(distanceToSweepPct))
        put("entryDriftPct", safe(entryDriftPct))
        put("chaseRatio", safe(chaseRatio))
        put("signalAgeSec", signalAgeSec)
        put("oiDeltaPct", safe(oiDeltaPct))
        put("takerDeltaNorm", safe(takerDeltaNorm))
        put("futSpotRatio", safe(futSpotRatio))
        put("spotAvailable", spotAvailable)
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

class FlipAiEngine(
    private val store: SecureKeyStore,
    private val db: FlipDatabase
) {

    val featureNames = listOf(
        "Справжній закол пулу (EQH/EQL)",
        "Скидання OI Delta (Flush)",
        "Закриття/Ліквідації стрічки (O=2)",
        "Поглинання тейкерів (CVD)",
        "Реальна стінка L2 (50 рівнів)",
        "Volume Profile (VAH/VAL/POC)",
        "Старший ТФ 1h (HTF контекст)",
        "Відхилення VWAP Z-Score",
        "Futures/Spot Ratio (без імітації)",
        "Перекіс Funding Rate",
        "Анти-Тренд Kaufman ER",
        "Виснаження RSI(14)",
        "Якість закриття CLV + CHoCH",
        "Жива волатильність та швидкість стрічки"
    )

    // Calibrated & 1,000-trade stress-tested 14-feature prior weights (v2.0.0)
    private val priorWeights = doubleArrayOf(
        1.20, 1.15, 0.75, 0.90, 0.75, 0.65, 0.65,
        0.50, 0.50, 0.35, 0.55, 0.35, 0.80, 0.45
    )
    private val priorSum = priorWeights.sum()
    private val priorBias = -4.65

    private var weights = priorWeights.copyOf()
    private var featureEma = DoubleArray(14) { 0.62 }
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
    private val prevBidWallBySymbol = ConcurrentHashMap<String, Double>()
    private val prevAskWallBySymbol = ConcurrentHashMap<String, Double>()
    val liquidityLevelsBySymbol = ConcurrentHashMap<String, LiquidityLevels>()
    private val coinConsecLosses = ConcurrentHashMap<String, Int>()
    private val coinQuarantineUntilMs = ConcurrentHashMap<String, Long>()
    @Volatile
    private var defensiveWinsNeeded: Int = 0

    fun isDefensiveMode(rolling7dPnlPct: Double = 0.0): Boolean =
        lossStreak >= 3 || defensiveWinsNeeded > 0 || rolling7dPnlPct <= -5.0

    fun retainSymbols(activeSymbols: Set<String>) {
        oiSamplesBySymbol.keys.retainAll(activeSymbols)
        oiHistoryBySymbol.keys.retainAll(activeSymbols)
        takerHistoryBySymbol.keys.retainAll(activeSymbols)
        prevBidWallBySymbol.keys.retainAll(activeSymbols)
        prevAskWallBySymbol.keys.retainAll(activeSymbols)
        liquidityLevelsBySymbol.keys.retainAll(activeSymbols)
        val now = System.currentTimeMillis()
        coinQuarantineUntilMs.entries.removeIf { it.value < now }
    }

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

    fun computeVolumeProfile(candles: List<Candle>, bins: Int = 20): VolumeProfileData {
        if (candles.size < 10) return VolumeProfileData()
        var lo = Double.POSITIVE_INFINITY
        var hi = Double.NEGATIVE_INFINITY
        for (c in candles) {
            if (c.low < lo) lo = c.low
            if (c.high > hi) hi = c.high
        }
        if (!lo.isFinite() || !hi.isFinite() || hi <= lo) return VolumeProfileData()
        val step = (hi - lo) / bins
        val hist = DoubleArray(bins)
        var totalVol = 0.0
        for (c in candles) {
            val tp = (c.high + c.low + c.close) / 3.0
            val idx = ((tp - lo) / step).toInt().coerceIn(0, bins - 1)
            hist[idx] += c.volume
            totalVol += c.volume
        }
        if (totalVol <= 0.0) return VolumeProfileData()
        var pocIdx = 0
        for (i in 1 until bins) {
            if (hist[i] > hist[pocIdx]) pocIdx = i
        }
        val poc = lo + (pocIdx + 0.5) * step
        var vaVol = hist[pocIdx]
        var lIdx = pocIdx
        var rIdx = pocIdx
        while (vaVol < totalVol * 0.70 && (lIdx > 0 || rIdx < bins - 1)) {
            val lv = if (lIdx > 0) hist[lIdx - 1] else -1.0
            val rv = if (rIdx < bins - 1) hist[rIdx + 1] else -1.0
            if (lv >= rv && lIdx > 0) {
                lIdx--
                vaVol += hist[lIdx]
            } else if (rIdx < bins - 1) {
                rIdx++
                vaVol += hist[rIdx]
            } else break
        }
        return VolumeProfileData(
            poc = poc,
            valPrice = lo + lIdx * step,
            vahPrice = lo + (rIdx + 1) * step
        )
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

        if (sig.isDeadCoin || sig.signalStage != "ENTER" || sig.entryPrice <= 0.0) {
            return sig.copy(
                livePrice = livePrice,
                distanceToSweepPct = distSweepPct,
                signalAgeSec = ageSec
            )
        }

        val isLong = sig.direction == "LONG"
        val driftPct = (abs(livePrice - sig.entryPrice) / sig.entryPrice) * 100.0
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
        takerFeePct: Double = 0.0,
        defensiveHalfRisk: Boolean = false
    ): PositionPlan {
        val deposit = depositUsdt.coerceAtLeast(10.0)
        val baseRiskPct = riskPerTradePct.coerceIn(0.25, 10.0)
        val rPct = if (defensiveHalfRisk) (baseRiskPct * 0.5).coerceAtLeast(0.25) else baseRiskPct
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
        val stopDistPct = if (rawStopPct < 0.05) 0.45 else rawStopPct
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
            liqSafe = liqSafe,
            defensiveHalfRisk = defensiveHalfRisk
        )
    }

    /**
     * Real-time AI Management Advisor for an active REAL trade that the user clicked "ВЗЯВ УГОДУ".
     */
    fun evaluateRealTrade(
        trade: JSONObject,
        livePrice: Double,
        sig: FlipSignal?,
        btcCtx: BtcContext
    ): TradeAdvice {
        val isLong = trade.optString("direction") == "LONG"
        val entry = trade.optDouble("entryPrice", 0.0)
        val sl = trade.optDouble("stopLoss", 0.0)
        val initSl = trade.optDouble("initialSl", sl)
        val tp1 = trade.optDouble("tp1", 0.0)
        val tp2 = trade.optDouble("tp2", 0.0)
        val beMoved = trade.optBoolean("beMoved", false)
        if (entry <= 0.0 || livePrice <= 0.0) return TradeAdvice("HOLD", "🟢 ТРИМАТИ", "Очікування котирувань...")

        val slDist = abs(entry - initSl).coerceAtLeast(entry * 0.001)
        val curR = (if (isLong) (livePrice - entry) else (entry - livePrice)) / slDist

        if ((isLong && livePrice >= tp2) || (!isLong && livePrice <= tp2)) {
            return TradeAdvice("TP2_HIT", "🎯 ЦІЛЬ TP2!", "Досягнуто TP2 (+${fmt(curR, 2)}R) — фіксуй прибуток!")
        }
        if ((isLong && livePrice <= sl) || (!isLong && livePrice >= sl)) {
            return TradeAdvice("SL_RISK", "🛑 СТОП-ЗОНА", "Ціна пробила рівень стопу — перевір позицію на MEXC!")
        }
        if (!beMoved && ((isLong && livePrice >= tp1) || (!isLong && livePrice <= tp1))) {
            return TradeAdvice("MOVE_BE", "⚡ ПЕРЕНЕСИ SL В 0", "Досягнуто TP1 (+${fmt(curR, 2)}R) — перенеси стоп у безубиток і зафіксуй 30-50%!")
        }

        // Check opposing real orderflow / reversal danger
        val btcAgainst = (isLong && btcCtx.bias == "BEAR_IMPULSE") || (!isLong && btcCtx.bias == "BULL_IMPULSE")
        val oppFlipSignal = sig != null && sig.signalStage == "ENTER" && sig.direction != "NEUTRAL" && sig.direction != trade.optString("direction")
        val heavyOppTaker = sig != null && ((isLong && sig.takerDeltaNorm < -0.45 && sig.oiDeltaPct > 0.12) || (!isLong && sig.takerDeltaNorm > 0.45 && sig.oiDeltaPct > 0.12))

        if (oppFlipSignal || (btcAgainst && curR < 0.25) || (heavyOppTaker && curR < 0.40)) {
            val why = when {
                oppFlipSignal -> "Зустрічний фліп-сигнал ШІ (${sig?.aiScore}%)!"
                btcAgainst -> "BTC полетів імпульсом проти угоди (${fmt(btcCtx.movePct5Bars, 2)}%)!"
                else -> "Агресивний потік тейкерів + ріст OI проти позиції!"
            }
            return TradeAdvice("EXIT_NOW", "🚨 ВИХОДЬ ЗАРАЗ", why)
        }

        if (curR >= 1.35 && sig != null && ((isLong && sig.takerDeltaNorm < -0.25) || (!isLong && sig.takerDeltaNorm > 0.25))) {
            return TradeAdvice("PARTIAL_50", "💰 ЗАФІКСУЙ 50%", "Угода в хорошому плюсі (+${fmt(curR, 2)}R), але зʼявився зустрічний потік — зніми половину!")
        }

        val wallNote = if (sig != null && ((isLong && sig.bidWallUsd > 30_000) || (!isLong && sig.askWallUsd > 30_000))) {
            "Стінка L2 тримає"
        } else "Структура ціла"
        return TradeAdvice("HOLD", "🟢 ТРИМАТИ", "$wallNote · Поточний хід: ${if (curR >= 0) "+" else ""}${fmt(curR, 2)}R")
    }

    /**
     * Real-time State Machine for a user's watched limit order ("ОЧІКУЮ / ПОСТАВИВ ЛІМІТКУ").
     * Eliminates forgotten infinite limit orders by screaming CANCEL when setup breaks or runs away!
     */
    fun evaluateWatchingLimit(
        watch: JSONObject,
        livePrice: Double,
        sig: FlipSignal?,
        btcCtx: BtcContext,
        nowMs: Long
    ): LimitVerdict {
        val isLong = watch.optString("direction") == "LONG"
        val limitP = watch.optDouble("limitPrice", 0.0)
        val sl = watch.optDouble("stopLoss", 0.0)
        val tp1 = watch.optDouble("tp1", 0.0)
        val expiresAt = watch.optLong("expiresAt", nowMs + 1_200_000L)
        val remainingSec = ((expiresAt - nowMs) / 1000L).coerceAtLeast(0L)
        val initWall = watch.optDouble("initWallUsd", 0.0)
        val curWall = if (sig != null) (if (isLong) sig.bidWallUsd else sig.askWallUsd) else initWall
        val distPct = if (livePrice > 0.0 && limitP > 0.0) (abs(livePrice - limitP) / livePrice) * 100.0 else 0.0

        if (remainingSec <= 0L) {
            return LimitVerdict("CANCEL", "Вийшов час очікування (TTL) — знімай стару лімітку!", distPct, 0L)
        }
        if (livePrice <= 0.0 || limitP <= 0.0) {
            return LimitVerdict("WAIT", "Очікування живого тіку MEXC...", distPct, remainingSec)
        }
        if ((isLong && livePrice <= sl) || (!isLong && livePrice >= sl)) {
            return LimitVerdict("CANCEL", "Ціна пробила рівень стопу ($sl) — структуру зламано, ЗНІМАЙ!", distPct, remainingSec)
        }
        // Track closest distance ever reached toward the limit order
        val prevMinDist = watch.optDouble("minDistPct", 999.0)
        val newMinDist = min(prevMinDist, distPct)
        watch.put("minDistPct", newMinDist)
        val initPrice = watch.optDouble("initPrice", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: livePrice

        val moveToTp1 = abs(tp1 - limitP).coerceAtLeast(limitP * 0.001)
        // Only "ran away" if:
        // (a) price FIRST approached within <= 0.25% of the limit and then bounced >= 55% to TP1 without filling, OR
        // (b) price moved >= 55% of moveToTp1 FURTHER away than its starting anchor when the limit was placed!
        val bouncedAfterApproach = (newMinDist <= 0.25) &&
            (((if (isLong) (livePrice - limitP) else (limitP - livePrice)) / moveToTp1) >= 0.55)
        val startAnchor = if (isLong) max(initPrice, limitP) else min(initPrice, limitP)
        val driftedFartherFrac = (if (isLong) (livePrice - startAnchor) else (startAnchor - livePrice)) / moveToTp1
        if (bouncedAfterApproach || driftedFartherFrac >= 0.55) {
            val pctShown = ((if (bouncedAfterApproach) ((if (isLong) (livePrice - limitP) else (limitP - livePrice)) / moveToTp1) else driftedFartherFrac) * 100.0).toInt()
            return LimitVerdict("CANCEL", "Ціна втекла на $pctShown% до TP1 без заповнення — ЗНІМАЙ лімітку!", distPct, remainingSec)
        }
        if (initWall >= 30_000.0 && curWall > 0.0 && curWall < initWall * 0.45) {
            return LimitVerdict("CANCEL", "Стінку ліквідності в стакані прибрали (спуфінг) — ЗНІМАЙ!", distPct, remainingSec)
        }
        val btcAgainst = (isLong && btcCtx.bias == "BEAR_IMPULSE") || (!isLong && btcCtx.bias == "BULL_IMPULSE")
        if (btcAgainst) {
            return LimitVerdict("CANCEL", "BTC пішов імпульсом проти твоєї лімітки — ЗНІМАЙ!", distPct, remainingSec)
        }
        if (sig != null && sig.isDeadCoin) {
            return LimitVerdict("CANCEL", "Монета стала мертвою (низька волатильність/спред) — ЗНІМАЙ!", distPct, remainingSec)
        }
        if (sig != null && sig.oiDeltaPct > 0.18) {
            return LimitVerdict("CANCEL", "OI різко росте проти фліпу (+${fmt(sig.oiDeltaPct, 2)}%) — ЗНІМАЙ!", distPct, remainingSec)
        }

        val inEntryZone = distPct <= 0.12 || (isLong && livePrice <= limitP) || (!isLong && livePrice >= limitP)
        val confirmedFlip = sig != null && sig.signalStage == "ENTER" && sig.direction == watch.optString("direction") && sig.freshnessStatus == "FRESH"
        if (confirmedFlip || inEntryZone) {
            val why = if (confirmedFlip) {
                "ШІ підтвердив вхід (${sig?.aiScore}%) + ліквідність тримає — ЗАХОДЬ!"
            } else {
                "Ціна зайшла в зону лімітки (${fmt(distPct, 2)}%) — перевір виконання!"
            }
            return LimitVerdict("ENTER_NOW", why, distPct, remainingSec)
        }

        val mins = remainingSec / 60L
        return LimitVerdict("WAIT", "Чекай — до лімітки ${fmt(distPct, 2)}% (залишилось ${mins}хв)", distPct, remainingSec)
    }

    fun analyze(
        snapshot: MarketSnapshot,
        rrTarget: Double,
        btcCtx: BtcContext = BtcContext(),
        btcCorrEnabled: Boolean = true,
        btcExemptCsv: String = "HYPE_USDT",
        minAiScore: Int = 74,
        maxEntryDriftPct: Double = 0.25,
        maxChaseRatio: Double = 0.42,
        depositUsdt: Double = 500.0,
        riskPerTradePct: Double = 2.0,
        maxSafeLeverage: Int = 20,
        maxMarginSharePct: Double = 25.0,
        zeroFeeOnlyFilter: Boolean = false,
        minAtrPct: Double = 0.16,
        maxSpreadPct: Double = 0.085,
        fundingGuardEnabled: Boolean = true,
        weekendGuardEnabled: Boolean = true,
        maxAtrPct: Double = 1.80,
        toxicQuarantineEnabled: Boolean = true,
        defensiveRiskEnabled: Boolean = true,
        rolling7dPnlPct: Double = 0.0,
        intradaySessionGuardEnabled: Boolean = true
    ): FlipSignal {
        val candles = snapshot.candles
        val n = candles.size
        val feeLabel = if (snapshot.isZeroFee) {
            "0% FEE"
        } else {
            "FEE ${fmt(snapshot.makerFeePct, 2)}/${fmt(snapshot.takerFeePct, 2)}%"
        }

        if (n < 25) {
            return emptySignal(snapshot, feeLabel, "NEUTRAL", "WAIT", false, listOf("Недостатньо свічок ($n/25)"))
        }

        val last = candles[n - 1]
        val prev = candles[n - 2]

        // 1. Pre-Spike Baseline ATR + Real Volatility %
        var atrBaseSum = 0.0
        val baseStart = (n - 15).coerceAtLeast(1)
        val baseCount = ((n - 1) - baseStart).coerceAtLeast(1)
        for (i in baseStart until (n - 1)) {
            val c = candles[i]
            val p = candles[i - 1]
            atrBaseSum += max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
        }
        val atrBase = (atrBaseSum / baseCount).coerceAtLeast(last.close * 0.0001)
        val atrPct = (atrBase / last.close) * 100.0

        var r10Hi = Double.NEGATIVE_INFINITY
        var r10Lo = Double.POSITIVE_INFINITY
        for (i in (n - 10) until n) {
            if (candles[i].high > r10Hi) r10Hi = candles[i].high
            if (candles[i].low < r10Lo) r10Lo = candles[i].low
        }
        val range10Pct = ((r10Hi - r10Lo) / last.close) * 100.0

        // Log real telemetry to SQLite warehouse (builds persistent OI & L2 wall history!)
        try {
            db.logTelemetry(
                symbol = snapshot.symbol,
                tsMs = snapshot.fetchedAtMs,
                lastPrice = snapshot.lastPrice,
                openInterest = snapshot.openInterest,
                bidWallUsd = snapshot.maxBidWallUsd,
                askWallUsd = snapshot.maxAskWallUsd,
                spreadPct = snapshot.spreadPct,
                closeRatio = snapshot.closeTradeRatio,
                atrPct = atrPct
            )
        } catch (_: Exception) {
        }

        // 2. UTC 8-Hour Funding-Reset Window (00:00/08:00/16:00 UTC +/- 4 min) & Weekend Thin-Book Guard
        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = snapshot.fetchedAtMs }
        val utcHour = utcCal.get(Calendar.HOUR_OF_DAY)
        val utcMin = utcCal.get(Calendar.MINUTE)
        val utcDow = utcCal.get(Calendar.DAY_OF_WEEK)
        val isWeekend = (utcDow == Calendar.SATURDAY || utcDow == Calendar.SUNDAY)
        val inFundingWindow = fundingGuardEnabled && (
            ((utcHour == 0 || utcHour == 8 || utcHour == 16) && utcMin <= 4) ||
                ((utcHour == 23 || utcHour == 7 || utcHour == 15) && utcMin >= 56)
            )

        // REAL DEAD-COIN DETECTOR (tightened on thin-book weekends!)
        val effMinAtr = if (weekendGuardEnabled && isWeekend) (minAtrPct + 0.06) else minAtrPct
        val effMaxSpread = if (weekendGuardEnabled && isWeekend) (maxSpreadPct - 0.02).coerceAtLeast(0.04) else maxSpreadPct
        val deadReasons = mutableListOf<String>()
        if (atrPct < effMinAtr) deadReasons.add("мертвий ATR ${fmt(atrPct, 2)}% (< ${fmt(effMinAtr, 2)}%)")
        if (range10Pct < effMinAtr * 2.0) deadReasons.add("рух за 10 свічок лише ${fmt(range10Pct, 2)}%")
        if (snapshot.spreadPct > effMaxSpread) deadReasons.add("широкий спред ${fmt(snapshot.spreadPct, 3)}%")
        if (snapshot.dealsPerMin in 0.01..5.5) deadReasons.add("мертва стрічка (${fmt(snapshot.dealsPerMin, 1)} угод/хв)")
        val isDeadCoin = deadReasons.isNotEmpty()

        // 3. Real Volume Profile (POC / VAL / VAH) from real MEXC candles
        val vp = computeVolumeProfile(candles.subList((n - 60).coerceAtLeast(0), n - 1), bins = 20)

        // 4. EMA(20) & EMA(34) Macro-Slope
        val ema20 = computeEmaSeries(candles, 20)
        val ema34 = computeEmaSeries(candles, 34)
        val ema20Now = ema20[n - 1]
        val ema34Now = ema34[n - 1]
        val slopeRefIdx = (n - 9).coerceAtLeast(0)
        val ema20SlopeAtr = (ema20Now - ema20[slopeRefIdx]) / atrBase

        // 5. Real Multi-Touch Liquidity Pools (20-bar Swing + Equal Highs/Lows)
        var swingHigh = Double.NEGATIVE_INFINITY
        var swingLow = Double.POSITIVE_INFINITY
        for (i in (n - 22) until (n - 2)) {
            if (candles[i].high > swingHigh) swingHigh = candles[i].high
            if (candles[i].low < swingLow) swingLow = candles[i].low
        }
        var eqLowTouches = 0
        var eqHighTouches = 0
        for (i in (n - 24).coerceAtLeast(0) until (n - 2)) {
            if (abs(candles[i].low - swingLow) <= atrBase * 0.28) eqLowTouches++
            if (abs(candles[i].high - swingHigh) <= atrBase * 0.28) eqHighTouches++
        }

        liquidityLevelsBySymbol[snapshot.symbol] = LiquidityLevels(
            swingHigh = swingHigh,
            swingLow = swingLow,
            atr = atrBase,
            updatedAtMs = snapshot.fetchedAtMs
        )

        // 6. VWAP + Z-Score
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
        for (i in vwapStart until n) {
            val d = candles[i].close - vwap
            sqDiff += d * d
        }
        val stdDev = sqrt(sqDiff / max(1, n - vwapStart)).coerceAtLeast(atrBase * 0.4)
        val vwapZ = (last.close - vwap) / stdDev

        // 7. RSI(14) & Kaufman ER(10)
        var gains = 0.0
        var lossSum = 0.0
        for (i in (n - 14) until n) {
            val diff = candles[i].close - candles[i - 1].close
            if (diff > 0) gains += diff else lossSum += abs(diff)
        }
        val rs = if (lossSum == 0.0) 100.0 else (gains / 14.0) / (lossSum / 14.0)
        val rsi = 100.0 - (100.0 / (1.0 + rs))

        val erLen = 10
        val netMove = abs(candles[n - 1].close - candles[n - 1 - erLen].close)
        var pathLen = 0.0
        for (i in (n - erLen) until n) pathLen += abs(candles[i].close - candles[i - 1].close)
        val kaufmanEr = if (pathLen > 0.0) (netMove / pathLen).coerceIn(0.0, 1.0) else 0.5

        // 8. Real Time-Windowed OI Delta (seeded from SQLite so it survives restarts!)
        val nowMs = snapshot.fetchedAtMs
        val targetLookback = intervalLookbackMs(snapshot.timeframe)
        val samples = oiSamplesBySymbol.getOrPut(snapshot.symbol) {
            db.loadRecentOiSamples(snapshot.symbol, 60)
        }
        synchronized(samples) {
            if (snapshot.openInterest > 0.0) {
                samples.add(nowMs to snapshot.openInterest)
            }
            while (samples.size > 160 || (samples.size > 2 && nowMs - samples.first().first > targetLookback * 4)) {
                samples.removeAt(0)
            }
        }
        val refSample = synchronized(samples) {
            samples.lastOrNull { nowMs - it.first >= targetLookback } ?: samples.firstOrNull()
        }
        val refOi = refSample?.second ?: snapshot.openInterest
        val oiDeltaPct = if (refOi > 0.0 && snapshot.openInterest > 0.0) ((snapshot.openInterest - refOi) / refOi) * 100.0 else 0.0

        val oiHist = oiHistoryBySymbol.getOrPut(snapshot.symbol) { mutableListOf() }
        synchronized(oiHist) {
            oiHist.add(oiDeltaPct)
            if (oiHist.size > 60) oiHist.removeAt(0)
        }

        // 9. Real Taker Flow Delta
        val totalTaker = snapshot.takerBuyVol + snapshot.takerSellVol
        val takerDeltaNorm = if (totalTaker > 0.0) ((snapshot.takerBuyVol - snapshot.takerSellVol) / totalTaker).coerceIn(-1.0, 1.0) else 0.0
        val takerHist = takerHistoryBySymbol.getOrPut(snapshot.symbol) { mutableListOf() }
        synchronized(takerHist) {
            takerHist.add(takerDeltaNorm)
            if (takerHist.size > 60) takerHist.removeAt(0)
        }

        // 10. Real L2 Wall Persistence Tracker (catches spoofed/pulled walls!)
        val prevBidWall = prevBidWallBySymbol[snapshot.symbol] ?: snapshot.maxBidWallUsd
        val prevAskWall = prevAskWallBySymbol[snapshot.symbol] ?: snapshot.maxAskWallUsd
        prevBidWallBySymbol[snapshot.symbol] = snapshot.maxBidWallUsd
        prevAskWallBySymbol[snapshot.symbol] = snapshot.maxAskWallUsd

        // 11. Sweep Geometry + Anti-Trap Guards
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

        val dualSweep = last.low < swingLow && last.high > swingHigh
        val volExplosion = rangeLast > atrBase * 3.8
        val longCatalyst = sweptLow || (vwapZ <= -1.9 && lowerWick / rangeLast >= 0.48 && volSpike >= 1.65)
        val shortCatalyst = sweptHigh || (vwapZ >= 1.9 && upperWick / rangeLast >= 0.48 && volSpike >= 1.65)

        val direction: String
        val helicopterBlock: Boolean
        when {
            isDeadCoin -> {
                direction = "NEUTRAL"
                helicopterBlock = false
            }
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

        // FIX v2.0.4: Detect delayed/stale reclaim (when neither last nor prev bar wicked the level, or reclaim is >= 3 bars old)
        val swept3Ago = (n >= 5) && (
            (isLong && candles[n - 3].low < swingLow && last.close > swingLow + atrBase * 0.45) ||
                (isShort && candles[n - 3].high > swingHigh && last.close < swingHigh - atrBase * 0.45)
            )
        val lateReclaimBlock = intradaySessionGuardEnabled && (direction != "NEUTRAL") && swept3Ago

        val wallPulled = (isLong && prevBidWall >= 30_000.0 && snapshot.maxBidWallUsd < prevBidWall * 0.45) ||
            (isShort && prevAskWall >= 30_000.0 && snapshot.maxAskWallUsd < prevAskWall * 0.45)
        val weakReclaimBlock = (isLong && clv < 0.46) || (isShort && clv > 0.54)
        val spoofWallBlock = wallPulled || (direction != "NEUTRAL" && oiDeltaPct > 0.04 && (
            (isLong && takerDeltaNorm < -0.15) || (isShort && takerDeltaNorm > 0.15) || oiDeltaPct > 0.08
            ))
        val bleedBlock = (isLong && ema20Now < ema34Now && ema20SlopeAtr < -0.45 && oiDeltaPct > -0.35) ||
            (isShort && ema20Now > ema34Now && ema20SlopeAtr > 0.45 && oiDeltaPct > -0.35)
        val htfBias = snapshot.htfContext.bias
        val htfBlock = (isLong && htfBias == "STRONG_DOWN" && oiDeltaPct > -0.35) ||
            (isShort && htfBias == "STRONG_UP" && oiDeltaPct > -0.35)

        // 12. 14 Real Non-Imitated Feature Scores
        val eqBonus = if ((isLong && eqLowTouches >= 2) || (isShort && eqHighTouches >= 2)) 0.15 else 0.0
        val f0Sweep = when {
            isLong -> ((if (sweptLow) 0.62 else 0.18) + (lowerWick / rangeLast).coerceAtMost(0.50) * 0.42 + (volSpike - 1.0).coerceIn(0.0, 1.4) * 0.14 + eqBonus).coerceIn(0.0, 1.0)
            isShort -> ((if (sweptHigh) 0.62 else 0.18) + (upperWick / rangeLast).coerceAtMost(0.50) * 0.42 + (volSpike - 1.0).coerceIn(0.0, 1.4) * 0.14 + eqBonus).coerceIn(0.0, 1.0)
            else -> 0.10
        }
        val f1OiFlush = when {
            oiDeltaPct <= -0.15 -> 1.0
            oiDeltaPct < 0.0 -> (0.58 + abs(oiDeltaPct) * 2.8).coerceAtMost(0.95)
            oiDeltaPct < 0.04 -> 0.35
            else -> (0.10 - oiDeltaPct * 1.5).coerceIn(0.0, 0.10)
        }
        val f2CloseBurst = ((snapshot.closeTradeRatio - 0.20) / 0.55).coerceIn(0.10, 1.0)
        val f3Absorption = when {
            isLong -> {
                val pa = if (takerDeltaNorm < -0.10 && lowerWick > bodyLast && oiDeltaPct <= 0.0) 0.90 else 0.0
                val ab = if (takerDeltaNorm > 0.12 && last.close > last.open) 0.82 else 0.0
                max(pa, ab).coerceAtLeast(if (volSpike > 1.7 && lowerWick / rangeLast > 0.42 && clv >= 0.52) 0.65 else 0.20)
            }
            isShort -> {
                val pa = if (takerDeltaNorm > 0.10 && upperWick > bodyLast && oiDeltaPct <= 0.0) 0.90 else 0.0
                val ab = if (takerDeltaNorm < -0.12 && last.close < last.open) 0.82 else 0.0
                max(pa, ab).coerceAtLeast(if (volSpike > 1.7 && upperWick / rangeLast > 0.42 && clv <= 0.48) 0.65 else 0.20)
            }
            else -> 0.15
        }
        val rawOb = when {
            isLong -> ((snapshot.orderbookImbalance + 1.0) / 2.0).coerceIn(0.0, 1.0)
            isShort -> ((-snapshot.orderbookImbalance + 1.0) / 2.0).coerceIn(0.0, 1.0)
            else -> 0.5
        }
        val realWallHolding = (isLong && snapshot.maxBidWallUsd >= 35_000.0 && !wallPulled) ||
            (isShort && snapshot.maxAskWallUsd >= 35_000.0 && !wallPulled)
        val f4L2Wall = if (oiDeltaPct <= 0.0) (rawOb + if (realWallHolding) 0.20 else 0.0).coerceIn(0.0, 1.0) else min(rawOb, 0.40)

        val f5VolProfile = when {
            isLong && vp.valPrice > 0.0 && last.low < vp.valPrice && last.close >= vp.valPrice -> 0.92
            isShort && vp.vahPrice > 0.0 && last.high > vp.vahPrice && last.close <= vp.vahPrice -> 0.92
            (isLong && vp.poc > 0.0 && last.close < vp.poc) || (isShort && vp.poc > 0.0 && last.close > vp.poc) -> 0.60
            else -> 0.30
        }
        val f6Htf = when {
            (isLong && (htfBias == "UP" || htfBias == "STRONG_UP")) || (isShort && (htfBias == "DOWN" || htfBias == "STRONG_DOWN")) -> 0.90
            htfBias == "NEUTRAL" -> 0.62
            else -> 0.20
        }
        val f7Vwap = when {
            isLong -> ((-vwapZ) / 2.3).coerceIn(0.0, 1.0)
            isShort -> ((vwapZ) / 2.3).coerceIn(0.0, 1.0)
            else -> 0.10
        }
        val f8FutSpot = if (snapshot.spotAvailable) ((snapshot.futuresSpotRatio - 2.0) / 10.0).coerceIn(0.15, 1.0) else 0.45
        val fundingPct = snapshot.fundingRate * 100.0
        val f9Funding = when {
            isLong -> (0.5 - fundingPct * 12.0).coerceIn(0.1, 1.0)
            isShort -> (0.5 + fundingPct * 12.0).coerceIn(0.1, 1.0)
            else -> 0.5
        }
        val f10Er = (1.0 - kaufmanEr).coerceIn(0.0, 1.0)
        val f11Rsi = when {
            isLong -> ((55.0 - rsi) / 35.0).coerceIn(0.0, 1.0)
            isShort -> ((rsi - 45.0) / 35.0).coerceIn(0.0, 1.0)
            else -> 0.20
        }
        val f12Choch = when {
            isLong && last.close > swingLow && clv >= 0.55 -> 0.92
            isShort && last.close < swingHigh && clv <= 0.45 -> 0.92
            (isLong && last.close > last.open) || (isShort && last.close < last.open) -> 0.58
            else -> 0.20
        }
        val f13Activity = ((atrPct / 0.85).coerceAtMost(1.0) * 0.6 + (snapshot.dealsPerMin / 40.0).coerceAtMost(1.0) * 0.4).coerceIn(0.2, 1.0)

        val features = doubleArrayOf(
            f0Sweep, f1OiFlush, f2CloseBurst, f3Absorption, f4L2Wall, f5VolProfile, f6Htf,
            f7Vwap, f8FutSpot, f9Funding, f10Er, f11Rsi, f12Choch, f13Activity
        )

        var logit = bias
        for (i in features.indices) logit += features[i] * weights[i]

        // Pre-Flip Approach detection (only on LIVE non-dead coins!)
        val approachBand = max(atrBase * 0.65, snapshot.lastPrice * 0.0020)
        val distToLow = snapshot.lastPrice - swingLow
        val distToHigh = swingHigh - snapshot.lastPrice
        val approachingLow = !isDeadCoin && distToLow <= approachBand && distToLow >= -atrBase * 0.8
        val approachingHigh = !isDeadCoin && distToHigh <= approachBand && distToHigh >= -atrBase * 0.8
        val prepareSide = when {
            approachingLow && (!approachingHigh || abs(distToLow) <= abs(distToHigh)) -> "LONG"
            approachingHigh -> "SHORT"
            else -> "NONE"
        }

        val effectiveDirForBtc = if (direction != "NEUTRAL") direction else prepareSide
        val exemptSet = btcExemptCsv.split(",").map { it.trim().uppercase(Locale.US) }.filter { it.isNotEmpty() }.toSet()
        val symUpper = snapshot.symbol.uppercase(Locale.US)
        val btcFresh = btcCtx.updatedAtMs > 0L && (nowMs - btcCtx.updatedAtMs) < 120_000L

        var btcBlocked = false
        val btcCorrStatus = when {
            !btcCorrEnabled -> "OFF"
            symUpper == "BTC_USDT" -> "SELF"
            symUpper in exemptSet -> "EXEMPT"
            !btcFresh || effectiveDirForBtc == "NONE" -> "OK"
            effectiveDirForBtc == "LONG" && btcCtx.bias == "BEAR_IMPULSE" -> {
                logit -= 1.55; btcBlocked = true; "BLOCKED"
            }
            effectiveDirForBtc == "SHORT" && btcCtx.bias == "BULL_IMPULSE" -> {
                logit -= 1.55; btcBlocked = true; "BLOCKED"
            }
            (effectiveDirForBtc == "LONG" && btcCtx.bias == "BULL_IMPULSE") ||
                (effectiveDirForBtc == "SHORT" && btcCtx.bias == "BEAR_IMPULSE") -> {
                logit += 0.25; "ALIGNED"
            }
            else -> "OK"
        }

        val majorSet = setOf("BTC_USDT", "ETH_USDT", "BNB_USDT", "TRX_USDT")
        val minSlPct = if (symUpper in majorSet) 0.0045 else 0.0060
        val hasActionableSide = !isDeadCoin && ((direction != "NEUTRAL") || (prepareSide != "NONE"))
        val refSideLong = if (direction != "NEUTRAL") isLong else (prepareSide == "LONG")
        val nearestSwing = if (abs(snapshot.lastPrice - swingLow) <= abs(swingHigh - snapshot.lastPrice)) swingLow else swingHigh
        val sweepLevel = if (hasActionableSide) (if (refSideLong) swingLow else swingHigh) else nearestSwing
        val distToSweepPct = if (snapshot.lastPrice > 0.0) (abs(snapshot.lastPrice - sweepLevel) / snapshot.lastPrice) * 100.0 else 0.0

        val calcEntry = when {
            isLong -> snapshot.lastPrice * (1.0 - 0.0002)
            isShort -> snapshot.lastPrice * (1.0 + 0.0002)
            prepareSide == "LONG" -> swingLow * 1.0002
            prepareSide == "SHORT" -> swingHigh * 0.9998
            else -> 0.0
        }
        val rawSlDist = when {
            isLong -> max(calcEntry - min(last.low, prev.low) + atrBase * 0.35, atrBase * 1.20)
            isShort -> max(max(last.high, prev.high) - calcEntry + atrBase * 0.35, atrBase * 1.20)
            hasActionableSide -> atrBase * 1.20
            else -> 0.0
        }
        val slDist = if (hasActionableSide && calcEntry > 0.0) rawSlDist.coerceIn(calcEntry * minSlPct, calcEntry * 0.030) else 0.0
        val stopLossRaw = if (hasActionableSide) (if (refSideLong) calcEntry - slDist else calcEntry + slDist) else 0.0

        // FIX v2.0.2: Range-Anchored Structural TP2 (never sets fantasy TP2 far outside the opposite liquidity pool!)
        var poorRrBlock = false
        val tp1Raw: Double
        val tp2Raw: Double
        if (hasActionableSide && calcEntry > 0.0 && slDist > 0.0) {
            val oppEdge = if (refSideLong) swingHigh else swingLow
            val oppDist = if (refSideLong) (oppEdge - calcEntry) else (calcEntry - oppEdge)
            val maxRealisticDist = max(oppDist + atrBase * 0.15, slDist * 1.10)
            val effTp2Dist = min(slDist * rrTarget, maxRealisticDist)
            if (direction != "NEUTRAL" && oppDist < slDist * 1.15) {
                poorRrBlock = true
            }
            tp2Raw = if (refSideLong) calcEntry + effTp2Dist else calcEntry - effTp2Dist
            tp1Raw = if (refSideLong) calcEntry + effTp2Dist * 0.55 else calcEntry - effTp2Dist * 0.55
        } else {
            tp1Raw = 0.0
            tp2Raw = 0.0
        }
        val expectedMovePct = if (hasActionableSide && calcEntry > 0.0) (abs(tp2Raw - calcEntry) / calcEntry) * 100.0 else 0.0

        val rtFeePct = snapshot.makerFeePct + snapshot.takerFeePct
        val feeBlock = (zeroFeeOnlyFilter && !snapshot.isZeroFee) || (rtFeePct > 0.0001 && expectedMovePct > 0.0 && expectedMovePct < rtFeePct * 5.0)
        val trendRun = (kaufmanEr > 0.62) || (kaufmanEr > 0.52 && oiDeltaPct > 0.06)

        val quarantineUntil = coinQuarantineUntilMs[symUpper] ?: 0L
        val coinQuarantined = toxicQuarantineEnabled && nowMs < quarantineUntil
        val volStormBlock = atrPct > maxAtrPct.coerceIn(0.80, 5.0)

        val regime = when {
            isDeadCoin -> "DEAD_COIN"
            lateReclaimBlock -> { logit -= 1.85; "LATE_RECLAIM_BLOCK" }
            coinQuarantined -> { logit -= 2.40; "COIN_QUARANTINE" }
            volStormBlock -> { logit -= 2.30; "VOL_STORM_BLOCK" }
            inFundingWindow -> { logit -= 2.20; "FUNDING_WINDOW" }
            feeBlock -> { logit -= 2.20; "FEE_BLOCK" }
            poorRrBlock -> { logit -= 2.00; "POOR_RR_BLOCK" }
            helicopterBlock -> { logit -= 2.20; "HELICOPTER_BLOCK" }
            htfBlock -> { logit -= 2.00; "HTF_TREND_BLOCK" }
            bleedBlock -> { logit -= 2.00; "BLEED_BLOCK" }
            spoofWallBlock -> { logit -= 1.90; "SPOOF_WALL_BLOCK" }
            weakReclaimBlock -> { logit -= 1.50; "WEAK_RECLAIM" }
            btcBlocked -> "BTC_CORR_BLOCK"
            trendRun -> { logit -= 1.95; "TREND_BLOCK" }
            (sweptLow || sweptHigh) && f1OiFlush >= 0.58 && f5VolProfile >= 0.60 -> "REAL_LIQ_FLIP"
            kaufmanEr <= 0.48 -> "CHOP_FLIP"
            else -> "NEUTRAL"
        }

        val prob = 1.0 / (1.0 + exp(-logit))
        val aiScore = when {
            isDeadCoin -> 10
            direction == "NEUTRAL" -> (prob * 48.0).toInt().coerceIn(5, 46)
            else -> (prob * 100.0).toInt().coerceIn(1, 99)
        }

        val isHardBlocked = regime in setOf(
            "DEAD_COIN", "LATE_RECLAIM_BLOCK", "COIN_QUARANTINE", "VOL_STORM_BLOCK", "FUNDING_WINDOW", "POOR_RR_BLOCK", "TREND_BLOCK", "BTC_CORR_BLOCK",
            "HELICOPTER_BLOCK", "BLEED_BLOCK", "HTF_TREND_BLOCK", "SPOOF_WALL_BLOCK", "WEAK_RECLAIM", "FEE_BLOCK"
        )
        val weekendBonusBar = if (weekendGuardEnabled && isWeekend) 5 else 0
        val sessionBonusBar = if (intradaySessionGuardEnabled && (utcHour < 6 || utcHour in 13..14)) 3 else 0
        val effectiveMinScore = (minAiScore + weekendBonusBar + sessionBonusBar + if (lossStreak >= 3) 4 else 0).coerceAtMost(86)
        val grade = when {
            direction == "NEUTRAL" || isHardBlocked -> "SKIP"
            aiScore >= 82 -> "A+"
            aiScore >= 74 -> "A"
            else -> "SKIP"
        }

        val movedTowardTp = if (isLong) (snapshot.lastPrice - sweepLevel) else (sweepLevel - snapshot.lastPrice)
        val totalToTp1 = abs(tp1Raw - sweepLevel).coerceAtLeast(snapshot.lastPrice * 0.001)
        val chaseRatio = if (direction != "NEUTRAL") (movedTowardTp / totalToTp1).coerceIn(-1.0, 2.0) else 0.0
        val entryDriftPct = if (calcEntry > 0.0) (abs(snapshot.lastPrice - calcEntry) / calcEntry) * 100.0 else 0.0

        val isConfirmedEnter = !isDeadCoin && direction != "NEUTRAL" && grade != "SKIP" && aiScore >= effectiveMinScore
        val prepareBlocked = isDeadCoin || lateReclaimBlock || coinQuarantined || volStormBlock || inFundingWindow || trendRun || btcBlocked || helicopterBlock || feeBlock ||
            (prepareSide == "LONG" && (ema20Now < ema34Now && ema20SlopeAtr < -0.45 || htfBias == "STRONG_DOWN")) ||
            (prepareSide == "SHORT" && (ema20Now > ema34Now && ema20SlopeAtr > 0.45 || htfBias == "STRONG_UP"))
        val isPrepareReady = !isConfirmedEnter && prepareSide != "NONE" && !prepareBlocked && kaufmanEr <= 0.60

        val signalStage = when {
            isConfirmedEnter -> "ENTER"
            isPrepareReady -> "PREPARE"
            else -> "SCAN"
        }
        val freshnessStatus = when {
            isDeadCoin -> "DEAD"
            isConfirmedEnter && (chaseRatio > maxChaseRatio || entryDriftPct > maxEntryDriftPct) -> "LATE_CHASE"
            isConfirmedEnter -> "FRESH"
            isPrepareReady -> "PREPARE"
            else -> "WAIT"
        }

        // ZERO fake levels on SCAN or DEAD_COIN!
        val showLevels = (signalStage == "ENTER" || signalStage == "PREPARE") && calcEntry > 0.0
        val outEntry = if (showLevels) calcEntry else 0.0
        val outSl = if (showLevels) stopLossRaw else 0.0
        val outTp1 = if (showLevels) tp1Raw else 0.0
        val outTp2 = if (showLevels) tp2Raw else 0.0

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
            takerFeePct = snapshot.takerFeePct,
            defensiveHalfRisk = defensiveRiskEnabled && isDefensiveMode(rolling7dPnlPct)
        )

        val reasons = mutableListOf<String>()
        if (isDeadCoin) {
            reasons.add("💀 МЕРТВА МОНЕТА: ${deadReasons.joinToString(", ")} — пропусти!")
        } else {
            if (freshnessStatus == "LATE_CHASE") reasons.add("⛔ ЦІНА ВТЕКЛА (${(chaseRatio * 100).toInt()}% до TP1) — не доганяй!")
            if (signalStage == "PREPARE") reasons.add("🟡 Підхід до реального пулу ${fmt(sweepLevel, 4)} (за ${fmt(distToSweepPct, 2)}%)")
            if (isLong && sweptLow) reasons.add("Закол лоу ${fmt(swingLow, 4)} (дотиків: $eqLowTouches, CLV ${(clv * 100).toInt()}%)")
            if (isShort && sweptHigh) reasons.add("Закол хаю ${fmt(swingHigh, 4)} (дотиків: $eqHighTouches, CLV ${(clv * 100).toInt()}%)")
            if (realWallHolding) {
                val wUsd = if (isLong) snapshot.maxBidWallUsd else snapshot.maxAskWallUsd
                val wP = if (isLong) snapshot.maxBidWallPrice else snapshot.maxAskWallPrice
                reasons.add("Реальна L2 стінка $${(wUsd / 1000.0).toInt()}k @ ${fmt(wP, 4)}")
            }
            if (f5VolProfile >= 0.9) reasons.add("Повернення в реальний Volume Profile (VAL/VAH)")
            if (oiDeltaPct < 0.0) reasons.add("OI Delta ${fmt(oiDeltaPct, 2)}% (скидання плечей)")
            if (snapshot.closeTradeRatio >= 0.55) reasons.add("Стрічка MEXC: ${(snapshot.closeTradeRatio * 100).toInt()}% угод на закриття/ліквідації")
            when (regime) {
                "LATE_RECLAIM_BLOCK" -> reasons.add("Запізнілий ретест (≥3 свічки після заколу) — не заходь навздогін!")
                "COIN_QUARANTINE" -> reasons.add("Карантин монети (6 год): 2 стопи поспіль на $symUpper — перечекай анлок/злив!")
                "VOL_STORM_BLOCK" -> reasons.add("Шторм волатильності: 5m ATR ${fmt(atrPct, 2)}% (> ${fmt(maxAtrPct, 2)}%) — каскад ліквідацій!")
                "FUNDING_WINDOW" -> reasons.add("Анти-Фандинг: вікно розрахунку фандингу (00/08/16 UTC ±4 хв) — пауза!")
                "POOR_RR_BLOCK" -> reasons.add("Тісний діапазон: до протилежної ліквідності < 1.15R — пропуск!")
                "FEE_BLOCK" -> reasons.add("Блок комісії: $feeLabel")
                "HELICOPTER_BLOCK" -> reasons.add("Анти-Вертоліт: двосторонній винос або >3.8 ATR")
                "HTF_TREND_BLOCK" -> reasons.add("Блок 1h ТФ: сильний старший тренд ($htfBias)")
                "BLEED_BLOCK" -> reasons.add("Анти-Злив: EMA20/34 проти фліпу")
                "SPOOF_WALL_BLOCK" -> reasons.add(if (wallPulled) "Анти-Спуфінг: стінку в стакані зняли!" else "Анти-Спуфінг: OI росте в бік пробою")
                "WEAK_RECLAIM" -> reasons.add("Слабке закриття свічки (ризик 2-го заколу)")
                "BTC_CORR_BLOCK" -> reasons.add("Блок BTC-кореляції (${btcCtx.bias})")
                "TREND_BLOCK" -> reasons.add("Блок тренду (Kaufman ER=${fmt(kaufmanEr, 2)})")
            }
        }
        if (reasons.isEmpty()) reasons.add("Ринок у балансі · ATR ${fmt(atrPct, 2)}% · HTF 1h: $htfBias")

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
                if ((c.low < sL || p.low < sL) && c.close >= sL && lw / r >= 0.35 && cClv >= 0.46) {
                    markers.add(ChartMarker(idx - visibleStart, "LONG", c.low))
                } else if ((c.high > sH || p.high > sH) && c.close <= sH && uw / r >= 0.35 && cClv <= 0.54) {
                    markers.add(ChartMarker(idx - visibleStart, "SHORT", c.high))
                }
            }
        }

        return FlipSignal(
            id = "${snapshot.symbol}_${snapshot.fetchedAtMs}",
            symbol = snapshot.symbol,
            timeframe = snapshot.timeframe,
            direction = direction,
            signalStage = signalStage,
            prepareSide = prepareSide,
            freshnessStatus = freshnessStatus,
            isDeadCoin = isDeadCoin,
            aiScore = aiScore,
            grade = grade,
            regime = regime,
            htfBias = htfBias,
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
            vpPoc = vp.poc,
            vpVal = vp.valPrice,
            vpVah = vp.vahPrice,
            bidWallPrice = snapshot.maxBidWallPrice,
            bidWallUsd = snapshot.maxBidWallUsd,
            askWallPrice = snapshot.maxAskWallPrice,
            askWallUsd = snapshot.maxAskWallUsd,
            spreadPct = snapshot.spreadPct,
            atrPct = atrPct,
            dealsPerMin = snapshot.dealsPerMin,
            closeTradeRatio = snapshot.closeTradeRatio,
            distanceToSweepPct = distToSweepPct,
            entryDriftPct = entryDriftPct,
            chaseRatio = chaseRatio,
            signalAgeSec = 0L,
            oiDeltaPct = oiDeltaPct,
            takerDeltaNorm = takerDeltaNorm,
            futSpotRatio = snapshot.futuresSpotRatio,
            spotAvailable = snapshot.spotAvailable,
            obImbalance = snapshot.orderbookImbalance,
            vwapZScore = vwapZ,
            kaufmanEr = kaufmanEr,
            fundingPct = fundingPct,
            absorptionScore = f3Absorption,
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

    private fun emptySignal(
        snapshot: MarketSnapshot,
        feeLabel: String,
        regime: String,
        fresh: String,
        dead: Boolean,
        reasons: List<String>
    ): FlipSignal = FlipSignal(
        id = "${snapshot.symbol}_${snapshot.fetchedAtMs}",
        symbol = snapshot.symbol,
        timeframe = snapshot.timeframe,
        direction = "NEUTRAL",
        signalStage = "SCAN",
        prepareSide = "NONE",
        freshnessStatus = fresh,
        isDeadCoin = dead,
        aiScore = 0,
        grade = "SKIP",
        regime = regime,
        htfBias = snapshot.htfContext.bias,
        btcCorrStatus = "OFF",
        livePrice = snapshot.lastPrice,
        entryPrice = 0.0,
        stopLoss = 0.0,
        takeProfit1 = 0.0,
        takeProfit2 = 0.0,
        expectedMovePct = 0.0,
        sweepLevel = snapshot.lastPrice,
        swingHigh = snapshot.lastPrice,
        swingLow = snapshot.lastPrice,
        vpPoc = 0.0,
        vpVal = 0.0,
        vpVah = 0.0,
        bidWallPrice = snapshot.maxBidWallPrice,
        bidWallUsd = snapshot.maxBidWallUsd,
        askWallPrice = snapshot.maxAskWallPrice,
        askWallUsd = snapshot.maxAskWallUsd,
        spreadPct = snapshot.spreadPct,
        atrPct = 0.0,
        dealsPerMin = snapshot.dealsPerMin,
        closeTradeRatio = snapshot.closeTradeRatio,
        distanceToSweepPct = 0.0,
        entryDriftPct = 0.0,
        chaseRatio = 0.0,
        signalAgeSec = 0L,
        oiDeltaPct = 0.0,
        takerDeltaNorm = 0.0,
        futSpotRatio = snapshot.futuresSpotRatio,
        spotAvailable = snapshot.spotAvailable,
        obImbalance = snapshot.orderbookImbalance,
        vwapZScore = 0.0,
        kaufmanEr = 0.5,
        fundingPct = snapshot.fundingRate * 100.0,
        absorptionScore = 0.0,
        reasons = reasons,
        features = DoubleArray(14) { 0.0 },
        chartMarkers = emptyList(),
        makerFeePct = snapshot.makerFeePct,
        takerFeePct = snapshot.takerFeePct,
        isZeroFee = snapshot.isZeroFee,
        feeLabel = feeLabel,
        timestampMs = snapshot.fetchedAtMs
    )

    @Synchronized
    fun learnFromOutcome(features: DoubleArray, isWin: Boolean, rMultiple: Double, symbol: String = "") {
        val symUp = symbol.trim().uppercase(Locale.US)
        if (isWin) {
            if (symUp.isNotEmpty()) coinConsecLosses[symUp] = 0
            if (defensiveWinsNeeded > 0) defensiveWinsNeeded--
        } else {
            if (symUp.isNotEmpty()) {
                val cnt = (coinConsecLosses[symUp] ?: 0) + 1
                if (cnt >= 2) {
                    coinQuarantineUntilMs[symUp] = System.currentTimeMillis() + 6L * 3_600_000L
                    coinConsecLosses[symUp] = 0
                } else {
                    coinConsecLosses[symUp] = cnt
                }
            }
            if (lossStreak + 1 >= 3) defensiveWinsNeeded = 2
        }
        if (features.size != weights.size) return
        lossStreak = if (isWin) 0 else (lossStreak + 1)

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
            weights[i] = (weights[i] + lr * grad).coerceIn(priorWeights[i] * 0.50, priorWeights[i] * 1.60)
        }
        val curSum = weights.sum()
        if (curSum > 0.0) {
            val scale = priorSum / curSum
            for (i in weights.indices) {
                weights[i] = (weights[i] * scale).coerceIn(priorWeights[i] * 0.50, priorWeights[i] * 1.60)
            }
        }
        bias = (bias + lr * 0.20 * err - ewc * (bias - priorBias)).coerceIn(priorBias - 0.30, priorBias + 0.30)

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
            put("version", "2.0")
            put("totalLearned", totalLearned)
            put("wins", wins)
            put("losses", losses)
            put("lossStreak", lossStreak)
            put("winrate", winrate)
            put("profitFactor", pf)
            put("grossProfitR", grossProfitR)
            put("grossLossR", grossLossR)
            put("defensiveWinsNeeded", defensiveWinsNeeded)
            val nowExp = System.currentTimeMillis()
            put("activeQuarantinedCount", coinQuarantineUntilMs.count { it.value > nowExp })
            put("defensiveActive", lossStreak >= 3 || defensiveWinsNeeded > 0)
            put("featureEma", JSONArray(featureEma.map { if (it.isFinite()) it else 0.62 }))
            val nowQ = System.currentTimeMillis()
            val qJson = JSONObject()
            for ((k, v) in coinQuarantineUntilMs) {
                if (v > nowQ) qJson.put(k, v)
            }
            put("coinQuarantineUntilMs", qJson)
            val cJson = JSONObject()
            for ((k, v) in coinConsecLosses) {
                if (v > 0) cJson.put(k, v)
            }
            put("coinConsecLosses", cJson)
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
                weights[i] = wArr.getJSONObject(i).getDouble("weight").coerceIn(priorWeights[i] * 0.50, priorWeights[i] * 1.60)
            }
            bias = obj.optDouble("bias", priorBias).coerceIn(priorBias - 0.30, priorBias + 0.30)
            totalLearned = obj.optInt("totalLearned", 0)
            wins = obj.optInt("wins", 0)
            losses = obj.optInt("losses", 0)
            lossStreak = obj.optInt("lossStreak", 0)
            grossProfitR = obj.optDouble("grossProfitR", grossProfitR).coerceAtLeast(0.0)
            grossLossR = obj.optDouble("grossLossR", grossLossR).coerceAtLeast(0.0)
            defensiveWinsNeeded = obj.optInt("defensiveWinsNeeded", 0).coerceIn(0, 4)
            coinQuarantineUntilMs.clear()
            val nowImp = System.currentTimeMillis()
            obj.optJSONObject("coinQuarantineUntilMs")?.let { qObj ->
                for (k in qObj.keys()) {
                    val expMs = qObj.optLong(k, 0L)
                    if (expMs > nowImp) coinQuarantineUntilMs[k.uppercase(Locale.US)] = expMs
                }
            }
            coinConsecLosses.clear()
            obj.optJSONObject("coinConsecLosses")?.let { cObj ->
                for (k in cObj.keys()) {
                    val cnt = cObj.optInt(k, 0)
                    if (cnt > 0) coinConsecLosses[k.uppercase(Locale.US)] = cnt
                }
            }
            obj.optJSONArray("featureEma")?.let { eArr ->
                if (eArr.length() == featureEma.size) {
                    for (i in 0 until eArr.length()) {
                        featureEma[i] = eArr.optDouble(i, 0.62).coerceIn(0.05, 0.98)
                    }
                }
            }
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
                    weights[i] = wArr.getJSONObject(i).optDouble("weight", priorWeights[i])
                        .coerceIn(priorWeights[i] * 0.50, priorWeights[i] * 1.60)
                }
                bias = obj.optDouble("bias", priorBias).coerceIn(priorBias - 0.30, priorBias + 0.30)
                totalLearned = obj.optInt("totalLearned", 0)
                wins = obj.optInt("wins", 0)
                losses = obj.optInt("losses", 0)
                lossStreak = obj.optInt("lossStreak", 0)
                grossProfitR = obj.optDouble("grossProfitR", 0.0).coerceAtLeast(0.0)
                grossLossR = obj.optDouble("grossLossR", 0.0).coerceAtLeast(0.0)
                defensiveWinsNeeded = obj.optInt("defensiveWinsNeeded", 0).coerceIn(0, 4)
            coinQuarantineUntilMs.clear()
            val nowImp = System.currentTimeMillis()
            obj.optJSONObject("coinQuarantineUntilMs")?.let { qObj ->
                for (k in qObj.keys()) {
                    val expMs = qObj.optLong(k, 0L)
                    if (expMs > nowImp) coinQuarantineUntilMs[k.uppercase(Locale.US)] = expMs
                }
            }
            coinConsecLosses.clear()
            obj.optJSONObject("coinConsecLosses")?.let { cObj ->
                for (k in cObj.keys()) {
                    val cnt = cObj.optInt(k, 0)
                    if (cnt > 0) coinConsecLosses[k.uppercase(Locale.US)] = cnt
                }
            }
                obj.optJSONArray("featureEma")?.let { eArr ->
                    if (eArr.length() == featureEma.size) {
                        for (i in 0 until eArr.length()) {
                            featureEma[i] = eArr.optDouble(i, 0.62).coerceIn(0.05, 0.98)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }
}
