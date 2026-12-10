package com.flippulse.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val ok: Boolean,
    val updateAvailable: Boolean,
    val currentVersion: String,
    val latestVersion: String,
    val tagName: String,
    val releaseNotes: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkApiAssetUrl: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
    val message: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("ok", ok)
        put("updateAvailable", updateAvailable)
        put("currentVersion", currentVersion)
        put("latestVersion", latestVersion)
        put("tagName", tagName)
        put("releaseNotes", releaseNotes)
        put("apkName", apkName)
        put("apkDownloadUrl", apkDownloadUrl)
        put("apkApiAssetUrl", apkApiAssetUrl)
        put("apkSizeBytes", apkSizeBytes)
        put("htmlUrl", htmlUrl)
        put("message", message)
    }
}

class GitHubUpdater(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Volatile
    var lastCheck: ReleaseInfo? = null
    @Volatile
    var downloadProgressPct: Int = 0
    @Volatile
    var isDownloading: Boolean = false
    @Volatile
    var statusText: String = "Готовий до перевірки оновлень"

    fun checkLatestRelease(owner: String, repo: String, patToken: String): ReleaseInfo {
        val cleanOwner = owner.trim().ifBlank { BuildConfig.GITHUB_OWNER }
        val cleanRepo = repo.trim().ifBlank { BuildConfig.DEFAULT_GITHUB_REPO }
        val currentVer = BuildConfig.VERSION_NAME
        statusText = "Перевірка GitHub ($cleanOwner/$cleanRepo)..."

        val url = "https://api.github.com/repos/$cleanOwner/$cleanRepo/releases/latest"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "FlipPulseAI/$currentVer")
            .get()
        if (patToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${patToken.trim()}")
        }

        val info = try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (resp.code == 404) {
                    ReleaseInfo(
                        ok = false,
                        updateAvailable = false,
                        currentVersion = currentVer,
                        latestVersion = currentVer,
                        tagName = "",
                        releaseNotes = "",
                        apkName = "",
                        apkDownloadUrl = "",
                        apkApiAssetUrl = "",
                        apkSizeBytes = 0L,
                        htmlUrl = "https://github.com/$cleanOwner/$cleanRepo",
                        message = "Репозиторій або реліз $cleanOwner/$cleanRepo не знайдено. Якщо репо приватний — додайте GitHub Token."
                    )
                } else if (!resp.isSuccessful) {
                    ReleaseInfo(
                        ok = false,
                        updateAvailable = false,
                        currentVersion = currentVer,
                        latestVersion = currentVer,
                        tagName = "",
                        releaseNotes = "",
                        apkName = "",
                        apkDownloadUrl = "",
                        apkApiAssetUrl = "",
                        apkSizeBytes = 0L,
                        htmlUrl = "https://github.com/$cleanOwner/$cleanRepo",
                        message = "GitHub API помилка (${resp.code}): ${body.take(100)}"
                    )
                } else {
                    val obj = JSONObject(body)
                    val tag = obj.optString("tag_name", "")
                    val latestVer = normalizeVersion(tag)
                    val notes = obj.optString("body", "Нова збірка FlipPulse AI").take(600)
                    val htmlUrl = obj.optString("html_url", "https://github.com/$cleanOwner/$cleanRepo/releases")
                    val assets = obj.optJSONArray("assets")

                    var apkName = ""
                    var dlUrl = ""
                    var apiAssetUrl = ""
                    var sizeBytes = 0L
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.optJSONObject(i) ?: continue
                            val name = a.optString("name", "")
                            if (name.endsWith(".apk", ignoreCase = true)) {
                                apkName = name
                                dlUrl = a.optString("browser_download_url", "")
                                apiAssetUrl = a.optString("url", "")
                                sizeBytes = a.optLong("size", 0L)
                                break
                            }
                        }
                    }

                    val hasUpdate = compareSemVer(latestVer, currentVer) > 0 && (dlUrl.isNotBlank() || apiAssetUrl.isNotBlank())
                    val msg = when {
                        apkName.isBlank() -> "Реліз $tag знайдено, але APK-файл ще не прикріплено."
                        hasUpdate -> "Доступне оновлення $tag (встановлено v$currentVer)"
                        else -> "У вас остання версія (v$currentVer · реліз $tag)"
                    }
                    ReleaseInfo(
                        ok = true,
                        updateAvailable = hasUpdate,
                        currentVersion = currentVer,
                        latestVersion = latestVer,
                        tagName = tag,
                        releaseNotes = notes,
                        apkName = apkName,
                        apkDownloadUrl = dlUrl,
                        apkApiAssetUrl = apiAssetUrl,
                        apkSizeBytes = sizeBytes,
                        htmlUrl = htmlUrl,
                        message = msg
                    )
                }
            }
        } catch (e: Exception) {
            ReleaseInfo(
                ok = false,
                updateAvailable = false,
                currentVersion = currentVer,
                latestVersion = currentVer,
                tagName = "",
                releaseNotes = "",
                apkName = "",
                apkDownloadUrl = "",
                apkApiAssetUrl = "",
                apkSizeBytes = 0L,
                htmlUrl = "https://github.com/$cleanOwner/$cleanRepo",
                message = "Помилка перевірки оновлень: ${e.message}"
            )
        }

        lastCheck = info
        statusText = info.message
        return info
    }

    fun downloadAndInstall(owner: String, repo: String, patToken: String, forceReinstall: Boolean = false): Pair<Boolean, String> {
        if (isDownloading) return false to "Завантаження вже триває ($downloadProgressPct%)"

        val release = lastCheck ?: checkLatestRelease(owner, repo, patToken)
        if (!release.ok || (release.apkDownloadUrl.isBlank() && release.apkApiAssetUrl.isBlank())) {
            return false to release.message
        }
        if (!release.updateAvailable && !forceReinstall) {
            return false to "Вже встановлено актуальну версію v${release.currentVersion}"
        }

        // Check Android 8+ permission to install unknown apps from FlipPulse AI
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            try {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
            } catch (_: Exception) {
            }
            statusText = "Увімкніть дозвіл на встановлення для FlipPulse AI і натисніть ще раз"
            return false to statusText
        }

        isDownloading = true
        downloadProgressPct = 1
        statusText = "Завантаження ${release.apkName}..."

        return try {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(updatesDir, "FlipPulse-AI-update.apk")
            if (outFile.exists()) outFile.delete()

            // For private repositories, GitHub requires downloading via asset API URL with Accept: application/octet-stream
            val useApiAsset = patToken.isNotBlank() && release.apkApiAssetUrl.isNotBlank()
            val targetUrl = if (useApiAsset) release.apkApiAssetUrl else release.apkDownloadUrl

            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", "FlipPulseAI/${BuildConfig.VERSION_NAME}")
                .get()
            if (useApiAsset) {
                reqBuilder.header("Authorization", "Bearer ${patToken.trim()}")
                reqBuilder.header("Accept", "application/octet-stream")
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    statusText = "Помилка завантаження APK (${resp.code})"
                    return false to statusText
                }
                val body = resp.body ?: return false to "Порожня відповідь сервера"
                val total = if (body.contentLength() > 0) body.contentLength() else release.apkSizeBytes

                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            copied += read
                            if (total > 0) {
                                downloadProgressPct = ((copied * 100L) / total).toInt().coerceIn(1, 99)
                                statusText = "Завантаження ${release.apkName}: $downloadProgressPct%"
                            }
                        }
                        output.flush()
                    }
                }
            }

            // Validate APK ZIP header (PK 03 04)
            if (!isValidApkZip(outFile)) {
                outFile.delete()
                statusText = "Файл APK пошкоджений або неповний"
                return false to statusText
            }

            downloadProgressPct = 100
            statusText = "Запуск встановлення ${release.tagName}..."

            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            true to "Оновлення ${release.tagName} готове — підтвердіть встановлення на екрані"
        } catch (e: Exception) {
            statusText = "Помилка оновлення: ${e.message}"
            false to statusText
        } finally {
            isDownloading = false
        }
    }

    suspend fun downloadAndInstallAsync(
        owner: String,
        repo: String,
        patToken: String,
        forceReinstall: Boolean = false
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        downloadAndInstall(owner, repo, patToken, forceReinstall)
    }

    private fun isValidApkZip(file: File): Boolean {
        if (!file.exists() || file.length() < 10_000L) return false
        return try {
            file.inputStream().use { ins ->
                val hdr = ByteArray(4)
                val n = ins.read(hdr)
                n == 4 && hdr[0] == 0x50.toByte() && hdr[1] == 0x4B.toByte() &&
                    hdr[2] == 0x03.toByte() && hdr[3] == 0x04.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getStatusJson(owner: String, repo: String, hasToken: Boolean): JSONObject = JSONObject().apply {
        put("currentVersion", BuildConfig.VERSION_NAME)
        put("versionCode", BuildConfig.VERSION_CODE)
        put("githubOwner", owner.ifBlank { BuildConfig.GITHUB_OWNER })
        put("githubRepo", repo.ifBlank { BuildConfig.DEFAULT_GITHUB_REPO })
        put("profileUrl", "https://github.com/${owner.ifBlank { BuildConfig.GITHUB_OWNER }}")
        put("hasGithubToken", hasToken)
        put("isDownloading", isDownloading)
        put("downloadProgressPct", downloadProgressPct)
        put("statusText", statusText)
        lastCheck?.let { put("lastCheck", it.toJson()) }
    }

    companion object {
        fun normalizeVersion(raw: String): String =
            raw.trim().removePrefix("v").removePrefix("V").substringBefore("-")

        fun compareSemVer(a: String, b: String): Int {
            val pa = normalizeVersion(a).split(".").map { it.toIntOrNull() ?: 0 }
            val pb = normalizeVersion(b).split(".").map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(pa.size, pb.size)
            for (i in 0 until maxLen) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }
    }
}
