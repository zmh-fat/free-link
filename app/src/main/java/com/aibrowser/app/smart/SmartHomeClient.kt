package com.aibrowser.app.smart

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 多点智能 · 中枢客户端（按《接口规范 v1.0》实现）
 *
 * 约定要点：
 *  - 鉴权：Authorization: Bearer <device_token>
 *  - 设备 id 与 Home Assistant 的 entity_id 同格式（light.living_room）
 *  - 控制是**异步语义**：返回 ok 只代表已受理，UI 先乐观更新，3 秒后回查
 *  - 错误码：401 token 失效 / 404 设备不存在 / 409 离线 / 422 越界 / 429 太频繁 / 504 超时
 */
object SmartHomeClient {

    private const val PREF = "smart_home"
    private const val K_BASE = "hub_url"
    private const val K_TOKEN = "hub_token"
    private const val K_NAME = "hub_name"

    const val DEMO_BASE = "http://189.24.78.12/hub/v1"
    const val DEMO_TOKEN = "ocean-hub-demo-token"

    // ------------------------------------------------------------------ 配置

    fun baseUrl(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(K_BASE, DEMO_BASE).orEmpty()

    fun token(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(K_TOKEN, DEMO_TOKEN).orEmpty()

    fun hubName(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(K_NAME, "").orEmpty()

    fun save(ctx: Context, base: String, token: String, name: String = "") {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(K_BASE, base.trim().trimEnd('/'))
            .putString(K_TOKEN, token.trim())
            .putString(K_NAME, name)
            .apply()
    }

    fun clearToken(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .remove(K_TOKEN).apply()
    }

    // ------------------------------------------------------------------ 数据

    enum class Type { LIGHT, CLIMATE, COVER, SWITCH, SENSOR, OTHER }

    data class Device(
        val id: String,
        val name: String,
        val room: String,
        val type: Type,
        val online: Boolean,
        val readonly: Boolean,
        val state: JSONObject
    ) {
        val brandIcon: String
            get() = when (type) {
                Type.LIGHT -> "💡"
                Type.CLIMATE -> "❄️"
                Type.COVER -> "🪟"
                Type.SWITCH -> "🔌"
                Type.SENSOR -> "🌡️"
                else -> "❓"
            }
    }

    data class Hub(val name: String, val version: String, val online: Boolean)

    data class DevicesResult(val hub: Hub, val devices: List<Device>)

    data class Scene(val id: String, val name: String, val icon: String)

    data class CallResult(val ok: Boolean, val message: String = "")

    // ------------------------------------------------------------------ 接口

    fun health(ctx: Context): CallResult {
        val (code, body) = get(ctx, "/health")
        if (code != 200) return CallResult(false, describe(code, body))
        val j = runCatching { JSONObject(body) }.getOrNull()
        return if (j?.optBoolean("ok") == true) {
            CallResult(true, j.optString("hub"))
        } else CallResult(false, "中枢返回异常")
    }

    fun devices(ctx: Context): DevicesResult? {
        val (code, body) = get(ctx, "/devices")
        if (code != 200) throw SmartException(describe(code, body))
        val j = runCatching { JSONObject(body) }.getOrNull()
            ?: throw SmartException("返回不是 JSON")
        val hubObj = j.optJSONObject("hub")
        val hub = Hub(
            hubObj?.optString("name").orEmpty().ifBlank { "Ocean Hub" },
            hubObj?.optString("version").orEmpty(),
            hubObj?.optBoolean("online", true) ?: true
        )
        val arr = j.optJSONArray("devices") ?: JSONArray()
        val list = ArrayList<Device>()
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            list.add(
                Device(
                    id = d.optString("id"),
                    name = d.optString("name"),
                    room = d.optString("room"),
                    type = when (d.optString("type")) {
                        "light" -> Type.LIGHT
                        "climate" -> Type.CLIMATE
                        "cover" -> Type.COVER
                        "switch" -> Type.SWITCH
                        "sensor" -> Type.SENSOR
                        else -> Type.OTHER
                    },
                    online = d.optBoolean("online", true),
                    readonly = d.optBoolean("readonly", false),
                    state = d.optJSONObject("state") ?: JSONObject()
                )
            )
        }
        return DevicesResult(hub, list)
    }

    fun device(ctx: Context, id: String): Device? {
        val (code, body) = get(ctx, "/devices/$id")
        if (code != 200) return null
        val d = runCatching { JSONObject(body) }.getOrNull() ?: return null
        return Device(
            d.optString("id"), d.optString("name"), d.optString("room"),
            when (d.optString("type")) {
                "light" -> Type.LIGHT
                "climate" -> Type.CLIMATE
                "cover" -> Type.COVER
                "switch" -> Type.SWITCH
                "sensor" -> Type.SENSOR
                else -> Type.OTHER
            },
            d.optBoolean("online", true),
            d.optBoolean("readonly", false),
            d.optJSONObject("state") ?: JSONObject()
        )
    }

    /** 控制设备：body 例如 {"on":true} / {"brightness":60} / {"open":70} */
    fun set(ctx: Context, id: String, patch: JSONObject): CallResult {
        val (code, body) = post(ctx, "/devices/$id/set", patch)
        return if (code == 200) {
            CallResult(true, runCatching { JSONObject(body).optString("request_id") }.getOrDefault(""))
        } else {
            CallResult(false, describe(code, body))
        }
    }

    fun scenes(ctx: Context): List<Scene> {
        val (code, body) = get(ctx, "/scenes")
        if (code != 200) return emptyList()
        val j = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val arr = j.optJSONArray("scenes") ?: return emptyList()
        val out = ArrayList<Scene>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            out.add(Scene(s.optString("id"), s.optString("name"), s.optString("icon")))
        }
        return out
    }

    fun runScene(ctx: Context, id: String): CallResult {
        val (code, body) = post(ctx, "/scenes/$id/run", JSONObject())
        return if (code == 200) CallResult(true) else CallResult(false, describe(code, body))
    }

    /** 自然语言交给中枢 AI 执行 */
    fun assistant(ctx: Context, text: String): JSONObject? {
        val (code, body) = post(ctx, "/assistant", JSONObject().put("text", text))
        if (code != 200) return null
        return runCatching { JSONObject(body) }.getOrNull()
    }

    // ------------------------------------------------------------------ HTTP

    class SmartException(message: String) : Exception(message)

    private fun get(ctx: Context, path: String): Pair<Int, String> =
        request(ctx, path, "GET", null)

    private fun post(ctx: Context, path: String, body: JSONObject): Pair<Int, String> =
        request(ctx, path, "POST", body)

    private fun request(
        ctx: Context,
        path: String,
        method: String,
        body: JSONObject?
    ): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(baseUrl(ctx).trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 6000
                readTimeout = 12000
                val tk = token(ctx)
                if (tk.isNotBlank()) setRequestProperty("Authorization", "Bearer $tk")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            // 401 立即清 token，下次会提示重新配对
            if (code == 401) clearToken(ctx)
            code to text
        } catch (e: Exception) {
            -1 to (e.message ?: "网络错误")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 把错误码翻译成人话（规范第五节） */
    fun describe(code: Int, body: String): String {
        val detail = runCatching { JSONObject(body).optString("detail") }.getOrDefault("")
        return when (code) {
            401 -> "配对已失效，请重新配对中枢"
            404 -> detail.ifBlank { "设备不存在" }
            409 -> detail.ifBlank { "设备离线" }
            422 -> detail.ifBlank { "参数超出范围" }
            429 -> "操作太频繁了，慢一点"
            504 -> detail.ifBlank { "设备 10 秒无响应" }
            -1 -> "连不上中枢"
            else -> detail.ifBlank { "请求失败（$code）" }
        }
    }
}
