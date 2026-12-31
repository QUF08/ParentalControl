package com.pgkchamps.parentalcontrol.monitor

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.pgkchamps.parentalcontrol.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.TimeUnit

data class GitHubReleaseInfo(
    val tagName: String,
    val versionCode: Int,
    val apkDownloadUrl: String,
    val releaseNotes: String
)

class UpdateManager(context: Context) {

    private val appContext = context.applicationContext
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * Проверяет последний релиз на GitHub.
     * Формат тега ожидается вида "v1.0.2" или "v2" или "1.0.2+3" (число после '+' или последняя цифра = versionCode).
     */
    suspend fun checkLatestRelease(
        repo: String = MonitorContract.GITHUB_REPO
    ): Result<GitHubReleaseInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("GitHub API вернул код ${response.code}")
                }
                val body = response.body?.string() ?: error("Пустой ответ от GitHub")
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "")
                val notes = json.optString("body", "")
                val assets = json.optJSONArray("assets")

                var apkUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "")
                            break
                        }
                    }
                }
                if (apkUrl.isBlank()) return@runCatching null

                val parsedCode = parseVersionCodeFromTag(tag)
                GitHubReleaseInfo(
                    tagName = tag,
                    versionCode = parsedCode,
                    apkDownloadUrl = apkUrl,
                    releaseNotes = notes
                )
            }
        }
    }

    suspend fun downloadAndInstallSilently(apkUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val apkFile = File(appContext.cacheDir, "update.apk")
            if (apkFile.exists()) apkFile.delete()

            val request = Request.Builder().url(apkUrl).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Ошибка скачивания APK: ${response.code}")
                val body = response.body ?: error("Пустое тело APK")
                body.byteStream().use { input ->
                    apkFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }

            installApkViaPackageInstaller(apkFile)
        }
    }

    private fun installApkViaPackageInstaller(apkFile: File) {
        val installer = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }

        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)

        session.use { s ->
            FileInputStream(apkFile).use { input ->
                s.openWrite("parental_update", 0, apkFile.length()).use { output ->
                    input.copyTo(output)
                    s.fsync(output)
                }
            }

            val intent = Intent(appContext, UpdateResultReceiver::class.java)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(appContext, sessionId, intent, flags)
            s.commit(pendingIntent.intentSender)
        }
    }

    private fun parseVersionCodeFromTag(tag: String): Int {
        // Если тег вида "v1.0.2+5", берём число после '+'
        val plusPart = tag.substringAfter('+', "")
        plusPart.toIntOrNull()?.let { return it }

        // Иначе собираем цифры: например "v1.0.2" -> 102, или сравниваем с BuildConfig.VERSION_CODE
        val digits = tag.filter { it.isDigit() }
        return digits.toIntOrNull() ?: (BuildConfig.VERSION_CODE + 1)
    }
}