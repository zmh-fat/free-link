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
    private const val KEY_DEEP_MIGRATED = "default_deep_31"

    /** 3.0 起默认「深度」：鼓励 AI 长思考；首次启动迁移一次。 */
    fun level(ctx: Context): Int {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!p.getBoolean(KEY_DEEP_MIGRATED, false)) {
            p.edit().putBoolean(KEY_DEEP_MIGRATED, true).putInt(KEY, 2).apply()
            return 2
        }
        return p.getInt(KEY, 2).coerceIn(0, 2)
    }

    fun set(ctx: Context, level: Int) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putInt(KEY, level.coerceIn(0, 2)).putBoolean(KEY_DEEP_MIGRATED, true).apply()
    }

    fun label(level: Int): String = when (level) {
        0 -> "关"
        2 -> "深度"
        else -> "标准"
    }
}
