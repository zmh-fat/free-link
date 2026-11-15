package com.aibrowser.app.tools

import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import com.aibrowser.app.data.ScheduledTask
import com.aibrowser.app.data.TaskStore
import com.aibrowser.app.scheduler.TaskScheduler
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 定时任务：让 AI 自己排一个到点提醒/待办。
 *
 * 到点会弹通知，点通知就把 prompt 发给 AI 执行。
 */
class TaskTools(private val host: ToolHost) {

    private val ctx get() = host.activity

    fun create(): List<AiTool> = listOf(createTool(), listTool(), deleteTool())

    private fun createTool() = AiTool(
        name = "task_create",
        description = "创建一个定时任务。到点会弹通知提醒用户，点一下就执行。" +
                "用户说「每天早上八点提醒我…」「明天下午三点提醒我…」时用它。",
        parameters = P.obj(
            mapOf(
                "title" to P.str("任务名称，短一点"),
                "prompt" to P.str("到点要交给 AI 执行的具体内容，写成一句话"),
                "time" to P.str("触发时间，24 小时制 HH:mm，例如 08:00"),
                "date" to P.str("日期 yyyy-MM-dd；留空表示今天或明天（按时间自动选最近的）"),
                "repeat" to P.str("重复方式", listOf("none", "daily", "weekly"))
            ),
            listOf("title", "prompt", "time")
        ),
        requiresConfirmation = true,
        readOnly = false,
        summarize = { "${Args.str(it, "title")} · ${Args.str(it, "time")}" },
        executor = { args ->
            val title = Args.str(args, "title") ?: "定时任务"
            val prompt = Args.str(args, "prompt") ?: title
            val time = Args.str(args, "time") ?: "08:00"
            val date = Args.str(args, "date")
            val repeat = (Args.str(args, "repeat") ?: "none").lowercase()
            val at = parseAt(date, time)
                ?: return@AiTool "时间格式不对，请用 HH:mm（例如 08:30）和 yyyy-MM-dd。"
            val task = ScheduledTask(
                id = UUID.randomUUID().toString(),
                title = title,
                prompt = prompt,
                atMillis = at,
                repeat = if (repeat in listOf("daily", "weekly")) repeat else "none",
                enabled = true
            )
            TaskStore.add(ctx, task)
            TaskScheduler.schedule(ctx, task)
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            "已创建定时任务「$title」，${fmt.format(Date(at))} 触发（${task.repeatLabel()}）。" +
                    "到点会弹通知，点一下就执行。"
        }
    )

    private fun listTool() = AiTool(
        name = "task_list",
        description = "列出已有的定时任务",
        parameters = P.obj(emptyMap()),
        summarize = { "列出定时任务" },
        executor = {
            val list = TaskStore.list(ctx)
            if (list.isEmpty()) "还没有定时任务。"
            else {
                val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                list.joinToString("\n") { t ->
                    "· ${t.title}　${fmt.format(Date(t.atMillis))}　${t.repeatLabel()}" +
                            if (t.enabled) "" else "　［已停用］"
                }
            }
        }
    )

    private fun deleteTool() = AiTool(
        name = "task_delete",
        description = "删除一个定时任务（按标题匹配）",
        parameters = P.obj(mapOf("title" to P.str("任务标题")), listOf("title")),
        requiresConfirmation = true,
        readOnly = false,
        summarize = { Args.str(it, "title") ?: "" },
        executor = { args ->
            val title = Args.str(args, "title") ?: return@AiTool "缺少 title"
            val target = TaskStore.list(ctx).firstOrNull { it.title.contains(title) }
                ?: return@AiTool "没有找到标题包含「$title」的任务。"
            TaskScheduler.cancel(ctx, target.id)
            TaskStore.remove(ctx, target.id)
            "已删除定时任务「${target.title}」"
        }
    )

    // ------------------------------------------------------------------ 时间解析

    private fun parseAt(date: String?, time: String): Long? {
        val hm = time.trim().split(":")
        val hh = hm.getOrNull(0)?.toIntOrNull() ?: return null
        val mm = hm.getOrNull(1)?.toIntOrNull() ?: 0
        if (hh !in 0..23 || mm !in 0..59) return null

        val cal = Calendar.getInstance()
        if (!date.isNullOrBlank()) {
            val d = date.trim().split("-")
            val y = d.getOrNull(0)?.toIntOrNull() ?: return null
            val mo = d.getOrNull(1)?.toIntOrNull() ?: return null
            val da = d.getOrNull(2)?.toIntOrNull() ?: return null
            cal.set(y, mo - 1, da, hh, mm, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }
        cal.set(Calendar.HOUR_OF_DAY, hh)
        cal.set(Calendar.MINUTE, mm)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }
}
