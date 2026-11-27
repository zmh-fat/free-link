package com.aibrowser.app.data

import android.content.Context
import java.io.File

/**
 * shell 执行是否尝试走 root。
 *
 * 默认关闭：普通应用进程能跑的命令已经够用，
 * 只有确实需要碰系统目录（/data、/system）时才值得开。
 * 开启后如果设备没 root，会退回到普通 shell 并在输出里说明。
 */
object ShellPref {

    private const val PREF = "shell_pref"
    private const val KEY = "use_root"

    /** 常见 su 路径 */
    private val SU_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/system/sbin/su",
        "/su/bin/su",
        "/magisk/.core/bin/su",
    )

    fun useRoot(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setUseRoot(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY, on).apply()
    }

    /** 设备上是否存在 su 可执行文件。 */
    fun hasSu(): Boolean = SU_PATHS.any { path ->
        runCatching { File(path).let { it.exists() && it.canExecute() } }.getOrDefault(false)
    }
}
