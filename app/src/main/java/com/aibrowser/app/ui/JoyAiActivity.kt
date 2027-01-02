package com.aibrowser.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.aibrowser.app.R
import com.aibrowser.app.accessibility.AutoAccessibilityService
import com.aibrowser.app.cloud.CloudApproval
import com.aibrowser.app.cloud.CloudPc
import com.aibrowser.app.cloud.JoyAi
import com.aibrowser.app.data.OceanAccount
import com.aibrowser.app.databinding.ActivityJoyaiBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * JoyAI-VL-Interaction 实时交互页：
 * 截屏/选图上传 → JoyAI 看画面 → 三动作（主动说话 / 保持沉默 / 委托电脑）→ 交互记录。
 * 委托会真正发给家里的电脑 Agent 执行（鼠标/键盘/文件/命令，逐动作手机审批）。
 */
class JoyAiActivity : BaseActivity() {

    private lateinit var b: ActivityJoyaiBinding
    private var session = ""
    private var frameB64 = ""
    private var frameBmp: Bitmap? = null
    private var busy = false
    private var autoOn = false
    private var autoJob: Job? = null
    private var approvalJob: Job? = null
    private var showingApprovalId = ""
    private var silenceCount = 0
    private var configured = true
    private var loggedIn = true

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) loadPicked(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityJoyaiBinding.inflate(layoutInflater)
        setContentView(b.root)
        session = "joy-" + System.currentTimeMillis().toString(36) + "-" + (1000 + (Math.random() * 8999).toInt())
        renderSession()
        b.btnBack.setOnClickListener { finish() }
        b.btnConfig.setOnClickListener { showKeyDialog() }
        b.btnReset.setOnClickListener { resetSession() }
        b.btnCapture.setOnClickListener { captureAndPreview() }
        b.btnGallery.setOnClickListener { galleryLauncher.launch("image/*") }
        b.btnAuto.setOnClickListener { toggleAuto() }
        b.btnSpeak.setOnClickListener { sendMode("proactive", "") }
        b.btnSilence.setOnClickListener { sendMode("silence", JoyAi.SILENCE_PROMPT) }
        b.btnDelegate.setOnClickListener { sendMode("delegate", "") }
        b.btnSend.setOnClickListener { sendMode("ask", "") }
        b.txtKeyBanner.setOnClickListener { showKeyDialog() }
        listOf(b.btnBack, b.btnConfig, b.btnReset, b.btnCapture, b.btnGallery, b.btnAuto,
            b.btnSpeak, b.btnSilence, b.btnDelegate, b.btnSend).forEach { OceanMotion.press(it, 0.96f) }
        OceanMotion.reveal(b.imgPreview, 80, 14f, 0.98f, 520)
        OceanMotion.reveal(b.btnSpeak, 160, 12f)
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        startApprovalPolling()
    }

    override fun onPause() {
        super.onPause()
        autoOn = false
        autoJob?.cancel()
        b.btnAuto.text = "自动监听：关"
        approvalJob?.cancel()
    }

    private fun renderSession() {
        b.txtSession.text = "会话：" + session + (if (frameB64.isNotEmpty()) " · 已就绪 1 帧" else " · 尚未截图")
    }

    private fun refreshStatus() {
        lifecycleScope.launch {
            val st = withContext(Dispatchers.IO) { JoyAi.status(this@JoyAiActivity) }
            configured = st.configured
            loggedIn = OceanAccount.loggedIn(this@JoyAiActivity)
            when {
                !loggedIn -> {
                    b.txtKeyBanner.visibility = View.VISIBLE
                    b.txtKeyBanner.text = "请先登录 Ocean 账号（设置 → 账号与登录）"
                }
                !configured -> {
                    b.txtKeyBanner.visibility = View.VISIBLE
                    b.txtKeyBanner.text = "未配置 JoyAI Key · 点这里填入 JD Cloud JoyBuilder MaaS 的 sk- Key"
                }
                else -> {
                    b.txtKeyBanner.visibility = View.GONE
                }
            }
            if (b.txtState.text == "就绪" && configured) b.txtState.text = "JoyAI 已连接"
            else if (!configured) b.txtState.text = "待配置 Key"
            else if (b.txtState.text == "待配置 Key") b.txtState.text = "JoyAI 已连接"
        }
    }

    private fun showKeyDialog() {
        if (!OceanAccount.loggedIn(this)) {
            toast("请先登录 Ocean 账号")
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        box.addView(TextView(this).apply {
            text = "填入 JD Cloud JoyBuilder MaaS 的 API Key（sk- 开头）。\n保存到 Ocean 服务器，只用于 JoyAI 实时交互；不会显示在日志里。"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        val ed = EditText(this).apply {
            hint = "sk-..."
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface))
            setHintTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
            setBackgroundResource(R.drawable.bg_ocean_input)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        box.addView(ed, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        val d = MaterialAlertDialogBuilder(this)
            .setTitle("配置 JoyAI Key")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        d.setOnShowListener {
            d.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val k = ed.text.toString().trim()
                if (!k.startsWith("sk-")) {
                    toast("Key 格式不对：要以 sk- 开头")
                    return@setOnClickListener
                }
                lifecycleScope.launch {
                    val (ok, msg) = withContext(Dispatchers.IO) { JoyAi.saveKey(this@JoyAiActivity, k) }
                    toast(msg)
                    if (ok) {
                        d.dismiss()
                        refreshStatus()
                    }
                }
            }
        }
        d.show()
    }

    private fun resetSession() {
        if (busy) { toast("正在处理，稍后再复位"); return }
        lifecycleScope.launch {
            val (ok, msg) = withContext(Dispatchers.IO) { JoyAi.reset(this@JoyAiActivity, session) }
            if (ok) {
                session = "joy-" + System.currentTimeMillis().toString(36) + "-" + (1000 + (Math.random() * 8999).toInt())
                silenceCount = 0
                renderSession()
                appendNote("已重置 JoyAI 会话（之前的画面记忆已清空）")
                b.txtState.text = "会话已复位"
            } else {
                toast("复位失败：$msg")
            }
        }
    }

    private fun toggleAuto() {
        if (autoOn) {
            autoOn = false
            autoJob?.cancel()
            b.btnAuto.text = "自动监听：关"
            b.txtState.text = "已暂停自动监听"
            return
        }
        if (!configured) { toast("先配置 JoyAI Key"); showKeyDialog(); return }
        autoOn = true
        b.btnAuto.text = "自动监听：开"
        autoJob = lifecycleScope.launch {
            while (isActive && autoOn) {
                if (!busy) {
                    val ok = runCatching { grabScreen() }.getOrNull() != null
                    if (ok) {
                        val prompt = b.edPrompt.text?.toString()?.trim().orEmpty().ifBlank { JoyAi.PROACTIVE_PROMPT }
                        doFrame("proactive", prompt, quietSilence = true)
                    }
                }
                delay(3000)
            }
        }
    }

    // ------------------------------------------------------------------ 截屏 / 选图

    private suspend fun grabScreen(): Bitmap? {
        val svc = AutoAccessibilityService.instance ?: return null
        val f = File(cacheDir, "joyai/frame.png")
        f.parentFile?.mkdirs()
        return svc.screenshot(f)
    }

    private fun captureAndPreview() {
        if (busy) { toast("正在处理…"); return }
        if (AutoAccessibilityService.instance == null) {
            askAccessibility()
            return
        }
        lifecycleScope.launch {
            val bmp = runCatching { grabScreen() }.getOrNull()
            if (bmp == null) {
                toast("截屏失败，可改用「选图」")
                return@launch
            }
            applyFrame(bmp)
            b.txtState.text = "画面已就绪"
        }
    }

    private fun askAccessibility() {
        MaterialAlertDialogBuilder(this)
            .setTitle("需要截屏权限")
            .setMessage("JoyAI 要实时看当前屏幕，需要开启「Ocean 自动操作」无障碍服务（系统设置 → 无障碍）。\n也可以直接从相册选一张截图。")
            .setPositiveButton("去开启") { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
            .setNegativeButton("从相册选图") { _, _ -> galleryLauncher.launch("image/*") }
            .show()
    }

    private fun loadPicked(uri: Uri) {
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
            if (bmp == null) { toast("图片读取失败"); return@launch }
            applyFrame(bmp)
            b.txtState.text = "图片已就绪"
        }
    }

    private fun applyFrame(bmp: Bitmap) {
        frameBmp = bmp
        val scaled = scaleDown(bmp, 1000)
        val bos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 78, bos)
        frameB64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        b.imgPreview.setImageBitmap(scaled)
        b.imgPreview.visibility = View.VISIBLE
        b.txtPreviewHint.visibility = View.GONE
        renderSession()
    }

    private fun scaleDown(src: Bitmap, maxSide: Int): Bitmap {
        val w = src.width; val h = src.height
        val m = maxOf(w, h)
        if (m <= maxSide) return src
        val s = maxSide.toFloat() / m
        return Bitmap.createScaledBitmap(src, (w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1), true)
    }

    // ------------------------------------------------------------------ 三动作

    private fun sendMode(mode: String, prompt: String) {
        if (busy) { toast("上一个请求还在跑，稍等"); return }
        if (!loggedIn) { toast("请先登录 Ocean 账号"); return }
        if (!configured) { toast("先配置 JoyAI Key"); showKeyDialog(); return }
        val p = when (mode) {
            "proactive" -> prompt.ifBlank { b.edPrompt.text?.toString()?.trim().orEmpty().ifBlank { JoyAi.PROACTIVE_PROMPT } }
            "silence" -> JoyAi.SILENCE_PROMPT
            "delegate" -> b.edPrompt.text?.toString()?.trim().orEmpty().ifBlank { JoyAi.DELEGATE_PROMPT }
            else -> b.edPrompt.text?.toString()?.trim().orEmpty().ifBlank { JoyAi.ASK_PROMPT }
        }
        lifecycleScope.launch {
            if (AutoAccessibilityService.instance != null) {
                val bmp = runCatching { grabScreen() }.getOrNull()
                if (bmp != null) applyFrame(bmp)
            }
            if (frameB64.isEmpty()) {
                askAccessibility()
                return@launch
            }
            doFrame(mode, p, quietSilence = false)
        }
    }

    private suspend fun doFrame(mode: String, prompt: String, quietSilence: Boolean) {
        if (busy || frameB64.isEmpty()) return
        busy = true
        val label = when (mode) {
            "proactive" -> "JoyAI 正在看画面，决定要不要主动说话…"
            "silence" -> "JoyAI 正在判断是否保持沉默…"
            "delegate" -> "JoyAI 正在判断是否委托；委托后电脑会请求手机审批…"
            else -> "JoyAI 正在看画面…"
        }
        b.txtState.text = label
        val r = runCatching {
            withContext(Dispatchers.IO) { JoyAi.frame(this@JoyAiActivity, frameB64, prompt, session, mode) }
        }.getOrNull()
        busy = false
        if (r == null) {
            appendError("请求失败：网络异常或超时")
            b.txtState.text = "请求失败"
            return
        }
        if (!r.ok) {
            appendError(r.error.ifBlank { "JoyAI 调用失败" })
            b.txtState.text = "调用失败"
            if (r.error.contains("未配置") || r.error.contains("Key")) {
                configured = false
                b.txtKeyBanner.visibility = View.VISIBLE
            }
            return
        }
        if (mode == "delegate" && r.action == "delegate") {
            val ok = r.delegateOk
            appendDelegate(r, ok)
            b.txtState.text = if (ok) "委托完成" else "委托未完成"
            OceanMotion.pop(b.btnDelegate)
            return
        }
        when (r.action) {
            "silence" -> {
                silenceCount++
                b.txtState.text = "保持沉默 · 连续 $silenceCount 次"
                if (!quietSilence) appendSilence(r)
            }
            "delegate" -> {
                appendDelegate(r, r.delegateOk)
                b.txtState.text = if (r.delegateOk) "委托完成" else "委托未完成"
            }
            else -> {
                silenceCount = 0
                appendSpeak(r)
                b.txtState.text = "已主动说话 · ${r.latencyMs}ms"
                OceanMotion.pop(b.btnSpeak)
            }
        }
    }

    // ------------------------------------------------------------------ 交互记录 UI

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ContextCompat.getDrawable(this@JoyAiActivity, R.drawable.bg_ocean_glass)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun addCard(v: View) {
        if (b.resultList.childCount > 16) b.resultList.removeViewAt(0)
        b.resultList.addView(v)
        b.scroll.post { runCatching { b.scroll.fullScroll(View.FOCUS_DOWN) } }
    }

    private fun actionChip(text: String, color: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = 10.5f
        setTextColor(color)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = ContextCompat.getDrawable(this@JoyAiActivity, R.drawable.bg_ocean_chip)
        setPadding(dp(9), dp(4), dp(9), dp(4))
    }

    private fun appendSpeak(r: JoyAi.Result) {
        val c = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(actionChip("主动说话", ContextCompat.getColor(this, R.color.brand_secondary)))
        head.addView(TextView(this).apply {
            text = "  ${r.latencyMs}ms · ${r.model.ifBlank { "JoyAI" }} · ${now()}"
            textSize = 10f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
        })
        c.addView(head)
        c.addView(TextView(this).apply {
            text = r.text.ifBlank { "（没有文字）" }
            textSize = 14.5f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(7), 0, 0)
        })
        addCard(c)
    }

    private fun appendSilence(r: JoyAi.Result) {
        val c = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(actionChip("保持沉默", ContextCompat.getColor(this, R.color.on_surface_variant)))
        head.addView(TextView(this).apply {
            text = "  ${r.latencyMs}ms · ${now()}"
            textSize = 10f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
        })
        c.addView(head)
        c.addView(TextView(this).apply {
            text = "当前画面没有需要打扰你的内容，JoyAI 选择不说话。"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
            setPadding(0, dp(6), 0, 0)
        })
        addCard(c)
    }

    private fun appendDelegate(r: JoyAi.Result, ok: Boolean) {
        val c = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(actionChip("委托电脑", ContextCompat.getColor(this, R.color.tool_card_text)))
        head.addView(TextView(this).apply {
            text = "  ${r.latencyMs}ms · ${r.delegateModel.ifBlank { "电脑 Agent" }} · ${now()}"
            textSize = 10f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
        })
        c.addView(head)
        c.addView(TextView(this).apply {
            text = "任务：" + (r.delegateTask.ifBlank { r.text })
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface))
            setPadding(0, dp(7), 0, 0)
        })
        if (r.delegateSteps.isNotEmpty()) {
            c.addView(TextView(this).apply {
                text = r.delegateSteps.take(10).joinToString("\n")
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(6), 0, 0)
            })
        }
        c.addView(TextView(this).apply {
            text = (if (ok) "电脑回复：" else "未完成：") + r.delegateReply.ifBlank { "（无回复）" }
            textSize = 13.5f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, if (ok) R.color.on_surface else R.color.error_red))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(7), 0, 0)
        })
        addCard(c)
    }

    private fun appendError(msg: String) {
        val c = card()
        c.addView(TextView(this).apply {
            text = "⚠ " + msg
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.error_red))
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        addCard(c)
    }

    private fun appendNote(msg: String) {
        val c = card()
        c.addView(TextView(this).apply {
            text = msg
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@JoyAiActivity, R.color.on_surface_variant))
        })
        addCard(c)
    }

    // ------------------------------------------------------------------ 电脑操作审批（委托/电脑 Agent 时弹到本页）

    private fun startApprovalPolling() {
        approvalJob?.cancel()
        approvalJob = lifecycleScope.launch {
            while (isActive) {
                val res = withContext(Dispatchers.IO) { CloudPc.approvals(this@JoyAiActivity) }
                if (res.ok && res.items.isNotEmpty()) {
                    val a = res.items.first()
                    if (a.id != showingApprovalId) showApproval(a)
                }
                delay(2000)
            }
        }
    }

    private fun showApproval(a: CloudApproval) {
        showingApprovalId = a.id
        MaterialAlertDialogBuilder(this)
            .setTitle("电脑请求权限 · " + a.title)
            .setMessage("「${a.pcName}」请求：\n\n${a.detail}\n\n允许它在这台电脑上执行吗？")
            .setPositiveButton("允许") { _, _ ->
                showingApprovalId = ""
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { CloudPc.decide(this@JoyAiActivity, a.id, true) }
                    if (!ok) toast("允许发送失败，请重试")
                }
            }
            .setNegativeButton("拒绝") { _, _ ->
                showingApprovalId = ""
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { CloudPc.decide(this@JoyAiActivity, a.id, false) }
                }
            }
            .setOnCancelListener { showingApprovalId = "" }
            .show()
    }

    private fun now(): String = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
