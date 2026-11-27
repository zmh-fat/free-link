package com.aibrowser.app.ai

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.aibrowser.app.App
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

// ------------------------------------------------------------------ 与接口交互的消息

/** 发给 OpenAI 兼容接口的一条消息。字段名与接口一一对应。 */
class ApiMessage(
    var role: String = "user",
    var content: String? = null,
    var toolCalls: MutableList<ApiToolCall>? = null,
    var toolCallId: String? = null,
    var name: String? = null,
    /** data:image/jpeg;base64,... —— 只用于多模态模型的当次请求，不写进历史 */
    var imageDataUrl: String? = null
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("role", role)
        val img = imageDataUrl
        if (img != null) {
            // 多模态格式：content 变成 [{type:text},{type:image_url}]
            val parts = JSONArray()
            if (!content.isNullOrBlank()) {
                parts.put(JSONObject().put("type", "text").put("text", content))
            }
            parts.put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", img))
            )
            o.put("content", parts)
        } else if (content != null) {
            o.put("content", content)
        } else {
            o.put("content", JSONObject.NULL)
        }
        if (!toolCalls.isNullOrEmpty()) {
            val arr = JSONArray()
            toolCalls!!.forEach { arr.put(it.toJson()) }
            o.put("tool_calls", arr)
        }
        if (toolCallId != null) o.put("tool_call_id", toolCallId)
        if (name != null) o.put("name", name)
        return o
    }
}

class ApiToolCall(
    var id: String = "",
    var name: String = "",
    var arguments: String = ""
) {
    fun toJson(): JSONObject {
        val fn = JSONObject()
        fn.put("name", name)
        fn.put("arguments", arguments.ifBlank { "{}" })
        val o = JSONObject()
        o.put("id", id)
        o.put("type", "function")
        o.put("function", fn)
        return o
    }
}

// ------------------------------------------------------------------ 会话

class ChatSession(
    var id: String = UUID.randomUUID().toString(),
    var title: String = "新对话",
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var messages: MutableList<ApiMessage> = mutableListOf()
) {
    fun derivedTitle(): String {
        val firstUser = messages.firstOrNull { it.role == "user" && !it.content.isNullOrBlank() }
        val t = firstUser?.content?.trim()?.replace(Regex("\\s+"), " ") ?: return "新对话"
        return if (t.length > 22) t.substring(0, 22) + "…" else t
    }
}

object ChatStore {

    private val gson = Gson()
    private val lock = Any()
    private val type = object : TypeToken<MutableList<ChatSession>>() {}.type

    private val _live = MutableLiveData<List<ChatSession>>(emptyList())
    val live: LiveData<List<ChatSession>> get() = _live

    private var cache: MutableList<ChatSession>? = null

    private val file: File get() = File(App.ctx.filesDir, "chat_sessions.json")

    private fun load(): MutableList<ChatSession> {
        cache?.let { return it }
        val list: MutableList<ChatSession> = runCatching {
            if (file.exists()) gson.fromJson<MutableList<ChatSession>>(file.readText(), type) ?: mutableListOf()
            else mutableListOf()
        }.getOrElse { mutableListOf() }
        cache = list
        return list
    }

    private fun persist() {
        runCatching { file.writeText(gson.toJson(load(), type)) }
        _live.postValue(load().sortedByDescending { it.updatedAt })
    }

    fun all(): List<ChatSession> = synchronized(lock) { load().sortedByDescending { it.updatedAt } }

    fun get(id: String): ChatSession? = synchronized(lock) { load().firstOrNull { it.id == id } }

    fun save(session: ChatSession) = synchronized(lock) {
        session.updatedAt = System.currentTimeMillis()
        if (session.title.isBlank() || session.title == "新对话") {
            session.title = session.derivedTitle()
        }
        val list = load()
        val idx = list.indexOfFirst { it.id == session.id }
        if (idx >= 0) list[idx] = session else list.add(session)
        // 只保留最近 60 个会话
        while (list.size > 60) {
            val oldest = list.minByOrNull { it.updatedAt } ?: break
            list.remove(oldest)
        }
        persist()
    }

    fun delete(id: String) = synchronized(lock) {
        load().removeAll { it.id == id }
        persist()
    }

    fun clear() = synchronized(lock) {
        load().clear()
        persist()
    }

    fun create(): ChatSession = ChatSession()
}
