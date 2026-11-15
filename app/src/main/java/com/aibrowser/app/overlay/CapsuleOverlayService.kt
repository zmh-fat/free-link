package com.aibrowser.app.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.WindowManager
import com.aibrowser.app.R
import com.aibrowser.app.ai.ChatController
import com.aibrowser.app.ai.ChatObserver
import com.aibrowser.app.ai.TaskState
import com.aibrowser.app.databinding.ViewTaskCapsuleBinding
import com.aibrowser.app.ui.MainActivity
import com.aibrowser.app.ui.TaskCapsule

/**
 * 把任务胶囊挂在系统窗口上，这样 AI 在别的 App（微信、设置…）里操作时，
 * 用户依然能在屏幕顶部看到 AI 此刻在做什么，并随时喊停。
 *
 * 需要「显示在其他应用上层」权限；没授权时 MainActivity 会用应用内胶囊兜底。
 */
class CapsuleOverlayService : android.app.Service(), ChatObserver {

    private var windowManager: WindowManager? = null
    private var binding: ViewTaskCapsuleBinding? = null
    private var capsule: TaskCapsule? = null
    private var attached = false

    override fun onCreate() {
        super.onCreate()
        // 悬浮窗这一侧一旦出问题，绝不能把整个 App 带崩 —— 失败就安静退出，
        // 界面会退回应用内胶囊。
        val ok = runCatching {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            // 必须用带主题的上下文来 inflate：Service 自带的上下文解析不了
            // ?attr/ 这类主题属性，会抛 InflateException。
            val themed = ContextThemeWrapper(this, com.aibrowser.app.data.AppTheme.styleRes(this))
            val b = ViewTaskCapsuleBinding.inflate(LayoutInflater.from(themed))
            binding = b
            capsule = TaskCapsule(b) { bringAppToFront() }
            ChatController.attachObserver(this)
            render(ChatController.taskState)
        }.isSuccess

        if (!ok) {
            ChatController.detach(this)
            binding = null
            capsule = null
            running = false
            stopSelf()
            return
        }
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { render(ChatController.taskState) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { ChatController.detach(this) }
        runCatching { detachCapsule() }
        runCatching { capsule?.destroy() }
        capsule = null
        binding = null
        running = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskChanged(state: TaskState) {
        runCatching { render(state) }
    }

    override fun onItemsReset() = Unit
    override fun onItemInserted(index: Int) = Unit
    override fun onItemChanged(index: Int) = Unit
    override fun onBusyChanged(busy: Boolean) = Unit
    override fun onStatusChanged(text: String) = Unit

    // ------------------------------------------------------------------ 内部

    private fun render(state: TaskState) {
        val cap = capsule ?: return
        if (state.visible) {
            attachCapsule()
            cap.render(state)
        } else {
            cap.hide()
            binding?.root?.postDelayed({
                if (!ChatController.taskState.visible) detachCapsule()
            }, 240)
        }
    }

    private fun attachCapsule() {
        if (attached) return
        val view = binding?.root ?: return
        val wm = windowManager ?: return
        if (!Settings.canDrawOverlays(this)) return
        runCatching {
            wm.addView(view, buildParams())
            attached = true
        }
    }

    private fun detachCapsule() {
        if (!attached) return
        val view = binding?.root ?: return
        val wm = windowManager ?: return
        runCatching { wm.removeView(view) }
        attached = false
    }

    private fun buildParams(): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val margin = dp(10)
        val screenWidth = resources.displayMetrics.widthPixels
        return WindowManager.LayoutParams(
            screenWidth - margin * 2,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = margin
            y = statusBarHeight() + dp(8)
        }
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun bringAppToFront() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
    }

    // ------------------------------------------------------------------ 对外

    companion object {

        /** 悬浮窗是否真的挂起来了。没挂起来时界面用应用内胶囊兜底。 */
        @Volatile
        var running: Boolean = false
            private set

        fun canOverlay(context: Context): Boolean =
            Settings.canDrawOverlays(context)

        fun start(context: Context) {
            if (!canOverlay(context)) return
            runCatching {
                context.startService(Intent(context, CapsuleOverlayService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CapsuleOverlayService::class.java))
            }
        }

        /** 打开系统的「显示在其他应用上层」授权页。 */
        fun openPermissionPage(context: Context) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                        .setData(android.net.Uri.parse("package:" + context.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
