package com.aibrowser.app.scheduler

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.aibrowser.app.R
import com.aibrowser.app.data.ScheduledTask
import com.aibrowser.app.data.TaskStore
import com.aibrowser.app.ui.MainActivity

/**
 * 定时任务到点 → 发一条通知；点通知就打开 App 并把 prompt 发给 AI。
 *
 * 说明：这里刻意不在后台直接跑模型 —— 国内 ROM 的后台限制会让它经常跑不完，
 * 而且没界面时确认弹窗也没法弹。做成「到点叫你 + 一键执行」更可靠。
 */
class TaskReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            TaskScheduler.rescheduleAll(context)
            return
        }
        val id = intent.getStringExtra(TaskScheduler.EXTRA_ID) ?: return
        val task = TaskStore.find(context, id) ?: return
        notifyUser(context, task)
        afterRun(context, task)
    }

    private fun afterRun(context: Context, task: ScheduledTask) {
        val done = task.copy(lastRunAt = System.currentTimeMillis())
        if (task.repeat == "none") {
            TaskStore.remove(context, task.id)
            return
        }
        val next = done.copy(atMillis = TaskScheduler.nextOccurrence(done.atMillis, done.repeat))
        TaskStore.add(context, next)
        TaskScheduler.schedule(context, next)
    }

    private fun notifyUser(context: Context, task: ScheduledTask) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL, "定时任务", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "到点提醒你让 AI 干活" }
            nm.createNotificationChannel(ch)
        }
        val open = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("run_task_id", task.id)
            putExtra("run_task_prompt", task.prompt)
        }
        val pi = PendingIntent.getActivity(
            context, task.id.hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_ai)
            .setContentTitle(task.title.ifBlank { "定时任务" })
            .setContentText(task.prompt.take(60))
            .setStyle(NotificationCompat.BigTextStyle().bigText(task.prompt))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { nm.notify(task.id.hashCode(), n) }
    }

    companion object {
        const val CHANNEL = "scheduled_task"
    }
}
