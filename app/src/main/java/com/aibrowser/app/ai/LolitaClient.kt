package com.aibrowser.app.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ocean AI · Lolita 通道客户端。
 *
 * 与 OpenAI 兼容层的三个关键差异（按训练师 v0.2 约定实现）：
 *  1. **不发 system** —— 人设由服务端按 persona_id 注入，前端传了也会被忽略
 *  2. **一条回复拆成多条** —— 服务端推 split_messages / typing_ms / message_break
 *  3. **采样参数不开放** —— 固定 temperature 0.9 / max_tokens 64，前端不传
 *
 * SSE 帧格式（逐字按样例实现）：
 *   event: meta            -> model / trained_at / turn_id / persona_id
 *   event: message_start   -> index / typing_ms（第 index 条出现前的延迟）
 *   无 event 的 data 帧     -> {"delta": "...", "index": n} 追加到第 n 条
 *   event: message_end     -> index
 *   event: message_break   -> index（换气泡，先结束当前、再起一个空的）
 *   event: done            -> split_messages / typing_ms（权威结果）
 */
class LolitaClient(
    private val baseUrl: String,
    private val apiKey: String
) {

    interface Callback {
        /** meta 帧：记下 turn_id 和实际模型版本 */
        fun onMeta(turnId: String, model: String, trainedAt: String, personaId: String)

        /** 第 index 条开始：先显示「正在输入」，typingMs 之后再吐字 */
        fun onMessageStart(index: Int, typingMs: Int)

        /** 第 index 条的增量文本 */
        fun onDelta(index: Int, delta: String)

        /** 第 index 条结束 */
        fun onMessageEnd(index: Int)

        /** 换气泡 */
        fun onBreak(index: Int)

        /** 整轮结束：以这里的 split_messages 为准 */
        fun onDone(messages: List<String>, typingMs: List<Int>, completionTokens: Int)

        /** 失败（超时/网络/HTTP），message 已经是可以直接展示的软提示 */
        fun onError(message: String)
    }

    private val main = Handler(Looper.getMainLooper())

    /** 每条的「可以开始吐字」时刻（SystemClock 毫秒） */
    private val readyAt = HashMap<Int, Long>()
    /** typing_ms 还没到就到达的增量，先存着 */
    private val pending = HashMap<Int, StringBuilder>()

    fun send(
        messages: List<Pair<String, String>>,
        personaId: String,
        cb: Callback
    ) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = baseUrl.trimEnd('/') + "/chat/completions"
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 6000
                    // 首包 + 逐条推送，整轮给 30 秒
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "text/event-stream")
                    setRequestProperty("Authorization", "Bearer $apiKey")
                    setRequestProperty("X-Accel-Buffering", "no")
                }

                // 只放对话，不放 system
                val arr = JSONArray()
                messages.forEach { (role, content) ->
                    if (role == "system") return@forEach
                    arr.put(JSONObject().put("role", role).put("content", content))
                }
                val body = JSONObject()
                    .put("model", "lolita-latest")
                    .put("messages", arr)
                    .put("persona_id", personaId)
                    .put("stream", true)

                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val turnHeader = conn.getHeaderField("X-Turn-Id").orEmpty()
                com.aibrowser.app.diag.NetLog.log(
                    com.aibrowser.app.App.ctx, "lolita",
                    "POST " + url + " -> " + code +
                            " ctype=" + conn.contentType + " turn=" + turnHeader
                )

                if (code !in 200..299) {
                    val err = runCatching {
                        conn.errorStream?.bufferedReader()?.readText().orEmpty()
                    }.getOrDefault("")
                    main.post { cb.onError(httpMessage(code, err)) }
                    return@Thread
                }

                val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                var eventName: String? = null
                var gotMeta = false
                var gotDone = false
                var total = 0

                while (true) {
                    val raw = reader.readLine()
                    if (raw == null) {
                        com.aibrowser.app.diag.NetLog.log(
                            com.aibrowser.app.App.ctx, "lolita", "连接关闭（无更多数据）"
                        )
                        break
                    }
                    val line = raw
                    if (line.isNotEmpty()) {
                        com.aibrowser.app.diag.NetLog.log(
                            com.aibrowser.app.App.ctx, "lolita.frame", line
                        )
                    }
                    when {
                        line.isEmpty() -> eventName = null
                        line.startsWith("event:") ->
                            eventName = line.substring(6).trim()
                        line.startsWith("data:") -> {
                            val payload = line.substring(5).trim()
                            total++
                            when (eventName) {
                                "meta" -> {
                                    val o = JSONObject(payload)
                                    gotMeta = true
                                    val tid = o.optString("turn_id").ifBlank { turnHeader }
                                    main.post {
                                        cb.onMeta(
                                            tid,
                                            o.optString("model"),
                                            o.optString("trained_at"),
                                            o.optString("persona_id")
                                        )
                                    }
                                }
                                "message_start" -> {
                                    val o = JSONObject(payload)
                                    val idx = o.optInt("index", 0)
                                    val typing = o.optInt("typing_ms", 0)
                                    readyAt[idx] = System.currentTimeMillis() + typing
                                    pending[idx] = StringBuilder()
                                    main.post { cb.onMessageStart(idx, typing) }
                                    // 到点把缓存的字倒出来
                                    main.postDelayed({
                                        flushPending(idx, cb)
                                    }, typing.toLong())
                                }
                                "message_break" -> {
                                    val idx = JSONObject(payload).optInt("index", 0)
                                    main.post { cb.onBreak(idx) }
                                }
                                "message_end" -> {
                                    val idx = JSONObject(payload).optInt("index", 0)
                                    main.post {
                                        flushPending(idx, cb)
                                        cb.onMessageEnd(idx)
                                    }
                                }
                                "done" -> {
                                    gotDone = true
                                    val o = JSONObject(payload)
                                    val parts = ArrayList<String>()
                                    o.optJSONArray("split_messages")?.let { a ->
                                        for (i in 0 until a.length()) parts.add(a.optString(i))
                                    }
                                    val tms = ArrayList<Int>()
                                    o.optJSONArray("typing_ms")?.let { a ->
                                        for (i in 0 until a.length()) tms.add(a.optInt(i))
                                    }
                                    val tokens = o.optJSONObject("usage")
                                        ?.optInt("completion_tokens", 0) ?: 0
                                    main.post { cb.onDone(parts, tms, tokens) }
                                }
                                else -> {
                                    // 没有 event 行的 data 帧 = 增量文本
                                    if (!gotMeta) {
                                        // 有些实现不发 meta，兜底从首帧里捞
                                    }
                                    val o = JSONObject(payload)
                                    val idx = o.optInt("index", 0)
                                    val delta = o.optString("delta")
                                    if (delta.isNotEmpty()) {
                                        val ready = readyAt[idx] ?: 0L
                                        if (System.currentTimeMillis() < ready) {
                                            pending.getOrPut(idx) { StringBuilder() }.append(delta)
                                        } else {
                                            main.post { cb.onDelta(idx, delta) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                reader.close()
                com.aibrowser.app.diag.NetLog.log(
                    com.aibrowser.app.App.ctx, "lolita",
                    "读取结束：data 帧数=" + total + " gotMeta=" + gotMeta
                )
                if (total == 0) main.post { cb.onError("她好像没看到") }
                else if (!gotDone) main.post {
                    cb.onError("连接提前结束（收到 " + total + " 帧但没有 done）")
                }
            } catch (e: java.net.SocketTimeoutException) {
                main.post { cb.onError("她好像没看到") }
            } catch (e: Exception) {
                main.post {
                    val m = e.message.orEmpty()
                    cb.onError(if (m.contains("timeout", true) || m.contains("timed out", true))
                        "她好像没看到" else "网络不通：$m")
                }
            } finally {
                runCatching { conn?.disconnect() }
            }
        }.start()
    }

    private fun flushPending(idx: Int, cb: Callback) {
        val buf = pending.remove(idx) ?: return
        if (buf.isNotEmpty()) cb.onDelta(idx, buf.toString())
    }

    private fun httpMessage(code: Int, body: String): String = when (code) {
        401, 403 -> "她那边说没权限（$code）"
        404 -> "Ocean 服务地址已失效（AutoDL 实例重启后地址会变）" +
                "，找训练师要新地址，或先切到别的接口"
        429 -> "现在找她的人太多了，等一下再试"
        in 500..599 -> "她那边出问题了（$code）"
        else -> "请求失败（$code）"
    }
}
