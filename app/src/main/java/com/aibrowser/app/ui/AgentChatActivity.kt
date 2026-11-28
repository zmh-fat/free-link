package com.aibrowser.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.aibrowser.app.R
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.ai.ApiMessage
import com.aibrowser.app.ai.OpenAiClient
import com.aibrowser.app.data.Agent
import com.aibrowser.app.data.AgentStore
import com.aibrowser.app.databinding.ActivityAgentChatBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 单个 Agent 的常驻对话页。
 *
 * 关键区别：这里**没有「新建对话」**。
 * 这个 Agent 从创建起就一直在同一条线上，记忆持续累积，
 * 想重新开始只有一个动作：「清空记忆」。
 */
class AgentChatActivity : AppCompatActivity() {

    private lateinit var b: ActivityAgentChatBinding
    private lateinit var agentId: String
    private var agent: Agent? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAgentChatBinding.inflate(layoutInflater)
        setContentView(b.root)

        agentId = intent.getStringExtra(EXTRA_ID).orEmpty()
        agent = AgentStore.get(this, agentId)
        if (agent == null) {
            finish()
            return
        }

        b.btnChatBack.setOnClickListener { finish() }
        b.btnAgentSend.setOnClickListener { send() }
        b.btnAgentReset.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("清空它的记忆？")
                .setMessage("会删掉这个 Agent 与你的全部历史，但它本身还在。")
                .setPositiveButton("清空") { _, _ ->
                    AgentStore.clearMessages(this, agentId)
                    agent = AgentStore.get(this, agentId)
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        render()
    }

    private fun render() {
        val a = agent ?: return
        b.txtAgentAvatar.text = a.emoji
        b.txtAgentName.text = a.name
        b.txtAgentSub.text = if (a.model.isBlank()) "跟随当前接口" else a.model

        b.chatList.removeAllViews()
        val history = AgentStore.historyOf(a)
        if (history.isEmpty()) {
            b.chatList.addView(TextView(this).apply {
                text = "这个 Agent 还没有记忆。\n\n它和聊天不一样：没有「新建对话」，" +
                        "你在这里说的每件事都会被它记住，直到你点右上角「清空记忆」。"
                textSize = 13f
                setLineSpacing(dp(4).toFloat(), 1f)
                setTextColor(ContextCompat.getColor(this@AgentChatActivity, R.color.on_surface_variant))
                setPadding(dp(4), dp(20), dp(4), 0)
            })
            return
        }
        history.forEach { (role, content) -> b.chatList.addView(bubble(role, content)) }
        b.chatScroll.post { b.chatScroll.fullScroll(android.view.View.FOCUS_DOWN) }
    }

    private fun bubble(role: String, content: String): TextView {
        val isUser = role == "user"
        return TextView(this).apply {
            text = content
            textSize = 14f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(
                ContextCompat.getColor(
                    this@AgentChatActivity,
                    if (isUser) R.color.on_surface else R.color.on_surface_variant
                )
            )
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundResource(
                if (isUser) R.drawable.bg_section_card else R.drawable.bg_section_card
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
    }

    private fun send() {
        if (busy) return
        val text = b.editAgentInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val a = agent ?: return

        b.editAgentInput.setText("")
        AgentStore.appendMessage(this, agentId, "user", text)
        agent = AgentStore.get(this, agentId)
        render()

        busy = true
        val pending = TextView(this).apply {
            this.text = "……"
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@AgentChatActivity, R.color.on_surface_variant))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        b.chatList.addView(pending)
        b.chatScroll.post { b.chatScroll.fullScroll(android.view.View.FOCUS_DOWN) }

        lifecycleScope.launch {
            val reply = withContext(Dispatchers.IO) {
                runCatching {
                    val profile = AiProfileStore.active()
                        ?: return@runCatching "还没有配置接口：设置 → AI 接口配置"
                    val p = if (a.model.isBlank()) profile else profile.copy(model = a.model)
                    val msgs = ArrayList<ApiMessage>()
                    val sys = a.prompt.ifBlank { "你是一个高效、可靠的执行助手。" }
                    msgs.add(ApiMessage(role = "system", content = sys))
                    val hist = AgentStore.historyOf(AgentStore.get(this@AgentChatActivity, agentId) ?: a)
                    // 只带最近 30 条，避免无限膨胀
                    hist.takeLast(30).forEach { (r, c) ->
                        msgs.add(ApiMessage(role = r, content = c))
                    }
                    OpenAiClient(p).chat(messages = msgs, toolSchemas = null).content
                }.getOrElse { "调用失败：" + (it.message ?: "未知错误") }
            }
            busy = false
            AgentStore.appendMessage(this@AgentChatActivity, agentId, "assistant", reply)
            agent = AgentStore.get(this@AgentChatActivity, agentId)
            render()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_ID = "agent_id"
        fun start(ctx: Context, agentId: String) {
            ctx.startActivity(
                Intent(ctx, AgentChatActivity::class.java).putExtra(EXTRA_ID, agentId)
            )
        }
    }
}
