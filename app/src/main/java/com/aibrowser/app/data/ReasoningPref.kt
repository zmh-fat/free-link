package com.aibrowser.app.data

import android.content.Context

/**
 * 推理强度，三档。
 *
 * 0 关   —— 不思考，最快（适合闲聊）
 * 1 标准 —— 交给接口自己的默认
 * 2 深度 —— 强制开启思考 / 提高 reasoning_effort
 */
object ReasoningPref {

    private const val PREF = "reasoning"
    private const val KEY = "level"

    fun level(ctx: Context): Int =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY, 1).coerceIn(0, 2)

    fun set(ctx: Context, level: Int) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putInt(KEY, level.coerceIn(0, 2)).apply()
    }

    fun label(level: Int): String = when (level) {
        0 -> "关"
        2 -> "深度"
        else -> "标准"
    }
}
