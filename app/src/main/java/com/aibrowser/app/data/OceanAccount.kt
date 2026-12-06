package com.aibrowser.app.data

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ocean 独立站（v2.0）的账号与名额。
 *
 * 与 v1.x 最大的区别：**对话不再是随时可用**。
 *  - 必须先登录拿 token（X-Token 头）
 *  - 只有【每周六 18:00–22:00】开放，每周 20 个名额
 *  - 未登录 401、未开放/无名额 403、后端离线 503
 *
 * 这里只管账号与名额，不碰对话。
 */
object OceanAccount {

    /** 独立站地址（固定 IP，长期有效） */
    const val BASE = "http://189.24.78.12"

    private const val PREF = "ocean_account"
    private const val K_TOKEN = "token"
    private const val K_USER = "user_id"
    private const val K_KEY = "api_key"
    private const val K_CONTACT = "contact"

    data class Slot(
        val open: Boolean,
        val remaining: Int,
        val total: Int,
        val nextOpen: String,
        val window: String
    )

    data class Result2(val ok: Boolean, val message: String)

    // ------------------------------------------------------------------ 本地状态

    fun token(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_TOKEN, "").orEmpty()

    fun userId(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_USER, "").orEmpty()

    fun contact(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_CONTACT, "").orEmpty()

    fun loggedIn(ctx: Context): Boolean = token(ctx).isNotBlank()

    fun logout(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun save(ctx: Context, token: String, userId: String, apiKey: String, contact: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(K_TOKEN, token)
            .putString(K_USER, userId)
            .putString(K_KEY, apiKey)
            .putString(K_CONTACT, contact)
            .apply()
    }

    // ------------------------------------------------------------------ 登录

    /** 手机号 11 位或邮箱；当前不发验证码，输入即登录 */
    fun login(ctx: Context, contact: String): Result2 {
        val body = JSONObject().put("contact", contact.trim())
        val resp = post(ctx, "/api/login", body, needToken = false)
        if (resp.first != 200) {
            return Result2(false, extractDetail(resp.second).ifBlank { "登录失败（${resp.first}）" })
        }
        val j = runCatching { JSONObject(resp.second) }.getOrNull()
            ?: return Result2(false, "登录返回格式不对")
        val token = j.optString("token")
        if (token.isBlank()) return Result2(false, "没有拿到 token")
        save(
            ctx,
            token = token,
            userId = j.optString("user_id"),
            apiKey = j.optString("api_key"),
            contact = contact.trim()
        )
        return Result2(true, "已登录：" + j.optString("user_id"))
    }

    fun logoutRemote(ctx: Context) {
        runCatching { post(ctx, "/api/logout", JSONObject(), needToken = true) }
        logout(ctx)
    }

    // ------------------------------------------------------------------ 名额

    fun slot(ctx: Context): Slot? {
        val resp = get(ctx, "/api/slot", needToken = false)
        if (resp.first != 200) return null
        return runCatching {
            val j = JSONObject(resp.second)
            Slot(
                open = j.optBoolean("open", false),
                remaining = j.optInt("remaining", 0),
                total = j.optInt("total", 0),
                nextOpen = j.optString("next_open"),
                window = j.optString("window")
            )
        }.getOrNull()
    }

    fun reserve(ctx: Context): Result2 {
        if (!loggedIn(ctx)) return Result2(false, "请先登录 Ocean 账号")
        val resp = post(ctx, "/api/slot/reserve", JSONObject(), needToken = true)
        val j = runCatching { JSONObject(resp.second) }.getOrNull()
        return when (resp.first) {
            200 -> Result2(true, j?.optString("message").orEmpty().ifBlank { "抢到了" })
            401 -> Result2(false, "登录已失效，请重新登录")
            403 -> Result2(false, j?.optString("detail").orEmpty().ifBlank { "当前不可抢" })
            else -> Result2(false, "服务器暂时无法使用")
        }
    }

    // ------------------------------------------------------------------ HTTP

    private fun get(ctx: Context, path: String, needToken: Boolean): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 8000
                if (needToken && loggedIn(ctx)) {
                    setRequestProperty("X-Token", token(ctx))
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } catch (e: Exception) {
            -1 to (e.message ?: "网络错误")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun post(
        ctx: Context,
        path: String,
        body: JSONObject,
        needToken: Boolean
    ): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (needToken && loggedIn(ctx)) {
                    setRequestProperty("X-Token", token(ctx))
                }
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } catch (e: Exception) {
            -1 to (e.message ?: "网络错误")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun extractDetail(text: String): String =
        runCatching { JSONObject(text).optString("detail") }.getOrDefault("")
}
