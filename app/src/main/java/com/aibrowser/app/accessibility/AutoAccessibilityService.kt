package com.aibrowser.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import kotlinx.coroutines.isActive
import java.io.File
import java.util.ArrayDeque
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * AI 操控手机的核心通道。
 *
 * 只在用户于系统设置里手动开启后才会运行。所有「会改变手机状态」的动作
 * 在执行前都已经由上层 AgentEngine 弹窗征求过用户同意。
 */
class AutoAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "AIAccessibility"

        @Volatile
        var instance: AutoAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null

        /** 最近的通知（包名 + 文本），供 AI 了解发生了什么。 */
        private val recentNotifications = ArrayDeque<String>()

        fun notifications(): List<String> = synchronized(recentNotifications) {
            recentNotifications.toList()
        }

        fun clearNotifications() = synchronized(recentNotifications) {
            recentNotifications.clear()
        }
    }

    private val main = Handler(Looper.getMainLooper())

    /** 最近一次窗口事件里的前台包名与类名。 */
    @Volatile
    var currentPackage: String? = null
        private set

    @Volatile
    var currentActivityClass: String? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "无障碍服务已连接")
    }

    override fun onInterrupt() {
        Log.w(TAG, "无障碍服务被中断")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                e.packageName?.let { currentPackage = it.toString() }
                e.className?.let { currentActivityClass = it.toString() }
            }

            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val pkg = e.packageName?.toString() ?: return
                if (pkg == packageName) return
                val text = e.text?.joinToString(" ") { it.toString() }.orEmpty()
                    .ifBlank { e.contentDescription?.toString().orEmpty() }
                if (text.isBlank()) return
                synchronized(recentNotifications) {
                    recentNotifications.addFirst("[$pkg] ${text.take(200)}")
                    while (recentNotifications.size > 30) recentNotifications.removeLast()
                }
            }
        }
    }

    // ------------------------------------------------------------------ 查询

    val rootNode: AccessibilityNodeInfo? get() = runCatching { rootInActiveWindow }.getOrNull()

    fun refresh() {
        runCatching { rootInActiveWindow }
    }

    // ------------------------------------------------------------------ 手势

    /** 点击屏幕坐标。 */
    suspend fun tap(x: Float, y: Float): Boolean = gesture(
        GestureDescription.StrokeDescription(pathMoveTo(x, y), 0L, 60L)
    )

    suspend fun longPress(x: Float, y: Float, durationMs: Long = 700L): Boolean = gesture(
        GestureDescription.StrokeDescription(pathMoveTo(x, y), 0L, durationMs.coerceIn(300L, 5000L))
    )

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        return gesture(
            GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 5000L))
        )
    }

    private fun pathMoveTo(x: Float, y: Float): Path = Path().apply { moveTo(x, y) }

    private suspend fun gesture(stroke: GestureDescription.StrokeDescription): Boolean =
        suspendCoroutine { cont ->
            val description = GestureDescription.Builder().addStroke(stroke).build()
            val dispatched = runCatching {
                dispatchGesture(
                    description,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.context.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.context.isActive) cont.resume(false)
                        }
                    },
                    main
                )
            }.getOrElse { false }

            if (!dispatched && cont.context.isActive) {
                cont.resume(false)
            }
        }

    // ------------------------------------------------------------------ 节点操作

    /** 对某个节点执行点击（优先 ACTION_CLICK，失败再退回坐标点击）。 */
    suspend fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            val n = current
            if (n.isClickable) {
                val ok = runCatching { n.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                    .getOrDefault(false)
                if (ok) return true
            }
            current = n.parent
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) return false
        return tap(rect.exactCenterX(), rect.exactCenterY())
    }

    suspend fun longClickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            val n = current
            if (n.isLongClickable) {
                val ok = runCatching {
                    n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
                }.getOrDefault(false)
                if (ok) return true
            }
            current = n.parent
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return longPress(rect.exactCenterX(), rect.exactCenterY())
    }

    /** 往输入框写入文本（先聚焦，再设置文本）。 */
    fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isEditable) target = target.parent
        target ?: return false

        runCatching { target.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val args = android.os.Bundle()
        args.putCharSequence(
            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
            text
        )
        val ok = runCatching {
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)
        return ok
    }

    fun pasteToFocused(text: String): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return setText(focused, text)
    }

    /** 在当前滚动容器里滚动。 */
    fun scrollNode(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            val n = current
            if (n.isScrollable) {
                val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                if (runCatching { n.performAction(action) }.getOrDefault(false)) return true
            }
            current = n.parent
        }
        return false
    }

    /** 在整棵树里找第一个可滚动节点。 */
    fun findScrollable(): AccessibilityNodeInfo? {
        val root = rootNode ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 2000) {
            val n = queue.removeFirst()
            if (n.isScrollable) return n
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    // ------------------------------------------------------------------ 截图

    /** Android 11+ 才有 API，返回 PNG 文件。 */
    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun screenshot(target: File): Bitmap? = suspendCoroutine { cont ->
        takeScreenshot(
            android.view.Display.DEFAULT_DISPLAY,
            { runnable -> main.post(runnable) },
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val bitmap = Bitmap.wrapHardwareBuffer(
                        screenshot.hardwareBuffer,
                        screenshot.colorSpace
                    )
                    screenshot.hardwareBuffer.close()
                    if (bitmap == null) {
                        if (cont.context.isActive) cont.resume(null)
                        return
                    }
                    val out = runCatching {
                        val soft = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                        target.outputStream().use { os ->
                            soft.compress(Bitmap.CompressFormat.PNG, 92, os)
                        }
                        soft
                    }.getOrNull()
                    bitmap.recycle()
                    if (cont.context.isActive) cont.resume(out)
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "截图失败，错误码 $errorCode")
                    if (cont.context.isActive) cont.resume(null)
                }
            }
        )
    }
}
