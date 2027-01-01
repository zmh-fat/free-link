package com.aibrowser.app.cloud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.aibrowser.app.R
import com.aibrowser.app.data.OceanAccount
import com.aibrowser.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Ocean 云端 · 后台消息/权限推送。
 *
 * 每 3.5 秒查一次中继：
 *   · 有电脑发来的**权限请求** → 高优先级通知（弹窗横幅），点开 App 里也能允许/拒绝；
 *   · 电脑上发了消息并完成 → 通知提示（"电脑已完成：…"）；
 * 前台服务常驻一条低优先级通知，保证 App 在后台也能收到。
 */
class CloudNotifyService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: android.content.SharedPreferences

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        createChannels()
        startForeground(ONGOING_ID, ongoingNotification())
        scope.launch { loop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun loop() {
        var firstThread = !prefs.contains("last_thread")
        var lastThread = prefs.getLong("last_thread", 0L)
        while (scope.isActive) {
            try {
                if (OceanAccount.loggedIn(this)) {
                    // ---- 权限请求 ----
                    val ar = CloudPc.approvals(this)
                    if (ar.ok) {
                        val notified = prefs.getStringSet("notified_approvals", emptySet())?.toMutableSet() ?: HashSet()
                        var changed = false
                        for (a in ar.items) {
                            if (notified.add(a.id)) {
                                notifyApproval(a)
                                changed = true
                            }
                        }
                        if (changed) prefs.edit().putStringSet("notified_approvals", notified).apply()
                    }
                    // ---- 电脑上发来的消息 / 完成提醒 ----
                    val tr = CloudPc.thread(this, lastThread, 20)
                    if (tr.ok) {
                        if (firstThread) {
                            firstThread = false
                            lastThread = maxOf(lastThread, tr.last)
                            prefs.edit().putLong("last_thread", lastThread).apply()
                        } else {
                            var changed = false
                            for (e in tr.entries) {
                                lastThread = maxOf(lastThread, e.id)
                                if (e.source != "pc") continue
                                if (e.role == "assistant" && e.text.isNotBlank()) {
                                    notifyMessage("电脑已完成", e.text.take(160), "pc_" + e.id)
                                    changed = true
                                }
                            }
                            if (changed || tr.entries.isNotEmpty()) {
                                prefs.edit().putLong("last_thread", lastThread).apply()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // 网络抖动忽略，下轮再试
            }
            delay(3500)
        }
    }

    private fun channel(id: String, name: String, importance: Int) {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(id) == null) {
            nm.createNotificationChannel(NotificationChannel(id, name, importance))
        }
    }

    private fun createChannels() {
        channel(CH_APPROVAL, "Ocean · 电脑权限请求", NotificationManager.IMPORTANCE_HIGH)
        channel(CH_MSG, "Ocean · 电脑消息", NotificationManager.IMPORTANCE_HIGH)
        channel(CH_SERVICE, "Ocean · 云端连接", NotificationManager.IMPORTANCE_LOW)
    }

    private fun openAppIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun ongoingNotification(): Notification =
        NotificationCompat.Builder(this, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_cloud)
            .setContentTitle("Ocean 云端")
            .setContentText("已连接 · 正在同步电脑消息与权限请求")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent())
            .build()

    private fun notifyApproval(a: CloudApproval) {
        val nm = getSystemService(NotificationManager::class.java)
        val n = NotificationCompat.Builder(this, CH_APPROVAL)
            .setSmallIcon(R.drawable.ic_cloud)
            .setContentTitle("电脑请求权限")
            .setContentText("${a.pcName}：${a.detail}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("「${a.pcName}」请求：\n${a.detail}\n\n点开 Ocean 允许或拒绝。"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        runCatching { nm.notify(a.id.hashCode(), n) }
    }

    private fun notifyMessage(title: String, text: String, tag: String) {
        val nm = getSystemService(NotificationManager::class.java)
        val n = NotificationCompat.Builder(this, CH_MSG)
            .setSmallIcon(R.drawable.ic_cloud)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        runCatching { nm.notify(tag.hashCode(), n) }
    }

    companion object {
        private const val PREFS = "ocean_cloud_notify"
        private const val CH_APPROVAL = "ocean_cloud_approval"
        private const val CH_MSG = "ocean_cloud_msg"
        private const val CH_SERVICE = "ocean_cloud_service"
        private const val ONGOING_ID = 9100

        fun start(ctx: Context) {
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(ctx, Intent(ctx, CloudNotifyService::class.java))
            }
        }

        fun cancelApproval(ctx: Context, id: String) {
            runCatching {
                ctx.getSystemService(NotificationManager::class.java)?.cancel(id.hashCode())
            }
        }
    }
}
