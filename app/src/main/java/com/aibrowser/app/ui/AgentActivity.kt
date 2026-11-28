package com.aibrowser.app.ui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.aibrowser.app.R
import java.io.File
import com.aibrowser.app.ui.AgentChatActivity
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.ai.ApiMessage
import com.aibrowser.app.ai.OpenAiClient
import com.aibrowser.app.data.Agent
import com.aibrowser.app.data.AgentStore
import com.aibrowser.app.databinding.ActivityAgentBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Agent 模式：没有对话，只有「任务 → 结果」。
 *
 * 列表页从这里进入：历史记录面板底部的「Agent 模式」按钮。
 */
class AgentActivity : AppCompatActivity() {

    private lateinit var b: ActivityAgentBinding

    /** 正在编辑的 Agent（相册回调要用） */
    private var editingForAvatar: Agent? = null
    private var avatarRowView: TextView? = null

    private val pickAvatarLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        val a = editingForAvatar ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        val path = runCatching { copyAvatarToStorage(uri) }.getOrNull()
        if (path.isNullOrBlank()) {
            Toast.makeText(this, "读取图片失败", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        a.avatarPath = path
        avatarRowView?.text = "头像：自定义图片 ✓（点击更换）"
    }

    private val emojis = listOf(
        "🤖", "🧭", "📊", "✍️", "🔍", "🧪", "🛠️", "📦",
        "🧠", "⚡", "📝", "🎯", "🗂️", "💡", "🔧", "🚀"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAgentBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnAgentBack.setOnClickListener { finish() }
        b.btnAgentNew.setOnClickListener { edit(null) }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // ------------------------------------------------------------------ 列表

    private fun render() {
        b.agentList.removeAllViews()
        val agents = AgentStore.all(this)
        if (agents.isEmpty()) {
            b.agentList.addView(TextView(this).apply {
                text = "还没有 Agent。\n\n点右上角「新建」，给它起个名字、写段提示词，" +
                        "以后就可以把活直接丢给它。"
                textSize = 13.5f
                setTextColor(ContextCompat.getColor(this@AgentActivity, R.color.on_surface_variant))
                setPadding(dp(4), dp(28), dp(4), 0)
                setLineSpacing(dp(4).toFloat(), 1f)
            })
            return
        }
        agents.forEach { agent -> b.agentList.addView(card(agent)) }
    }

    private fun card(agent: Agent): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(12), dp(14))
            setBackgroundResource(R.drawable.bg_section_card)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val avatarFile = agent.avatarPath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (avatarFile != null && avatarFile.isFile) {
            row.addView(android.widget.ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_wx_avatar)
                runCatching {
                    android.graphics.BitmapFactory.decodeFile(avatarFile.absolutePath)
                        ?.let { setImageBitmap(it) }
                }
            })
        } else {
            row.addView(TextView(this).apply {
                text = agent.emoji
                textSize = 24f
                gravity = android.view.Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            })
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12), 0, dp(8), 0)
        }
        col.addView(TextView(this).apply {
            text = agent.name
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@AgentActivity, R.color.on_surface))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            val prov = AiProfileStore.all().firstOrNull { it.id == agent.profileId }?.name
            val head = if (prov == null) "" else prov + " · "
            text = head + agent.prompt.replace("\n", " ").take(40).ifBlank { "未设置提示词" }
            textSize = 12f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
            setTextColor(ContextCompat.getColor(this@AgentActivity, R.color.on_surface_variant))
        })
        row.addView(col)

        val run = TextView(this).apply {
            text = "▶"
            textSize = 15f
            gravity = android.view.Gravity.CENTER
            setBackgroundResource(R.drawable.bg_chip_button)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(34))
            setTextColor(ContextCompat.getColor(this@AgentActivity, R.color.chip_selected_text))
            setOnClickListener { AgentChatActivity.start(this@AgentActivity, agent.id) }
        }
        row.addView(run)

        row.setOnClickListener { AgentChatActivity.start(this, agent.id) }

        row.setOnLongClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(agent.name)
                .setItems(arrayOf("编辑", "删除")) { _, which ->
                    if (which == 0) edit(agent) else confirmDelete(agent)
                }
                .show()
            true
        }
        return row
    }

    private fun confirmDelete(agent: Agent) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除「" + agent.name + "」？")
            .setMessage("只删这个 Agent 的配置，不影响历史结果。")
            .setPositiveButton("删除") { _, _ ->
                AgentStore.delete(this, agent.id)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ 编辑

    private fun edit(existing: Agent?) {
        val editing = existing?.copy() ?: Agent(name = "", prompt = "")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), 0)
        }

        val nameInput = EditText(this).apply {
            setText(editing.name)
            hint = "名字，例如「每日财报」"
            textSize = 14f
        }
        box.addView(nameInput)

        val promptInput = EditText(this).apply {
            setText(editing.prompt)
            hint = "它的职责与要求（会作为系统提示词）"
            textSize = 14f
            minLines = 4
            gravity = android.view.Gravity.TOP
            setPadding(0, dp(10), 0, dp(4))
        }
        box.addView(promptInput)

        // ---- 供应商：选接口配置
        val modelRow = valueRow(modelLabel(editing))
        val providerRow = valueRow("供应商：" + providerLabel(editing))
        box.addView(providerRow)
        providerRow.setOnClickListener {
            val profiles = AiProfileStore.all()
            if (profiles.isEmpty()) {
                Toast.makeText(this, "还没有配置接口", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val labels = (listOf("跟随当前接口") + profiles.map { it.name }).toTypedArray()
            val checked = if (editing.profileId.isBlank()) 0
            else profiles.indexOfFirst { it.id == editing.profileId } + 1
            MaterialAlertDialogBuilder(this)
                .setTitle("选择 API 供应商")
                .setSingleChoiceItems(labels, checked.coerceAtLeast(0)) { d, which ->
                    editing.profileId = if (which == 0) "" else profiles[which - 1].id
                    // 换了供应商，原来的模型可能不存在了，清掉
                    editing.model = ""
                    providerRow.text = "供应商：" + providerLabel(editing)
                    modelRow.text = modelLabel(editing)
                    d.dismiss()
                }
                .show()
        }

        // ---- 模型：从所选供应商的多选模型里挑
        box.addView(modelRow)
        modelRow.setOnClickListener {
            val provider = resolveProfile(editing)
            val choices = provider?.modelChoices().orEmpty()
            if (choices.isEmpty()) {
                Toast.makeText(this, "这个供应商还没配模型", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val labels = (listOf("跟随该供应商默认") + choices).toTypedArray()
            val checked = if (editing.model.isBlank()) 0 else choices.indexOf(editing.model) + 1
            MaterialAlertDialogBuilder(this)
                .setTitle("选择模型（" + (provider?.name ?: "") + "）")
                .setSingleChoiceItems(labels, checked.coerceAtLeast(0)) { d, which ->
                    editing.model = if (which == 0) "" else choices[which - 1]
                    modelRow.text = modelLabel(editing)
                    d.dismiss()
                }
                .show()
        }

        // ---- 温度
        val tempRow = valueRow(tempLabel(editing))
        box.addView(tempRow)
        tempRow.setOnClickListener {
            val presets = listOf(-1f, 0f, 0.3f, 0.7f, 1.0f, 1.5f)
            val labels = presets.map {
                when {
                    it < 0 -> "跟随接口"
                    it == 0f -> "0.0（最稳定）"
                    it == 1.0f -> "1.0（默认）"
                    it == 1.5f -> "1.5（最发散）"
                    else -> it.toString()
                }
            }.toTypedArray()
            val checked = presets.indexOfFirst { kotlin.math.abs(it - editing.temperature) < 0.01f }
            MaterialAlertDialogBuilder(this)
                .setTitle("温度")
                .setSingleChoiceItems(labels, checked.coerceAtLeast(0)) { d, which ->
                    editing.temperature = presets[which]
                    tempRow.text = tempLabel(editing)
                    d.dismiss()
                }
                .show()
        }

        // ---- 头像
        val avatarRow = valueRow(
            if (editing.avatarPath.isBlank()) "头像：${editing.emoji}（点击换）"
            else "头像：自定义图片 ✓（点击更换）"
        )
        box.addView(avatarRow)
        avatarRowView = avatarRow
        editingForAvatar = editing
        avatarRow.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setItems(arrayOf("从相册选图片", "用 emoji")) { _, which ->
                    if (which == 0) {
                        editingForAvatar = editing
                        avatarRowView = avatarRow
                        runCatching { pickAvatarLauncher.launch("image/*") }
                            .onFailure { Toast.makeText(this, "打不开相册", Toast.LENGTH_SHORT).show() }
                    } else {
                        MaterialAlertDialogBuilder(this)
                            .setTitle("选择 emoji")
                            .setItems(emojis.toTypedArray()) { d2, idx ->
                                editing.emoji = emojis[idx]
                                editing.avatarPath = ""
                                avatarRow.text = "头像：${editing.emoji}（点击换）"
                                d2.dismiss()
                            }
                            .show()
                    }
                }
                .show()
        }

        val notifyRow = valueRow("跑完推送通知：" + if (editing.notify) "开" else "关")
        box.addView(notifyRow)
        notifyRow.setOnClickListener {
            editing.notify = !editing.notify
            notifyRow.text = "跑完推送通知：" + if (editing.notify) "开" else "关"
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "新建 Agent" else "编辑 Agent")
            .setView(android.widget.FrameLayout(this).apply { addView(box) })
            .setPositiveButton("保存") { _, _ ->
                editing.name = nameInput.text.toString().trim().ifBlank { "未命名 Agent" }
                editing.prompt = promptInput.text.toString().trim()
                AgentStore.upsert(this, editing)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 解析这个 Agent 实际用的接口 */
    private fun resolveProfile(a: Agent): com.aibrowser.app.ai.AiProfile? {
        val all = AiProfileStore.all()
        return if (a.profileId.isBlank()) AiProfileStore.active()
        else all.firstOrNull { it.id == a.profileId } ?: AiProfileStore.active()
    }

    private fun providerLabel(a: Agent): String {
        if (a.profileId.isBlank()) return "跟随当前接口"
        return AiProfileStore.all().firstOrNull { it.id == a.profileId }?.name ?: "（已删除，回退当前）"
    }

    private fun modelLabel(a: Agent): String =
        "模型：" + (if (a.model.isBlank()) "该供应商默认" else a.model)

    private fun tempLabel(a: Agent): String =
        "温度：" + (if (a.temperature < 0f) "跟随接口" else a.temperature.toString())

    private fun valueRow(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setPadding(0, dp(14), 0, dp(4))
        isClickable = true
        setTextColor(ContextCompat.getColor(this@AgentActivity, R.color.on_surface))
    }

    /** 把相册图片拷进内部存储，返回绝对路径 */
    private fun copyAvatarToStorage(uri: android.net.Uri): String {
        val dir = File(filesDir, "agent_avatars").apply { mkdirs() }
        val out = File(dir, "a_" + System.currentTimeMillis() + ".jpg")
        contentResolver.openInputStream(uri)?.use { input ->
            val raw = android.graphics.BitmapFactory.decodeStream(input) ?: return ""
            // 压到 256px，省空间
            val max = 256
            val scale = max.toFloat() / maxOf(raw.width, raw.height)
            val bmp = if (scale < 1f) {
                android.graphics.Bitmap.createScaledBitmap(
                    raw, (raw.width * scale).toInt(), (raw.height * scale).toInt(), true
                )
            } else raw
            out.outputStream().use { fos ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, fos)
            }
        }
        return out.absolutePath
    }

    // ------------------------------------------------------------------ 通知

    private fun notifyDone(agent: Agent, result: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(
                    "agent_done", "Agent 完成", NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Agent 执行完毕后推送结果" }
            )
        }
        val n = NotificationCompat.Builder(this, "agent_done")
            .setSmallIcon(R.drawable.ic_ai)
            .setContentTitle(agent.emoji + " " + agent.name + " 完成了")
            .setContentText(result.replace("\n", " ").take(80))
            .setStyle(NotificationCompat.BigTextStyle().bigText(result.take(800)))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(agent.id.hashCode(), n) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        fun start(ctx: Context) = ctx.startActivity(Intent(ctx, AgentActivity::class.java))
    }
}
