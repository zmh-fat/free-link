package com.aibrowser.app.update

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 检查更新。
 *
 * GitHub 在部分网络下直连不通，所以**默认走加速镜像**，直连只作最后兜底：
 * 依次尝试 ghfast / ghproxy / gh-proxy，哪个先返回用哪个。
 *
 * 版本信息来源是仓库根目录的 update.json（跟着 Release 一起更新），
 * 只有一个小 JSON，比请求 GitHub API 省流量也不受限流影响。
 */
object UpdateChecker {

    data class Info(
        val version: String,
        val code: Int,
        val url: String,
        val notes: String
    )

    private const val RAW_PATH =
        "https://raw.githubusercontent.com/zmh-fat/free-link/main/update.json"

    /** 加速器前缀，按顺序尝试；空串代表直连兜底 */
    private val MIRRORS = listOf(
        "https://ghfast.top/",
        "https://ghproxy.net/",
        "https://gh-proxy.com/",
        ""
    )

    private const val PREF = "update_pref"
    private const val KEY_LAST_CHECK = "last_check_ms"

    /** 两次自动检查的最小间隔：12 小时 */
    private const val MIN_INTERVAL_MS = 12 * 60 * 60 * 1000L

    fun shouldAutoCheck(ctx: Context): Boolean {
        val last = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_CHECK, 0L)
        return System.currentTimeMillis() - last > MIN_INTERVAL_MS
    }

    fun markChecked(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
    }

    /**
     * @return 有新版本时返回信息；已是最新或全部镜像都失败时返回 null
     */
    suspend fun check(ctx: Context, currentCode: Int): Info? {
        val text = fetchText(RAW_PATH) ?: return null
        val info = runCatching { parse(text) }.getOrNull() ?: return null
        markChecked(ctx)
        return if (info.code > currentCode) info else null
    }

    /** 把一个 GitHub 地址套上加速器逐个试，返回第一个能拿到的文本 */
    private fun fetchText(githubUrl: String): String? {
        for (m in MIRRORS) {
            val url = if (m.isEmpty()) githubUrl else m + githubUrl
            val body = runCatching { httpGet(url) }.getOrNull()
            if (!body.isNullOrBlank()) return body
        }
        return null
    }

    private fun httpGet(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 8000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "FreeLink-Updater")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun parse(text: String): Info {
        val o = JSONObject(text)
        return Info(
            version = o.optString("version"),
            code = o.optInt("code", 0),
            url = o.optString("url"),
            notes = o.optString("notes")
        )
    }

    /**
     * 下载 APK 到应用缓存目录，返回本地文件；失败返回 null。
     * 同样走加速器，优先 ghfast（国内实测最快）。
     */
    fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit): java.io.File? {
        if (info.url.isBlank()) return null
        val dir = java.io.File(ctx.cacheDir, "update").apply { mkdirs() }
        val out = java.io.File(dir, "free-net-${info.version}.apk")
        if (out.exists() && out.length() > 1024 * 1024) return out

        for (m in MIRRORS) {
            val url = if (m.isEmpty()) info.url else m + info.url
            val ok = runCatching { downloadTo(url, out, onProgress) }.getOrDefault(false)
            if (ok && out.length() > 1024 * 1024) return out
            runCatching { if (out.exists()) out.delete() }
        }
        return null
    }

    private fun downloadTo(url: String, out: java.io.File, onProgress: (Int) -> Unit): Boolean {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "FreeLink-Updater")
        }
        return try {
            if (conn.responseCode !in 200..299) return false
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                out.outputStream().use { fos ->
                    val buf = ByteArray(8192)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                        }
                    }
                }
            }
            true
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
