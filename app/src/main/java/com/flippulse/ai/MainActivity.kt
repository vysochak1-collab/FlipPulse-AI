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

        @JavascriptInterface
        fun openMexcZeroFee(symbol: String, marketType: String) {
            val url = if (marketType == "SPOT") {
                "https://www.mexc.com/exchange/$symbol"
            } else {
                "https://futures.mexc.com/exchange/$symbol"
            }
            openUrlExternal(url)
        }
    }
}
