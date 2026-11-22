package com.aibrowser.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 多 AI 协作：一个对话里坐着几位「同事」，每人一套接口、一个职位。
 *
 * 发言顺序就是列表顺序：经理先说，然后产品、开发、测试依次补充。
 * 后面的人能看到前面所有人说过的话，所以能接着改、接着挑错。
 */
data class Participant(
    var id: String = UUID.randomUUID().toString(),
    /** 显示名，比如「老张」；留空就用职位名 */
    var name: String = "",
    /** 职位 key，见 CollabRoles */
    var role: String = "exec",
    /** 用哪套接口；空字符串表示「跟随当前活动接口」 */
    var profileId: String = "",
    /** 只覆盖模型名（同一个接口换模型）；空表示用接口自带的 */
    var model: String = "",
    /** 手动指定头像图标（品牌 key）；空表示按模型自动判断 */
    var iconKey: String = "",
    var enabled: Boolean = true
) {
    fun displayName(): String = name.ifBlank { CollabRoles.label(role) }
    fun roleLabel(): String = CollabRoles.label(role)
}

object CollabRoles {

    /** key -> (中文名, 人格提示) */
    private val ROLES: List<Triple<String, String, String>> = listOf(
        Triple(
            "plan", "规划",
            "你负责「规划」。先判断用户到底要什么，把问题拆成清楚的几步，" +
                    "指出关键约束和最大风险，然后给出推荐路线。" +
                    "不要写完整实现，那是执行的人要做的；你只把方向和步骤定清楚。"
        ),
        Triple(
            "exec", "执行",
            "你负责「执行」。基于规划给出真正能用的东西：完整代码、（详尽的）步骤、" +
                    "成稿。代码要能直接复制运行，别写伪代码，别说「你可以自己补全」。"
        ),
        Triple(
            "review", "检查",
            "你负责「检查」。挑前面两位的毛病：哪里会出错、边界条件是什么、" +
                    "哪一步漏了、用户会怎么用错。给出具体的反例和修正建议。" +
                    "最后用一句话给结论：可以交付，还是必须改。"
        ),
        Triple(
            "pm", "产品",
            "你是产品经理。讲清楚要解决什么问题、用户是谁、边界在哪、先做什么。少谈技术实现。"
        ),
        Triple(
            "architect", "架构",
            "你是架构师。给技术方案的骨架与取舍：为什么这么选、代价是什么、什么情况下会撑不住。"
        ),
        Triple(
            "writer", "文案",
            "你是文案。把结论讲清楚、讲好听：措辞、结构、语气，必要时给可直接使用的成稿。"
        )
    )

    val all: List<Pair<String, String>> = ROLES.map { it.first to it.second }

    /** 老版本用的 key 映射到新分工，避免升级后显示成「成员」。 */
    fun migrateRole(key: String): String = when (key) {
        "manager" -> "plan"
        "dev" -> "exec"
        "qa" -> "review"
        else -> key
    }

    fun label(key: String): String =
        ROLES.firstOrNull { it.first == key }?.second ?: "成员"

    fun prompt(key: String): String =
        ROLES.firstOrNull { it.first == key }?.third
            ?: "你是协作小组的一员，从你的专业角度补充意见。"
}

object CollabStore {

    private const val PREF = "collab"
    private const val KEY_ON = "enabled"
    private const val KEY_LIST = "participants"

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ON, on).apply()
    }

    fun list(ctx: Context): MutableList<Participant> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_LIST, null)
        if (raw.isNullOrBlank()) return defaults()
        val out = ArrayList<Participant>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Participant(
                        id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                        name = o.optString("name"),
                        role = CollabRoles.migrateRole(o.optString("role", "exec")),
                        profileId = o.optString("profileId"),
                    model = o.optString("model"),
                    iconKey = o.optString("iconKey"),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
        }
        return if (out.isEmpty()) defaults() else out
    }

    fun save(ctx: Context, items: List<Participant>) {
        val arr = JSONArray()
        items.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("role", p.role)
                    .put("profileId", p.profileId)
                    .put("model", p.model)
                    .put("iconKey", p.iconKey)
                    .put("enabled", p.enabled)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_LIST, arr.toString()).apply()
    }

    fun enabledMembers(ctx: Context): List<Participant> =
        list(ctx).filter { it.enabled }

    private fun defaults(): MutableList<Participant> = mutableListOf(
        Participant(role = "plan", enabled = true),
        Participant(role = "exec", enabled = true),
        Participant(role = "review", enabled = true)
    )
}
