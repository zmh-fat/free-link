package com.aibrowser.app.data

import android.content.Context

/**
 * 用户画像：跨对话记住「这个用户是什么样的人」。
 *
 * 每次开新对话时，把上一段对话交给模型浓缩成几句稳定特征
 * （性格、偏好、表达习惯、工作内容），存成一行一条的清单；
 * 新对话开始时注入系统提示词，让 AI 一上来就知道对方是谁。
 *
 * 只存「稳定特征」，不存一次性事实（今天天气、这次要改的文件名），
 * 也不让模型臆测敏感属性。
 */
object UserProfileStore {

    private const val PREF = "user_profile"
    private const val KEY = "lines"

    /** 最多保留多少条，防止无限膨胀进提示词 */
    private const val MAX_LINES = 24

    fun text(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()

    fun lines(ctx: Context): List<String> =
        text(ctx).split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun count(ctx: Context): Int = lines(ctx).size

    /** 合并新特征：去重（忽略前 12 个字的差异），新的排前面，超限截断。 */
    fun merge(ctx: Context, incoming: List<String>) {
        if (incoming.isEmpty()) return
        val cleaned = incoming
            .map { it.trim().removePrefix("-").removePrefix("•").trim() }
            .filter { it.length >= 4 && it.length <= 80 }
        if (cleaned.isEmpty()) return

        val merged = ArrayList<String>()
        (cleaned + lines(ctx)).forEach { cand ->
            val dup = merged.any { existing -> sameTopic(existing, cand) }
            if (!dup) merged.add(cand)
        }
        val kept = merged.take(MAX_LINES)
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, kept.joinToString("\n")).apply()
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    /** 粗判两条是否同一主题：前 12 个字有 8 个以上重合就算。 */
    private fun sameTopic(a: String, b: String): Boolean {
        val x = a.take(12)
        val y = b.take(12)
        if (x.isEmpty() || y.isEmpty()) return false
        val common = x.toSet().intersect(y.toSet()).size
        return common >= minOf(8, x.length, y.length)
    }

    /** 拼成给模型看的一段。 */
    fun promptSection(ctx: Context): String {
        val list = lines(ctx)
        if (list.isEmpty()) return ""
        return buildString {
            append("## 关于这位用户（从以往对话里总结出来的稳定特征）\n")
            list.forEach { append("- ").append(it).append('\n') }
            append("请在回答时照顾这些偏好，但不要刻意复述这段内容。\n")
        }
    }
}
