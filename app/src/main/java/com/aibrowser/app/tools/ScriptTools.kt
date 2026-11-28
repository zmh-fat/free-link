package com.aibrowser.app.tools

import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 「PC 模式」用的脚本工具：写好一段脚本，一次性跑完，把完整输出拿回来。
 *
 * 和 shell_exec 的区别：
 *  - shell_exec 是一条命令，逐条执行
 *  - script_run 是一整段脚本（可以几十行、带循环和函数），写盘后一次跑完
 *
 * 「自构造模式」额外用 self_patch 往工程副本里写文件。
 */
class ScriptTools(private val host: ToolHost) {

    fun create(forSelfBuild: Boolean): List<AiTool> {
        val list = mutableListOf(
            scriptRun(),
            scriptSave()
        )
        if (forSelfBuild) list.add(selfPatch())
        return list
    }

    private fun scriptDir(): File {
        val d = File(host.activity.filesDir, "scripts")
        if (!d.exists()) d.mkdirs()
        return d
    }

    // ------------------------------------------------------------------ 运行

    private fun scriptRun() = AiTool(
        name = "script_run",
        description = "把一段 shell 脚本写到本地并一次性执行，返回完整输出和退出码。" +
                "适合多步骤批处理（循环、条件、管道）。脚本里不要写死等待用户输入的命令。",
        parameters = P.obj(
            mapOf(
                "script" to P.str("完整脚本内容，可多行，用 #!/system/bin/sh 开头"),
                "timeout" to P.int("超时秒数，默认 60", 60, 5, 300)
            ),
            listOf("script")
        ),
        requiresConfirmation = true,
        readOnly = false,
        summarize = { args ->
            (Args.str(args, "script") ?: "").lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                ?.take(50) ?: "脚本"
        },
        executor = { args ->
            val body = Args.str(args, "script").orEmpty()
            if (body.isBlank()) return@AiTool "script 不能为空"
            val timeout = Args.int(args, "timeout", 60).coerceIn(5, 300)
            withContext(Dispatchers.IO) {
                val f = File(scriptDir(), "run_" + System.currentTimeMillis() + ".sh")
                f.writeText(body)
                val out = ShellTools.execFile(host, "/system/bin/sh", f.absolutePath, timeout)
                f.delete()
                out
            }
        }
    )

    /** 只保存不执行：把脚本存下来给用户以后用 */
    private fun scriptSave() = AiTool(
        name = "script_save",
        description = "把一段脚本保存到应用目录（不执行），返回保存路径。",
        parameters = P.obj(
            mapOf(
                "name" to P.str("文件名，例如 backup.sh"),
                "script" to P.str("脚本内容")
            ),
            listOf("name", "script")
        ),
        summarize = { Args.str(it, "name") ?: "脚本" },
        executor = { args ->
            val name = (Args.str(args, "name") ?: "script.sh").replace("/", "_")
            val body = Args.str(args, "script").orEmpty()
            if (body.isBlank()) return@AiTool "script 不能为空"
            val f = File(scriptDir(), name)
            f.writeText(body)
            "已保存：${f.absolutePath}\n大小 ${body.length} 字符"
        }
    )

    // ------------------------------------------------------------------ 自构造

    /**
     * 往「自构造工作区」写文件。
     *
     * 手机上没有编译环境，所以这里只负责**产出补丁文件**：
     * 路径与仓库一致（app/src/main/java/...），写进 files/selfsrc/，
     * 用户在电脑端把整个 selfsrc 覆盖到仓库即可，或者让 AI 继续用 shell 交接。
     */
    private fun selfPatch() = AiTool(
        name = "self_patch",
        description = "修改本应用自己的源码：把新内容写到自构造工作区的指定路径（与仓库结构一致）。" +
                "返回写入结果和行数变化。手机端不能编译 APK，改动会落在 files/selfsrc 下等你合并。",
        parameters = P.obj(
            mapOf(
                "path" to P.str("相对路径，例如 app/src/main/java/com/aibrowser/app/ui/MainActivity.kt"),
                "content" to P.str("写入的完整文件内容（会整文件覆盖）")
            ),
            listOf("path", "content")
        ),
        requiresConfirmation = true,
        summarize = { Args.str(it, "path") ?: "" },
        executor = { args ->
            val path = (Args.str(args, "path") ?: "").replace("\\", "/").trimStart('/')
            val content = Args.str(args, "content").orEmpty()
            if (path.isBlank()) return@AiTool "path 不能为空"
            if (path.contains("..")) return@AiTool "路径不能包含 .."
            if (content.isBlank()) return@AiTool "content 不能为空"

            val root = File(host.activity.filesDir, "selfsrc")
            val target = File(root, path)
            val existed = target.exists()
            val oldLines = if (existed) target.readLines().size else 0
            target.parentFile?.mkdirs()
            target.writeText(content)
            val newLines = content.count { it == '\n' } + 1
            val delta = if (existed) newLines - oldLines else newLines
            buildString {
                append(if (existed) "已修改：" else "已新建：").append(path).append('\n')
                append("行数 ").append(oldLines).append(" → ").append(newLines)
                append("（").append(if (delta >= 0) "+" else "").append(delta).append("）\n")
                append("位置：").append(target.absolutePath).append('\n')
                append("提示：手机端无法编译，需在电脑端把 selfsrc 合并回仓库后构建。")
            }
        }
    )
}
