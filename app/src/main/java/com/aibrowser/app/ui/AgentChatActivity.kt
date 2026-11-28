package com.aibrowser.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
import java.io.File

/**
 * 单个 Agent 的常驻对话页，UI 仿微信：
 *  - 灰色背景，AI 气泡白色靠左、用户气泡绿色靠右
 *  - 两侧都有头像（AI 用 Agent 头像，用户用「我」）
 *  - 时间戳居中、灰色小字
 *  - 没有「新建对话」，只有「清空记忆」
 */
class AgentChatActivity : AppCompatActivity() {

    private lateinit var b: ActivityAgentChatBinding
    private lateinit var agentId: String
    private var agent: Agent? = null
    private var busy = false
    private var lastStamp = ""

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

        // 微信风背景
        b.root.setBackgroundColor(android.graphics.Color.parseColor("#EDEDED"))
        b.chatList.setBackgroundColor(android.graphics.Color.parseColor("#EDEDED"))
        b.chatList.setPadding(dp(10), dp(6), dp(10), dp(10))

        b.btnChatBack.setOnClickListener { finish() }
        b.btnAgentSend.setOnClickListener { send() }
        b.btnAgentReset.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("清空它的记忆？")
                .setMessage("会删掉这个 Agent 与你的全部历史，但它本身还在。")
                .setPositiveButton("清空") { _, _ ->
                    AgentStore.clearMessages(this, agentId)
                    agent = AgentStore.get(this, agentId)
                    lastStamp = ""
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        render()
    }

    private fun render() {
        val a = agent ?: return
        b.txtAgentName.text = a.name
        b.txtAgentSub.text = buildString {
            val prov = if (a.profileId.isBlank()) null
            else AiProfileStore.all().firstOrNull { it.id == a.profileId }?.name
            if (prov != null) append(prov).append(" · ")
            append(if (a.model.isBlank()) "默认模型" else a.model)
            if (a.temperature >= 0f) append(" · 温度 ").append(a.temperature)
        }
        bindAvatar(b.txtAgentAvatar, a)

        b.chatList.removeAllViews()
        val history = AgentStore.historyOf(a)
        if (history.isEmpty()) {
            b.chatList.addView(TextView(this).apply {
                text = "还没有记忆。\n\n它和聊天不一样：没有「新建对话」，你说的事它一直记得，直到点右上角清空。"
                textSize = 13f
                gravity = Gravity.CENTER
                setLineSpacing(dp(4).toFloat(), 1f)
                setTextColor(android.graphics.Color.parseColor("#999999"))
                setPadding(dp(20), dp(40), dp(20), 0)
            })
            return
        }
        history.forEach { (role, content) -> b.chatList.addView(bubbleRow(role, content, a)) }
        b.chatScroll.post { b.chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** 一行：头像 + 气泡，左右按角色排 */
    private fun bubbleRow(role: String, content: String, a: Agent): View {
        val isUser = role == "user"
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            setPadding(0, dp(6), 0, dp(6))
        }

        val avatar = avatarView(if (isUser) null else a, isUser)
        val bubble = TextView(this).apply {
            text = content
            textSize = 15f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(
                android.graphics.Color.parseColor(if (isUser) "#1A1A1A" else "#1A1A1A")
            )
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setBackgroundResource(
                if (isUser) R.drawable.bg_wx_bubble_user else R.drawable.bg_wx_bubble_ai
            )
            maxWidth = (resources.displayMetrics.widthPixels * 0.68f).toInt()
        }

        if (isUser) {
            row.addView(bubble)
            row.addView(space(dp(8)))
            row.addView(avatar)
        } else {
            row.addView(avatar)
            row.addView(space(dp(8)))
            row.addView(bubble)
        }

        // 时间戳（每 3 分钟以上插一条）
        val now = System.currentTimeMillis()
        val stamp = android.text.format.DateFormat.format("HH:mm", now).toString()
        if (lastStamp != stamp) {
            lastStamp = stamp
            val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(TextView(this).apply {
                text = stamp
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(android.graphics.Color.parseColor("#B0B0B0"))
                setPadding(0, dp(8), 0, dp(2))
            })
            wrap.addView(row)
            return wrap
        }
        return row
    }

    private fun space(w: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(w, 1)
    }

    private fun avatarView(a: Agent?, isUser: Boolean): View {
        val size = dp(40)
        if (isUser) {
            return TextView(this).apply {
                text = "我"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundResource(R.drawable.bg_avatar_ai)
                layoutParams = LinearLayout.LayoutParams(size, size)
            }
        }
        val file = a?.avatarPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (file != null && file.isFile) {
            return ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(size, size)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_wx_avatar)
                runCatching {
                    val bmp: Bitmap = BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) setImageBitmap(bmp)
                }
            }
        }
        return TextView(this).apply {
            text = a?.emoji ?: "🤖"
            textSize = 22f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_wx_avatar)
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
    }

    private fun bindAvatar(tv: TextView, a: Agent) {
        val f = a.avatarPath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (f != null && f.isFile) {
            tv.text = ""
            runCatching {
                val d = BitmapFactory.decodeFile(f.absolutePath)?.let { bmp ->
                    android.graphics.drawable.BitmapDrawable(resources, bmp)
                }
                tv.background = d
            }
        } else {
            tv.text = a.emoji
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
        val pending = bubbleRow("assistant", "…", a)
        b.chatList.addView(pending)
        b.chatScroll.post { b.chatScroll.fullScroll(View.FOCUS_DOWN) }

        lifecycleScope.launch {
            val reply = withContext(Dispatchers.IO) {
                runCatching {
                    val profile = (
                        if (a.profileId.isBlank()) AiProfileStore.active()
                        else AiProfileStore.all().firstOrNull { it.id == a.profileId }
                            ?: AiProfileStore.active()
                        ) ?: return@runCatching "还没有配置接口：设置 → AI 接口配置"
                    var p = if (a.model.isBlank()) profile else profile.copy(model = a.model)
                    if (a.temperature >= 0f) p = p.copy(temperature = a.temperature.toDouble())
                    val msgs = ArrayList<ApiMessage>()
                    val sys = a.prompt.ifBlank { "你是一个高效、可靠的执行助手。" }
                    msgs.add(ApiMessage(role = "system", content = sys))
                    val hist = AgentStore.historyOf(AgentStore.get(this@AgentChatActivity, agentId) ?: a)
                    hist.takeLast(30).forEach { (r, c) -> msgs.add(ApiMessage(role = r, content = c)) }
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
