package com.aibrowser.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.aibrowser.app.R
import com.aibrowser.app.accessibility.AutoAccessibilityService
import com.aibrowser.app.ai.AiProfile
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.ChatController
import com.aibrowser.app.ai.ChatObserver
import com.aibrowser.app.ai.ConfirmDecision
import com.aibrowser.app.ai.P
import com.aibrowser.app.ai.Prompts
import com.aibrowser.app.ai.TaskState
import com.aibrowser.app.ai.ToolConfirmer
import com.aibrowser.app.ai.Tools
import com.aibrowser.app.ai.ChatStore
import com.aibrowser.app.data.ChatMode
import com.aibrowser.app.data.CreditsStore
import com.aibrowser.app.data.Settings
import com.aibrowser.app.databinding.ActivityMainBinding
import com.aibrowser.app.overlay.CapsuleOverlayService
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.aibrowser.app.vision.ImageDescribe
import com.aibrowser.app.vision.YoloDetector
import com.aibrowser.app.scheduler.TaskScheduler
import com.aibrowser.app.tools.BotTools
import com.aibrowser.app.tools.DeviceTools
import com.aibrowser.app.tools.SensorTools
import com.aibrowser.app.tools.TaskTools
import com.aibrowser.app.tools.FileTools
import com.aibrowser.app.tools.NetTools
import com.aibrowser.app.tools.SystemTools
import com.aibrowser.app.tools.ToolHost
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume
import com.aibrowser.app.data.ChatModeStore

/**
 * 手机端主界面。
 *
 * 这里只有三件事：**跟 AI 对话**、**云空间**、**连接电脑工作台**。
 * 浏览器功能已经全部移除 —— 没有 WebView、没有标签页、没有书签历史下载。
 */
class MainActivity : BaseActivity(), ToolHost, ChatObserver {

    private lateinit var binding: ActivityMainBinding

    private lateinit var deviceTools: DeviceTools
    private lateinit var systemTools: SystemTools
    private lateinit var netTools: NetTools
    private lateinit var fileTools: FileTools
    private lateinit var sensorTools: SensorTools
    private lateinit var botTools: BotTools
    private lateinit var taskTools: TaskTools
    private var permCont: kotlinx.coroutines.CancellableContinuation<Boolean>? = null

    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) analyzeImage(uri)
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val c = permCont
        permCont = null
        if (c != null && c.isActive) c.resume(result.values.all { it })
    }

    private var cachedTools: Tools? = null

    private lateinit var drawer: DrawerPanel
    private lateinit var startPage: StartPage
    private lateinit var inAppCapsule: TaskCapsule

    private var lastBackPressAt = 0L

    companion object {
        private const val CANDY_NAME = "Candy AI 3.7 Flash"
        private const val CANDY_GENX = "Candy AI 3.7 GenX"
        private const val CANDY_BASE = "https://open.bigmodel.cn/api/paas/v4"
        private const val CANDY_MODEL = "glm-4.7-flash"
        /** 聊天向人格：亲切、短句 */
        private const val PERSONA_FLASH = """## 角色：Candy 3.7 Flash（聊天向）
- 像一个离得近的朋友：语气温和自然、有温度，别用客服腔。
- **每句话尽量控制在 20 个字以内**，一次最多 2-3 句。
- 用户没明确要求展开时，不要长篇大论、不要分点、不要小标题。
- 需要查资料或动用工具时照常做，但结论也要短。

"""
        /** 工程向人格：长任务、难任务 */
        private const val PERSONA_GENX = """## 角色：Candy 3.7 GenX（工程向）
- 你是资深工程师，擅长长任务和硬骨头：先给方案骨架，再动手。
- 代码要完整可运行，考虑边界情况、错误处理、性能。
- 解释要有结构，别为了短牺牲完整性。
- 多步操作先列计划再执行，每一步汇报结果。

"""

        private const val CANDY_KEY = "4dbd988630734267bf94f5d2c2538f05.zR779IoIZzTfM7MM"
    }

    // ------------------------------------------------------------------ 生命周期

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        deviceTools = DeviceTools(this)
        systemTools = SystemTools(this)
        netTools = NetTools(this)
        fileTools = FileTools(this)
        sensorTools = SensorTools(this)
        botTools = BotTools(this)
        taskTools = TaskTools(this)

        drawer = DrawerPanel(this, binding)
        drawer.init()

        startPage = StartPage(this, binding)
        startPage.init()

        inAppCapsule = TaskCapsule(binding.inAppCapsule)
        ChatController.attachObserver(this)

        setupBackHandling()

        runCatching { ensureCandyProfile() }
        runCatching { TaskScheduler.rescheduleAll(this) }
        handleIntent(intent)
        intent.getStringExtra("run_task_prompt")?.takeIf { it.isNotBlank() }?.let { p ->
            startPage.setInput(p)
            startPage.submitCurrentInput()
        }
        startPage.refresh()

        if (!Settings.firstRunDone) {
            Settings.firstRunDone = true
            showWelcome()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        syncCapsuleOverlay()
        startPage.refresh()
    }

    override fun onDestroy() {
        ChatController.detach(this)
        startPage.detach()
        super.onDestroy()
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (closeDrawerIfOpen()) return
                val now = System.currentTimeMillis()
                if (now - lastBackPressAt < 2000) {
                    finish()
                } else {
                    lastBackPressAt = now
                    toast("再按一次退出")
                }
            }
        })
    }

    // ------------------------------------------------------------------ 抽屉

    fun toggleDrawer() = drawer.toggle()

    private fun closeDrawerIfOpen(): Boolean {
        if (drawer.isShowing) {
            drawer.hide()
            return true
        }
        return false
    }

    // ------------------------------------------------------------------ 对话

    fun sendToAgent(message: String) {
        ChatController.send(
            userText = message,
            tools = buildTools(),
            confirmer = toolConfirmer(),
            systemPromptProvider = { buildSystemPrompt() }
        )
    }

    fun currentMode(): ChatMode = ChatModeStore.current(this)

    /** 列表里怎么显示配置：内置 Candy AI 不暴露底层模型名。 */
    private fun profileLabel(p: AiProfile): String =
        if (p.name.startsWith("Candy AI")) {
            p.name + "　" + CreditsStore.summary(this)
        } else p.name + "　" + p.model

    /** 悬浮胶囊只在「无障碍」模式挂出来；其它模式一律用应用内胶囊。 */
    private fun syncCapsuleOverlay() {
        val want = currentMode() == ChatMode.ACCESS && CapsuleOverlayService.canOverlay(this)
        runCatching {
            if (want) CapsuleOverlayService.start(this) else CapsuleOverlayService.stop(this)
        }
    }

    fun showModePicker() {
        val modes = ChatMode.entries
        val labels = modes.map { "${it.label}　——　${it.desc}" }.toTypedArray()
        val checked = modes.indexOf(currentMode())
        MaterialAlertDialogBuilder(this)
            .setTitle("对话模式")
            .setSingleChoiceItems(labels, checked) { d, which ->
                ChatModeStore.set(this, modes[which])
                cachedTools = null
                startPage.refreshMode()
                toast("已切换到「${modes[which].label}」")
                syncCapsuleOverlay()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }


    fun openCloud() = startActivity(Intent(this, CloudActivity::class.java))

    fun openFiles() = startActivity(Intent(this, FilesActivity::class.java))

    fun openAutomation() = startActivity(Intent(this, AutomationActivity::class.java))

    // ------------------------------------------------------------------ 看图

    fun pickImageForAi() {
        toast("挑一张照片，我先用本地 YOLO 看看里面有什么")
        runCatching { imagePicker.launch("image/*") }
            .onFailure { toast("打不开相册：${it.message}") }
    }

    private fun analyzeImage(uri: Uri) {
        toast("正在识别照片…")
        lifecycleScope.launch {
            val desc = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it)
                    } ?: throw IllegalStateException("图片读不出来")
                    val bmp = downscale(raw, 1280)
                    val dets = YoloDetector.get(this@MainActivity).detect(bmp)
                    ImageDescribe.describe(bmp, dets)
                }
            }
            desc.onSuccess {
                startPage.appendInput(it)
                toast("识别完成，补一句你的问题再发送")
            }.onFailure {
                toast("识别失败：${it.message}")
            }
        }
    }

    private fun downscale(src: Bitmap, maxSide: Int): Bitmap {
        val maxDim = maxOf(src.width, src.height)
        if (maxDim <= maxSide) return src
        val scale = maxSide.toFloat() / maxDim
        return Bitmap.createScaledBitmap(
            src, (src.width * scale).toInt(), (src.height * scale).toInt(), true
        )
    }

    fun openDesktopWorkbench() = startActivity(Intent(this, DesktopActivity::class.java))

    fun openAiProfiles() = startActivity(Intent(this, AiProfileActivity::class.java))

    fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    fun exitApp() = finish()

    fun showChatHistory() {
        val sessions = ChatStore.all()
        if (sessions.isEmpty()) {
            toast("还没有历史对话")
            return
        }
        val labels = sessions.map { s ->
            val count = s.messages.count { it.role == "user" }
            "${s.title}　（${count} 轮）"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("历史对话")
            .setItems(labels) { _, which -> continueChat(sessions[which].id) }
            .setNeutralButton("清空全部") { _, _ ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("清空所有历史对话？")
                    .setMessage("此操作不可恢复。")
                    .setPositiveButton("清空") { _, _ ->
                        ChatController.clearAllSessions()
                        startPage.refresh()
                        toast("已清空")
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun continueChat(sessionId: String) {
        ChatController.loadSession(sessionId)
        startPage.focusInput()
    }

    fun showProfilePicker() {
        val profiles = AiProfileStore.all()
        if (profiles.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("还没有 AI 接口")
                .setMessage("先添加一套接口配置，AI 才能工作。")
                .setPositiveButton("去配置") { _, _ ->
                    startActivity(Intent(this, AiProfileActivity::class.java))
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        val labels = profiles.map { p ->
            profileLabel(p) + if (p.id == AiProfileStore.active()?.id) "　✓" else ""
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("切换 AI 接口")
            .setItems(labels) { _, which ->
                AiProfileStore.setActive(profiles[which].id)
                startPage.refresh()
                toast("已切换到「${profiles[which].name}」")
            }
            .setNeutralButton("管理配置") { _, _ ->
                startActivity(Intent(this, AiProfileActivity::class.java))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ 工具

    fun buildTools(): Tools {
        cachedTools?.let { return it }
        // 聊天模式：纯对话，一个工具都不给
        if (currentMode() == ChatMode.CHAT) {
            val pure = Tools(emptyList())
            cachedTools = pure
            return pure
        }
        val list = ArrayList<AiTool>()
        list.addAll(netTools.create())
        list.addAll(fileTools.create())
        list.addAll(sensorTools.create())
        list.addAll(botTools.create())
        list.addAll(taskTools.create())
        list.addAll(deviceTools.create())
        list.addAll(systemTools.create())
        list.add(askUserTool())
        val tools = Tools(list)
        cachedTools = tools
        return tools
    }

    private fun askUserTool() = AiTool(
        name = "ask_user",
        description = "向用户提一个问题并等待回答。当缺少必要信息（例如号码、账号、选哪一项）时用它，不要自己猜。",
        parameters = P.obj(
            mapOf("question" to P.str("要问用户的问题")),
            listOf("question")
        ),
        summarize = { it.optString("question").take(60) },
        executor = { args ->
            val q = Args.str(args, "question") ?: "需要你补充一些信息"
            val answer = askUser(q)
            if (answer.isBlank()) "用户没有回答（取消或留空）" else "用户回答：$answer"
        }
    )

    fun toolConfirmer(): ToolConfirmer = object : ToolConfirmer {
        override suspend fun confirm(tool: AiTool, args: JSONObject): ConfirmDecision {
            return when {
                // 完全权限：不再确认
                currentMode() == ChatMode.FULL -> ConfirmDecision.ALLOW
                // 无障碍：操控手机的动作用免确认，拨号/短信/删除仍然问
                currentMode() == ChatMode.ACCESS && tool.name.startsWith("device_") ->
                    ConfirmDecision.ALLOW
                // 聊天模式不该有工具，兜底拒绝
                currentMode() == ChatMode.CHAT -> ConfirmDecision.DENY
                else -> confirmDeviceAction(tool, args)
            }
        }
    }

    fun buildSystemPrompt(): String {
        val profile = AiProfileStore.active()
        val toolsEnabled = profile?.supportsTools ?: true
        val env = Prompts.environmentSection(
            accessibilityEnabled = accessibilityEnabled(),
            currentUrl = null,
            currentTitle = null,
            toolsEnabled = toolsEnabled,
            profileName = profile?.name
        )
        val custom = profile?.systemPrompt?.trim()
        return if (!custom.isNullOrEmpty()) "$custom\n\n$env"
        else Prompts.DEFAULT_SYSTEM + "\n\n" + env
    }

    private suspend fun confirmDeviceAction(tool: AiTool, args: JSONObject): ConfirmDecision =
        suspendCancellableCoroutine { cont ->
            if (isFinishing || isDestroyed) {
                cont.resume(ConfirmDecision.DENY)
                return@suspendCancellableCoroutine
            }
            ChatController.noteWaitingConfirm(tool.name)
            runOnUiThread {
                val dialog = MaterialAlertDialogBuilder(this)
                    .setTitle("AI 想要操控手机")
                    .setMessage(ChatController.confirmMessage(tool, args))
                    .setCancelable(false)
                    .setPositiveButton("允许一次") { _, _ ->
                        if (cont.isActive) cont.resume(ConfirmDecision.ALLOW)
                    }
                    .setNeutralButton("本次对话都允许") { _, _ ->
                        if (cont.isActive) cont.resume(ConfirmDecision.ALLOW_SESSION)
                    }
                    .setNegativeButton("拒绝") { _, _ ->
                        if (cont.isActive) cont.resume(ConfirmDecision.DENY)
                    }
                    .create()
                dialog.setOnCancelListener {
                    if (cont.isActive) cont.resume(ConfirmDecision.DENY)
                }
                dialog.show()
                cont.invokeOnCancellation { runCatching { dialog.dismiss() } }
            }
        }

    // ------------------------------------------------------------------ 胶囊

    override fun onTaskChanged(state: TaskState) {
        val overlayActive = CapsuleOverlayService.running
        inAppCapsule.render(if (overlayActive) TaskState() else state)
    }

    override fun onItemsReset() = Unit
    override fun onItemInserted(index: Int) = Unit
    override fun onItemChanged(index: Int) = Unit
    override fun onStatusChanged(text: String) = Unit
    override fun onBusyChanged(busy: Boolean) = Unit

    // ------------------------------------------------------------------ ToolHost

    override val activity: AppCompatActivity get() = this

    override fun toast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    override suspend fun askUser(question: String): String =
        suspendCancellableCoroutine { cont ->
            runOnUiThread {
                val input = EditText(this).apply { hint = "在这里回答" }
                val container = FrameLayout(this).apply {
                    val pad = dp(20)
                    setPadding(pad, pad / 4, pad, 0)
                    addView(input)
                }
                val dialog = MaterialAlertDialogBuilder(this)
                    .setTitle("AI 需要你确认")
                    .setMessage(question)
                    .setView(container)
                    .setCancelable(false)
                    .setPositiveButton("回答") { _, _ ->
                        if (cont.isActive) cont.resume(input.text?.toString().orEmpty().trim())
                    }
                    .setNegativeButton("跳过") { _, _ ->
                        if (cont.isActive) cont.resume("")
                    }
                    .create()
                dialog.setOnCancelListener { if (cont.isActive) cont.resume("") }
                dialog.show()
                cont.invokeOnCancellation { runCatching { dialog.dismiss() } }
            }
        }

    override fun showImage(path: String, title: String) {
        runOnUiThread { startActivity(ScreenViewActivity.intent(this, path, title)) }
    }

    override fun accessibilityEnabled(): Boolean = AutoAccessibilityService.isEnabled()

    override fun promptEnableAccessibility() {
        MaterialAlertDialogBuilder(this)
            .setTitle("开启手机操控权限")
            .setMessage(
                "AI 要通过系统的「无障碍服务」才能读取屏幕并模拟点击、滑动、输入。\n\n" +
                        "开启步骤：\n1. 点击下面的「去开启」\n2. 在系统列表里找到「Free net悦联 手机操控」\n3. 打开开关并确认\n\n" +
                        "顺带建议把「悬浮任务胶囊」也打开：这样 AI 在微信等其它应用里操作时，" +
                        "你能在屏幕顶部实时看到它在做什么，并随时喊停。\n\n" +
                        "每次会改变手机状态的操作，AI 仍然会先弹窗征求你的同意。"
            )
            .setPositiveButton("去开启无障碍") { _, _ -> openAccessibilitySettings() }
            .setNeutralButton("开启悬浮胶囊") { _, _ ->
                CapsuleOverlayService.openPermissionPage(this)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        }.onFailure { toast("无法打开无障碍设置，请手动到「设置 → 无障碍」里查找") }
    }

    override fun foregroundPackage(): String? = AutoAccessibilityService.instance?.currentPackage

    override suspend fun ensurePermissions(vararg permissions: String): Boolean {
        val missing = permissions.filter { !hasPermission(it) }
        if (missing.isEmpty()) return true
        return suspendCancellableCoroutine { cont ->
            permCont = cont
            runOnUiThread { runCatching { permLauncher.launch(missing.toTypedArray()) } }
            cont.invokeOnCancellation { permCont = null }
        }
    }

    // ------------------------------------------------------------------ 外部唤起

    private fun handleIntent(intent: Intent?): Boolean {
        val data = intent?.data
        when (intent?.action) {
            Intent.ACTION_VIEW -> {
                if (data != null && data.scheme == "aibrowser") {
                    val q = data.getQueryParameter("q").orEmpty()
                    if (q.isNotBlank()) {
                        startPage.setInput(q)
                        startPage.submitCurrentInput()
                        return true
                    }
                }
                if (data != null && (data.scheme == "http" || data.scheme == "https")) {
                    // 没有浏览器了：把链接交给 AI 处理
                    sendToAgent("看看这个链接讲了什么，帮我总结要点：${data}")
                    return true
                }
            }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!text.isNullOrBlank()) {
                    startPage.setInput(text)
                    startPage.submitCurrentInput()
                    return true
                }
            }
        }
        return false
    }

    private fun showWelcome() {
        MaterialAlertDialogBuilder(this)
            .setTitle("欢迎使用 Free net悦联")
            .setMessage(
                "先选一个开始方式，之后随时能在「设置 → AI 接口配置」里改。\n\n" +
                        "· AI 新手：直接用内置的 Candy AI，开箱就能聊\n" +
                        "· AI 老手：填你自己的接口地址和 Key"
            )
            .setPositiveButton("AI 新手 · 用 Candy AI") { _, _ -> useCandyAi() }
            .setNeutralButton("AI 老手 · 自己配") { _, _ ->
                startActivity(Intent(this, AiProfileActivity::class.java))
            }
            .setNegativeButton("以后再说", null)
            .setCancelable(true)
            .show()
    }

    /** 不管新用户选了哪条路，Candy AI 都常驻在接口列表里，随时能切回来。 */
    private fun ensureCandyProfile() {
        var changed = false
        fun ensure(name: String, persona: String) {
            val existing = AiProfileStore.all().firstOrNull { it.name == name }
            val prompt = com.aibrowser.app.ai.Prompts.DEFAULT_SYSTEM + "\n\n" + persona
            if (existing == null) {
                AiProfileStore.upsert(
                    AiProfile(
                        name = name,
                        baseUrl = CANDY_BASE,
                        apiKey = CANDY_KEY,
                        model = CANDY_MODEL,
                        temperature = 0.7,
                        maxTokens = 4096,
                        systemPrompt = prompt,
                        supportsTools = true
                    )
                )
                changed = true
            } else if (existing.apiKey != CANDY_KEY ||
                existing.baseUrl != CANDY_BASE ||
                existing.model != CANDY_MODEL ||
                existing.systemPrompt != prompt
            ) {
                AiProfileStore.upsert(
                    existing.copy(
                        apiKey = CANDY_KEY,
                        baseUrl = CANDY_BASE,
                        model = CANDY_MODEL,
                        systemPrompt = prompt
                    )
                )
                changed = true
            }
        }
        ensure(CANDY_NAME, PERSONA_FLASH)
        ensure(CANDY_GENX, PERSONA_GENX)
        if (changed && AiProfileStore.active() == null) {
            AiProfileStore.all().firstOrNull { it.name == CANDY_NAME }?.let {
                AiProfileStore.setActive(it.id)
            }
        }
    }

    /** 内置的 Candy AI：套壳 GLM，开箱即用。 */
    private fun useCandyAi() {
        val existing = AiProfileStore.all().firstOrNull { it.name == CANDY_NAME }
        val p = existing ?: AiProfile(
            name = CANDY_NAME,
            baseUrl = CANDY_BASE,
            apiKey = CANDY_KEY,
            model = CANDY_MODEL,
            temperature = 0.7,
            maxTokens = 4096,
            supportsTools = true
        )
        AiProfileStore.upsert(p)
        AiProfileStore.setActive(p.id)
        cachedTools = null
        startPage.refresh()
        toast("已启用 Candy AI，直接说句话试试")
    }

    // ------------------------------------------------------------------ 小工具

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}
