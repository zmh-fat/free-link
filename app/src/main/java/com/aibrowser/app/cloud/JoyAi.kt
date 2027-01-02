package com.aibrowser.app.cloud

import android.content.Context
import com.aibrowser.app.data.OceanAccount
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/** JoyAI-VL-Interaction 实时交互客户端（JD Cloud JoyBuilder MaaS）。 */
object JoyAi {
    const val BASE = CloudPc.BASE
    const val PROACTIVE_PROMPT = "请观察当前屏幕；如果看到值得提醒、建议或帮助的内容，就主动说一句话；没有就保持沉默。"
    const val SILENCE_PROMPT = "保持沉默，不要说话。"
    const val ASK_PROMPT = "请说说屏幕上是什么，有没有需要提醒我的？"
    const val DELEGATE_PROMPT = "看看电脑屏幕上是什么，并帮我处理最明显的问题。"

    data class Status(
        val ok: Boolean = false,
        val configured: Boolean = false,
        val mock: Boolean = false,
        val model: String = "",
        val keyHint: String = "",
        val error: String = ""
    )

    data class Result(
        val ok: Boolean = false,
        val action: String = "",
        val text: String = "",
        val raw: String = "",
        val session: String = "",
        val latencyMs: Int = 0,
        val model: String = "",
        val error: String = "",
        val delegateTask: String = "",
        val delegateOk: Boolean = false,
        val delegateReply: String = "",
        val delegateSteps: List<String> = emptyList(),
        val delegateModel: String = "",
        val delegateElapsed: Double = 0.0
    )

    private fun req(ctx: Context, method: String, path: String, body: JSONObject?, timeoutMs: Int): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8000
                readTimeout = timeoutMs
                val tk = OceanAccount.token(ctx)
                if (tk.isNotBlank()) setRequestProperty("X-Token", tk)
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            val s = if (code in 200..299) conn.inputStream else conn.errorStream
            val txt = s?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() } }.orEmpty()
            code to txt
        } catch (e: Exception) {
            -1 to (e.message ?: "网络错误")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun detail(text: String): String =
        runCatching { JSONObject(text).optString("detail") }.getOrDefault("").ifBlank { text.take(200) }

    fun status(ctx: Context): Status {
        val (code, text) = req(ctx, "GET", "/api/joyai/status", null, 12000)
        if (code != 200) return Status(ok = false, error = if (code == 401) "请先登录 Ocean 账号" else detail(text))
        return try {
            val j = JSONObject(text)
            Status(true, j.optBoolean("configured"), j.optBoolean("mock"), j.optString("model"), j.optString("key_hint"))
        } catch (e: Exception) {
            Status(false, error = "返回异常")
        }
    }

    fun saveKey(ctx: Context, key: String): Pair<Boolean, String> {
        val (code, text) = req(ctx, "POST", "/api/joyai/config", JSONObject().put("key", key), 15000)
        if (code == 200) return true to "Key 已保存"
        return false to detail(text)
    }

    fun reset(ctx: Context, session: String): Pair<Boolean, String> {
        val (code, text) = req(ctx, "POST", "/api/joyai/reset", JSONObject().put("session", session), 20000)
        if (code == 200) return true to "会话已重置"
        return false to detail(text)
    }

    fun frame(ctx: Context, imageB64: String, prompt: String, session: String, mode: String): Result {
        val body = JSONObject()
            .put("image", imageB64)
            .put("prompt", prompt)
            .put("session", session)
            .put("mode", mode)
        val (code, text) = req(ctx, "POST", "/api/joyai/frame", body, 260000)
        if (code != 200) return Result(ok = false, error = detail(text), session = session)
        return try {
            val j = JSONObject(text)
            val d = j.optJSONObject("delegate")
            val steps = ArrayList<String>()
            d?.optJSONArray("steps")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val t = o.optString("tool")
                    val ok = o.optBoolean("ok")
                    val tx = o.optString("text").take(100).replace("\n", " ")
                    steps.add((if (ok) "✓ " else "✗ ") + t + (if (tx.isNotBlank()) " · " + tx else ""))
                }
            }
            Result(
                ok = j.optBoolean("ok", true),
                action = j.optString("action"),
                text = j.optString("text"),
                raw = j.optString("raw"),
                session = j.optString("session"),
                latencyMs = j.optInt("latency_ms"),
                model = j.optString("model"),
                delegateTask = d?.optString("task").orEmpty(),
                delegateOk = d?.optBoolean("ok") ?: false,
                delegateReply = d?.optString("reply").orEmpty(),
                delegateSteps = steps,
                delegateModel = d?.optString("model").orEmpty(),
                delegateElapsed = d?.optDouble("elapsed", 0.0) ?: 0.0
            )
        } catch (e: Exception) {
            Result(false, error = "JoyAI 返回异常")
        }
    }
}
