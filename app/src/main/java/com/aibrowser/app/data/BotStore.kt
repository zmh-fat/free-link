package com.aibrowser.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 机器人通道：企业微信 / 飞书 的群机器人 Webhook。
 *
 * 只做「把文本发出去」这一件事 —— 够 AI 在聊天里说「把这段发到群里」。
 */
data class BotChannel(
    var id: String = "",
    var name: String = "",
    /** wecom / feishu */
    var type: String = "wecom",
    var webhook: String = "",
    var enabled: Boolean = true
) {
    fun label(): String = when (type) {
        "feishu" -> "飞书"
        "wecom" -> "企业微信"
        else -> type
    }
}

object BotStore {

    private const val PREF = "bots"
    private const val KEY = "channels"

    fun list(ctx: Context): MutableList<BotChannel> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]")
        val out = ArrayList<BotChannel>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    BotChannel(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        type = o.optString("type", "wecom"),
                        webhook = o.optString("webhook"),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
        }
        return out
    }

    fun save(ctx: Context, items: List<BotChannel>) {
        val arr = JSONArray()
        items.forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("type", c.type)
                    .put("webhook", c.webhook)
                    .put("enabled", c.enabled)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    /** 按 URL 猜类型。 */
    fun guessType(url: String): String {
        val u = url.lowercase()
        return when {
            u.contains("feishu") || u.contains("larksuite") -> "feishu"
            else -> "wecom"
        }
    }
}
