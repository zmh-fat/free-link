package com.aibrowser.app.ai

import com.aibrowser.app.Brand

import org.json.JSONArray
import org.json.JSONObject

/**
 * 聊天记录的导入 / 导出。
 *
 * 导入能认这些格式：
 *  1. 本应用自己的导出（{"app":"free-link", "sessions":[...]}）
 *  2. ChatGPT 官方导出（conversations.json：mapping 树 + current_node）
 *  3. Claude 官方导出（conversations.json：chat_messages[{sender,text}]）
 *  4. 通用 JSON：[{title, messages:[{role, content}]}] 或 {"messages":[...]} 单会话
 *  5. JSONL：一行一个 {role, content}
 *  6. 纯文本 / Markdown 转录：`User:` / `Assistant:` / `我：` / `AI：` 分段
 *
 * 认不出来就明确报错，不猜。
 */
object ChatIO {

    data class Result(
        val sessions: List<ChatSession>,
        val format: String,
        val warnings: List<String> = emptyList()
    )

    // ------------------------------------------------------------------ 导出

    fun exportJson(): String {
        val arr = JSONArray()
        ChatStore.all().forEach { s ->
            val o = JSONObject()
            o.put("id", s.id)
            o.put("title", s.title)
            o.put("createdAt", s.createdAt)
            o.put("updatedAt", s.updatedAt)
            val msgs = JSONArray()
            s.messages.forEach { m ->
                if (m.role == "system") return@forEach
                val mo = JSONObject()
                mo.put("role", m.role)
                mo.put("content", m.content ?: "")
                msgs.put(mo)
            }
            o.put("messages", msgs)
            arr.put(o)
        }
        val root = JSONObject()
        root.put("app", "free-link")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("sessions", arr)
        return root.toString(2)
    }

    fun exportMarkdown(): String {
        val sb = StringBuilder()
        sb.append("# ${Brand.SHORT} 聊天记录导出\n\n")
        ChatStore.all().forEach { s ->
            sb.append("## ").append(s.title).append("\n\n")
            s.messages.forEach { m ->
                when (m.role) {
                    "user" -> sb.append("**我：** ").append(m.content ?: "").append("\n\n")
                    "assistant" -> sb.append("**AI：** ").append(m.content ?: "").append("\n\n")
                }
            }
            sb.append("---\n\n")
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ 导入

    fun parse(raw: String): Result {
        val text = raw.trim()
        if (text.isEmpty()) throw IllegalArgumentException("文件是空的")

        // 6. 纯文本
        if (!text.startsWith("{") && !text.startsWith("[")) {
            return parsePlainText(text)
        }

        // JSON / JSONL
        val json = runCatching { JSONObject(text) }.getOrNull()
        val arrText = if (json == null) runCatching { JSONArray(text) }.getOrNull() else null
        if (json == null && arrText == null) {
            // 可能是 JSONL
            val lines = text.lines().filter { it.trim().startsWith("{") }
            if (lines.size >= 2) return parseJsonl(lines)
            throw IllegalArgumentException("不是合法的 JSON，也认不出是哪种聊天导出")
        }

        // 1. 本应用的导出
        if (json != null && json.optString("app") == "free-link") {
            return fromOurs(json)
        }

        // 2. ChatGPT 导出（数组，元素带 mapping）
        if (arrText != null) {
            val first = arrText.optJSONObject(0)
            if (first != null) {
                if (first.has("mapping")) return fromChatGpt(arrText)
                if (first.has("chat_messages")) return fromClaude(arrText)
                if (first.has("messages")) return fromGenericArray(arrText)
                if (first.has("log")) return fromChatGptAltJson(arrText)
            }
            return fromGenericArray(arrText)
        }

        // 4. 单会话对象
        if (json != null) {
            if (json.has("mapping")) {
                val wrap = JSONArray().put(json)
                return fromChatGpt(wrap)
            }
            if (json.has("chat_messages")) {
                val wrap = JSONArray().put(json)
                return fromClaude(wrap)
            }
            if (json.has("messages")) {
                return Result(listOf(sessionFromMessages("导入的对话", json.getJSONArray("messages"))), "generic-json")
            }
        }
        throw IllegalArgumentException("认不出这个 JSON 的格式")
    }

    // ------------------------------------------------------------------ 各家解析

    private fun fromOurs(o: JSONObject): Result {
        val arr = o.optJSONArray("sessions") ?: JSONArray()
        val out = ArrayList<ChatSession>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val msgs = ArrayList<ApiMessage>()
            val ma = s.optJSONArray("messages") ?: JSONArray()
            for (j in 0 until ma.length()) {
                val m = ma.optJSONObject(j) ?: continue
                val role = m.optString("role", "user")
                if (role == "system") continue
                msgs.add(ApiMessage(role = role, content = m.optString("content")))
            }
            if (msgs.isEmpty()) continue
            out.add(
                ChatSession(
                    title = s.optString("title").ifBlank { "导入的对话" },
                    createdAt = s.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = s.optLong("updatedAt", System.currentTimeMillis()),
                    messages = msgs
                )
            )
        }
        if (out.isEmpty()) throw IllegalArgumentException("文件里没有可导入的对话")
        return Result(out, "free-link")
    }

    /** ChatGPT 的 conversations.json：mapping 树，按 parent 链还原 */
    private fun fromChatGpt(arr: JSONArray): Result {
        val out = ArrayList<ChatSession>()
        val warns = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val title = c.optString("title").ifBlank { "ChatGPT 对话" }
            val created = (c.optDouble("create_time", 0.0) * 1000).toLong()
                .takeIf { it > 0 } ?: System.currentTimeMillis()
            val mapping = c.optJSONObject("mapping") ?: continue
            val current = c.optString("current_node")

            val chain = ArrayList<JSONObject>()
            var nodeId: String? = current.ifBlank {
                // 没给 current_node：从任意叶子往上找
                mapping.keys().asSequence().firstOrNull { k ->
                    val n = mapping.optJSONObject(k)
                    n != null && n.optJSONArray("children")?.length() == 0
                }
            }
            var guard = 0
            while (!nodeId.isNullOrBlank() && guard++ < 500) {
                val node = mapping.optJSONObject(nodeId) ?: break
                node.optJSONObject("message")?.let { chain.add(it) }
                nodeId = node.optString("parent").ifBlank { null }
            }
            chain.reverse()

            val msgs = ArrayList<ApiMessage>()
            chain.forEach { m ->
                val role = m.optJSONObject("author")?.optString("role").orEmpty()
                if (role != "user" && role != "assistant") return@forEach
                val content = m.optJSONObject("content")
                val parts = content?.optJSONArray("parts")
                val text = buildString {
                    if (parts != null) {
                        for (p in 0 until parts.length()) {
                            val v = parts.opt(p)
                            if (v is String) append(v)
                        }
                    } else if (content != null) {
                        append(content.optString("text"))
                    }
                }.trim()
                if (text.isEmpty()) return@forEach
                msgs.add(ApiMessage(role = role, content = text))
            }
            if (msgs.isEmpty()) {
                warns.add("跳过空对话：$title")
                continue
            }
            out.add(ChatSession(title = title, createdAt = created, updatedAt = created, messages = msgs))
        }
        if (out.isEmpty()) throw IllegalArgumentException("没有解析出任何对话（可能是空导出）")
        return Result(out, "chatgpt", warns)
    }

    private fun fromChatGptAltJson(arr: JSONArray): Result = fromChatGpt(arr)

    /** Claude 导出：{name, chat_messages:[{sender:"human"|"assistant", text}]} */
    private fun fromClaude(arr: JSONArray): Result {
        val out = ArrayList<ChatSession>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val title = c.optString("name").ifBlank { "Claude 对话" }
            val msgs = ArrayList<ApiMessage>()
            val ma = c.optJSONArray("chat_messages") ?: JSONArray()
            for (j in 0 until ma.length()) {
                val m = ma.optJSONObject(j) ?: continue
                val sender = m.optString("sender", "human")
                val role = if (sender == "human" || sender == "user") "user" else "assistant"
                val text = m.optString("text").ifBlank {
                    m.optString("content")
                }.trim()
                if (text.isEmpty()) continue
                msgs.add(ApiMessage(role = role, content = text))
            }
            if (msgs.isEmpty()) continue
            out.add(ChatSession(title = title, messages = msgs))
        }
        if (out.isEmpty()) throw IllegalArgumentException("Claude 导出里没有内容")
        return Result(out, "claude")
    }

    private fun fromGenericArray(arr: JSONArray): Result {
        val out = ArrayList<ChatSession>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val title = c.optString("title").ifBlank { "导入的对话 ${i + 1}" }
            val msgs = c.optJSONArray("messages")
            if (msgs == null) continue
            val s = sessionFromMessages(title, msgs)
            if (s.messages.isNotEmpty()) out.add(s)
        }
        if (out.isEmpty()) throw IllegalArgumentException("数组里没有带 messages 的对话")
        return Result(out, "generic-array")
    }

    private fun sessionFromMessages(title: String, arr: JSONArray): ChatSession {
        val msgs = ArrayList<ApiMessage>()
        for (j in 0 until arr.length()) {
            val m = arr.optJSONObject(j) ?: continue
            val role = when (m.optString("role")) {
                "assistant", "ai", "bot", "model" -> "assistant"
                "user", "human" -> "user"
                else -> continue
            }
            val text = m.optString("content").ifBlank { m.optString("text") }.trim()
            if (text.isEmpty()) continue
            msgs.add(ApiMessage(role = role, content = text))
        }
        return ChatSession(title = title, messages = msgs)
    }

    private fun parseJsonl(lines: List<String>): Result {
        val msgs = ArrayList<ApiMessage>()
        lines.forEach { line ->
            val o = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach
            val role = when (o.optString("role")) {
                "assistant", "ai", "bot", "model" -> "assistant"
                "user", "human" -> "user"
                else -> null
            } ?: return@forEach
            val text = o.optString("content").ifBlank { o.optString("text") }.trim()
            if (text.isNotEmpty()) msgs.add(ApiMessage(role = role, content = text))
        }
        if (msgs.isEmpty()) throw IllegalArgumentException("JSONL 里没有可用的消息")
        return Result(listOf(ChatSession(title = "导入的对话", messages = msgs)), "jsonl")
    }

    /** 纯文本：按 `User:` / `Assistant:` / `我：` / `AI：` 分段 */
    private fun parsePlainText(text: String): Result {
        val userMarks = listOf("user:", "human:", "我：", "我:", "用户：", "用户:")
        val aiMarks = listOf("assistant:", "ai:", "claude:", "chatgpt:", "gpt:", "ai：", "助手：", "助手:")
        val msgs = ArrayList<ApiMessage>()
        var curRole: String? = null
        val buf = StringBuilder()

        fun flush() {
            val body = buf.toString().trim()
            if (curRole != null && body.isNotEmpty()) {
                msgs.add(ApiMessage(role = curRole!!, content = body))
            }
            buf.setLength(0)
        }

        text.lines().forEach { line ->
            val low = line.trim().lowercase()
            val isUser = userMarks.any { low.startsWith(it) }
            val isAi = !isUser && aiMarks.any { low.startsWith(it) }
            if (isUser || isAi) {
                flush()
                curRole = if (isUser) "user" else "assistant"
                val cut = line.indexOfFirst { it == ':' || it == '：' }
                if (cut >= 0) buf.append(line.substring(cut + 1))
            } else {
                if (curRole != null) buf.append('\n').append(line)
            }
        }
        flush()

        if (msgs.isEmpty()) throw IllegalArgumentException(
            "这段文本里找不到 `User:`/`Assistant:` 这类标记，认不出角色"
        )
        return Result(listOf(ChatSession(title = "导入的对话", messages = msgs)), "plain-text")
    }
}
