package com.aibrowser.app.data

import android.content.Context

/**
 * 主页面「云端 / 本地」开关。
 *
 * 云端：消息直接经中继交给家里的电脑（Ocean 云端）执行；
 * 本地：走手机里的 AI 接口与权限模式（ChatMode）。
 */
object CloudModeStore {
    private const val PREF = "ocean_cloud_mode"
    private const val KEY = "on"

    fun enabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun set(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
