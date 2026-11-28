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

        row.addView(TextView(this).apply {
            text = agent.emoji
            textSize = 24f
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        })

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
            text = agent.prompt.replace("\n", " ").take(46).ifBlank { "未设置提示词" }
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
            setOnClickListener { askTask(agent) }
        }
        row.addView(run)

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

        val modelInput = EditText(this).apply {
            setText(editing.model)
            hint = "指定模型（留空 = 跟随当前接口）"
            textSize = 14f
        }
        box.addView(modelInput)

        val emojiRow = TextView(this).apply {
            text = "头像：${editing.emoji}"
            textSize = 14f
            setPadding(0, dp(12), 0, dp(4))
            isClickable = true
            setTextColor(ContextCompat.getColor(this@AgentActivity, R.color.on_surface))
        }
        box.addView(emojiRow)

        val notifyRow = TextView(this).apply {
            text = "跑完推送通知：" + if (editing.notify) "开" else "关"
            textSize = 14f
            setPadding(0, dp(10), 0, dp(4))
            isClickable = true
            setTextColor(ContextCompat.getColor(this@AgentActivity, R.color.on_surface))
        }
        box.addView(notifyRow)

        emojiRow.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("选择头像")
                .setItems(emojis.toTypedArray()) { _, which ->
                    editing.emoji = emojis[which]
                    emojiRow.text = "头像：${editing.emoji}"
                }
                .show()
        }
        notifyRow.setOnClickListener {
            editing.notify = !editing.notify
            notifyRow.text = "跑完推送通知：" + if (editing.notify) "开" else "关"
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "新建 Agent" else "编辑 Agent")
            .setView(FrameLayout(this).apply { addView(box) })
            .setPositiveButton("保存") { _, _ ->
                editing.name = nameInput.text.toString().trim().ifBlank { "未命名 Agent" }
                editing.prompt = promptInput.text.toString().trim()
                editing.model = modelInput.text.toString().trim()
                AgentStore.upsert(this, editing)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ 运行

    private fun askTask(agent: Agent) {
        val input = EditText(this).apply {
            hint = "要它做什么？例如「总结今天的科技新闻」"
            textSize = 14f
            minLines = 2
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(agent.name)
            .setView(FrameLayout(this).apply {
                setPadding(dp(20), dp(6), dp(20), 0)
                addView(input)
            })
            .setPositiveButton("开始") { _, _ ->
                val task = input.text.toString().trim()
                if (task.isBlank()) return@setPositiveButton
                runAgent(agent, task)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runAgent(agent: Agent, task: String) {
        val toast = Toast.makeText(this, "「" + agent.name + "」执行中…", Toast.LENGTH_SHORT)
        toast.show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val profile = AiProfileStore.active()
                        ?: return@runCatching "还没有配置接口：设置 → AI 接口配置"
                    val p = if (agent.model.isBlank()) profile else profile.copy(model = agent.model)
                    val sys = agent.prompt.ifBlank { "你是一个高效的任务执行助手。" }
                    val r = OpenAiClient(p).chat(
                        messages = listOf(
                            ApiMessage(role = "system", content = sys),
                            ApiMessage(role = "user", content = task)
                        ),
                        toolSchemas = null
                    )
                    r.content
                }.getOrElse { "执行失败：" + (it.message ?: "未知错误") }
            }
            showResult(agent, task, result)
            if (agent.notify) notifyDone(agent, result)
        }
    }

    private fun showResult(agent: Agent, task: String, result: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(agent.emoji + " " + agent.name)
            .setMessage("任务：" + task + "\n\n" + result.take(4000))
            .setPositiveButton("好", null)
            .setNeutralButton("复制") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("agent", result))
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
            }
            .show()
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
