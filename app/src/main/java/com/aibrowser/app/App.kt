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
        installCrashHandler()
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

    /**
     * 崩溃兜底：把堆栈写进 crash/last.txt，下次启动由 MainActivity 弹出来。
     * 不接任何第三方 SDK。
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val dir = java.io.File(filesDir, "crash")
                if (!dir.exists()) dir.mkdirs()
                java.io.File(dir, "last.txt").writeText(
                    buildString {
                        append("时间: ").append(java.util.Date()).append("\n")
                        append("版本: ").append(BuildConfig.VERSION_NAME)
                        append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
                        append("机型: ").append(android.os.Build.MANUFACTURER)
                        append(" ").append(android.os.Build.MODEL)
                        append("  API ").append(android.os.Build.VERSION.SDK_INT).append("\n")
                        append("线程: ").append(thread.name).append("\n\n")
                        append(android.util.Log.getStackTraceString(error))
                    },
                    Charsets.UTF_8
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

}
