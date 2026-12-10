package com.flippulse.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class FloatingHudOverlay(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var titleView: TextView? = null
    private var statusView: TextView? = null
    private var chipEntry: TextView? = null
    private var chipUsdt: TextView? = null
    private var chipMargin: TextView? = null
    private var chipSl: TextView? = null
    private var chipTp: TextView? = null

    @Volatile
    var isShowing: Boolean = false

    private var curEntry = ""
    private var curUsdt = ""
    private var curMargin = ""
    private var curSl = ""
    private var curTp = ""

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        context.resources.displayMetrics
    ).toInt()

    private fun fmtPrice(p: Double): String {
        if (!p.isFinite() || p <= 0.0) return ""
        val raw = when {
            p >= 1000.0 -> "%.2f".format(Locale.US, p)
            p >= 10.0 -> "%.3f".format(Locale.US, p)
            p >= 1.0 -> "%.4f".format(Locale.US, p)
            else -> "%.6f".format(Locale.US, p)
        }
        return if (raw.contains(".")) raw.trimEnd('0').trimEnd('.') else raw
    }

    private fun fmtUsd(v: Double): String {
        if (!v.isFinite() || v <= 0.0) return ""
        val raw = "%.2f".format(Locale.US, v)
        return raw.trimEnd('0').trimEnd('.')
    }

    private fun roundedBg(fillHex: String, strokeHex: String, radiusDp: Int = 10): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    fun showOrUpdate(sig: FlipSignal?) {
        mainHandler.post {
            if (!canDraw()) return@post
            if (rootView == null) {
                createView()
            }
            if (sig != null) {
                bindSignal(sig)
            }
        }
    }

    fun hide() {
        mainHandler.post {
            val view = rootView ?: return@post
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
            rootView = null
            layoutParams = null
            isShowing = false
        }
    }

    private fun createView() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(10)
            y = dp(76)
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#EE0B1120", "#10B981", 12)
            setPadding(dp(8), dp(6), dp(8), dp(7))
            elevation = dp(8).toFloat()
        }

        // Top drag bar: Title + Close button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(context).apply {
            text = "⚡ FlipPulse HUD"
            setTextColor(Color.parseColor("#E5EDF8"))
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, dp(10), 0)
        }
        titleView = title

        val closeBtn = TextView(context).apply {
            text = " ✕ "
            setTextColor(Color.parseColor("#F87171"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(6), dp(2), dp(2), dp(2))
            setOnClickListener { hide() }
        }

        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn)

        // Make header draggable across the screen over MEXC app
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        header.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (ev.rawX - touchX).toInt()
                    params.y = initY + (ev.rawY - touchY).toInt()
                    try {
                        windowManager.updateViewLayout(root, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> false
            }
        }

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(5), 0, dp(4))
        }
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        chipEntry = makeChip("Вхід: --", "#38BDF8") { copyValue("Вхід", curEntry) }
        chipUsdt = makeChip("Обсяг: --", "#E5EDF8") { copyValue("Обсяг USDT", curUsdt) }
        chipMargin = makeChip("Маржа: --", "#FBBF24") { copyValue("Маржа", curMargin) }
        chipSl = makeChip("SL: --", "#F87171") { copyValue("Стоп SL", curSl) }
        chipTp = makeChip("TP2: --", "#34D399") { copyValue("Ціль TP2", curTp) }

        row1.addView(chipEntry, chipLp())
        row1.addView(chipUsdt, chipLp())
        row1.addView(chipMargin, chipLp(last = true))

        row2.addView(chipSl, chipLp())
        row2.addView(chipTp, chipLp(last = true))

        val status = TextView(context).apply {
            text = "Натисни на плитку → Встав у MEXC (0% ризику бану)"
            setTextColor(Color.parseColor("#8A9BB5"))
            textSize = 9.5f
            setPadding(0, dp(4), 0, 0)
        }
        statusView = status

        root.addView(header)
        root.addView(row1)
        root.addView(row2)
        root.addView(status)

        try {
            windowManager.addView(root, params)
            rootView = root
            layoutParams = params
            isShowing = true
        } catch (_: Exception) {
            rootView = null
            isShowing = false
        }
    }

    private fun chipLp(last: Boolean = false): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            if (!last) rightMargin = dp(5)
        }
    }

    private fun makeChip(label: String, textColorHex: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(textColorHex))
            textSize = 10.5f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            background = roundedBg("#172033", "#263654", 7)
            setPadding(dp(7), dp(5), dp(7), dp(5))
            setOnClickListener { onClick() }
        }
    }

    private fun bindSignal(sig: FlipSignal) {
        val p = sig.positionPlan
        val symShort = sig.symbol.replace("_USDT", "")
        if (sig.isDeadCoin) {
            rootView?.background = roundedBg("#EE0B1120", "#64748B", 12)
            titleView?.text = "💀 $symShort · МЕРТВА МОНЕТА"
            curEntry = ""; curUsdt = ""; curMargin = ""; curSl = ""; curTp = ""
            chipEntry?.text = "ATR: малий"
            chipUsdt?.text = "USDT: --"
            chipMargin?.text = "Маржа: --"
            chipSl?.text = "SL: --"
            chipTp?.text = "TP: --"
            statusView?.text = "⛔ Монета не рухається — не заходь у ринок!"
            return
        }
        val actionable = (sig.signalStage == "ENTER" || sig.signalStage == "PREPARE") && sig.entryPrice > 0.0
        if (!actionable) {
            rootView?.background = roundedBg("#EE0B1120", "#475569", 12)
            titleView?.text = "⏸ $symShort · НЕМАЄ СИГНАЛУ (${sig.aiScore}%)"
            curEntry = ""; curUsdt = ""; curMargin = ""; curSl = ""; curTp = ""
            chipEntry?.text = "Вхід: чекай"
            chipUsdt?.text = "USDT: --"
            chipMargin?.text = "Маржа: --"
            chipSl?.text = "SL: --"
            chipTp?.text = "TP: --"
            statusView?.text = "⛔ Зараз SCAN — не відкривай угоду! Чекай 🟢 ВХІД"
            return
        }
        val dir = if (sig.direction != "NEUTRAL") sig.direction else sig.prepareSide
        val lev = p.recommendedLeverage.coerceIn(1, 50)
        val borderColor = when {
            sig.signalStage == "PREPARE" -> "#F59E0B"
            dir == "SHORT" -> "#EF4444"
            else -> "#10B981"
        }
        rootView?.background = roundedBg("#EE0B1120", borderColor, 12)
        titleView?.text = "⚡ $symShort $dir · ${lev}x ISO · ${sig.aiScore}%"

        curEntry = fmtPrice(sig.entryPrice)
        curUsdt = fmtUsd(p.notionalUsdt)
        curMargin = fmtUsd(p.marginUsdt)
        curSl = fmtPrice(sig.stopLoss)
        curTp = fmtPrice(sig.takeProfit2)

        chipEntry?.text = "Вхід $curEntry"
        chipUsdt?.text = "USDT $curUsdt"
        chipMargin?.text = "Маржа $curMargin"
        chipSl?.text = "SL $curSl"
        chipTp?.text = "TP $curTp"
        statusView?.text = "✅ Заходь ТІЛЬКИ Limit (0% Maker), не Market!"
    }

    private fun copyValue(label: String, value: String) {
        if (value.isBlank()) {
            statusView?.text = "Немає значення для $label"
            return
        }
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("FlipPulse_$label", value))
            statusView?.text = "✅ Скопійовано $label: $value — встав у MEXC"
            Toast.makeText(context, "Скопійовано $label: $value", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }
}
