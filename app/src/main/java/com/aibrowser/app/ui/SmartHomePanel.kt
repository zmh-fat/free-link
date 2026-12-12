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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 多点智能 · 全屋控制面板
 *
 * 家里跑着一个本地的全屋智能 AI，这个面板是它在手机上的遥控器。
 *
 * ⚠️ 目前是**面板骨架**：中枢协议还没定（见桌面上的《多点智能-参数清单》），
 * 所以设备与场景先按「未接入」渲染，中枢地址可配置、可测试连通性。
 * 协议一给，只需要在 [probe] 与 [toggleDevice] 里填对应的 HTTP 调用。
 */
class SmartHomePanel(
    private val host: MainActivity,
    private val container: FrameLayout
) {

    private val prefs = host.getSharedPreferences("smart_home", Context.MODE_PRIVATE)

    private lateinit var statusText: TextView
    private lateinit var hubText: TextView
    private lateinit var deviceBox: LinearLayout
    private lateinit var sceneRow: LinearLayout
    private lateinit var tipText: TextView

    private var online = false
    private var latencyMs = -1

    /** 设备清单：协议确定前先按常见五类占位 */
    private data class Device(val key: String, val name: String, val icon: String, val room: String)

    private val devices = listOf(
        Device("light", "客厅主灯", "💡", "客厅"),
        Device("ac", "空调", "❄️", "客厅"),
        Device("curtain", "窗帘", "🪟", "主卧"),
        Device("plug", "插座", "🔌", "书房"),
        Device("sensor", "温湿度", "🌡️", "全屋")
    )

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

        // ---------- 顶部：标题 + 连接状态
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

        val statusCard = card()
        val statusRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = TextView(host).apply {
            text = "●"
            textSize = 14f
            setTextColor(color(R.color.on_surface_variant))
        }
        statusText = TextView(host).apply {
            text = "未配置中枢"
            textSize = 14f
            setTextColor(color(R.color.on_surface))
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val probeBtn = chip("测试连接") { probe() }
        statusRow.addView(dot)
        statusRow.addView(statusText)
        statusRow.addView(probeBtn)
        statusCard.addView(statusRow)

        hubText = TextView(host).apply {
            text = "中枢地址：" + (hubUrl().ifBlank { "未填写" })
            textSize = 11.5f
            setPadding(0, dp(8), 0, 0)
            setTextColor(color(R.color.on_surface_variant))
        }
        statusCard.addView(hubText)
        statusCard.addView(chip("修改中枢地址") { editHub() })
        root.addView(statusCard)

        // ---------- 场景
        sectionTitle(root, "场景")
        sceneRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, 0)
        }
        listOf("回家" to "🏠", "离家" to "🚪", "睡眠" to "🌙", "影院" to "🎬").forEach { (name, ic) ->
            sceneRow.addView(sceneChip(ic, name), LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                marginEnd = dp(8)
            })
        }
        root.addView(sceneRow)

        // ---------- 设备
        sectionTitle(root, "设备")
        deviceBox = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        root.addView(deviceBox)
        renderDevices()

        // ---------- 说明
        tipText = TextView(host).apply {
            text = "协议还没接：设备与场景目前只是界面骨架。\n" +
                    "把《多点智能-参数清单》给到全屋 AI 的开发者，拿到接口后这里就能真的控制。"
            textSize = 11.5f
            setPadding(dp(4), dp(18), dp(4), 0)
            setTextColor(color(R.color.on_surface_variant))
        }
        root.addView(tipText)

        refreshStatus()
    }

    // ------------------------------------------------------------------ 设备与场景

    private fun renderDevices() {
        deviceBox.removeAllViews()
        devices.forEach { d ->
            val row = card()
            val line = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            line.addView(TextView(host).apply {
                text = d.icon
                textSize = 20f
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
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
                text = d.room + " · 未接入"
                textSize = 11.5f
                setTextColor(color(R.color.on_surface_variant))
            })
            line.addView(col)
            line.addView(chip("待接入") { toast("协议还没接，暂时控制不了") })
            row.addView(line)
            deviceBox.addView(row)
        }
    }

    // ------------------------------------------------------------------ 中枢配置

    private fun hubUrl(): String = prefs.getString("hub_url", "").orEmpty()

    private fun editHub() {
        val input = android.widget.EditText(host).apply {
            setText(hubUrl())
            hint = "http://192.168.1.10:8123"
            textSize = 14f
        }
        MaterialAlertDialogBuilder(host)
            .setTitle("中枢地址")
            .setMessage("家里那台跑全屋 AI 的机器，局域网 IP 或公网地址都行。")
            .setView(FrameLayout(host).apply {
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(input)
            })
            .setPositiveButton("保存") { _, _ ->
                prefs.edit().putString("hub_url", input.text.toString().trim()).apply()
                build()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 探活：先按通用约定试 /health，摸到就认为在线 */
    private fun probe() {
        val base = hubUrl()
        if (base.isBlank()) {
            toast("先填中枢地址")
            return
        }
        statusText.text = "正在连接…"
        Thread {
            var code = -1
            var ms = -1L
            var detail = ""
            val sw = System.currentTimeMillis()
            for (path in listOf("/health", "/api/health", "/status", "/")) {
                try {
                    val conn = (URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 5000
                        requestMethod = "GET"
                    }
                    code = conn.responseCode
                    if (code in 200..299) {
                        detail = conn.inputStream.bufferedReader().use { it.readText().take(120) }
                        ms = System.currentTimeMillis() - sw
                        conn.disconnect()
                        break
                    }
                    conn.disconnect()
                } catch (e: Exception) {
                    detail = e.message ?: ""
                }
            }
            host.runOnUiThread {
                if (code in 200..299) {
                    online = true
                    latencyMs = ms.toInt()
                    statusText.text = "在线 · " + ms + " ms"
                    tipText.text = "已连上中枢（$code）。协议接入后即可在此控制设备。\n响应片段：" +
                            detail.replace("\n", " ").take(80)
                } else {
                    online = false
                    latencyMs = -1
                    statusText.text = "连不上中枢"
                    tipText.text = "试了 /health、/api/health、/status、/ 四个路径都失败。\n" +
                            (if (detail.isNotBlank()) "最后一次错误：" + detail.take(80) else "")
                }
            }
        }.start()
    }

    private fun refreshStatus() {
        hubText.text = "中枢地址：" + (hubUrl().ifBlank { "未填写" })
        statusText.text = when {
            hubUrl().isBlank() -> "未配置中枢"
            online -> "在线 · " + latencyMs + " ms"
            else -> "未连接"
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

    private fun sectionTitle(parent: LinearLayout, text: String) {
        parent.addView(TextView(host).apply {
            this.text = text
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), dp(12), dp(4), dp(8))
            setTextColor(color(R.color.on_surface))
        })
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

    private fun sceneChip(icon: String, name: String): LinearLayout = LinearLayout(host).apply {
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
        setOnClickListener { toast("场景「$name」等协议接入后可用") }
    }

    private fun toast(msg: String) = host.toast(msg)

    private fun color(id: Int): Int = ContextCompat.getColor(host, id)

    private fun dp(v: Int): Int = (v * host.resources.displayMetrics.density).toInt()
}
