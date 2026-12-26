package com.aibrowser.app.ui

import com.aibrowser.app.Brand

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.aibrowser.app.R
import com.aibrowser.app.data.BotChannel
import com.aibrowser.app.data.BotStore
import com.aibrowser.app.data.ScheduledTask
import com.aibrowser.app.data.TaskStore
import com.aibrowser.app.databinding.ActivityAutomationBinding
import com.aibrowser.app.scheduler.TaskScheduler
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 自动化：定时任务 + 机器人通道。
 */
class AutomationActivity : BaseActivity() {

    private lateinit var b: ActivityAutomationBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAutomationBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // ------------------------------------------------------------------ 渲染

    private fun render() {
        b.container.removeAllViews()

        section("定时任务", "到点弹通知，点一下就把这句话交给 AI 执行")
        val tasks = TaskStore.list(this)
        if (tasks.isEmpty()) {
            hint("还没有定时任务。可以直接对 AI 说「每天早上八点提醒我看天气」，它会自己建一个。")
        } else {
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            tasks.forEach { t ->
                card(
                    title = t.title.ifBlank { "定时任务" },
                    summary = "${fmt.format(Date(t.atMillis))} · ${t.repeatLabel()}" +
                            if (t.enabled) "" else " · 已停用",
                    onClick = { editTask(t) }
                ) {
                    confirmDeleteTask(t)
                }
            }
        }
        addButton("+ 新建定时任务") { newTask() }

        section("机器人通道", "企业微信 / 飞书的群机器人 Webhook，AI 可以把内容发进去")
        val bots = BotStore.list(this)
        if (bots.isEmpty()) {
            hint("还没有通道。在企业微信群里加一个「群机器人」，把它的 Webhook 地址粘进来就行。")
        } else {
            bots.forEach { c ->
                card(
                    title = c.name,
                    summary = "${c.label()} · " + (if (c.enabled) "已启用" else "已停用"),
                    onClick = { testBot(c) }
                ) {
                    confirmDeleteBot(c)
                }
            }
        }
        addButton("+ 添加机器人通道") { newBot() }
    }

    private fun section(title: String, desc: String) {
        b.container.addView(TextView(this).apply {
            text = title
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(this@AutomationActivity.brandColor())
            setPadding(dp(22), dp(20), dp(22), dp(2))
        })
        b.container.addView(TextView(this).apply {
            text = desc
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@AutomationActivity, R.color.on_surface_variant))
            setPadding(dp(22), 0, dp(22), dp(8))
        })
    }

    private fun hint(text: String) {
        b.container.addView(TextView(this).apply {
            this.text = text
            textSize = 12.5f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(ContextCompat.getColor(this@AutomationActivity, R.color.on_surface_variant))
            setPadding(dp(22), dp(6), dp(22), dp(6))
        })
    }

    private fun card(title: String, summary: String, onClick: () -> Unit, onLong: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@AutomationActivity, R.drawable.bg_section_card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(14); marginEnd = dp(14); topMargin = dp(6)
            }
            layoutParams = lp
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 14.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@AutomationActivity, R.color.on_surface))
        })
        row.addView(TextView(this).apply {
            text = summary
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@AutomationActivity, R.color.on_surface_variant))
            setPadding(0, dp(3), 0, 0)
        })
        row.setOnClickListener { onClick() }
        row.setOnLongClickListener { onLong(); true }
        b.container.addView(row)
    }

    private fun addButton(text: String, onClick: () -> Unit) {
        b.container.addView(TextView(this).apply {
            this.text = text
            textSize = 13.5f
            setTextColor(this@AutomationActivity.brandColor())
            setPadding(dp(22), dp(12), dp(22), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        })
    }

    // ------------------------------------------------------------------ 定时任务

    private fun newTask() {
        val title = input("任务名称", "看天气", false)
        val prompt = input("到点让 AI 做什么", "帮我查今天天气，说重点", true)
        val time = input("时间 HH:mm", "08:00", false)
        val repeat = input("重复：none / daily / weekly", "daily", false)
        promptDialog(
            "新建定时任务",
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(title.parent as View)
                addView(prompt.parent as View)
                addView(time.parent as View)
                addView(repeat.parent as View)
            }
        ) {
            val t = time.text?.toString().orEmpty().trim()
            val hm = t.split(":")
            val hh = hm.getOrNull(0)?.toIntOrNull()
            val mm = hm.getOrNull(1)?.toIntOrNull() ?: 0
            if (hh == null || hh !in 0..23 || mm !in 0..59) {
                toast("时间要写成 HH:mm，比如 08:00")
                return@promptDialog
            }
            val cal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, hh)
                set(java.util.Calendar.MINUTE, mm)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            if (cal.timeInMillis <= System.currentTimeMillis()) {
                cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            val rep = repeat.text?.toString().orEmpty().trim().lowercase()
            val task = ScheduledTask(
                id = UUID.randomUUID().toString(),
                title = title.text?.toString().orEmpty().ifBlank { "定时任务" },
                prompt = prompt.text?.toString().orEmpty().ifBlank { "提醒我一下" },
                atMillis = cal.timeInMillis,
                repeat = if (rep in listOf("daily", "weekly")) rep else "none",
                enabled = true
            )
            TaskStore.add(this, task)
            TaskScheduler.schedule(this, task)
            toast("已创建")
            render()
        }
    }

    private fun editTask(t: ScheduledTask) {
        val labels = arrayOf(
            if (t.enabled) "停用" else "启用",
            "立即执行一次",
            "删除"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(t.title)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> {
                        val updated = t.copy(enabled = !t.enabled)
                        TaskStore.add(this, updated)
                        if (updated.enabled) TaskScheduler.schedule(this, updated)
                        else TaskScheduler.cancel(this, updated.id)
                        render()
                    }
                    1 -> {
                        startActivity(
                            android.content.Intent(this, MainActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                .putExtra("run_task_prompt", t.prompt)
                        )
                    }
                    else -> confirmDeleteTask(t)
                }
            }
            .show()
    }

    private fun confirmDeleteTask(t: ScheduledTask) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除「${t.title}」？")
            .setPositiveButton("删除") { _, _ ->
                TaskScheduler.cancel(this, t.id)
                TaskStore.remove(this, t.id)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ 机器人

    private fun newBot() {
        val name = input("名称", "研发群", false)
        val url = input("Webhook 地址", "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=", true)
        promptDialog(
            "添加机器人通道",
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(name.parent as View)
                addView(url.parent as View)
            }
        ) {
            val u = url.text?.toString().orEmpty().trim()
            if (!u.startsWith("http")) {
                toast("Webhook 地址要以 http 开头")
                return@promptDialog
            }
            val list = BotStore.list(this)
            list.add(
                BotChannel(
                    id = UUID.randomUUID().toString(),
                    name = name.text?.toString().orEmpty().ifBlank { "机器人" },
                    type = BotStore.guessType(u),
                    webhook = u,
                    enabled = true
                )
            )
            BotStore.save(this, list)
            toast("已添加，点一下可以测试")
            render()
        }
    }

    private fun testBot(c: BotChannel) {
        MaterialAlertDialogBuilder(this)
            .setTitle(c.name)
            .setMessage("发一条测试消息到这个通道？")
            .setPositiveButton("发送") { _, _ ->
                toast("正在发送…")
                Thread {
                    val ok = runCatching {
                        val body = if (c.type == "feishu")
                            """{"msg_type":"text","content":{"text":Brand.SHORT + " 测试消息"}}"""
                        else
                            """{"msgtype":"text","text":{"content":Brand.SHORT + " 测试消息"}}"""
                        val conn = (java.net.URL(c.webhook).openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "POST"
                            doOutput = true
                            connectTimeout = 10000
                            readTimeout = 15000
                            setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        }
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                        val code = conn.responseCode
                        conn.disconnect()
                        code in 200..299
                    }.getOrDefault(false)
                    runOnUiThread { toast(if (ok) "发送成功" else "发送失败，检查 Webhook") }
                }.start()
            }
            .setNeutralButton("删除") { _, _ -> confirmDeleteBot(c) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDeleteBot(c: BotChannel) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除通道「${c.name}」？")
            .setPositiveButton("删除") { _, _ ->
                val list = BotStore.list(this)
                list.removeAll { it.id == c.id }
                BotStore.save(this, list)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ 小工具

    private class Field(val edit: EditText) {
        val parent: LinearLayout get() = edit.parent as LinearLayout
        val text: CharSequence get() = edit.text
    }

    private fun input(label: String, hintText: String, multiline: Boolean): Field {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        box.addView(TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@AutomationActivity, R.color.on_surface_variant))
        })
        val ed = EditText(this).apply {
            hint = hintText
            textSize = 14f
            inputType = if (multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            else InputType.TYPE_CLASS_TEXT
            setSingleLine(!multiline)
        }
        box.addView(ed)
        return Field(ed)
    }

    private fun promptDialog(title: String, content: View, onOk: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(content)
            .setPositiveButton("保存") { _, _ -> onOk() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
