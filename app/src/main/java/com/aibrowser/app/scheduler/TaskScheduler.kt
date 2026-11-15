package com.aibrowser.app.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.aibrowser.app.data.ScheduledTask
import com.aibrowser.app.data.TaskStore
import java.util.Calendar

/**
 * 用 AlarmManager 排时间。到点后由 TaskReceiver 弹通知，点一下就交给 AI 执行。
 */
object TaskScheduler {

    const val ACTION_FIRE = "com.aibrowser.app.TASK_FIRE"
    const val EXTRA_ID = "task_id"

    private fun alarm(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pending(ctx: Context, id: String, create: Boolean): PendingIntent? {
        val intent = Intent(ctx, TaskReceiver::class.java).apply {
            action = ACTION_FIRE
            putExtra(EXTRA_ID, id)
        }
        val flags = if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(ctx, id.hashCode(), intent, flags)
    }

    fun schedule(ctx: Context, task: ScheduledTask) {
        if (!task.enabled || task.atMillis <= 0) return
        val pi = pending(ctx, task.id, true) ?: return
        val am = alarm(ctx)
        val trigger = if (task.atMillis < System.currentTimeMillis()) System.currentTimeMillis() + 5000
        else task.atMillis
        // 能用精确闹钟就用，权限被收回时退回不精确
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            }
        }.onFailure {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi) }
        }
    }

    fun cancel(ctx: Context, id: String) {
        val pi = pending(ctx, id, false) ?: return
        runCatching { alarm(ctx).cancel(pi) }
        pi.cancel()
    }

    /** 开机或改完任务后，把已启用的重新排一遍。 */
    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        TaskStore.list(ctx).forEach { t ->
            if (!t.enabled) return@forEach
            if (t.atMillis < now) {
                // 错过的一次性任务不再补跑；循环任务推到下一次
                if (t.repeat == "none") {
                    TaskStore.remove(ctx, t.id)
                    return@forEach
                }
                val next = nextOccurrence(t.atMillis, t.repeat)
                val updated = t.copy(atMillis = next)
                TaskStore.add(ctx, updated)
                schedule(ctx, updated)
                return@forEach
            }
            schedule(ctx, t)
        }
    }

    fun nextOccurrence(fromMillis: Long, repeat: String): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = fromMillis }
        when (repeat) {
            "daily" -> {
                while (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            "weekly" -> {
                while (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.WEEK_OF_YEAR, 1)
            }
        }
        return cal.timeInMillis
    }
}
