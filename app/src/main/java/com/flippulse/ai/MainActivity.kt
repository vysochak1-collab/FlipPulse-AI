package com.flippulse.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()
        startMonitorService()

        webView = WebView(this).apply {
            setBackgroundColor(0xFF090D16.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.useWideViewPort = false
            settings.loadWithOverviewMode = false
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = WebView.OVER_SCROLL_NEVER
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
            loadUrl("file:///android_asset/index.html")
        }

        setContentView(webView)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
    }

    private fun startMonitorService() {
        val svcIntent = Intent(this, FlipMonitorService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svcIntent)
        } else {
            startService(svcIntent)
        }
    }

    private fun jsonResult(ok: Boolean, msg: String): String =
        JSONObject().apply { put("ok", ok); put("msg", msg) }.toString()

    inner class AndroidBridge {

        @JavascriptInterface
        fun getState(): String =
            FlipMonitorService.instance?.getUiStateJson()
                ?: JSONObject().put("botStage", "Запуск FlipPulse v2.0...").toString()

        @JavascriptInterface
        fun saveSettings(jsonStr: String): Boolean =
            FlipMonitorService.instance?.updateSettings(jsonStr) ?: false

        @JavascriptInterface
        fun toggleScan(): Boolean =
            FlipMonitorService.instance?.toggleScanning() ?: false

        // ===== REAL TRADES =====
        @JavascriptInterface
        fun takeRealTrade(symbol: String, customEntryStr: String): String {
            val svc = FlipMonitorService.instance ?: return jsonResult(false, "Сервіс ще не запущений")
            val customEntry = customEntryStr.trim().replace(",", ".").toDoubleOrNull() ?: 0.0
            val (ok, msg) = svc.takeRealTradeFromSignal(symbol, customEntry)
            return jsonResult(ok, msg)
        }

        @JavascriptInterface
        fun markRealTradeBe(tradeId: String): Boolean =
            FlipMonitorService.instance?.markRealTradeBreakeven(tradeId) ?: false

        @JavascriptInterface
        fun closeRealTrade(tradeId: String, reason: String, customExitStr: String): Boolean {
            val customExit = customExitStr.trim().replace(",", ".").toDoubleOrNull() ?: 0.0
            return FlipMonitorService.instance?.closeRealTrade(tradeId, reason, customExit) ?: false
        }

        // ===== WATCHING LIMITS =====
        @JavascriptInterface
        fun addWatchingLimit(symbol: String, customLimitStr: String): String {
            val svc = FlipMonitorService.instance ?: return jsonResult(false, "Сервіс ще не запущений")
            val customLimit = customLimitStr.trim().replace(",", ".").toDoubleOrNull() ?: 0.0
            val (ok, msg) = svc.addWatchingLimitFromSignal(symbol, customLimit)
            return jsonResult(ok, msg)
        }

        @JavascriptInterface
        fun convertWatchToReal(watchId: String): String {
            val svc = FlipMonitorService.instance ?: return jsonResult(false, "Сервіс ще не запущений")
            val (ok, msg) = svc.convertWatchToRealTrade(watchId)
            return jsonResult(ok, msg)
        }

        @JavascriptInterface
        fun cancelWatchingLimit(watchId: String): Boolean =
            FlipMonitorService.instance?.cancelWatchingLimit(watchId) ?: false

        // ===== ISOLATED SIMULATOR =====
        @JavascriptInterface
        fun clearSimHistory(): Boolean {
            FlipMonitorService.instance?.clearSimulatorHistory()
            return true
        }

        // ===== MEXC API & TELEGRAM & OTA =====
        @JavascriptInterface
        fun saveApiKeys(apiKey: String, apiSecret: String): Boolean {
            FlipMonitorService.instance?.saveApiCredentials(apiKey, apiSecret); return true
        }

        @JavascriptInterface
        fun clearApiKeys(): Boolean {
            FlipMonitorService.instance?.clearApiCredentials(); return true
        }

        @JavascriptInterface
        fun testApi(apiKey: String, apiSecret: String, marketType: String): String {
            val svc = FlipMonitorService.instance ?: return jsonResult(false, "Сервіс ще не запущений")
            val (ok, msg) = svc.testApiCredentials(apiKey, apiSecret, marketType)
            return jsonResult(ok, msg)
        }

        @JavascriptInterface
        fun saveTelegram(botToken: String, chatId: String): Boolean {
            FlipMonitorService.instance?.saveTelegramCredentials(botToken, chatId); return true
        }

        @JavascriptInterface
        fun clearTelegram(): Boolean {
            FlipMonitorService.instance?.clearTelegramCredentials(); return true
        }

        @JavascriptInterface
        fun testTelegram(botToken: String, chatId: String): String {
            val svc = FlipMonitorService.instance ?: return jsonResult(false, "Сервіс ще не запущений")
            val (ok, msg) = svc.testTelegram(botToken, chatId)
            return jsonResult(ok, msg)
        }

        @JavascriptInterface
        fun sendTelegramReport(): String {
            val svc = FlipMonitorService.instance ?: return jsonResult(false, "Сервіс ще не запущений")
            val (ok, msg) = svc.sendTelegramReportNow()
            return jsonResult(ok, msg)
        }

        @JavascriptInterface
        fun saveGithubToken(token: String): Boolean {
            FlipMonitorService.instance?.saveGithubToken(token); return true
        }

        @JavascriptInterface
        fun clearGithubToken(): Boolean {
            FlipMonitorService.instance?.clearGithubToken(); return true
        }

        @JavascriptInterface
        fun checkAppUpdate(): String {
            val svc = FlipMonitorService.instance ?: return JSONObject().apply {
                put("ok", false); put("message", "Сервіс ще не запущений")
            }.toString()
            return svc.checkForAppUpdate().toString()
        }

        @JavascriptInterface
        fun downloadAndInstallUpdate(forceReinstall: Boolean): Boolean {
            FlipMonitorService.instance?.downloadAndInstallAppUpdate(forceReinstall); return true
        }

        @JavascriptInterface
        fun autoLoadZeroFeeWatchlist(): String {
            val svc = FlipMonitorService.instance ?: return jsonResult(false, "Сервіс ще не запущений")
            val (ok, msg) = svc.autoLoadZeroFeeWatchlist()
            return jsonResult(ok, msg)
        }

        @JavascriptInterface
        fun resetKillSwitch(): Boolean {
            FlipMonitorService.instance?.resetKillSwitch(); return true
        }

        @JavascriptInterface
        fun importAiMemory(rawJson: String): Boolean =
            FlipMonitorService.instance?.importAiMemory(rawJson) ?: false

        @JavascriptInterface
        fun copyToClipboard(text: String): Boolean {
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("FlipPulse", text))
                    Toast.makeText(applicationContext, "Скопійовано: ${text.take(40)}", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                }
            }
            return true
        }

        @JavascriptInterface
        fun openUrlExternal(url: String) {
            runOnUiThread {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                }
            }
        }

        private fun findInstalledMexcPackage(): String? {
            val known = listOf("com.mexcpro.client", "com.mexc.global", "com.mexc.app")
            for (pkg in known) {
                if (packageManager.getLaunchIntentForPackage(pkg) != null) return pkg
            }
            return try {
                val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                packageManager.queryIntentActivities(mainIntent, 0).firstOrNull {
                    val p = it.activityInfo?.packageName?.lowercase() ?: ""
                    p.contains("mexc") && !p.contains("flippulse")
                }?.activityInfo?.packageName
            } catch (_: Exception) {
                null
            }
        }

        @JavascriptInterface
        fun requestOverlayPermission() {
            runOnUiThread {
                try {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun toggleFloatingHud(symbol: String): Boolean {
            val svc = FlipMonitorService.instance ?: return false
            if (!svc.canShowOverlay()) {
                requestOverlayPermission()
                runOnUiThread {
                    Toast.makeText(applicationContext, "Дозволь «Поверх інших додатків» для FlipPulse AI", Toast.LENGTH_LONG).show()
                }
                return false
            }
            if (svc.isOverlayShowing()) {
                svc.hideFloatingHud()
                return false
            }
            return svc.showFloatingHudForSymbol(symbol)
        }

        @JavascriptInterface
        fun openMexcZeroFee(symbol: String, marketType: String) {
            val svc = FlipMonitorService.instance
            if (svc != null && svc.canShowOverlay()) {
                svc.showFloatingHudForSymbol(symbol)
            }
            runOnUiThread {
                val url = if (marketType == "SPOT") "https://www.mexc.com/exchange/$symbol" else "https://futures.mexc.com/exchange/$symbol"
                val mexcPkg = findInstalledMexcPackage()
                if (mexcPkg != null) {
                    val deepIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        setPackage(mexcPkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (deepIntent.resolveActivity(packageManager) != null) {
                        try {
                            startActivity(deepIntent)
                            Toast.makeText(applicationContext, "Відкрито MEXC App ($symbol)", Toast.LENGTH_SHORT).show()
                            return@runOnUiThread
                        } catch (_: Exception) {}
                    }
                    val launchIntent = packageManager.getLaunchIntentForPackage(mexcPkg)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (launchIntent != null) {
                        try {
                            startActivity(launchIntent)
                            Toast.makeText(applicationContext, "Відкрито MEXC App — пара: ${symbol.replace("_USDT", "")}", Toast.LENGTH_SHORT).show()
                            return@runOnUiThread
                        } catch (_: Exception) {}
                    }
                }
                openUrlExternal(url)
            }
        }
    }
}
