package com.aibrowser.app.data

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * TouchFish Auth · OIDC 客户端（Authorization Code + PKCE）
 *
 * 文档：
 *   Issuer      https://auth.ils.touchfish.xin
 *   Authorize   https://auth.ils.touchfish.xin/authorize
 *   Token       https://auth.ils.touchfish.xin/token
 *   UserInfo    https://auth.ils.touchfish.xin/api/userinfo
 *   Discovery   https://auth.ils.touchfish.xin/.well-known/openid-configuration
 *
 * 登录方式（由 TouchFish Auth 页面提供）：
 *   TouchFish 账号密码 / TouchFish V5 账号 / GitHub / Google / CP-OAuth
 *
 * 公开客户端，无 secret，用 S256 PKCE 换 token；回调走 loopback：
 *   http://127.0.0.1:18930/callback
 * 需要在 TouchFish Auth 控制台「新建应用」，把上面的回调地址填进去，拿到 client_id。
 *
 * 以后 App 里所有功能（Ocean、设备、订阅…）都可用这个身份，实现「一个账号登全部」。
 */
object TouchFishAuth {

    const val ISSUER = "https://auth.ils.touchfish.xin"
    const val AUTHORIZE = ISSUER + "/authorize"
    const val TOKEN = ISSUER + "/token"
    const val USERINFO = ISSUER + "/api/userinfo"
    const val REDIRECT = "http://127.0.0.1:18930/callback"
    const val SCOPE = "openid profile email"

    private const val PREF = "touchfish_auth"
    private const val K_CLIENT_ID = "client_id"
    private const val K_TOKEN = "access_token"
    private const val K_ID_TOKEN = "id_token"
    private const val K_REFRESH = "refresh_token"
    private const val K_NAME = "name"
    private const val K_USERNAME = "username"
    private const val K_EMAIL = "email"
    private const val K_SUB = "sub"
    private const val K_VERIFIER = "pkce_verifier"
    private const val K_STATE = "pkce_state"

    // ------------------------------------------------------------------ 状态

    fun clientId(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_CLIENT_ID, "").orEmpty()

    fun setClientId(ctx: Context, id: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(K_CLIENT_ID, id.trim()).apply()
    }

    fun token(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_TOKEN, "").orEmpty()

    fun loggedIn(ctx: Context): Boolean = token(ctx).isNotBlank()

    fun name(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_NAME, "").orEmpty()

    fun username(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_USERNAME, "").orEmpty()

    fun email(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_EMAIL, "").orEmpty()

    fun sub(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_SUB, "").orEmpty()

    fun displayName(ctx: Context): String =
        name(ctx).ifBlank { username(ctx) }.ifBlank { email(ctx) }.ifBlank { "已登录" }

    fun logout(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .remove(K_TOKEN).remove(K_ID_TOKEN).remove(K_REFRESH)
            .remove(K_NAME).remove(K_USERNAME).remove(K_EMAIL).remove(K_SUB)
            .apply()
    }

    // ------------------------------------------------------------------ PKCE

    /** 生成授权的完整 URL，并把 verifier / state 暂存起来供回调校验 */
    fun startUrl(ctx: Context): String {
        val clientId = clientId(ctx)
        val verifier = randomString(64)
        val state = randomString(24)
        val challenge = base64Url(sha256(verifier))
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(K_VERIFIER, verifier)
            .putString(K_STATE, state)
            .apply()
        return AUTHORIZE + "?" +
                "response_type=code" +
                "&client_id=" + enc(clientId) +
                "&redirect_uri=" + enc(REDIRECT) +
                "&scope=" + enc(SCOPE) +
                "&state=" + enc(state) +
                "&code_challenge=" + enc(challenge) +
                "&code_challenge_method=S256"
    }

    fun checkState(ctx: Context, state: String): Boolean =
        state.isNotBlank() &&
                state == ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(K_STATE, "")

    /** 回调里拿到 code 后换 token，再拉一次 userinfo */
    fun exchange(ctx: Context, code: String): String? {
        val verifier = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(K_VERIFIER, "").orEmpty()
        val form = "grant_type=authorization_code" +
                "&code=" + enc(code) +
                "&redirect_uri=" + enc(REDIRECT) +
                "&client_id=" + enc(clientId(ctx)) +
                "&code_verifier=" + enc(verifier)
        val (status, body) = postForm(TOKEN, form)
        if (status != 200) return "换 token 失败（$status）"
        val j = runCatching { JSONObject(body) }.getOrNull() ?: return "返回不是 JSON"
        val access = j.optString("access_token")
        if (access.isBlank()) {
            return "没有拿到 access_token：" + j.optString("error_description").ifBlank { j.optString("error") }
        }
        val edit = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(K_TOKEN, access)
            .putString(K_ID_TOKEN, j.optString("id_token"))
            .putString(K_REFRESH, j.optString("refresh_token"))
        edit.apply()
        fetchUserInfo(ctx)
        return null
    }

    /** 拉 userinfo 补全名字 / 邮箱 */
    fun fetchUserInfo(ctx: Context) {
        var conn: HttpURLConnection? = null
        runCatching {
            conn = (URL(USERINFO).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("Authorization", "Bearer " + token(ctx))
                setRequestProperty("Accept", "application/json")
            }
            if (conn!!.responseCode in 200..299) {
                val text = conn!!.inputStream.bufferedReader().use { it.readText() }
                val j = JSONObject(text)
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString(K_NAME, j.optString("name"))
                    .putString(K_USERNAME, j.optString("preferred_username"))
                    .putString(K_EMAIL, j.optString("email"))
                    .putString(K_SUB, j.optString("sub"))
                    .apply()
            }
        }
        runCatching { conn?.disconnect() }
    }

    // ------------------------------------------------------------------ HTTP

    private fun postForm(url: String, form: String): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept", "application/json")
            }
            conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to (stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } catch (e: Exception) {
            -1 to (e.message ?: "")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    // ------------------------------------------------------------------ 工具

    private fun sha256(s: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.US_ASCII))

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun randomString(n: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val rnd = SecureRandom()
        val sb = StringBuilder(n)
        repeat(n) { sb.append(chars[rnd.nextInt(chars.length)]) }
        return sb.toString()
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /**
     * 直接跳到某个第三方登录（github / google / tfv5 / cpoauth …）。
     *
     * 用 TouchFish Auth 的 /api/auth/oauth/{provider}/start，
     * 登录成功后它会把用户送回我们给定的 authorize 地址，继续走 OIDC 授权流程。
     */
    fun providerStart(ctx: Context, provider: String): String {
        val authorize = startUrl(ctx)
        return ISSUER + "/api/auth/oauth/" + enc(provider) + "/start?redirect=" + enc(authorize)
    }

    /** 回调地址判断 */
    fun isCallback(uri: Uri?): Boolean =
        uri != null && uri.toString().startsWith(REDIRECT)
}
