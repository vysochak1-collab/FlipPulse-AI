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
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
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

    inner class AndroidBridge {

        @JavascriptInterface
        fun getState(): String {
            return FlipMonitorService.instance?.getUiStateJson()
                ?: JSONObject().put("botStage", "Запуск фонового двигуна...").toString()
        }

        @JavascriptInterface
        fun saveSettings(jsonStr: String): Boolean {
            return FlipMonitorService.instance?.updateSettings(jsonStr) ?: false
        }

        @JavascriptInterface
        fun toggleScan(): Boolean {
            return FlipMonitorService.instance?.toggleScanning() ?: false
        }

        @JavascriptInterface
        fun saveApiKeys(apiKey: String, apiSecret: String): Boolean {
            FlipMonitorService.instance?.saveApiCredentials(apiKey, apiSecret)
            return true
        }

        @JavascriptInterface
        fun clearApiKeys(): Boolean {
            FlipMonitorService.instance?.clearApiCredentials()
            return true
        }

        @JavascriptInterface
        fun testApi(apiKey: String, apiSecret: String, marketType: String): String {
            val svc = FlipMonitorService.instance ?: return JSONObject().apply {
                put("ok", false)
                put("msg", "Сервіс ще не запущений")
            }.toString()
            val (ok, msg) = svc.testApiCredentials(apiKey, apiSecret, marketType)
            return JSONObject().apply {
                put("ok", ok)
                put("msg", msg)
            }.toString()
        }

        // Telegram Bridge
        @JavascriptInterface
        fun saveTelegram(botToken: String, chatId: String): Boolean {
            FlipMonitorService.instance?.saveTelegramCredentials(botToken, chatId)
            return true
        }

        @JavascriptInterface
        fun clearTelegram(): Boolean {
            FlipMonitorService.instance?.clearTelegramCredentials()
            return true
        }

        @JavascriptInterface
        fun testTelegram(botToken: String, chatId: String): String {
            val svc = FlipMonitorService.instance ?: return JSONObject().apply {
                put("ok", false)
                put("msg", "Сервіс ще не запущений")
            }.toString()
            val (ok, msg) = svc.testTelegram(botToken, chatId)
            return JSONObject().apply {
                put("ok", ok)
                put("msg", msg)
            }.toString()
        }

        @JavascriptInterface
        fun sendTelegramReport(): String {
            val svc = FlipMonitorService.instance ?: return JSONObject().apply {
                put("ok", false)
                put("msg", "Сервіс ще не запущений")
            }.toString()
            val (ok, msg) = svc.sendTelegramReportNow()
            return JSONObject().apply {
                put("ok", ok)
                put("msg", msg)
            }.toString()
        }

        // GitHub OTA Updater Bridge
        @JavascriptInterface
        fun saveGithubToken(token: String): Boolean {
            FlipMonitorService.instance?.saveGithubToken(token)
            return true
        }

        @JavascriptInterface
        fun clearGithubToken(): Boolean {
            FlipMonitorService.instance?.clearGithubToken()
            return true
        }

        @JavascriptInterface
        fun checkAppUpdate(): String {
            val svc = FlipMonitorService.instance ?: return JSONObject().apply {
                put("ok", false)
                put("message", "Сервіс ще не запущений")
            }.toString()
            return svc.checkForAppUpdate().toString()
        }

        @JavascriptInterface
        fun downloadAndInstallUpdate(forceReinstall: Boolean): Boolean {
            FlipMonitorService.instance?.downloadAndInstallAppUpdate(forceReinstall)
            return true
        }

        @JavascriptInterface
        fun openUrlExternal(url: String) {
            runOnUiThread {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun autoLoadZeroFeeWatchlist(): String {
            val svc = FlipMonitorService.instance ?: return JSONObject().apply {
                put("ok", false)
                put("msg", "Сервіс ще не запущений")
            }.toString()
            val (ok, msg) = svc.autoLoadZeroFeeWatchlist()
            return JSONObject().apply {
                put("ok", ok)
                put("msg", msg)
            }.toString()
        }

        @JavascriptInterface
        fun resetKillSwitch(): Boolean {
            FlipMonitorService.instance?.resetKillSwitch()
            return true
        }

        @JavascriptInterface
        fun manualPaperEntry(symbol: String): Boolean {
            return FlipMonitorService.instance?.forceManualPaperEntry(symbol) ?: false
        }

        @JavascriptInterface
        fun closePosition(posId: String): Boolean {
            return FlipMonitorService.instance?.closePositionManually(posId) ?: false
        }

        @JavascriptInterface
        fun importAiMemory(rawJson: String): Boolean {
            return FlipMonitorService.instance?.importAiMemory(rawJson) ?: false
        }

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

        private fun findInstalledMexcPackage(): String? {
            val known = listOf("com.mexcpro.client", "com.mexc.global", "com.mexc.app")
            for (pkg in known) {
                if (packageManager.getLaunchIntentForPackage(pkg) != null) return pkg
            }
            return try {
                val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val apps = packageManager.queryIntentActivities(mainIntent, 0)
                apps.firstOrNull {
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
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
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
                val url = if (marketType == "SPOT") {
                    "https://www.mexc.com/exchange/$symbol"
                } else {
                    "https://futures.mexc.com/exchange/$symbol"
                }
                val mexcPkg = findInstalledMexcPackage()
                if (mexcPkg != null) {
                    // 1. Try opening exact pair inside native MEXC Android app via App Link
                    val deepIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        setPackage(mexcPkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (deepIntent.resolveActivity(packageManager) != null) {
                        try {
                            startActivity(deepIntent)
                            Toast.makeText(applicationContext, "Відкрито MEXC App ($symbol)", Toast.LENGTH_SHORT).show()
                            return@runOnUiThread
                        } catch (_: Exception) {
                        }
                    }
                    // 2. Otherwise launch native MEXC Android app directly (no slow web browser!)
                    val launchIntent = packageManager.getLaunchIntentForPackage(mexcPkg)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (launchIntent != null) {
                        try {
                            startActivity(launchIntent)
                            Toast.makeText(applicationContext, "Відкрито MEXC App — пара: ${symbol.replace("_USDT", "")}", Toast.LENGTH_SHORT).show()
                            return@runOnUiThread
                        } catch (_: Exception) {
                        }
                    }
                }
                // 3. Fallback to web browser only if native MEXC app is not installed
                openUrlExternal(url)
            }
        }
    }
}
