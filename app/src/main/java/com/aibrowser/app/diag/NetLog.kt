package com.aibrowser.app.diag

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 极简网络日志：把请求/响应的关键行追加到 files/netlog.txt。
 *
 * 为什么需要它：模型"返回空内容"这种情况，光看 UI 分不清是
 * 服务端没回、回了但解析失败、还是连接被掐断。把原始帧记下来才有得查。
 *
 * 约束：
 *  - 只记关键行，不记整段正文（避免日志爆掉）
 *  - 单个文件超过 256KB 自动轮转一次
 *  - 不外传，只在你点「复制日志」时进剪贴板
 */
object NetLog {

    private const val MAX_SIZE = 256 * 1024
    private const val FILE_NAME = "netlog.txt"
    private val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var enabled = true

    fun setEnabled(on: Boolean) {
        enabled = on
    }

    fun isEnabled(): Boolean = enabled

    private fun file(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    @Synchronized
    fun log(ctx: Context, tag: String, line: String) {
        if (!enabled) return
        runCatching {
            val f = file(ctx)
            if (f.exists() && f.length() > MAX_SIZE) {
                val old = File(ctx.filesDir, "netlog.old.txt")
                runCatching { old.delete() }
                f.renameTo(old)
            }
            val text = stamp.format(Date()) + " [" + tag + "] " +
                    line.replace("\n", "\\n").take(400)
            f.appendText(text + "\n", Charsets.UTF_8)
        }
    }

    fun clear(ctx: Context) {
        runCatching { file(ctx).delete() }
    }

    /** 读最后 n 行，给界面展示 */
    fun tail(ctx: Context, n: Int = 200): String {
        val f = file(ctx)
        if (!f.exists()) return "（还没有日志）"
        return runCatching {
            val all = f.readLines(Charsets.UTF_8)
            all.takeLast(n).joinToString("\n")
        }.getOrDefault("（读取失败）")
    }

    fun sizeText(ctx: Context): String {
        val f = file(ctx)
        if (!f.exists()) return "0 B"
        val kb = f.length() / 1024.0
        return String.format(Locale.US, "%.1f KB", kb)
    }
}
