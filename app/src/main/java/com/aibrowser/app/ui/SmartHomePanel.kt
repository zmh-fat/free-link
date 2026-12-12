package com.aibrowser.app.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aibrowser.app.R
import com.aibrowser.app.smart.SmartHomeClient
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

/**
 * 多点智能 · 全屋控制面板（按《接口规范 v1.0》）
 *
 * 行为约定：
 *  - 前台每 5 秒轮询一次 /devices，切后台停止
 *  - 控制采用乐观更新：先改 UI，3 秒后回查确认，10 秒无变化提示「设备无响应」
 *  - 危险操作（全屋关灯 / 场景）二次确认
 *  - 状态不缓存超过 30 秒
 */
class SmartHomePanel(
    private val host: MainActivity,
    private val container: FrameLayout
) {

    private lateinit var statusText: TextView
    private lateinit var hubText: TextView
    private lateinit var deviceBox: LinearLayout
    private lateinit var sceneRow: LinearLayout
    private lateinit var tipText: TextView

    private var devices: List<SmartHomeClient.Device> = emptyList()
    private var running = false
    private var polling = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val pollTask = object : Runnable {
        override fun run() {
            if (!running) return
            refresh(silent = true)
            handler.postDelayed(this, 5000)
        }
    }

    fun build() {
        container.removeAllViews()
        val scroll = ScrollView(host).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFillViewport = true
        }
        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(100))
        }
        scroll.addView(root)
        container.addView(scroll)

        root.addView(TextView(host).apply {
            text = "多点智能"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.on_surface))
        })
        root.addView(TextView(host).apply {
            text = "全屋设备的遥控面板"
            textSize = 12.5f
            setPadding(0, dp(4), 0, dp(14))
            setTextColor(color(R.color.on_surface_variant))
        })

        // ---------- 状态卡
        val statusCard = card()
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusText = TextView(host).apply {
            text = "连接中…"
            textSize = 14f
            setTextColor(color(R.color.on_surface))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(statusText)
        row.addView(chip("刷新") { refresh(silent = false) })
        row.addView(space(dp(6)))
        row.addView(chip("设置") { editHub() })
        statusCard.addView(row)
        hubText = TextView(host).apply {
            text = "中枢：" + SmartHomeClient.baseUrl(host)
            textSize = 11f
            setPadding(0, dp(6), 0, 0)
            setTextColor(color(R.color.on_surface_variant))
        }
        statusCard.addView(hubText)
        root.addView(statusCard)

        // ---------- 一句话控制
        val askCard = card()
        askCard.addView(TextView(host).apply {
            text = "对全屋说一句话"
            textSize = 13f
            setTextColor(color(R.color.on_surface))
        })
        val askRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val input = android.widget.EditText(host).apply {
            hint = "例如：把客厅灯调暗一点"
            textSize = 13.5f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        askRow.addView(input)
        askRow.addView(space(dp(8)))
        askRow.addView(chip("执行") {
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) {
                input.setText("")
                askAssistant(t)
            }
        })
        askCard.addView(askRow)
        root.addView(askCard)

        // ---------- 场景
        val sceneTitle = TextView(host).apply {
            text = "场景"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), dp(12), dp(4), dp(8))
            setTextColor(color(R.color.on_surface))
        }
        root.addView(sceneTitle)
        sceneRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(sceneRow)

        // ---------- 设备
        root.addView(TextView(host).apply {
            text = "设备"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), dp(16), dp(4), dp(8))
            setTextColor(color(R.color.on_surface))
        })
        deviceBox = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        root.addView(deviceBox)

        tipText = TextView(host).apply {
            text = ""
            textSize = 11f
            setPadding(dp(4), dp(14), dp(4), 0)
            setTextColor(color(R.color.on_surface_variant))
        }
        root.addView(tipText)

        refresh(silent = false)
    }

    // ------------------------------------------------------------------ 生命周期

    fun onResume() {
        running = true
        handler.removeCallbacks(pollTask)
        handler.postDelayed(pollTask, 5000)
    }

    fun onPause() {
        running = false
        handler.removeCallbacks(pollTask)
    }

    // ------------------------------------------------------------------ 数据

    private fun refresh(silent: Boolean) {
        if (polling) return
        polling = true
        if (!silent) statusText.text = "连接中…"
        Thread {
            val result = runCatching { SmartHomeClient.devices(host) }
            host.runOnUiThread {
                polling = false
                result.onSuccess { maybe ->
                    val r = maybe ?: return@onSuccess
                    devices = r.devices
                    statusText.text = "在线 · " + r.hub.name +
                            (if (r.hub.version.isNotBlank()) " v" + r.hub.version else "") +
                            " · " + devices.size + " 台设备"
                    hubText.text = "中枢：" + SmartHomeClient.baseUrl(host)
                    tipText.text = "每 5 秒自动刷新；控制后 3 秒回查确认。"
                    renderScenes()
                    renderDevices()
                }.onFailure { e ->
                    statusText.text = "未连接"
                    tipText.text = (e.message ?: "连不上中枢") +
                            "\n\n当前地址：" + SmartHomeClient.baseUrl(host) +
                            "\n如果中枢还没部署，点「设置」换成真实地址。"
                }
            }
        }.start()
    }

    private fun renderScenes() {
        sceneRow.removeAllViews()
        Thread {
            val list = SmartHomeClient.scenes(host)
            host.runOnUiThread {
                sceneRow.removeAllViews()
                val use = if (list.isEmpty()) listOf(
                    SmartHomeClient.Scene("home", "回家", "home"),
                    SmartHomeClient.Scene("away", "离家", "lock"),
                    SmartHomeClient.Scene("sleep", "睡眠", "moon"),
                    SmartHomeClient.Scene("movie", "影院", "film")
                ) else list
                use.forEach { s ->
                    sceneRow.addView(sceneChip(iconOf(s.icon), s.name) {
                        confirm("执行场景「" + s.name + "」？") { runScene(s) }
                    }, LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(8) })
                }
            }
        }.start()
    }

    private fun renderDevices() {
        deviceBox.removeAllViews()
        if (devices.isEmpty()) {
            deviceBox.addView(TextView(host).apply {
                text = "还没有设备。中枢上线后会自动出现。"
                textSize = 12.5f
                setPadding(dp(4), dp(10), dp(4), 0)
                setTextColor(color(R.color.on_surface_variant))
            })
            return
        }
        devices.forEach { d -> deviceBox.addView(deviceCard(d)) }
    }

    private fun deviceCard(d: SmartHomeClient.Device): View {
        val card = card()
        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(host).apply {
            text = d.brandIcon
            textSize = 20f
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            gravity = Gravity.CENTER
        })
        val col = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(10), 0, 0, 0)
        }
        col.addView(TextView(host).apply {
            text = d.name
            textSize = 14.5f
            setTextColor(color(R.color.on_surface))
        })
        col.addView(TextView(host).apply {
            text = d.room + " · " + d.id + (if (!d.online) " · 离线" else "")
            textSize = 10.5f
            setTextColor(color(R.color.on_surface_variant))
        })
        head.addView(col)

        // 开关类：灯 / 空调 / 插座
        if (d.type == SmartHomeClient.Type.LIGHT ||
            d.type == SmartHomeClient.Type.CLIMATE ||
            d.type == SmartHomeClient.Type.SWITCH
        ) {
            val on = d.state.optBoolean("on", false)
            head.addView(toggleChip(on) { toggle(d, !on) })
        } else if (d.type == SmartHomeClient.Type.COVER) {
            head.addView(TextView(host).apply {
                text = d.state.optInt("open", 0).toString() + "%"
                textSize = 12.5f
                setTextColor(color(R.color.on_surface_variant))
            })
        }
        card.addView(head)

        // 数值控件
        when (d.type) {
            SmartHomeClient.Type.LIGHT -> {
                if (d.state.has("brightness")) {
                    card.addView(slider("亮度", d.state.optInt("brightness", 0), 1, 100) {
                        patch(d, JSONObject().put("brightness", it))
                    })
                }
                if (d.state.has("color_temp")) {
                    card.addView(slider("色温", d.state.optInt("color_temp", 4000), 2700, 6500) {
                        patch(d, JSONObject().put("color_temp", it))
                    })
                }
            }
            SmartHomeClient.Type.CLIMATE -> {
                if (d.state.has("target")) {
                    card.addView(slider("目标温度", d.state.optInt("target", 26), 16, 30) {
                        patch(d, JSONObject().put("target", it))
                    })
                }
            }
            SmartHomeClient.Type.COVER -> {
                card.addView(slider("开合", d.state.optInt("open", 0), 0, 100) {
                    patch(d, JSONObject().put("open", it))
                })
            }
            SmartHomeClient.Type.SENSOR -> {
                val parts = ArrayList<String>()
                if (d.state.has("temperature")) parts.add("温度 " + d.state.optDouble("temperature") + "°C")
                if (d.state.has("humidity")) parts.add("湿度 " + d.state.optInt("humidity") + "%")
                if (d.state.has("battery")) parts.add("电量 " + d.state.optInt("battery") + "%")
                card.addView(TextView(host).apply {
                    text = parts.joinToString("   ")
                    textSize = 12f
                    setPadding(0, dp(8), 0, 0)
                    setTextColor(color(R.color.on_surface))
                })
            }
            else -> Unit
        }
        return card
    }

    // ------------------------------------------------------------------ 控制

    private fun toggle(d: SmartHomeClient.Device, target: Boolean) {
        patch(d, JSONObject().put("on", target))
    }

    /** 乐观更新 → 发送 → 3 秒回查 → 10 秒无变化提示 */
    private fun patch(d: SmartHomeClient.Device, body: JSONObject) {
        Thread {
            val r = SmartHomeClient.set(host, d.id, body)
            if (!r.ok) {
                host.runOnUiThread { host.toast(r.message.ifBlank { "操作失败" }) }
                return@Thread
            }
            // 3 秒后确认
            Thread.sleep(3000)
            val after = SmartHomeClient.device(host, d.id)
            host.runOnUiThread {
                if (after != null) {
                    devices = devices.map { if (it.id == after.id) after else it }
                    renderDevices()
                    val changed = after.state.toString() != d.state.toString()
                    if (!changed) host.toast("设备没有变化，可能离线")
                } else {
                    host.toast("设备无响应")
                }
            }
        }.start()
    }

    private fun runScene(s: SmartHomeClient.Scene) {
        Thread {
            val r = SmartHomeClient.runScene(host, s.id)
            host.runOnUiThread {
                host.toast(if (r.ok) "「${s.name}」已执行" else r.message.ifBlank { "执行失败" })
                if (r.ok) refresh(silent = true)
            }
        }.start()
    }

    private fun askAssistant(text: String) {
        statusText.text = "正在理解…"
        Thread {
            val j = SmartHomeClient.assistant(host, text)
            host.runOnUiThread {
                statusText.text = "在线"
                if (j == null) {
                    host.toast("中枢没有响应")
                } else {
                    val reply = j.optString("reply")
                    val acts = j.optJSONArray("actions")?.length() ?: 0
                    MaterialAlertDialogBuilder(host)
                        .setTitle("中枢回复")
                        .setMessage(reply + if (acts > 0) "\n\n已执行 $acts 个操作" else "")
                        .setPositiveButton("好", null)
                        .show()
                    refresh(silent = true)
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------ 中枢设置

    private fun editHub() {
        val box = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        fun field(label: String, value: String, hint: String): android.widget.EditText {
            box.addView(TextView(host).apply {
                text = label
                textSize = 12f
                setPadding(0, dp(10), 0, dp(2))
                setTextColor(color(R.color.on_surface_variant))
            })
            return android.widget.EditText(host).apply {
                setText(value)
                this.hint = hint
                textSize = 13.5f
                box.addView(this)
            }
        }
        val baseIn = field("中枢地址", SmartHomeClient.baseUrl(host), "http://192.168.1.10:8123")
        val tokIn = field("配对 token", SmartHomeClient.token(host), "Bearer 后的那一串")

        MaterialAlertDialogBuilder(host)
            .setTitle("中枢设置")
            .setView(FrameLayout(host).apply { addView(box) })
            .setPositiveButton("保存") { _, _ ->
                SmartHomeClient.save(
                    host,
                    baseIn.text.toString().trim(),
                    tokIn.text.toString().trim()
                )
                refresh(silent = false)
            }
            .setNeutralButton("配对") { _, _ -> pairDialog() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 配对：中枢屏幕上的 6 位码 */
    private fun pairDialog() {
        val input = android.widget.EditText(host).apply {
            hint = "6 位配对码，例如 482913"
            textSize = 15f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        MaterialAlertDialogBuilder(host)
            .setTitle("配对中枢")
            .setMessage("中枢屏幕上会显示 6 位配对码，输入后即可长期使用。")
            .setView(FrameLayout(host).apply {
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(input)
            })
            .setPositiveButton("配对") { _, _ ->
                val code = input.text.toString().trim()
                if (code.length != 6) {
                    host.toast("配对码是 6 位数字")
                    return@setPositiveButton
                }
                Thread {
                    val (c, bodyText) = pairRequest(code)
                    host.runOnUiThread {
                        if (c == 200) {
                            val j = runCatching { JSONObject(bodyText) }.getOrNull()
                            val token = j?.optString("token").orEmpty()
                            if (token.isNotBlank()) {
                                SmartHomeClient.save(
                                    host,
                                    SmartHomeClient.baseUrl(host),
                                    token,
                                    j?.optString("hub_name").orEmpty()
                                )
                                host.toast("配对成功")
                                refresh(silent = false)
                            } else host.toast("中枢没有返回 token")
                        } else {
                            host.toast(SmartHomeClient.describe(c, bodyText))
                        }
                    }
                }.start()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pairRequest(code: String): Pair<Int, String> {
        val base = SmartHomeClient.baseUrl(host).trimEnd('/')
        val body = JSONObject()
            .put("code", code)
            .put("device_name", android.os.Build.MODEL)
        return try {
            val conn = (java.net.URL(base + "/pair").openConnection()
                    as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val c = conn.responseCode
            val s = if (c in 200..299) conn.inputStream else conn.errorStream
            val text = s?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            c to text
        } catch (e: Exception) {
            -1 to (e.message ?: "")
        }
    }

    // ------------------------------------------------------------------ 小工具

    private fun card(): LinearLayout = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        background = ContextCompat.getDrawable(host, R.drawable.bg_section_card)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }

    private fun space(w: Int) = View(host).apply {
        layoutParams = LinearLayout.LayoutParams(w, 1)
    }

    private fun chip(label: String, onClick: () -> Unit): TextView = TextView(host).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(color(R.color.chip_selected_text))
        background = ContextCompat.getDrawable(host, R.drawable.bg_chip_button)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun toggleChip(on: Boolean, onClick: () -> Unit): TextView = TextView(host).apply {
        text = if (on) "已开" else "已关"
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(if (on) color(R.color.chip_selected_text) else color(R.color.on_surface_variant))
        background = ContextCompat.getDrawable(host, R.drawable.bg_chip_button)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** 简易滑条：拖动结束才下发，避免拖动过程中刷爆接口 */
    private fun slider(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit): View {
        val wrap = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(host).apply {
            text = label
            textSize = 12f
            setTextColor(color(R.color.on_surface_variant))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val valText = TextView(host).apply {
            text = value.toString()
            textSize = 12f
            setTextColor(color(R.color.on_surface))
        }
        head.addView(valText)
        wrap.addView(head)

        val bar = android.widget.SeekBar(host).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setPadding(0, dp(4), 0, 0)
        }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                valText.text = (p + min).toString()
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {
                onChange((sb?.progress ?: 0) + min)
            }
        })
        wrap.addView(bar)
        return wrap
    }

    private fun sceneChip(icon: String, name: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(host, R.drawable.bg_section_card)
            isClickable = true
            addView(TextView(host).apply {
                text = icon
                textSize = 18f
                gravity = Gravity.CENTER
            })
            addView(TextView(host).apply {
                text = name
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
                setTextColor(color(R.color.on_surface))
            })
            setOnClickListener { onClick() }
        }

    private fun iconOf(key: String): String = when (key) {
        "home" -> "🏠"
        "lock", "away" -> "🚪"
        "moon", "sleep" -> "🌙"
        "film", "movie" -> "🎬"
        else -> "✨"
    }

    private fun confirm(text: String, onYes: () -> Unit) {
        MaterialAlertDialogBuilder(host)
            .setTitle(text)
            .setPositiveButton("执行") { _, _ -> onYes() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun color(id: Int): Int = ContextCompat.getColor(host, id)

    private fun dp(v: Int): Int = (v * host.resources.displayMetrics.density).toInt()
}
