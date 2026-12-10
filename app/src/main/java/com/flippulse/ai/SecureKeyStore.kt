package com.flippulse.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureKeyStore(context: Context) {

    private val prefs = context.getSharedPreferences("flippulse_secure_prefs", Context.MODE_PRIVATE)
    private val keyAlias = "FlipPulseMexcAesKey"

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            ""
        }
    }

    fun decrypt(encoded: String): String {
        if (encoded.isEmpty()) return ""
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= 12) return ""
            val iv = combined.copyOfRange(0, 12)
            val data = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    // MEXC API credentials
    fun saveApiCredentials(apiKey: String, apiSecret: String) {
        prefs.edit()
            .putString("mexc_api_key_enc", encrypt(apiKey.trim()))
            .putString("mexc_api_secret_enc", encrypt(apiSecret.trim()))
            .apply()
    }

    fun getApiKey(): String = decrypt(prefs.getString("mexc_api_key_enc", "") ?: "")
    fun getApiSecret(): String = decrypt(prefs.getString("mexc_api_secret_enc", "") ?: "")
    fun hasApiCredentials(): Boolean = getApiKey().isNotBlank() && getApiSecret().isNotBlank()

    fun clearApiCredentials() {
        prefs.edit()
            .remove("mexc_api_key_enc")
            .remove("mexc_api_secret_enc")
            .apply()
    }

    // Telegram Bot credentials
    fun saveTelegramCredentials(botToken: String, chatId: String) {
        prefs.edit()
            .putString("tg_bot_token_enc", encrypt(botToken.trim()))
            .putString("tg_chat_id_enc", encrypt(chatId.trim()))
            .apply()
    }

    fun getTelegramToken(): String = decrypt(prefs.getString("tg_bot_token_enc", "") ?: "")
    fun getTelegramChatId(): String = decrypt(prefs.getString("tg_chat_id_enc", "") ?: "")
    fun hasTelegramCredentials(): Boolean = getTelegramToken().isNotBlank() && getTelegramChatId().isNotBlank()

    fun clearTelegramCredentials() {
        prefs.edit()
            .remove("tg_bot_token_enc")
            .remove("tg_chat_id_enc")
            .apply()
    }

    // Optional GitHub PAT (needed only if repo is Private for OTA updates)
    fun saveGithubToken(token: String) {
        prefs.edit().putString("gh_pat_enc", encrypt(token.trim())).apply()
    }

    fun getGithubToken(): String = decrypt(prefs.getString("gh_pat_enc", "") ?: "")
    fun hasGithubToken(): Boolean = getGithubToken().isNotBlank()

    fun clearGithubToken() {
        prefs.edit().remove("gh_pat_enc").apply()
    }

    fun saveSettings(json: JSONObject) {
        prefs.edit().putString("app_settings_json", json.toString()).apply()
    }

    fun loadSettings(): JSONObject {
        val defaults = defaultSettings()
        val raw = prefs.getString("app_settings_json", null) ?: return defaults
        return try {
            val saved = JSONObject(raw)
            // Backfill any newly introduced keys in v1.2+
            val keys = defaults.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!saved.has(k)) saved.put(k, defaults.get(k))
            }
            saved
        } catch (_: Exception) {
            defaults
        }
    }

    fun saveAiMemory(json: String) {
        prefs.edit().putString("ai_memory_json", json).apply()
    }

    fun loadAiMemory(): String? = prefs.getString("ai_memory_json", null)

    fun saveTradesJson(json: String) {
        prefs.edit().putString("trades_history_json", json).apply()
    }

    fun loadTradesJson(): String = prefs.getString("trades_history_json", "[]") ?: "[]"

    fun saveDailyShieldState(dayKey: String, pnlPct: Double, killTriggered: Boolean) {
        prefs.edit()
            .putString("shield_day_key", dayKey)
            .putString("shield_daily_pnl", if (pnlPct.isFinite()) pnlPct.toString() else "0.0")
            .putBoolean("shield_kill_triggered", killTriggered)
            .apply()
    }

    fun loadDailyShieldDayKey(): String = prefs.getString("shield_day_key", "") ?: ""
    fun loadDailyShieldPnl(): Double = prefs.getString("shield_daily_pnl", "0.0")?.toDoubleOrNull() ?: 0.0
    fun loadDailyShieldKill(): Boolean = prefs.getBoolean("shield_kill_triggered", false)

    companion object {
        fun defaultSettings(): JSONObject = JSONObject().apply {
            put("mode", "ZERO_FEE_SAFE")
            put("marketType", "FUTURES")
            put("activeSymbol", "BTC_USDT")
            put("timeframe", "Min5")
            put("watchlist", "BTC_USDT,ETH_USDT,SOL_USDT,BNB_USDT,XRP_USDT,DOGE_USDT,ADA_USDT,AVAX_USDT,SUI_USDT,LINK_USDT,DOT_USDT,LTC_USDT,BCH_USDT,NEAR_USDT,APT_USDT,TON_USDT,TRX_USDT,UNI_USDT,AAVE_USDT,OP_USDT,ARB_USDT,ENA_USDT,HYPE_USDT,PEPE_USDT,WIF_USDT,TIA_USDT,INJ_USDT,RENDER_USDT,WLD_USDT,SEI_USDT")
            put("minAiScore", 74)
            put("leverage", 5)
            put("riskUsdt", 25.0)
            put("accountBalanceUsdt", 500.0)
            put("rrTarget", 2.0)
            put("jitterMinMs", 900)
            put("jitterMaxMs", 2400)
            put("symbolCooldownSec", 300)
            put("maxOrdersPerHour", 6)
            put("dailyKillSwitchPct", 3.0)
            put("postOnlyEnforced", true)
            put("feeAwareGuard", true)
            put("apiMakerFeePct", 0.06)
            put("apiTakerFeePct", 0.08)
            put("notificationsEnabled", true)
            // v1.2 BTC correlation filter
            put("btcCorrEnabled", true)
            put("btcCorrExempt", "HYPE_USDT")
            // v1.2 Telegram notifications
            put("tgSignalsEnabled", true)
            put("tgTradesEnabled", true)
            // v1.2 GitHub OTA self-updater (owner hardcoded to vysochak1-collab)
            put("githubOwner", BuildConfig.GITHUB_OWNER)
            put("githubRepo", BuildConfig.DEFAULT_GITHUB_REPO)
            // v1.3 Real-time PC execution & Signal Freshness Guard
            put("pcBridgeEnabled", true)
            put("prepareAlertEnabled", true)
            put("maxEntryDriftPct", 0.25)
            put("maxChaseRatio", 0.42)
            put("signalTtlSec", 45)
            // v1.5 Deposit -> Auto Position Size & Safe Leverage Calculator
            put("riskPerTradePct", 2.0)
            put("maxSafeLeverage", 20)
            put("maxMarginSharePct", 25.0)
            // v1.7 Per-Coin Fee Detection & 30 Zero-Fee Watchlist
            put("zeroFeeOnlyFilter", false)
            // v2.0 Real Trading Separation, Dead-Coin Filter & Limit Order Watcher
            put("hideDeadCoins", true)
            put("minAtrPct", 0.16)
            put("maxSpreadPct", 0.085)
            put("limitWatchTtlMin", 20)
            put("simModeEnabled", false)
            // v2.0.2 7-Day Stability: Funding-Reset & Weekend Thin-Book Guards
            put("fundingGuardEnabled", true)
            put("weekendGuardEnabled", true)
            // v2.0.3 30-Day Monthly Cycle Protection
            put("maxAtrPct", 1.80)
            put("toxicQuarantineEnabled", true)
            put("defensiveRiskEnabled", true)
            // v2.0.4 24-Hour Intraday Session Guard
            put("intradaySessionGuardEnabled", true)
        }
    }
}
