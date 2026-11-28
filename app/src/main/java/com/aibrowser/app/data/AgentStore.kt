package com.aibrowser.app.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID

/**
 * Agent：一个固定职责的执行者。
 *
 * 和「对话」的区别：
 *  - 没有会话线程，只有「任务 → 结果」
 *  - 每个 Agent 自带提示词、头像、模型
 *  - 跑完可以推一条通知
 */
data class Agent(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "新 Agent",
    /** 这个 Agent 的角色提示词，运行时作为 system 消息 */
    var prompt: String = "",
    /** 头像用 emoji，省掉一堆图片资源 */
    var emoji: String = "🤖",
    /** 指定 API 供应商（接口配置 id）；留空则跟随当前生效的接口 */
    var profileId: String = "",
    /** 指定模型；留空则跟随该接口的默认模型 */
    var model: String = "",
    /** 自定义头像（相册选的图，拷到内部存储后的绝对路径）；空则用 emoji */
    var avatarPath: String = "",
    /** 这个 Agent 单独的 temperature；-1 表示跟随接口配置 */
    var temperature: Float = -1f,
    /** 跑完是否推送通知 */
    var notify: Boolean = true,
    var createdAt: Long = System.currentTimeMillis(),
    /**
     * 这个 Agent 唯一的对话线（JSON 数组：[{role,content}]）。
     * 没有「新建对话」的概念 —— 它就是一个常驻实体，记忆一直累积。
     */
    var messages: String = ""
)

object AgentStore {

    /** 追加一条消息并落盘 */
    fun appendMessage(ctx: Context, agentId: String, role: String, content: String) {
        val a = get(ctx, agentId) ?: return
        val arr = runCatching { org.json.JSONArray(a.messages.ifBlank { "[]" }) }
            .getOrElse { org.json.JSONArray() }
        arr.put(org.json.JSONObject().put("role", role).put("content", content))
        a.messages = arr.toString()
        upsert(ctx, a)
    }

    /** 读出成对的 role/content；给请求用 */
    fun historyOf(agent: Agent): List<Pair<String, String>> {
        val arr = runCatching { org.json.JSONArray(agent.messages.ifBlank { "[]" }) }
            .getOrElse { org.json.JSONArray() }
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(o.optString("role") to o.optString("content"))
        }
        return out
    }

    fun clearMessages(ctx: Context, agentId: String) {
        val a = get(ctx, agentId) ?: return
        a.messages = ""
        upsert(ctx, a)
    }


    private const val PREF = "agents_store"
    private const val KEY = "list"

    private val gson = Gson()

    fun all(ctx: Context): List<Agent> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<Agent>>() {}.type
            gson.fromJson<List<Agent>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun save(ctx: Context, list: List<Agent>) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, gson.toJson(list)).apply()
    }

    fun upsert(ctx: Context, agent: Agent) {
        val list = all(ctx).toMutableList()
        val i = list.indexOfFirst { it.id == agent.id }
        if (i >= 0) list[i] = agent else list.add(agent)
        save(ctx, list)
    }

    fun delete(ctx: Context, id: String) {
        save(ctx, all(ctx).filterNot { it.id == id })
    }

    fun get(ctx: Context, id: String): Agent? = all(ctx).firstOrNull { it.id == id }
}
