package com.aibrowser.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 一条定时任务。 */
data class ScheduledTask(
    var id: String = "",
    var title: String = "",
    var prompt: String = "",
    /** 下次触发时间（毫秒） */
    var atMillis: Long = 0L,
    /** none / daily / weekly */
    var repeat: String = "none",
    var enabled: Boolean = true,
    var lastRunAt: Long = 0L
) {
    fun repeatLabel(): String = when (repeat) {
        "daily" -> "每天"
        "weekly" -> "每周"
        else -> "一次"
    }
}

object TaskStore {

    private const val PREF = "scheduled_tasks"
    private const val KEY = "items"

    fun list(ctx: Context): MutableList<ScheduledTask> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]")
        val out = ArrayList<ScheduledTask>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    ScheduledTask(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        prompt = o.optString("prompt"),
                        atMillis = o.optLong("atMillis"),
                        repeat = o.optString("repeat", "none"),
                        enabled = o.optBoolean("enabled", true),
                        lastRunAt = o.optLong("lastRunAt")
                    )
                )
            }
        }
        return out
    }

    fun save(ctx: Context, items: List<ScheduledTask>) {
        val arr = JSONArray()
        items.forEach { t ->
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("title", t.title)
                    .put("prompt", t.prompt)
                    .put("atMillis", t.atMillis)
                    .put("repeat", t.repeat)
                    .put("enabled", t.enabled)
                    .put("lastRunAt", t.lastRunAt)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun add(ctx: Context, task: ScheduledTask) {
        val items = list(ctx)
        items.removeAll { it.id == task.id }
        items.add(task)
        items.sortBy { it.atMillis }
        save(ctx, items)
    }

    fun remove(ctx: Context, id: String) {
        val items = list(ctx)
        items.removeAll { it.id == id }
        save(ctx, items)
    }

    fun find(ctx: Context, id: String): ScheduledTask? = list(ctx).firstOrNull { it.id == id }
}
