package com.aibrowser.app.tools

import com.aibrowser.app.data.ShellPref
import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 本地 shell 执行。
 *
 * 只在「完全权限」模式暴露，而且**每次都要用户确认** ——
 * 这是唯一一个能跑任意命令的工具，不确认太危险。
 *
 * 注意权限边界：普通应用进程（untrusted_app）不是 root，
 * 能跑 ls / cat / getprop / pm / am / settings / dumpsys 等，
 * 但碰不到 /data 下别的应用、也不能改系统分区。要 root 得 su（本工具不主动调用）。
 */
class ShellTools(private val host: ToolHost) {

    fun create(): List<AiTool> = listOf(shellTool())

    private fun shellTool() = AiTool(
        name = "shell_exec",
        description = "在手机本地执行一条 shell 命令（非 root），返回标准输出和错误。 " +
                "适合查看系统属性、列目录、看已装应用、改系统设置（settings put）等。" +
                "不要执行删除、格式化、刷机类命令；不确定后果时先问用户。",
        parameters = P.obj(
            mapOf(
                "command" to P.str("要执行的命令，例如 getprop ro.product.model"),
                "timeout" to P.int("超时秒数，默认 20", 20, 5, 120)
            ),
            listOf("command")
        ),
        requiresConfirmation = true,
        readOnly = false,
        summarize = { Args.str(it, "command") ?: "" },
        executor = { args ->
            val cmd = Args.str(args, "command")?.trim().orEmpty()
            if (cmd.isEmpty()) return@AiTool "缺少 command"
            val timeout = Args.int(args, "timeout", 20).coerceIn(5, 120)
            withContext(Dispatchers.IO) { run(cmd, timeout) }
        }
    )

    fun run(command: String, timeoutSec: Int): String {
        val workDir = runCatching { FileStore_dir() }.getOrNull() ?: host.activity.filesDir
        // 开了「尝试 root」且设备上真有 su，就走 su -c；否则普通 shell
        val wantRoot = ShellPref.useRoot(host.activity)
        val hasSu = wantRoot && ShellPref.hasSu()
        val cmdArray = if (hasSu) {
            arrayOf("su", "-c", command)
        } else {
            arrayOf("/system/bin/sh", "-c", command)
        }
        val rootNote = when {
            !wantRoot -> ""
            hasSu -> "（root）\n"
            else -> "（未检测到 su，已改用普通权限执行）\n"
        }

        val proc = try {
            ProcessBuilder(*cmdArray)
                .directory(workDir)
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            return "启动 shell 失败：${e.message}"
        }

        val output = StringBuilder()
        return try {
            proc.inputStream.bufferedReader().use { reader ->
                val buf = CharArray(4096)
                val deadline = System.currentTimeMillis() + timeoutSec * 1000L
                while (true) {
                    if (reader.ready()) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        output.append(buf, 0, n)
                        // 防止输出爆炸把内存吃光
                        if (output.length > 60_000) {
                            output.append("\n…（输出过长已截断）")
                            break
                        }
                    } else {
                        if (!proc.isAlive) break
                        if (System.currentTimeMillis() > deadline) {
                            proc.destroyForcibly()
                            output.append("\n…（超时 ${timeoutSec}s，已终止）")
                            break
                        }
                        Thread.sleep(20)
                    }
                }
            }
            val code = if (proc.waitFor(2, TimeUnit.SECONDS)) proc.exitValue() else -1
            val body = output.toString().trim()
            val head = rootNote + "退出码 " + code
            when {
                body.isEmpty() && code == 0 -> rootNote + "命令执行成功（无输出）"
                body.isEmpty() -> head + "，无输出"
                else -> head + "\n" + body
            }
        } catch (e: Exception) {
            runCatching { proc.destroyForcibly() }
            "执行失败：${e.message}"
        }
    }

    /** 取一个可写的临时工作目录，避免命令落在只读目录 */
    private fun FileStore_dir(): File {
        val d = File(host.activity.filesDir, "shell")
        if (!d.exists()) d.mkdirs()
        return d
    }

    companion object {
        /** 给其它工具复用：执行一个脚本文件 */
        fun execFile(host: ToolHost, shell: String, path: String, timeoutSec: Int): String =
            ShellTools(host).run("$shell '" + path.replace("'", "'\\''") + "'", timeoutSec)
    }
}
