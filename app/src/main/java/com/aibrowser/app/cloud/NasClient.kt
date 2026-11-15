package com.aibrowser.app.cloud

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** NAS 状态。 */
data class NasStatus(
    val service: String,
    val version: String,
    val host: String,
    val ip: String,
    val port: Int,
    val uptimeSec: Long,
    val totalBytes: Long,
    val usedBytes: Long,
    val freeBytes: Long,
    val fileCount: Int
) {
    val usedRatio: Float
        get() = if (totalBytes <= 0) 0f else (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

/** NAS 上的一个条目。 */
data class NasEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val mtime: Long
)

/**
 * 云空间客户端：对接设备上 /nas/simple_server.py 的 HTTP 接口。
 * 全都是阻塞调用，调用方负责放到 IO 线程。
 */
object NasClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun url(base: String, api: String, params: Map<String, String> = emptyMap()): String {
        val sb = StringBuilder(base.trim().trimEnd('/')).append(api)
        if (params.isNotEmpty()) {
            sb.append('?')
            sb.append(
                params.entries.joinToString("&") { (k, v) ->
                    "$k=" + URLEncoder.encode(v, "UTF-8")
                }
            )
        }
        return sb.toString()
    }

    private fun get(base: String, api: String, params: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url(base, api, params)).get().build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            return body
        }
    }

    private fun post(base: String, api: String, params: Map<String, String>, body: ByteArray): String {
        val req = Request.Builder()
            .url(url(base, api, params))
            .post(body.toRequestBody(null))
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RuntimeException(errorOf(text) ?: "HTTP ${resp.code}")
            }
            return text
        }
    }

    private fun errorOf(text: String): String? = runCatching {
        (JSONTokener(text).nextValue() as JSONObject).optString("error").takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun obj(text: String): JSONObject {
        val v = JSONTokener(text).nextValue()
        if (v !is JSONObject) throw RuntimeException("返回格式不对")
        if (!v.optBoolean("ok", false)) throw RuntimeException(v.optString("error", "请求失败"))
        return v
    }

    fun status(base: String): NasStatus {
        val o = obj(get(base, "/api/status"))
        return NasStatus(
            service = o.optString("service", "NAS"),
            version = o.optString("version"),
            host = o.optString("host"),
            ip = o.optString("ip"),
            port = o.optInt("port", 8000),
            uptimeSec = o.optLong("uptimeSec"),
            totalBytes = o.optLong("totalBytes"),
            usedBytes = o.optLong("usedBytes"),
            freeBytes = o.optLong("freeBytes"),
            fileCount = o.optInt("fileCount")
        )
    }

    fun list(base: String, path: String): List<NasEntry> {
        val o = obj(get(base, "/api/list", mapOf("path" to path)))
        val arr = o.optJSONArray("entries") ?: return emptyList()
        val out = ArrayList<NasEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            out.add(
                NasEntry(
                    name = e.optString("name"),
                    path = e.optString("path"),
                    isDir = e.optBoolean("isDir"),
                    size = e.optLong("size"),
                    mtime = e.optLong("mtime")
                )
            )
        }
        return out
    }

    fun mkdir(base: String, path: String) {
        obj(post(base, "/api/mkdir", mapOf("path" to path), ByteArray(0)))
    }

    fun delete(base: String, path: String) {
        obj(post(base, "/api/delete", mapOf("path" to path), ByteArray(0)))
    }

    fun upload(base: String, dir: String, name: String, data: ByteArray) {
        obj(post(base, "/api/upload", mapOf("path" to dir, "name" to name), data))
    }

    fun download(base: String, path: String): ByteArray {
        val req = Request.Builder()
            .url(url(base, "/api/download", mapOf("path" to path)))
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    /** 流式下载到本地文件，避免把大文件整个读进内存。 */
    fun downloadTo(base: String, path: String, dest: java.io.File) {
        val req = Request.Builder()
            .url(url(base, "/api/download", mapOf("path" to path)))
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val body = resp.body ?: throw RuntimeException("响应为空")
            dest.parentFile?.mkdirs()
            dest.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
        }
    }

    /** 流式上传（用 SAF 选到的文件直接灌进去）。 */
    fun uploadStream(base: String, dir: String, name: String, body: okhttp3.RequestBody) {
        val req = Request.Builder()
            .url(url(base, "/api/upload", mapOf("path" to dir, "name" to name)))
            .post(body)
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RuntimeException(errorOf(text) ?: "HTTP ${resp.code}")
            }
            obj(text)
        }
    }
}

/** 云空间地址的本地存储。 */
object NasStore {

    private const val PREF = "cloud_nas"
    private const val KEY_URL = "base_url"

    /** 默认地址：这台 NAS 的固定入口（经电脑中转）。可在云空间里改。 */
    const val DEFAULT_URL = "http://192.168.1.92:18000"

    fun baseUrl(ctx: Context): String {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return sp.getString(KEY_URL, DEFAULT_URL)?.takeIf { it.isNotBlank() } ?: DEFAULT_URL
    }

    fun setBaseUrl(ctx: Context, url: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_URL, url.trim().trimEnd('/')).apply()
    }
}
