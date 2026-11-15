package com.aibrowser.app.data

import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import com.aibrowser.app.App
import java.util.UUID

/**
 * 全部用户设置的唯一入口。读走内存里的 SharedPreferences，写立即异步落盘。
 */
object Settings {

    private val sp: SharedPreferences get() = App.prefs

    private fun SharedPreferences.put(block: SharedPreferences.Editor.() -> Unit) {
        edit().apply(block).apply()
    }

    // ---------------------------------------------------------------- 搜索

    const val DEFAULT_SEARCH_ENGINE = "google"

    var searchEngineId: String
        get() = sp.getString("search_engine", DEFAULT_SEARCH_ENGINE) ?: DEFAULT_SEARCH_ENGINE
        set(v) = sp.put { putString("search_engine", v) }

    var customSearchUrl: String
        get() = sp.getString("custom_search_url", "") ?: ""
        set(v) = sp.put { putString("custom_search_url", v) }

    // ------------------------------------------------------------ 主页/外观

    /** 空字符串表示使用内置起始页。 */
    var homepage: String
        get() = sp.getString("homepage", "") ?: ""
        set(v) = sp.put { putString("homepage", v) }

    var nightMode: Int
        get() = sp.getInt("night_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        set(v) = sp.put { putInt("night_mode", v) }

    // ------------------------------------------------------------ 浏览器行为

    var desktopMode: Boolean
        get() = sp.getBoolean("desktop_mode", false)
        set(v) = sp.put { putBoolean("desktop_mode", v) }

    var javaScriptEnabled: Boolean
        get() = sp.getBoolean("js_enabled", true)
        set(v) = sp.put { putBoolean("js_enabled", v) }

    var loadImages: Boolean
        get() = sp.getBoolean("load_images", true)
        set(v) = sp.put { putBoolean("load_images", v) }

    var cookiesEnabled: Boolean
        get() = sp.getBoolean("cookies_enabled", true)
        set(v) = sp.put { putBoolean("cookies_enabled", v) }

    var popupsEnabled: Boolean
        get() = sp.getBoolean("popups_enabled", false)
        set(v) = sp.put { putBoolean("popups_enabled", v) }

    var restoreTabs: Boolean
        get() = sp.getBoolean("restore_tabs", true)
        set(v) = sp.put { putBoolean("restore_tabs", v) }

    /** 主页 / 新标签页是否显示常访问网站。 */
    var showTopSites: Boolean
        get() = sp.getBoolean("show_topsites", true)
        set(v) = sp.put { putBoolean("show_topsites", v) }

    // ------------------------------------------------------------ 隐私/拦截

    var adBlockEnabled: Boolean
        get() = sp.getBoolean("adblock", true)
        set(v) = sp.put { putBoolean("adblock", v) }

    /** 额外订阅的规则列表（每行一条 hosts / 域名），可留空。 */
    var adBlockExtraRules: String
        get() = sp.getString("adblock_extra", "") ?: ""
        set(v) = sp.put { putString("adblock_extra", v) }

    var doNotTrack: Boolean
        get() = sp.getBoolean("dnt", true)
        set(v) = sp.put { putBoolean("dnt", v) }

    var ignoreSslErrors: Boolean
        get() = sp.getBoolean("ignore_ssl", false)
        set(v) = sp.put { putBoolean("ignore_ssl", v) }

    /** 留空表示不启用。例如 https://dns.google/dns-query */
    var dohUrl: String
        get() = sp.getString("doh_url", "") ?: ""
        set(v) = sp.put { putString("doh_url", v) }

    // ------------------------------------------------------------ 手机操控

    var confirmDeviceActions: Boolean
        get() = sp.getBoolean("confirm_device", true)
        set(v) = sp.put { putBoolean("confirm_device", v) }

    var agentMaxSteps: Int
        get() = sp.getInt("agent_max_steps", 16)
        set(v) = sp.put { putInt("agent_max_steps", v.coerceIn(1, 60)) }

    /** Agent 每一步之间等待页面/界面稳定的毫秒数。 */
    var agentSettleMs: Int
        get() = sp.getInt("agent_settle_ms", 700)
        set(v) = sp.put { putInt("agent_settle_ms", v.coerceIn(0, 5000)) }

    // ------------------------------------------------------------ AI 会话

    var activeProfileId: String
        get() = sp.getString("active_profile", "") ?: ""
        set(v) = sp.put { putString("active_profile", v) }

    var webSearchInChat: Boolean
        get() = sp.getBoolean("web_search_in_chat", true)
        set(v) = sp.put { putBoolean("web_search_in_chat", v) }

    // ------------------------------------------------------------ 首次启动

    var firstRunDone: Boolean
        get() = sp.getBoolean("first_run_done", false)
        set(v) = sp.put { putBoolean("first_run_done", v) }

    /** 稳定不变的安装标识，用于日志排查。 */
    val installId: String
        get() {
            var id = sp.getString("install_id", null)
            if (id == null) {
                id = UUID.randomUUID().toString()
                sp.put { putString("install_id", id) }
            }
            return id
        }
}
