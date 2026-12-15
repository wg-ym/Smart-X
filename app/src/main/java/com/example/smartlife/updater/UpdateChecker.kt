package com.example.smartlife.updater

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** GitHub 仓库信息，来自 BuildConfig，方便以后换仓库只改 build.gradle。 */
object UpdateSource {
    val latestUrl: String get() = "https://api.github.com/repos/" +
        com.example.smartlife.BuildConfig.UPDATE_OWNER + "/" +
        com.example.smartlife.BuildConfig.UPDATE_REPO + "/releases/latest"
}

/** 从一个 GitHub Release 里读出来的更新信息。 */
data class UpdateInfo(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val sizeBytes: Long,
    val htmlUrl: String
)

/** 检查更新的结果。 */
sealed interface UpdateCheck {
    data class Newer(val info: UpdateInfo) : UpdateCheck
    data class UpToDate(val current: String) : UpdateCheck
    data class Failure(val message: String) : UpdateCheck
}

/**
 * 检查更新 / 下载 APK。
 *
 * 没有引入 okhttp（离线构建拿不到依赖），这里直接用 HttpURLConnection + org.json。
 * 读的是仓库的「latest release」，版本号取 tag_name（例如 v1.0.1），
 * APK 取 assets 里第一个 .apk 文件。
 */
object UpdateChecker {

    private const val TAG = "UpdateChecker"

    /** 把 "v1.2.3" / "1.2.3-beta" 这类字符串切成数字段，用于比较。 */
    internal fun versionParts(raw: String): List<Int> {
        // 先砍掉 -beta / +build 这类后缀：它们不影响「哪个版本更新」，
        // 留着会被切成额外的数字段，把 1.2.3-beta.1 变成 [1,2,3,1] 从而误判成比 1.2.3 新。
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+').substringBefore('_')
        return trimmed.split('.')
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }
            .ifEmpty { listOf(0) }
    }

    /** remote 是否比 current 新。段数不同时短的一侧补 0。 */
    internal fun isNewer(remote: String, current: String): Boolean {
        val a = versionParts(remote)
        val b = versionParts(current)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** 拉取最新 release 并和 [currentVersion] 比较。 */
    suspend fun check(currentVersion: String): UpdateCheck = withContext(Dispatchers.IO) {
        val url = UpdateSource.latestUrl
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SmartX-UpdateChecker")
            }
            val code = connection.responseCode
            if (code == 404) {
                // 仓库还没发过 release，是正常状态，不该提示成错误。
                return@withContext UpdateCheck.UpToDate(currentVersion)
            }
            if (code != 200) {
                Log.w(TAG, "检查更新失败：HTTP $code")
                return@withContext UpdateCheck.Failure("检查更新失败：HTTP $code")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim().ifBlank {
                return@withContext UpdateCheck.Failure("最新版本信息里没有版本号")
            }
            val notes = json.optString("body").trim()
            val htmlUrl = json.optString("html_url").trim()

            var apkUrl = ""
            var apkName = ""
            var size = 0L
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        apkName = name
                        size = asset.optLong("size")
                        break
                    }
                }
            }
            if (!isNewer(tag, currentVersion)) {
                return@withContext UpdateCheck.UpToDate(currentVersion)
            }
            if (apkUrl.isBlank()) {
                return@withContext UpdateCheck.Failure("发现新版本 $tag，但这次 release 里没有 .apk 文件")
            }
            UpdateCheck.Newer(
                UpdateInfo(
                    version = tag,
                    notes = notes,
                    apkUrl = apkUrl,
                    apkName = apkName,
                    sizeBytes = size,
                    htmlUrl = htmlUrl
                )
            )
        } catch (e: Exception) {
            Log.w(TAG, "检查更新出错：" + (e.message ?: e.javaClass.simpleName))
            UpdateCheck.Failure("检查更新失败：" + (e.message ?: "网络不可用"))
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * 下载 APK 到应用私有的外部目录，卸载后自动清理，不需要存储权限。
     * 先写 .part 再重命名，避免下载中断留下一个能点安装的半个文件。
     */
    suspend fun download(
        directory: File,
        info: UpdateInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val target = File(directory, info.apkName.ifBlank { "SmartX-${info.version}.apk" })
        val part = File(directory, target.name + ".part")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "SmartX-UpdateChecker")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("下载失败：HTTP $code")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                    output.flush()
                }
            }
            if (downloaded <= 0L) throw IllegalStateException("下载到的文件是空的")
            if (info.sizeBytes > 0L && downloaded != info.sizeBytes) {
                throw IllegalStateException("下载不完整：$downloaded / ${info.sizeBytes} 字节")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            target
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            connection?.disconnect()
        }
    }
}
