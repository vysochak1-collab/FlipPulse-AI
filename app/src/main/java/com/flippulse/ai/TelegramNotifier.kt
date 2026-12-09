package com.flippulse.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

class TelegramNotifier {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun fmt(v: Double, dec: Int = 4): String =
        if (v.isFinite()) "%.${dec}f".format(Locale.US, v) else "0.0"

    private fun fmtPrice(p: Double): String = when {
        !p.isFinite() || p <= 0.0 -> "0"
        p >= 1000.0 -> "%.2f".format(Locale.US, p)
        p >= 10.0 -> "%.3f".format(Locale.US, p)
        p >= 1.0 -> "%.4f".format(Locale.US, p)
        else -> "%.6f".format(Locale.US, p)
    }

    private fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /**
     * Builds MEXC URL with client-side #fp_ hash parameters (NEVER transmitted to MEXC servers over HTTP!)
     * so clicking the button on PC automatically fills Price, Amount, Leverage, SL & TP via our Chrome Extension.
     */
    private fun buildMexcAutofillUrl(sig: FlipSignal, marketType: String): String {
        val base = if (marketType == "SPOT") {
            "https://www.mexc.com/exchange/${sig.symbol}"
        } else {
            "https://futures.mexc.com/exchange/${sig.symbol}"
        }
        val p = sig.positionPlan
        val dir = if (sig.direction != "NEUTRAL") sig.direction else sig.prepareSide
        val hash = buildString {
            append("#fp_sym=").append(sig.symbol)
            append("&fp_dir=").append(dir)
            append("&fp_stage=").append(sig.signalStage)
            append("&fp_entry=").append(fmtPrice(sig.entryPrice))
            append("&fp_sl=").append(fmtPrice(sig.stopLoss))
            append("&fp_tp=").append(fmtPrice(sig.takeProfit2))
            append("&fp_margin=").append(fmt(p.marginUsdt, 2))
            append("&fp_usdt=").append(fmt(p.notionalUsdt, 2))
            append("&fp_qty=").append(fmt(p.qtyCoins, 5))
            append("&fp_lev=").append(p.recommendedLeverage)
            append("&fp_risk=").append(fmt(p.riskUsdt, 2))
        }
        return base + hash
    }

    private fun buildMexcButtons(sig: FlipSignal, marketType: String = "FUTURES"): JSONObject {
        val mexcUrl = buildMexcAutofillUrl(sig, marketType)
        val tvSym = "MEXC:${sig.symbol.replace("_", "")}.P"
        val tvUrl = "https://www.tradingview.com/chart/?symbol=$tvSym"

        val row1 = JSONArray().put(
            JSONObject().apply {
                put("text", "⚡ Відкрити + Автозаповнити ${sig.symbol} (0%)")
                put("url", mexcUrl)
            }
        )
        val row2 = JSONArray().put(
            JSONObject().apply {
                put("text", "📊 Графік TradingView")
                put("url", tvUrl)
            }
        )
        return JSONObject().apply {
            put("inline_keyboard", JSONArray().put(row1).put(row2))
        }
    }

    fun sendHtmlMessage(
        botToken: String,
        chatId: String,
        htmlText: String,
        replyMarkup: JSONObject? = null
    ): Pair<Boolean, String> {
        if (botToken.isBlank() || chatId.isBlank()) {
            return false to "Введіть Bot Token та Chat ID"
        }
        val payload = JSONObject().apply {
            put("chat_id", chatId.trim())
            put("text", htmlText)
            put("parse_mode", "HTML")
            put("disable_web_page_preview", true)
            if (replyMarkup != null) put("reply_markup", replyMarkup)
        }.toString()

        val req = Request.Builder()
            .url("https://api.telegram.org/bot${botToken.trim()}/sendMessage")
            .post(payload.toRequestBody(jsonMedia))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: ""
                val ok = resp.isSuccessful && raw.contains(""ok":true")
                if (ok) {
                    true to "Повідомлення доставлено в Telegram"
                } else {
                    false to "Помилка Telegram (${resp.code}): ${raw.take(120)}"
                }
            }
        } catch (e: Exception) {
            false to "Мережева помилка Telegram: ${e.message}"
        }
    }

    fun sendPrepareWarning(
        botToken: String,
        chatId: String,
        sig: FlipSignal,
        marketType: String
    ): Pair<Boolean, String> {
        val p = sig.positionPlan
        val dirHint = if (sig.prepareSide == "LONG") "Очікуємо закол ЛОУ (Фліп LONG)" else "Очікуємо закол ХАЮ (Фліп SHORT)"
        val text = buildString {
            append("🟡 <b>ПІДГОТОВКА НА ПК · ${esc(sig.symbol)}</b> (${esc(sig.timeframe)})
")
            append("⏳ $dirHint
")
            append("📍 Рівень ліквідності: <code>${fmtPrice(sig.sweepLevel)}</code> (за ${fmt(sig.distanceToSweepPct, 2)}%)
")
            append("💰 <b>План від депо $${fmt(p.depositUsdt, 0)}:</b>
")
            append("• Плече: <b>${p.recommendedLeverage}x Isolated</b> | Маржа: <b>$${fmt(p.marginUsdt, 2)}</b>
")
            append("• Позиція: <b>$${fmt(p.notionalUsdt, 2)}</b> (${fmt(p.qtyCoins, 4)} монет) | Ризик: -$${fmt(p.riskUsdt, 2)}

")
            append("👉 <i>Натисни кнопку нижче на ПК — відкриється MEXC і заповняться поля!</i>")
        }
        return sendHtmlMessage(botToken, chatId, text, buildMexcButtons(sig, marketType))
    }

    fun sendFlipSignal(
        botToken: String,
        chatId: String,
        sig: FlipSignal,
        mode: String,
        marketType: String = "FUTURES"
    ): Pair<Boolean, String> {
        val p = sig.positionPlan
        val dirIcon = if (sig.direction == "LONG") "🟢 <b>ФЛІП LONG ЗАРАЗ</b>" else "🔴 <b>ФЛІП SHORT ЗАРАЗ</b>"
        val reasonsText = sig.reasons.take(4).joinToString("
") { "• ${esc(it)}" }
        val text = buildString {
            append("$dirIcon · <b>${esc(sig.symbol)}</b> (${esc(sig.timeframe)})
")
            append("⚡ Статус: <b>АКТУАЛЬНО</b> (дрейф ${fmt(sig.entryDriftPct, 2)}% · вік ${sig.signalAgeSec}с)
")
            append("🤖 ШІ: <b>${sig.aiScore}% (${esc(sig.grade)})</b> · BTC: <code>${esc(sig.btcCorrStatus)}</code>

")
            append("💼 <b>Розрахунок від депозиту $${fmt(p.depositUsdt, 0)}:</b>
")
            append("• Плече: <b>${p.recommendedLeverage}x Isolated</b> (макс. безпечне ${p.safeMaxLeverage}x)
")
            append("• Маржа (свої): <b>$${fmt(p.marginUsdt, 2)}</b> | Обсяг: <b>$${fmt(p.notionalUsdt, 2)}</b>
")
            append("• Кількість: <code>${fmt(p.qtyCoins, 5)}</code> | Ліквідація: <code>${fmtPrice(p.estLiqPrice)}</code>
")
            append("• Ризик SL: <b>-$${fmt(p.riskUsdt, 2)} (-${fmt(p.riskPct, 2)}%)</b> | Профіт TP2: <b>+$${fmt(p.profitTp2Usdt, 2)}</b>

")
            append("🎯 Вхід (Maker): <code>${fmtPrice(sig.entryPrice)}</code>
")
            append("🛑 Стоп (SL): <code>${fmtPrice(sig.stopLoss)}</code> (-${fmt(p.stopDistPct, 2)}%)
")
            append("✅ TP1 (BE): <code>${fmtPrice(sig.takeProfit1)}</code>
")
            append("🚀 TP2: <code>${fmtPrice(sig.takeProfit2)}</code> (+${fmt(sig.expectedMovePct, 2)}%)

")
            append("🔎 Причини:
$reasonsText")
        }
        return sendHtmlMessage(botToken, chatId, text, buildMexcButtons(sig, marketType))
    }

    fun sendTradeEvent(
        botToken: String,
        chatId: String,
        title: String,
        symbol: String,
        direction: String,
        details: String
    ): Pair<Boolean, String> {
        val text = "📌 <b>${esc(title)}</b>
" +
            "Пара: <b>${esc(symbol)}</b> (${esc(direction)})
" +
            esc(details)
        return sendHtmlMessage(botToken, chatId, text)
    }

    fun sendStatusReport(
        botToken: String,
        chatId: String,
        mode: String,
        btcBias: String,
        aiMemory: JSONObject,
        activePositionsCount: Int,
        dailyPnlPct: Double,
        topRadar: List<FlipSignal>
    ): Pair<Boolean, String> {
        val wr = aiMemory.optDouble("winrate", 0.0)
        val pf = aiMemory.optDouble("profitFactor", 0.0)
        val learned = aiMemory.optInt("totalLearned", 0)
        val radarLines = if (topRadar.isEmpty()) {
            "• Сканування пар триває..."
        } else {
            topRadar.take(5).joinToString("
") {
                val p = it.positionPlan
                "• <b>${esc(it.symbol)}</b>: ${it.signalStage} ${it.direction} · AI ${it.aiScore}% · ${p.recommendedLeverage}x ($${fmt(p.marginUsdt, 0)} маржа)"
            }
        }
        val text = buildString {
            append("📊 <b>FlipPulse AI v${BuildConfig.VERSION_NAME} — Звіт</b>
")
            append("⚙️ Режим: <code>${esc(mode)}</code>
")
            append("₿ BTC-фільтр: <code>${esc(btcBias)}</code>
")
            append("📂 Відкритих позицій: <b>$activePositionsCount</b> | День: <b>${fmt(dailyPnlPct, 2)}%</b>
")
            append("🧠 ШІ: <b>$learned угод</b> · WR <b>${fmt(wr, 1)}%</b> · PF <b>${fmt(pf, 2)}</b>

")
            append("📡 <b>Живий радар:</b>
$radarLines")
        }
        return sendHtmlMessage(botToken, chatId, text)
    }
}
