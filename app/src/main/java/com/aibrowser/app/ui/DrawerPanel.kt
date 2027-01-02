package com.aibrowser.app.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aibrowser.app.R
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.ai.ChatController
import com.aibrowser.app.ai.ChatStore
import com.aibrowser.app.databinding.ActivityMainBinding
import com.aibrowser.app.databinding.ViewDrawerBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 左侧抽屉（豆包式）。
 *
 * 手机端没有浏览器了，所以这里只剩：最近对话、新建对话、云空间、连接电脑、AI 接口、设置、退出。
 */
class DrawerPanel(
    private val host: MainActivity,
    private val root: ActivityMainBinding
) {

    private val b: ViewDrawerBinding get() = root.drawer
    private var visible = false

    val isShowing: Boolean get() = visible

    fun init() {
        root.drawerScrim.setOnClickListener { hide() }
        b.btnDrawerNew.setOnClickListener {
            hide()
            ChatController.newSession()
        }
        b.btnDrawerAllSessions.setOnClickListener {
            hide()
            host.showChatHistory()
        }
    }

    fun toggle() {
        if (visible) hide() else show()
    }

    fun show() {
        populate()
        visible = true
        root.drawerHost.visibility = View.VISIBLE
        root.drawerScrim.alpha = 0f
        root.drawerScrim.animate().alpha(1f).setDuration(180).start()
        root.drawerBox.post {
            val w = root.drawerBox.width.toFloat().takeIf { it > 0f } ?: 900f
            root.drawerBox.translationX = -w
            root.drawerBox.animate().translationX(0f).setDuration(220).start()
        }
    }

    fun hide() {
        if (!visible) return
        visible = false
        val w = root.drawerBox.width.toFloat().takeIf { it > 0f } ?: 900f
        root.drawerBox.animate().translationX(-w).setDuration(180)
            .withEndAction {
                root.drawerHost.visibility = View.GONE
                root.drawerBox.translationX = 0f
            }
            .start()
        root.drawerScrim.animate().alpha(0f).setDuration(180).start()
    }

    // ------------------------------------------------------------------ 内容

    private fun populate() {
        val profile = AiProfileStore.active()
        b.drawerProfile.text = if (profile == null || !profile.isValid()) {
            "未配置 AI 接口"
        } else {
            if (profile.model.isBlank()) profile.name
            else "${profile.name} · ${profile.model}"
        }

        b.drawerSessions.removeAllViews()
        val sessions = ChatStore.all().take(6)
        b.drawerNoSessions.visibility = if (sessions.isEmpty()) View.VISIBLE else View.GONE
        b.btnDrawerAllSessions.visibility = if (sessions.isEmpty()) View.GONE else View.VISIBLE
        sessions.forEach { s ->
            val row = buildRow(R.drawable.ic_history, s.title, R.color.on_surface, 14f) {
                hide()
                host.continueChat(s.id)
            }
            row.setOnLongClickListener {
                confirmDeleteSession(s.id, s.title)
                true
            }
            b.drawerSessions.addView(row)
        }

        b.drawerActions.removeAllViews()

        section("云与电脑")
        action(R.drawable.ic_folder, "我的文件", R.color.brand_primary) { host.openFiles() }
        action(R.drawable.ic_cloud, "云空间（NAS）", R.color.brand_primary) { host.openCloud() }
        action(R.drawable.ic_cloud, "Ocean 云端（连家里电脑）", R.color.brand_primary) { host.openCloudPc() }
        action(R.drawable.ic_ai, "实时交互（JoyAI）", R.color.brand_secondary) { host.openJoyAi() }
        action(R.drawable.ic_desktop, "连接电脑工作台（局域网）", R.color.brand_primary) { host.openDesktopWorkbench() }
        action(R.drawable.ic_bolt, "自动化（定时 / 机器人）", R.color.brand_primary) { host.openAutomation() }
        action(R.drawable.ic_apps, "多 AI 协作", R.color.brand_primary) { host.openCollab() }

        section("协作")
        action(R.drawable.ic_apps, "多 AI 协作", R.color.brand_primary) { host.openCollab() }

        section("AI")
        action(R.drawable.ic_key, "AI 接口配置", R.color.on_surface_variant) { host.openAiProfiles() }
        action(R.drawable.ic_person, "切换接口", R.color.on_surface_variant) { host.showProfilePicker() }

        section("外观")
        action(R.drawable.ic_apps, "液态玻璃预览", R.color.brand_primary) { host.openGlassPreview() }

        section("其它")
        action(R.drawable.ic_settings, "设置", R.color.on_surface_variant) { host.openSettings() }
        action(R.drawable.ic_close, "退出", R.color.on_surface_variant) { host.exitApp() }
    }

    private fun section(title: String) {
        val tv = TextView(host).apply {
            text = title
            textSize = 12f
            setTextColor(ContextCompat.getColor(host, R.color.on_surface_variant))
            setPadding(host.dp(20), host.dp(14), host.dp(20), host.dp(4))
        }
        b.drawerActions.addView(tv)
    }

    private fun action(iconRes: Int, title: String, tintRes: Int, onClick: () -> Unit) {
        b.drawerActions.addView(buildRow(iconRes, title, tintRes, 15f) {
            hide()
            onClick()
        })
    }

    private fun buildRow(
        iconRes: Int,
        title: String,
        tintRes: Int,
        textSize: Float,
        onClick: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(host.dp(20), host.dp(11), host.dp(20), host.dp(11))
            isClickable = true
            isFocusable = true
            background = ripple()
        }
        val icon = ImageView(host).apply {
            setImageResource(iconRes)
            imageTintList = if (tintRes == R.color.brand_primary) host.brandColorState()
            else ContextCompat.getColorStateList(host, tintRes)
            layoutParams = LinearLayout.LayoutParams(host.dp(19), host.dp(19))
        }
        val label = TextView(host).apply {
            text = title
            this.textSize = textSize
            setTextColor(ContextCompat.getColor(host, R.color.on_surface))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = host.dp(14) }
        }
        row.addView(icon)
        row.addView(label)
        row.setOnClickListener { onClick() }
        return row
    }

    private fun ripple(): android.graphics.drawable.Drawable? {
        val ta = host.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        val d = ta.getDrawable(0)
        ta.recycle()
        return d
    }

    private fun confirmDeleteSession(id: String, title: String) {
        MaterialAlertDialogBuilder(host)
            .setTitle("删除「${title.take(18)}」？")
            .setMessage("删除后无法恢复。")
            .setPositiveButton(R.string.action_delete) { _, _ ->
                ChatController.deleteSession(id)
                populate()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @Suppress("unused")
    private fun unused(ctx: Context) = ctx
}
