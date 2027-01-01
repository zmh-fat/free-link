package com.aibrowser.app.data

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.aibrowser.app.App
import com.aibrowser.app.R

/**
 * 外观：深浅色 + 主色方案。
 *
 * 深色/浅色/跟随系统 用 AppCompatDelegate；主色通过主题里的 brandColor 属性下发，
 * 整个 App 的 @color/brand_primary 引用都换成了 ?attr/brandColor，所以换一套就整体变色。
 */
object AppTheme {

    const val MODE_SYSTEM = "system"
    const val MODE_LIGHT = "light"
    const val MODE_DARK = "dark"

    private const val PREF = "app_theme"
    private const val KEY_MODE = "mode"
    private const val KEY_PALETTE = "palette"
    private const val KEY_DARK_MIGRATED = "dark_default_30"

    /** id -> (显示名, 主题 style) */
    val PALETTES: List<Triple<String, String, Int>> = listOf(
        Triple("blue", "蓝", R.style.Theme_AIBrowser_Blue),
        Triple("purple", "紫", R.style.Theme_AIBrowser_Purple),
        Triple("teal", "青", R.style.Theme_AIBrowser_Teal),
        Triple("orange", "橙", R.style.Theme_AIBrowser_Orange),
        Triple("pink", "粉", R.style.Theme_AIBrowser_Pink),
        Triple("green", "绿", R.style.Theme_AIBrowser_Green)
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun mode(ctx: Context = App.ctx): String {
        val p = prefs(ctx)
        if (!p.getBoolean(KEY_DARK_MIGRATED, false)) {
            // Ocean 3.0：默认深海液态玻璃（深色）；用户仍可在设置里改回浅色/跟随系统
            p.edit().putBoolean(KEY_DARK_MIGRATED, true).putString(KEY_MODE, MODE_DARK).apply()
            return MODE_DARK
        }
        return p.getString(KEY_MODE, MODE_DARK) ?: MODE_DARK
    }

    fun palette(ctx: Context = App.ctx): String =
        prefs(ctx).getString(KEY_PALETTE, "blue") ?: "blue"

    fun setMode(ctx: Context, mode: String) {
        prefs(ctx).edit().putString(KEY_MODE, mode).putBoolean(KEY_DARK_MIGRATED, true).apply()
        applyNightMode(ctx)
    }

    fun setPalette(ctx: Context, id: String) {
        prefs(ctx).edit().putString(KEY_PALETTE, id).apply()
    }

    fun paletteName(id: String = palette()): String =
        PALETTES.firstOrNull { it.first == id }?.second ?: "蓝"

    fun styleRes(ctx: Context = App.ctx): Int =
        PALETTES.firstOrNull { it.first == palette(ctx) }?.third ?: R.style.Theme_AIBrowser

    fun applyNightMode(ctx: Context = App.ctx) {
        val n = when (mode(ctx)) {
            MODE_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            MODE_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != n) {
            AppCompatDelegate.setDefaultNightMode(n)
        }
    }
}
