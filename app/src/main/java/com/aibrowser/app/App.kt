package com.aibrowser.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import com.aibrowser.app.data.Settings

/**
 * 全局 Application。持有进程级上下文与共享偏好，并在这里统一初始化
 * 那些必须"越早越好"的东西（主题、WebView 调试开关）。
 */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this

        // 跟随用户设置应用日/夜模式（必须在任何 Activity 之前生效）。
        runCatching { com.aibrowser.app.data.AppTheme.applyNightMode(this) }

        if (BuildConfig.DEBUG) {
            runCatching { android.webkit.WebView.setWebContentsDebuggingEnabled(true) }
        }
    }

    companion object {
        lateinit var instance: App
            private set

        val ctx: Context get() = instance.applicationContext

        val prefs: SharedPreferences
            get() = instance.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }
}
