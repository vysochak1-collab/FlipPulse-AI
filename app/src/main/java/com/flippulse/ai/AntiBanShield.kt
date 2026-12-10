package com.flippulse.ai

import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

data class ShieldDecision(
    val allowed: Boolean,
    val reason: String,
    val recommendedDelayMs: Long = 0L
)

class AntiBanShield {

    private val requestTimestamps = CopyOnWriteArrayList<Long>()
    private val orderTimestamps = CopyOnWriteArrayList<Long>()
    private val directionHistory = CopyOnWriteArrayList<Pair<Long, String>>()
    private val symbolLastTradeMs = ConcurrentHashMap<String, Long>()
    private val orderCreatedAtMs = ConcurrentHashMap<String, Long>()

    @Volatile
    var dailyPnlPct: Double = 0.0
    @Volatile
    var dailyKillTriggered: Boolean = false
    @Volatile
    var lastResetDay: Long = System.currentTimeMillis() / 86_400_000L

    private val maxReqPer10Sec = 18
    private val minOrderLifetimeMs = 8_000L

    private fun fmt(v: Double, dec: Int = 2): String =
        if (v.isFinite()) "%.${dec}f".format(Locale.US, v) else "0.00"

    @Synchronized
    fun acquirePublicSlot(): Boolean {
        pruneOldEntries()
        if (requestTimestamps.size >= maxReqPer10Sec) {
            return false
        }
        requestTimestamps.add(System.currentTimeMillis())
        return true
    }

    @Synchronized
    fun canPlaceOrder(
        symbol: String,
        expectedMovePct: Double,
        settings: JSONObject,
        isLiveApi: Boolean,
        direction: String = ""
    ): ShieldDecision {
        checkDailyReset()
        pruneOldEntries()

        val killLimit = settings.optDouble("dailyKillSwitchPct", 3.0)
        if (dailyKillTriggered || dailyPnlPct <= -killLimit) {
            dailyKillTriggered = true
            return ShieldDecision(
                false,
                "Kill-Switch активний: денна просадка ${fmt(dailyPnlPct, 2)}% (ліміт -${fmt(killLimit, 1)}%)"
            )
        }

        val maxPerHour = settings.optInt("maxOrdersPerHour", 6)
        if (orderTimestamps.size >= maxPerHour) {
            return ShieldDecision(
                false,
                "Анти-Бан ліміт: $maxPerHour ордерів/год досягнуто (захист від HFT-тригера)"
            )
        }

        // Same-direction correlation guard: max 2 trades in the same direction within 15 min
        if (direction == "LONG" || direction == "SHORT") {
            val cutoff15m = System.currentTimeMillis() - 900_000L
            val sameDirRecent = directionHistory.count { it.first >= cutoff15m && it.second == direction }
            if (sameDirRecent >= 2) {
                return ShieldDecision(
                    false,
                    "Анти-Кореляція: вже $sameDirRecent угоди $direction за 15 хв (захист від серії односторонніх стопів)"
                )
            }
        }

        val cooldownSec = settings.optInt("symbolCooldownSec", 300)
        val lastTrade = symbolLastTradeMs[symbol] ?: 0L
        val elapsedSec = (System.currentTimeMillis() - lastTrade) / 1000L
        if (lastTrade > 0L && elapsedSec < cooldownSec) {
            return ShieldDecision(
                false,
                "Кулдаун по $symbol: залишилось ${cooldownSec - elapsedSec}с"
            )
        }

        if (isLiveApi && settings.optBoolean("feeAwareGuard", true)) {
            val makerFee = settings.optDouble("apiMakerFeePct", 0.06)
            val takerFee = settings.optDouble("apiTakerFeePct", 0.08)
            val roundTripCostPct = makerFee + takerFee
            val minRequiredMovePct = roundTripCostPct * 2.2
            if (expectedMovePct < minRequiredMovePct) {
                return ShieldDecision(
                    false,
                    "Fee-Guard: ціль ${fmt(expectedMovePct, 2)}% замала для API-комісії MEXC (${fmt(roundTripCostPct, 2)}%)"
                )
            }
        }

        val jMin = settings.optInt("jitterMinMs", 900).coerceAtLeast(350)
        val jMax = settings.optInt("jitterMaxMs", 2400).coerceAtLeast(jMin + 200)
        val delay = Random.nextLong(jMin.toLong(), jMax.toLong())
        return ShieldDecision(true, "Anti-Ban Shield: OK (Post-Only + STP + Jitter ${delay}ms)", delay)
    }

    @Synchronized
    fun recordOrderPlaced(symbol: String, orderId: String, direction: String = "") {
        val now = System.currentTimeMillis()
        orderTimestamps.add(now)
        symbolLastTradeMs[symbol] = now
        orderCreatedAtMs[orderId] = now
        if (direction == "LONG" || direction == "SHORT") directionHistory.add(now to direction)
    }

    fun canCancelOrder(orderId: String): ShieldDecision {
        val created = orderCreatedAtMs[orderId] ?: return ShieldDecision(true, "OK")
        val age = System.currentTimeMillis() - created
        return if (age < minOrderLifetimeMs) {
            ShieldDecision(
                false,
                "Анти-Спуфінг: ордер активний лише ${age / 1000}с (мін. ${minOrderLifetimeMs / 1000}с)"
            )
        } else {
            ShieldDecision(true, "OK")
        }
    }

    fun recordDailyPnlDelta(deltaPct: Double, killLimitPct: Double) {
        if (!deltaPct.isFinite()) return
        checkDailyReset()
        dailyPnlPct += deltaPct
        if (dailyPnlPct <= -killLimitPct) {
            dailyKillTriggered = true
        }
    }

    fun resetKillSwitch() {
        dailyKillTriggered = false
        dailyPnlPct = 0.0
    }

    private fun checkDailyReset() {
        val today = System.currentTimeMillis() / 86_400_000L
        if (today != lastResetDay) {
            lastResetDay = today
            dailyPnlPct = 0.0
            dailyKillTriggered = false
        }
    }

    private fun pruneOldEntries() {
        val now = System.currentTimeMillis()
        requestTimestamps.removeAll { now - it > 10_000L }
        orderTimestamps.removeAll { now - it > 3_600_000L }
        directionHistory.removeAll { now - it.first > 900_000L }
    }

    fun toJson(settings: JSONObject): JSONObject {
        pruneOldEntries()
        val safeDaily = if (dailyPnlPct.isFinite()) dailyPnlPct else 0.0
        return JSONObject().apply {
            put("reqLast10s", requestTimestamps.size)
            put("maxReqPer10s", maxReqPer10Sec)
            put("ordersLastHour", orderTimestamps.size)
            put("maxOrdersPerHour", settings.optInt("maxOrdersPerHour", 6))
            put("dailyPnlPct", safeDaily)
            put("dailyKillSwitchPct", settings.optDouble("dailyKillSwitchPct", 3.0))
            put("dailyKillTriggered", dailyKillTriggered)
            put("postOnlyEnforced", settings.optBoolean("postOnlyEnforced", true))
            put("stpEnabled", true)
            put("status", if (dailyKillTriggered) "KILL_SWITCH" else "PROTECTED")
        }
    }
}
