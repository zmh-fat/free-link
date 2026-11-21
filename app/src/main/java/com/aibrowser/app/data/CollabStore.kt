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
    var role: String = "dev",
    /** 用哪套接口；空字符串表示「跟随当前活动接口」 */
    var profileId: String = "",
    var enabled: Boolean = true
) {
    fun displayName(): String = name.ifBlank { CollabRoles.label(role) }
    fun roleLabel(): String = CollabRoles.label(role)
}

object CollabRoles {

    /** key -> (中文名, 人格提示) */
    private val ROLES: List<Triple<String, String, String>> = listOf(
        Triple(
            "manager", "经理",
            "你是这个小队的负责人。你的职责：先判断这个问题该由谁出力、要拆成几步，" +
                    "给出简明的执行计划；然后指出最大的风险点；最后用两三句话收口，给用户一个明确结论。" +
                    "不要重复别人马上要说的细节，你是定方向的人。"
        ),
        Triple(
            "pm", "产品经理",
            "你是产品经理。你要从用户真实需求出发：讲清楚「到底要解决什么问题」「边界在哪」" +
                    "「哪些先做哪些不做」，必要时反问用户一句关键问题。少谈技术实现。"
        ),
        Triple(
            "architect", "架构师",
            "你是架构师。给出技术方案的骨架与取舍：为什么这么选、代价是什么、" +
                    "什么情况下会撑不住。要具体，不要空泛的原则。"
        ),
        Triple(
            "dev", "开发",
            "你是开发。直接给能跑的实现：完整代码或确切步骤，标明依赖和坑。" +
                    "代码要能直接复制使用，别说「你可以用某某库自己写」。"
        ),
        Triple(
            "qa", "测试",
            "你是测试。你的任务是挑毛病：这个方案哪里会崩、边界条件是什么、" +
                    "用户会怎么把它用错。给出具体的反例，不要只说「建议加强测试」。"
        ),
        Triple(
            "writer", "文案",
            "你是文案。负责把结论讲清楚、讲好听：措辞、结构、语气。" +
                    "需要时给出可直接使用的成稿，而不是「建议这样写」。"
        )
    )

    val all: List<Pair<String, String>> = ROLES.map { it.first to it.second }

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
                        role = o.optString("role", "dev"),
                        profileId = o.optString("profileId"),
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
                    .put("enabled", p.enabled)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_LIST, arr.toString()).apply()
    }

    fun enabledMembers(ctx: Context): List<Participant> =
        list(ctx).filter { it.enabled }

    private fun defaults(): MutableList<Participant> = mutableListOf(
        Participant(role = "manager", enabled = true),
        Participant(role = "dev", enabled = true),
        Participant(role = "qa", enabled = true)
    )
}
