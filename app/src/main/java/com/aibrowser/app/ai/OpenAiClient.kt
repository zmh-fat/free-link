package com.aibrowser.app.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class AiException(message: String) : Exception(message)

class StreamResult {
    var content: String = ""
    var reasoning: String = ""
    var finishReason: String? = null
    val toolCalls: MutableList<ApiToolCall> = mutableListOf()
    var promptTokens: Int = 0
    var completionTokens: Int = 0
}

/**
 * OpenAI 兼容协议的聊天客户端。
 *
 * 同一份实现同时覆盖：
 *  - 流式 SSE（text/event-stream）与非流式 JSON；
 *  - 工具调用（function calling）的流式增量拼接；
 *  - DeepSeek / 部分中转站的 reasoning_content 思维链字段；
 *  - Ollama、LM Studio、vLLM 等本地部署（允许明文 HTTP）。
 */
class OpenAiClient(private val profile: AiProfile) {

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val TAG = "OpenAiClient"

        /** 当前在飞的请求。stop() 时直接断掉，否则阻塞读会一直挂着。 */
        @Volatile
        private var active: okhttp3.Call? = null

        fun cancelActive() {
            runCatching { active?.cancel() }
            active = null
        }
    }

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(profile.timeoutSec.coerceIn(20, 900).toLong(), TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // ------------------------------------------------------------------ 请求构造

    /** 估算 token：中文约 1 字 = 1 token，英文约 4 字符 = 1 token */
    private fun estimateTokens(s: String): Int {
        var cjk = 0
        for (c in s) if (c.code in 0x3000..0x9FFF) cjk++
        val ascii = s.length - cjk
        return cjk + (ascii + 3) / 4
    }

    /**
     * 手机端上下文预算：总 1024，给输出留 300，输入最多 700。
     * 从最后一条往前收，收满即停；系统提示单独压到 200 token 以内。
     */
    private fun trimForPhone(all: List<ApiMessage>): List<ApiMessage> {
        val budget = 700
        val sys = all.firstOrNull { it.role == "system" }
        val rest = all.filter { it.role != "system" }

        val out = ArrayList<ApiMessage>()
        var used = 0
        if (sys != null) {
            val content = sys.content.orEmpty()
            val clipped = if (estimateTokens(content) > 200) {
                content.take(600) + "…"
            } else content
            out.add(ApiMessage(role = sys.role, content = clipped))
            used += estimateTokens(clipped)
        }

        val picked = ArrayList<ApiMessage>()
        for (m in rest.asReversed()) {
            val content = m.content.orEmpty()
            val cost = estimateTokens(content)
            if (used + cost > budget && picked.isNotEmpty()) break
            val clipped = if (cost > budget) content.takeLast(800) else content
            picked.add(0, ApiMessage(role = m.role, content = clipped))
            used += estimateTokens(clipped)
        }
        out.addAll(picked)

        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "phone.trim",
            "原始=" + all.size + " 条 → 发送=" + out.size +
                    " 条，估算 " + used + " tokens（预算 700）"
        )
        return out
    }

    /**
     * 上下文预算裁剪（Ocean 2.8：48K；给输出与安全余量留空间）。
     * 保留 system + 最近若干轮完整对话（assistant tool_calls 与对应 tool 结果成组保留），
     * 旧轮整组丢弃；仍超就截断 tool 结果与超长 user 文本，避免 35K 请求把 32K/48K 上下文撑爆。
     */
    private fun trimForContext(messages: List<ApiMessage>, toolSchemas: JSONArray?): List<ApiMessage> {
        val ctx = profile.contextTokens
        if (ctx <= 0) return messages
        val outTokens = if (profile.maxTokens > 0) profile.maxTokens else 2048
        val budget = (ctx - outTokens - 1024).coerceAtLeast(2048)
        val toolsCost = if (toolSchemas != null && toolSchemas.length() > 0) estimateTokens(toolSchemas.toString()) else 0
        fun cost(ms: List<ApiMessage>): Int {
            var t = toolsCost
            for (m in ms) {
                t += 8 + estimateTokens(m.content.orEmpty())
                m.toolCalls?.forEach { t += 8 + estimateTokens(it.name) + estimateTokens(it.arguments) }
                if (m.imageDataUrl != null) t += 800
            }
            return t
        }
        if (cost(messages) <= budget) return messages
        val sys = messages.filter { it.role == "system" }
        val rest = messages.filter { it.role != "system" }
        val groups = ArrayList<MutableList<ApiMessage>>()
        var cur = ArrayList<ApiMessage>()
        for (m in rest) {
            if (m.role == "user" && cur.isNotEmpty()) { groups.add(cur); cur = ArrayList() }
            cur.add(m)
        }
        if (cur.isNotEmpty()) groups.add(cur)
        while (groups.size > 1 && cost(sys + groups.flatten()) > budget) groups.removeAt(0)
        val kept = ArrayList<ApiMessage>()
        kept.addAll(sys)
        groups.forEach { kept.addAll(it) }
        for (lim in intArrayOf(4000, 2000, 1000, 500)) {
            if (cost(kept) <= budget) break
            for (m in kept) {
                if (m.role == "tool" && m.content != null && m.content!!.length > lim) {
                    m.content = m.content!!.substring(0, lim) + "\n…[上下文过长，已截断]"
                }
            }
        }
        for (m in kept) {
            if (m.role == "user" && m.content != null && m.content!!.length > 12000) {
                m.content = m.content!!.substring(0, 12000) + "\n…[已截断]"
            }
        }
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "ctx.trim",
            "估算 " + cost(messages) + " → " + cost(kept) + " tokens（预算 " + budget + "，保留 " +
                    kept.size + "/" + messages.size + " 条）"
        )
        return kept
    }

    private fun buildBody(
        messages: List<ApiMessage>,
        toolSchemas: JSONArray?,
        stream: Boolean,
        modelOverride: String? = null,
        thinkingOverride: Boolean? = null
    ): JSONObject {
        val body = JSONObject()
        // 手机端 llama.cpp 后端只吃最小请求体：带 model/"" 会挂住，
        // 带 max_tokens / temperature 会被网关直接 502。这里单独走一条极简路径。
        if (profile.customPath.contains("/phone/")) {
            // 手机端 llama.cpp 的上下文只有 1024 tokens，超出直接报
            // "request exceeds the available context size"。
            // 这里按预算裁剪：保留最近几轮，长消息截断，系统提示压到最短。
            val arr0 = JSONArray()
            trimForPhone(messages).forEach { arr0.put(it.toJson()) }
            body.put("messages", arr0)
            body.put("stream", stream)
            return body
        }
        // Homer 等单模型接口不需要 model 字段
        val modelName = modelOverride ?: profile.model
        if (modelName.isNotBlank()) body.put("model", modelName)
        // Ocean Code 需要显式声明语言，否则默认按 python 作答
        if (profile.codeLanguage.isNotBlank() &&
            com.aibrowser.app.data.OceanPresets.isCodeModel(profile.model)
        ) {
            body.put("language", profile.codeLanguage)
        }
        // 某些模型不接受 temperature（如 Claude Opus 5.5 的兼容层），按配置省略
        if (!profile.omitTemperature) {
            body.put("temperature", profile.temperature)
        }
        if (profile.maxTokens > 0) body.put("max_tokens", profile.maxTokens)
        body.put("stream", stream)

        val arr = JSONArray()
        trimForContext(messages, toolSchemas).forEach { arr.put(it.toJson()) }
        body.put("messages", arr)

        // 智谱 4.5+ 默认会“先思考再回答”，闲聊场景能拖到 20 秒以上。
        // 这里显式关掉，只在你明确要求（GenX 长任务）时才开。
        val reasonLevel = com.aibrowser.app.data.ReasoningPref.level(
            com.aibrowser.app.App.ctx
        )
        val realModel = (modelOverride ?: profile.model).lowercase()

        if (profile.model.startsWith("glm-")) {
            val think = thinkingOverride ?: when {
                reasonLevel >= 2 -> true          // 深度：强制开
                reasonLevel == 0 -> false         // 关：强制关
                else -> profile.thinking          // 标准：跟随接口配置
            }
            body.put("thinking", JSONObject().put("type", if (think) "enabled" else "disabled"))
        }

        // OpenAI 系推理模型用 reasoning_effort
        if (realModel.startsWith("o1") || realModel.startsWith("o3") ||
            realModel.startsWith("o4") || realModel.contains("gpt-5")
        ) {
            body.put(
                "reasoning_effort",
                when {
                    reasonLevel >= 2 -> "high"
                    reasonLevel == 0 -> "minimal"
                    else -> "medium"
                }
            )
        }

        if (toolSchemas != null && toolSchemas.length() > 0 && profile.supportsTools) {
            body.put("tools", toolSchemas)
            body.put("tool_choice", "auto")
        }
        return body
    }

    /** Ocean 独立站要求登录后带 X-Token */
    private fun applyOceanToken(builder: okhttp3.Request.Builder): okhttp3.Request.Builder {
        val host = profile.baseUrl
        if (host.contains("189.24.78.12")) {
            val tk = com.aibrowser.app.data.OceanAccount.token(com.aibrowser.app.App.ctx)
            if (tk.isNotBlank()) builder.header("X-Token", tk)
        }
        return builder
    }

    private fun newRequest(endpoint: String, body: JSONObject?, method: String): Request {
        val b = Request.Builder().url(endpoint)
        // Ocean 独立站：登录后必须带 X-Token
        if (profile.baseUrl.contains("189.24.78.12")) {
            val tk = com.aibrowser.app.data.OceanAccount.token(com.aibrowser.app.App.ctx)
            if (tk.isNotBlank()) b.header("X-Token", tk)
        }
        profile.apiKey.trim().takeIf { it.isNotEmpty() }?.let {
            b.header("Authorization", "Bearer $it")
        }
        profile.extraHeaders().forEach { (k, v) -> b.header(k, v) }

        if (method == "GET") {
            b.get()
        } else {
            b.post((body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA))
        }
        b.header("Accept", if (method == "GET") "application/json" else "text/event-stream, application/json")
        // 关掉 gzip：压缩器要攒满一个块才吐，会把流式压成「等全部生成完」
        b.header("Accept-Encoding", "identity")
        return b.build()
    }

    // ------------------------------------------------------------------ 流式对话

    /**
     * 发起一次对话。流式返回时通过回调逐段推送。
     * 调用方负责在协程里调用，取消协程即中止请求。
     */
    suspend fun chat(
        messages: List<ApiMessage>,
        toolSchemas: JSONArray?,
        onDelta: ((String) -> Unit)? = null,
        onReasoning: ((String) -> Unit)? = null
    ): StreamResult {
        val endpoint = profile.chatEndpoint()
        if (endpoint.isBlank()) throw AiException("接口地址为空，请到「设置 → AI 接口配置」里填写")
        var lastError: AiException? = null
        for (model in listOf<String?>(null) + fallbackChain(profile.model)) {
            try {
                // 换了备选模型就顺手关掉思考：降级的目的就是“快”
                return performWithRetry(
                    endpoint, messages, toolSchemas, onDelta, onReasoning,
                    model, if (model == null) null else false
                )
            } catch (e: AiException) {
                if (!isRetryable(e)) throw e
                lastError = e
                // 限流 / 无权限 / 模型不存在 → 换下一个备选
            }
        }
        throw lastError ?: AiException("请求失败")
    }


    /**
     * 网络抖动重试。
     *
     * 应用切后台时系统会挂起 socket，回来经常直接报「网络错误」——
     * 这不是接口的问题，重试一次基本就好。所以这里对网络类错误额外重试两次，
     * HTTP 错误（429/401 之类）不在这里重试，交给上面的模型降级链。
     */
    private suspend fun performWithRetry(
        endpoint: String,
        messages: List<ApiMessage>,
        toolSchemas: JSONArray?,
        onDelta: ((String) -> Unit)?,
        onReasoning: ((String) -> Unit)?,
        modelOverride: String?,
        thinkingOverride: Boolean?
    ): StreamResult {
        var last: AiException? = null
        for (attempt in 0 until 3) {
            try {
                return performWithToolFallback(
                    endpoint, messages, toolSchemas, onDelta, onReasoning,
                    modelOverride, thinkingOverride
                )
            } catch (e: AiException) {
                when {
                    isServiceUnavailable(e) -> {
                        last = e
                        val waits = longArrayOf(2000L, 5000L, 10000L)
                        if (attempt < waits.size) {
                            com.aibrowser.app.diag.NetLog.log(
                                com.aibrowser.app.App.ctx, "retry",
                                "503/维护中，等待 " + waits[attempt] + "ms 后重试"
                            )
                            kotlinx.coroutines.delay(waits[attempt])
                        } else throw e
                    }
                    isNetworkError(e) -> {
                        last = e
                        if (attempt < 2) kotlinx.coroutines.delay(700L * (attempt + 1))
                    }
                    else -> throw e
                }
            }
        }
        throw last ?: AiException("网络错误")
    }

    /** 训练师建议：503 时退避重试 2s / 5s / 10s，覆盖部署窗口期 */
    private fun isServiceUnavailable(e: AiException): Boolean {
        val m = e.message ?: return false
        return m.contains("503") || m.contains("维护中") || m.contains("算力紧张")
    }

    private fun isNetworkError(e: AiException): Boolean {
        val m = e.message ?: return false
        return m.contains("网络错误") || m.contains("超时") || m.contains("timeout") ||
                m.contains("Unable to resolve host") || m.contains("Connection") ||
                m.contains("SocketTimeout") || m.contains("connection")
    }

    /** 哪些错误值得换个模型重试。 */
    private fun isRetryable(e: AiException): Boolean {
        val m = e.message ?: return false
        return m.contains("429") || m.contains("1305") || m.contains("访问量过大") ||
                m.contains("1220") || m.contains("无权访问") ||
                m.contains("1211") || m.contains("不存在") || m.contains("模型")
    }

    /**
     * 降级链。按实测：glm-4-flash 最快最稳（1-2 秒），4.7/4.5 要么限流要么抖动到 30 秒。
     */
    private fun fallbackChain(model: String): List<String> = when {
        model.startsWith("glm-4.7") -> listOf("glm-4.5-flash", "glm-4-flash")
        model.startsWith("glm-4.6") -> listOf("glm-4.5-flash", "glm-4-flash")
        model.startsWith("glm-4.5") -> listOf("glm-4-flash")
        else -> emptyList()
    }

    private suspend fun performLogging(code: Int, ctype: String?, len: Int, model: String?) {
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "openai",
            "-> " + code + " ctype=" + ctype + " len=" + len + " model=" + model
        )
    }

    /**
     * 兜底：Ocean 网关曾经「收下 tools 却返回 200 空内容」。
     * 所以带工具发出后如果一个字都没有，自动去掉 tools 再问一次，
     * 保证「开了工具调用」不会把对话搞挂。
     */
    private suspend fun performWithToolFallback(
        endpoint: String,
        messages: List<ApiMessage>,
        toolSchemas: JSONArray?,
        onDelta: ((String) -> Unit)?,
        onReasoning: ((String) -> Unit)?,
        modelOverride: String?,
        thinkingOverride: Boolean? = null
    ): StreamResult {
        val first = perform(endpoint, messages, toolSchemas, onDelta, onReasoning,
            modelOverride, thinkingOverride)
        // 注意：模型只返回 tool_calls 时 content 为空，这是正常的工具调用，绝不能去掉 tools 重试！
        if (first.content.isNotBlank() || first.toolCalls.isNotEmpty() || toolSchemas == null || toolSchemas.length() == 0) {
            return first
        }
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "tools.retry",
            "带 " + toolSchemas.length() + " 个工具时返回空内容，去掉工具重试"
        )
        return perform(endpoint, messages, null, onDelta, onReasoning,
            modelOverride, thinkingOverride)
    }

    private suspend fun perform(
        endpoint: String,
        messages: List<ApiMessage>,
        toolSchemas: JSONArray?,
        onDelta: ((String) -> Unit)?,
        onReasoning: ((String) -> Unit)?,
        modelOverride: String?,
        thinkingOverride: Boolean? = null
    ): StreamResult = withContext(Dispatchers.IO) {
        // 手机端（/phone/）强制非流式：SSE 长连接在部分网络下会被中途掐断，
        // 表现就是「200 但一帧都没有」。整包 JSON 反而稳。
        // 手机端也走流式：首字节约 0.1 秒，不用干等 50 秒。
        // 前提是三件事都做到：stream:true、Accept-Encoding: identity、超时 300 秒。
        val wantStream = profile.stream
        val body = buildBody(messages, toolSchemas, wantStream, modelOverride, thinkingOverride)
        val request = newRequest(endpoint, body, "POST")
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "http.req",
            "url=" + endpoint + " model=" + (modelOverride ?: profile.model) +
                    " stream=" + wantStream + " msgs=" + messages.size +
                    " tools=" + (toolSchemas?.length() ?: 0)
        )

        val call = http.newCall(request)
        active = call
        try {
            call.execute().use { resp ->
                com.aibrowser.app.diag.NetLog.log(
                    com.aibrowser.app.App.ctx, "http.resp",
                    "code=" + resp.code + " ctype=" + resp.header("Content-Type") +
                            " len=" + resp.header("Content-Length") +
                            " te=" + resp.header("Transfer-Encoding") +
                            " ce=" + resp.header("Content-Encoding") +
                            " conn=" + resp.header("Connection")
                )
                if (!resp.isSuccessful) {
                    if (resp.code == 401) throw AiException("需要先登录 Ocean 账号（设置 → Ocean 账号）")
                    if (resp.code == 403) {
                        val body = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                        val j = runCatching { JSONObject(body) }.getOrNull()
                        val detail = j?.optString("detail").orEmpty()
                        val next = j?.optString("next_open").orEmpty()
                        val whenOpen = if (next.isNotBlank()) {
                            "\n下次开放：" + next.replace("T", " ").take(16)
                        } else ""
                        throw AiException(
                            (detail.ifBlank { "现在不在开放时间" }) + whenOpen
                        )
                    }
                    val text = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                    if (resp.code == 400 || resp.code == 413 || resp.code == 422) {
                        if (text.contains("上下文") || text.contains("context", true) ||
                            text.contains("exceed", true) || text.contains("tokens", true)
                        ) {
                            throw AiException("上下文太长了（模型约 48K 上限）。已自动裁剪仍失败，请开新对话或清理历史后再试。")
                        }
                        throw AiException("请求失败 HTTP ${resp.code}：${extractError(text)}")
                    }
                    if (resp.code == 503 && profile.customPath.contains("phone")) {
                        throw AiException("手机端暂时离线（Termux 被回收或隧道断开），可切回云端模型")
                    }
                    if (resp.code == 404 || resp.code == 502 || resp.code == 503 || resp.code == 504) {
                        throw AiException("服务器暂时无法使用")
                    }
                    throw AiException("请求失败 HTTP ${resp.code}：${extractError(text)}")
                }
                val responseBody = resp.body ?: throw AiException("接口返回了空响应")
                val contentType = resp.header("Content-Type").orEmpty().lowercase()

                if (contentType.contains("event-stream")) {
                    parseSse(responseBody.source(), onDelta, onReasoning)
                } else {
                    // 有些服务端会忽略 stream 参数直接返回整包 JSON，这里做兼容。
                    val text = responseBody.string()
                    com.aibrowser.app.diag.NetLog.log(
                        com.aibrowser.app.App.ctx, "http.body", text.take(400)
                    )
                    if (text.trimStart().startsWith("data:")) {
                        parseSse(okio.Buffer().writeUtf8(text), onDelta, onReasoning)
                    } else {
                        parseFullJson(text, onDelta)
                    }
                }
            }
        } catch (e: AiException) {
            throw e
        } catch (e: java.io.IOException) {
            com.aibrowser.app.diag.NetLog.log(
                com.aibrowser.app.App.ctx, "http.io",
                e.javaClass.simpleName + ": " + (e.message ?: "")
            )
            coroutineContext.ensureActive()
            throw AiException("服务器暂时无法使用")
        } finally {
            if (active === call) active = null
            runCatching { if (!call.isCanceled()) call.cancel() }
        }
    }

    // ------------------------------------------------------------------ SSE 解析

    private suspend fun parseSse(
        source: okio.BufferedSource,
        onDelta: ((String) -> Unit)?,
        onReasoning: ((String) -> Unit)?
    ): StreamResult {
        val result = StreamResult()
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val toolAcc = LinkedHashMap<Int, ApiToolCall>()
        var sawAnything = false

        var rawSeen = 0
        while (true) {
            val line = source.readUtf8Line()
            if (line == null) {
                com.aibrowser.app.diag.NetLog.log(
                    com.aibrowser.app.App.ctx, "sse.eof",
                    "行数=" + rawSeen + " 已收字数=" + content.length
                )
                break
            }
            if (rawSeen < 2) {
                com.aibrowser.app.diag.NetLog.log(
                    com.aibrowser.app.App.ctx, "sse.raw",
                    "[" + rawSeen + "] " + line.take(160)
                )
            }
            rawSeen++
            if (line.isEmpty()) continue
            if (line.startsWith(":")) continue
            if (!line.startsWith("data:")) continue

            val payload = line.substring(5).trim()
            if (payload.isEmpty()) continue
            if (payload == "[DONE]") break

            val json = runCatching { JSONObject(payload) }.getOrNull() ?: continue
            sawAnything = true

            json.optJSONObject("error")?.let { err ->
                throw AiException("接口返回错误：" + (str(err, "message") ?: err.toString()))
            }

            json.optJSONObject("usage")?.let { u ->
                result.promptTokens = u.optInt("prompt_tokens", result.promptTokens)
                result.completionTokens = u.optInt("completion_tokens", result.completionTokens)
            }

            // Ocean 服务端的流式帧是 {"delta": "..."}（没有 choices）。
            // 之前这里直接 continue，导致整段内容被丢掉、UI 空白。
            val choices = json.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                val topDelta = com.aibrowser.app.ai.TextRepair.fix(json.optString("delta", ""))
                if (topDelta.isNotEmpty()) {
                    content.append(topDelta)
                    onDelta?.let { cb -> withContext(Dispatchers.Main) { cb(topDelta) } }
                }
                json.optString("detail", "").takeIf { it.isNotEmpty() }?.let { d ->
                    throw AiException("服务端：" + d)
                }
                continue
            }
            val choice = choices.optJSONObject(0) ?: continue

            str(choice, "finish_reason")?.let { result.finishReason = it }

            val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: continue

            // 回调统一切回主线程：下游会直接刷新 RecyclerView，
            // 在 IO 线程碰 View 会抛 "Only the original thread that created a view hierarchy can touch its views"。
            str(delta, "content")?.let { raw ->
                val it = com.aibrowser.app.ai.TextRepair.fix(raw)
                content.append(it)
                onDelta?.let { cb -> withContext(Dispatchers.Main) { cb(it) } }
            }
            str(delta, "reasoning_content")?.let {
                reasoning.append(it)
                onReasoning?.let { cb -> withContext(Dispatchers.Main) { cb(it) } }
            } ?: str(delta, "reasoning")?.let {
                reasoning.append(it)
                onReasoning?.let { cb -> withContext(Dispatchers.Main) { cb(it) } }
            }

            delta.optJSONArray("tool_calls")?.let { tcs ->
                for (i in 0 until tcs.length()) {
                    val tc = tcs.optJSONObject(i) ?: continue
                    val idx = if (tc.has("index")) tc.optInt("index", i) else i
                    val acc = toolAcc.getOrPut(idx) { ApiToolCall() }
                    str(tc, "id")?.let { if (acc.id.isEmpty()) acc.id = it }
                    tc.optJSONObject("function")?.let { fn ->
                        str(fn, "name")?.let { n -> if (n.isNotEmpty()) acc.name = n }
                        str(fn, "arguments")?.let { a -> acc.arguments += a }
                    }
                }
            }
        }

        if (!sawAnything && content.isEmpty() && toolAcc.isEmpty()) {
            throw AiException("接口没有返回任何内容，请检查模型名与地址是否正确")
        }

        result.content = content.toString()
        result.reasoning = reasoning.toString()
        result.toolCalls.addAll(toolAcc.values.filter { it.name.isNotBlank() })
        result.toolCalls.forEach { if (it.id.isBlank()) it.id = "call_" + it.name + "_" + System.nanoTime() }
        return result
    }

    // ------------------------------------------------------------------ 整包 JSON

    private suspend fun parseFullJson(text: String, onDelta: ((String) -> Unit)?): StreamResult {
        val json = runCatching { JSONObject(text) }.getOrElse {
            throw AiException("无法解析接口返回：${text.take(300)}")
        }
        json.optJSONObject("error")?.let { err ->
            throw AiException("接口返回错误：" + (str(err, "message") ?: err.toString()))
        }
        val result = StreamResult()
        result.promptTokens = json.optJSONObject("usage")?.optInt("prompt_tokens", 0) ?: 0
        result.completionTokens = json.optJSONObject("usage")?.optInt("completion_tokens", 0) ?: 0

        val choices = json.optJSONArray("choices")
            ?: throw AiException("接口返回里没有 choices 字段")
        if (choices.length() == 0) throw AiException("接口返回了空的 choices")
        val choice = choices.optJSONObject(0) ?: throw AiException("choices[0] 不是对象")

        str(choice, "finish_reason")?.let { result.finishReason = it }
        val msg = choice.optJSONObject("message") ?: choice.optJSONObject("delta")
        if (msg != null) {
            str(msg, "content")?.let {
                result.content = it
                com.aibrowser.app.diag.NetLog.log(
                    com.aibrowser.app.App.ctx, "parse.content",
                    "len=" + it.length + " onDelta=" + (onDelta != null)
                )
                onDelta?.let { cb -> withContext(Dispatchers.Main) { cb(it) } }
            }
            str(msg, "reasoning_content")?.let { result.reasoning = it }
            // Ocean 约定：split_messages 是权威结果；content 偶尔为空
            if (result.content.isBlank()) {
                json.optJSONArray("split_messages")?.let { arr ->
                    val joined = (0 until arr.length())
                        .map { arr.optString(it) }
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                    if (joined.isNotBlank()) {
                        result.content = joined
                        onDelta?.let { cb -> withContext(Dispatchers.Main) { cb(joined) } }
                    }
                }
            }
            msg.optJSONArray("tool_calls")?.let { tcs ->
                for (i in 0 until tcs.length()) {
                    val tc = tcs.optJSONObject(i) ?: continue
                    val call = ApiToolCall()
                    str(tc, "id")?.let { call.id = it }
                    tc.optJSONObject("function")?.let { fn ->
                        str(fn, "name")?.let { call.name = it }
                        str(fn, "arguments")?.let { call.arguments = it }
                    }
                    if (call.name.isNotBlank()) {
                        if (call.id.isBlank()) call.id = "call_" + call.name + "_" + i
                        result.toolCalls.add(call)
                    }
                }
            }
        }
        return result
    }

    // ------------------------------------------------------------------ 辅助接口

    /** 拉取模型列表，用于配置页的「获取模型」。 */
    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val endpoint = profile.modelsEndpoint()
        if (endpoint.isBlank()) throw AiException("接口地址为空")
        http.newCall(newRequest(endpoint, null, "GET")).execute().use { resp ->
            val text = runCatching { resp.body?.string() }.getOrNull().orEmpty()
            if (!resp.isSuccessful) {
                if (resp.code == 401) throw AiException("需要先登录 Ocean 账号（设置 → Ocean 账号）")
                if (resp.code == 403) throw AiException("本周对话未开放或名额已用完")
                throw AiException("HTTP ${resp.code}：${extractError(text)}")
            }
            val json = runCatching { JSONObject(text) }.getOrElse { return@use emptyList() }
            val data = json.optJSONArray("data") ?: return@use emptyList()
            val out = ArrayList<String>(data.length())
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                str(item, "id")?.let { out.add(it) }
            }
            out.sorted()
        }
    }

    /** 一次极短的真实对话，用来验证 Key / 模型 / 网络是否可用。 */
    suspend fun testConnection(): String {
        val probe = listOf(
            ApiMessage(role = "user", content = "ping")
        )
        val res = chat(probe, null)
        val reply = res.content.trim().ifBlank { "(空回复)" }
        return "连接正常，模型返回：" + reply.take(120)
    }

    // ------------------------------------------------------------------ 工具函数

    private fun str(o: JSONObject, key: String): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val s = o.optString(key, "")
        return s.ifEmpty { null }
    }

    /** 把各家五花八门的错误结构压成一行可读文本。 */
    private fun extractError(raw: String): String {
        if (raw.isBlank()) return "(无响应体)"
        runCatching {
            val json = JSONObject(raw)
            json.optJSONObject("error")?.let { e ->
                val msg = str(e, "message") ?: e.toString()
                val code = str(e, "code") ?: str(e, "type")
                return if (code != null) "$msg [$code]" else msg
            }
            str(json, "message")?.let { return it }
            str(json, "detail")?.let { return it }
        }
        return raw.replace(Regex("\\s+"), " ").take(400)
    }
}
