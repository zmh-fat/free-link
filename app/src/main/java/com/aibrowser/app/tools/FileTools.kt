package com.aibrowser.app.tools

import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import com.aibrowser.app.data.FileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 文件工具：让 AI 能在手机上真的写出文本、文档、脚本。
 *
 * 所有文件都落在 App 自己的目录里（不需要存储权限），
 * 用户在「我的文件」里能打开、分享、删除。
 */
class FileTools(private val host: ToolHost) {

    private val ctx get() = host.activity

    fun create(): List<AiTool> = listOf(
        writeTool(), readTool(), listTool(), mkdirTool(), deleteTool()
    )

    // ------------------------------------------------------------------ 写

    private fun writeTool() = AiTool(
        name = "file_write",
        description = "把内容写成一个文件。用户要「一份文档 / 一个脚本 / 一份清单」时用它，" +
                "别把长内容全塞在聊天里。支持 .md .txt .py .js .sh .csv .json .html 等。",
        parameters = P.obj(
            mapOf(
                "path" to P.str("文件名或相对路径，例如 notes/计划.md、deploy.sh"),
                "content" to P.str("完整内容"),
                "append" to P.bool("是否追加到已有文件末尾，默认 false（覆盖）", false)
            ),
            listOf("path", "content")
        ),
        requiresConfirmation = false,
        readOnly = false,
        summarize = { "${Args.str(it, "path")}（${Args.str(it, "content")?.length ?: 0} 字）" },
        executor = { args ->
            val path = Args.str(args, "path") ?: return@AiTool "缺少 path"
            val content = Args.str(args, "content") ?: ""
            val append = Args.bool(args, "append", false)
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = FileStore.write(ctx, path, content, append)
                    "已写入 ${FileStore.rel(ctx, f)}（${content.length} 字，共 ${f.length()} 字节）。" +
                            "文件在「我的文件」里可以看到、打开或分享。"
                }.getOrElse { "写入失败：${it.message}" }
            }
        }
    )

    // ------------------------------------------------------------------ 读

    private fun readTool() = AiTool(
        name = "file_read",
        description = "读回之前写过的文件内容",
        parameters = P.obj(
            mapOf(
                "path" to P.str("文件相对路径"),
                "max_chars" to P.int("最多读多少字，默认 8000", 8000, 500, 40000)
            ),
            listOf("path")
        ),
        summarize = { Args.str(it, "path") ?: "" },
        executor = { args ->
            val path = Args.str(args, "path") ?: return@AiTool "缺少 path"
            val max = Args.int(args, "max_chars", 8000)
            withContext(Dispatchers.IO) {
                runCatching { FileStore.read(ctx, path, max) }
                    .getOrElse { "读取失败：${it.message}" }
            }
        }
    )

    // ------------------------------------------------------------------ 列

    private fun listTool() = AiTool(
        name = "file_list",
        description = "列出用户已经有的文件（名字、大小、时间）",
        parameters = P.obj(emptyMap()),
        summarize = { "列出文件" },
        executor = {
            withContext(Dispatchers.IO) {
                runCatching {
                    val files = FileStore.list(ctx)
                    if (files.isEmpty()) "还没有任何文件。"
                    else files.joinToString("\n") { f ->
                        val t = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(f.lastModified()))
                        "${FileStore.rel(ctx, f)}　${FileStore.humanSize(f.length())}　$t"
                    }
                }.getOrElse { "列出失败：${it.message}" }
            }
        }
    )

    // ------------------------------------------------------------------ 建目录

    private fun mkdirTool() = AiTool(
        name = "file_mkdir",
        description = "建一个目录，方便把文件分门别类",
        parameters = P.obj(mapOf("path" to P.str("目录相对路径")), listOf("path")),
        readOnly = false,
        summarize = { Args.str(it, "path") ?: "" },
        executor = { args ->
            val path = Args.str(args, "path") ?: return@AiTool "缺少 path"
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = FileStore.mkdir(ctx, path)
                    "已创建目录 ${FileStore.rel(ctx, f)}"
                }.getOrElse { "创建失败：${it.message}" }
            }
        }
    )

    // ------------------------------------------------------------------ 删

    private fun deleteTool() = AiTool(
        name = "file_delete",
        description = "删除一个文件或目录。删除前要确认用户确实要删。",
        parameters = P.obj(mapOf("path" to P.str("文件相对路径")), listOf("path")),
        requiresConfirmation = true,
        readOnly = false,
        summarize = { Args.str(it, "path") ?: "" },
        executor = { args ->
            val path = Args.str(args, "path") ?: return@AiTool "缺少 path"
            withContext(Dispatchers.IO) {
                runCatching {
                    FileStore.delete(ctx, path)
                    "已删除 $path"
                }.getOrElse { "删除失败：${it.message}" }
            }
        }
    )
}
