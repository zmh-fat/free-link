package com.aibrowser.app.update

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 检查更新（Ocean 独立站 v2.0）。
 *
 * 数据来自自家服务器 `GET /api/app/version`：
 *   {"latest":"26.0.6.56","min_supported":"26.0.6.56",
 *    "url":"http://189.24.78.12/ocean-app-26.0.6.56.apk",
 *    "notes":"...","force":false}
 *
 * 规则：
 *  - 本地 < min_supported  → 强制更新（不可跳过）
 *  - 本地 < latest         → 提示更新（可稍后）
 *  - 其它                  → 不提示
 *
 * 不再依赖 GitHub：域名固定、包也在自家服务器上。
 */
object UpdateChecker {

    /** 静态清单：nginx 直接返回，不依赖 api.py 的路由（训练师改代码也不会受影响） */
    private const val VERSION_JSON = "http://189.24.78.12/version.json"

    /** 特别版自己的清单 */
    private const val VERSION_JSON_TF = "http://189.24.78.12/touchfish.json"

    /** 备用：万一以后 /api/app/version 又有了，也认 */
    private const val VERSION_API = "http://189.24.78.12/api/app/version"

    private const val PREF = "update_pref"
    private const val KEY_LAST_CHECK = "last_check_ms"
    /** 两次自动检查的最小间隔：6 小时 */
    private const val MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L

    data class Info(
        val latest: String,
        val minSupported: String,
        val url: String,
        val notes: String,
        val force: Boolean
    )

    /**
     * 排序用的版本标识。
     *
     * 显示名（1.1.1）和排序名（26000660）分开：
     * 如果直接比字符串，1.1.1 会小于 26.0.6.59，永远提示不了更新。
     * 所以清单里带了 build 号就优先用它，没有才退回按点比较。
     */
    private fun newer(ctx: android.content.Context, o: JSONObject): Boolean {
        val remoteBuild = o.optLong("build", 0L)
        val minBuild = o.optLong("min_build", 0L)
        val localBuild = com.aibrowser.app.BuildConfig.VERSION_CODE.toLong()
        return if (remoteBuild > 0) {
            remoteBuild > localBuild
        } else {
            compare(o.optString("latest"), com.aibrowser.app.BuildConfig.VERSION_NAME) > 0
        }
    }

    private fun mustUpdate(ctx: android.content.Context, o: JSONObject): Boolean {
        if (o.optBoolean("force", false)) return true
        val minBuild = o.optLong("min_build", 0L)
        val localBuild = com.aibrowser.app.BuildConfig.VERSION_CODE.toLong()
        if (minBuild > 0) return minBuild > localBuild
        return compare(
            o.optString("min_supported"),
            com.aibrowser.app.BuildConfig.VERSION_NAME
        ) > 0
    }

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
     * @param currentVersion BuildConfig.VERSION_NAME，例如 "26.0.6.56"
     * @return 需要更新时返回信息；已是最新或接口不通返回 null
     */
    fun check(ctx: Context, currentVersion: String): Info? {
        // 特别版走自己的清单，主版走主版清单 —— 都走自己的服务器
        val mainManifest = if (com.aibrowser.app.Brand.IS_TOUCHFISH) VERSION_JSON_TF else VERSION_JSON
        val text = runCatching { httpGet(mainManifest) }.getOrNull()
            ?: (if (com.aibrowser.app.Brand.IS_TOUCHFISH) null
                else runCatching { httpGet(VERSION_API) }.getOrNull())
            ?: return null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        markChecked(ctx)

        val latest = o.optString("latest").trim()
        if (latest.isBlank()) return null
        val minSupported = o.optString("min_supported").trim().ifBlank { latest }
        val url = o.optString("url").trim()
        if (url.isBlank()) return null

        if (!newer(ctx, o)) return null

        return Info(
            latest = latest,
            minSupported = minSupported,
            url = url,
            notes = o.optString("notes"),
            force = mustUpdate(ctx, o)
        )
    }

    /** 版本号比较：按点分段数值比较，"26.0.6.56" > "26.0.6.9" */
    fun compare(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").split(".", "-", "+")
        val pb = b.trim().removePrefix("v").split(".", "-", "+")
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa.getOrNull(i)?.toIntOrNull() ?: 0
            val y = pb.getOrNull(i)?.toIntOrNull() ?: 0
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    // ------------------------------------------------------------------ 下载

    fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit): java.io.File? {
        val dir = java.io.File(ctx.cacheDir, "update").apply { mkdirs() }
        val out = java.io.File(dir, "ocean-${info.latest}.apk")
        if (out.exists() && out.length() > 1024 * 1024) return out
        return runCatching {
            val ok = downloadTo(info.url, out, onProgress)
            if (ok && out.length() > 1024 * 1024) out else null
        }.getOrNull()
    }

    private fun downloadTo(url: String, out: java.io.File, onProgress: (Int) -> Unit): Boolean {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 20000
            instanceFollowRedirects = true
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

    private fun httpGet(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 8000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
