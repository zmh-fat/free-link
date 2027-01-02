package com.aibrowser.app.ui

import com.aibrowser.app.Brand

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.provider.Settings as AndroidSettings
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.aibrowser.app.BuildConfig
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
import com.aibrowser.app.data.CollabStore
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
import com.aibrowser.app.tools.ScriptTools
import com.aibrowser.app.tools.ShellTools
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
import com.aibrowser.app.data.CloudModeStore
import com.aibrowser.app.data.OceanAccount
import com.aibrowser.app.cloud.CloudPc
import com.aibrowser.app.cloud.CloudReply
import com.aibrowser.app.cloud.CloudApproval
import com.aibrowser.app.cloud.CloudNotifyService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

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
    private lateinit var shellTools: ShellTools
    private lateinit var scriptTools: ScriptTools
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
    private var smartPanel: SmartHomePanel? = null
    private var smartBuilt = false
    private lateinit var inAppCapsule: TaskCapsule

    private var lastBackPressAt = 0L
    private var pendingImageDesc: String? = null

    // 云端：默认模式、权限请求弹窗、消息通知
    private var uiActive = false
    private var wasStopped = false
    private var approvalJob: Job? = null
    private var approvalDialogShowing = false
    private val approvalQueue = ArrayDeque<CloudApproval>()
    private val queuedApprovalIds = HashSet<String>()

    /** 附加的文本文件内容 */
    private var pendingFileText: String? = null

    private val filePicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onFilePicked(uri) }
    /** 多模态模式下的待发图片（data URL） */
    private var pendingImageDataUrl: String? = null

    // ------------------------------------------------------------------ 生命周期

    /** 全局面板的高斯模糊光斑（API 31+） */
    private fun applyBackdropBlur() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        runCatching {
            // Ocean 3.0：极光背景由 AuroraBackdropView 自行绘制，不再额外做全屏模糊
            findViewById<android.view.View>(com.aibrowser.app.R.id.auroraBackdrop)?.setRenderEffect(null)
        }
    }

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
        shellTools = ShellTools(this)
        scriptTools = ScriptTools(this)

        drawer = DrawerPanel(this, binding)
        drawer.init()

        // 每次进入 App 默认云端模式（用户仍可在模式选择里切本地）
        runCatching { CloudModeStore.set(this, true) }
        startPage = StartPage(this, binding)
        smartPanel = SmartHomePanel(this, binding.smartPage)
        startPage.init()

        inAppCapsule = TaskCapsule(binding.inAppCapsule)
        ChatController.attachObserver(this)

        setupBackHandling()

        runCatching { com.aibrowser.app.data.OceanPresets.ensure() }
        runCatching { com.aibrowser.app.data.OceanModels.sync(this) }
        runCatching { TaskScheduler.rescheduleAll(this) }
        handleIntent(intent)
        intent.getStringExtra("run_task_prompt")?.takeIf { it.isNotBlank() }?.let { p ->
            startPage.setInput(p)
            startPage.submitCurrentInput()
        }
        setupBottomNav()
        applyBackdropBlur()
        showLastCrash()
        startPage.refresh()
        startApprovalPolling()
        CloudNotifyService.start(this)
        requestNotifyPermissionIfNeeded()
        // 启动即检查更新（走自家服务器，6 小时内只查一次）
        runCatching { checkUpdateOnLaunch() }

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

    override fun onStart() {
        super.onStart()
        uiActive = true
        // 从后台/其它页面重新进入 App：默认回到云端模式
        if (wasStopped) {
            wasStopped = false
            runCatching { CloudModeStore.set(this, true) }
            runCatching { startPage.refreshMode() }
        }
    }

    override fun onStop() {
        uiActive = false
        wasStopped = true
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        syncCapsuleOverlay()
        startPage.refresh()
    }

    override fun onDestroy() {
        approvalJob?.cancel()
        approvalJob = null
        if (isFinishing) runCatching { stopService(Intent(this, CloudNotifyService::class.java)) }
        ChatController.detach(this)
        startPage.detach()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ 云端权限请求（手机弹窗）
    private fun startApprovalPolling() {
        approvalJob?.cancel()
        approvalJob = lifecycleScope.launch {
            while (isActive) {
                if (uiActive && CloudModeStore.enabled(this@MainActivity) && OceanAccount.loggedIn(this@MainActivity)) {
                    val r = withContext(Dispatchers.IO) { CloudPc.approvals(this@MainActivity) }
                    if (r.ok) {
                        for (a in r.items) {
                            if (queuedApprovalIds.add(a.id)) approvalQueue.addLast(a)
                        }
                        showNextApproval()
                    }
                }
                delay(1500)
            }
        }
    }

    private fun showNextApproval() {
        if (approvalDialogShowing || approvalQueue.isEmpty() || isFinishing || isDestroyed) return
        val a = approvalQueue.removeFirst()
        approvalDialogShowing = true
        MaterialAlertDialogBuilder(this)
            .setTitle("电脑请求权限")
            .setMessage("「" + a.pcName + "」请求：\n\n" + a.detail + "\n\n允许它在这台电脑上执行吗？")
            .setCancelable(false)
            .setPositiveButton("允许") { _, _ -> decideApproval(a, true) }
            .setNegativeButton("拒绝") { _, _ -> decideApproval(a, false) }
            .setOnDismissListener {
                approvalDialogShowing = false
                showNextApproval()
            }
            .show()
    }

    private fun decideApproval(a: CloudApproval, allow: Boolean) {
        CloudNotifyService.cancelApproval(this, a.id)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { CloudPc.decide(this@MainActivity, a.id, allow) }
            toast(if (ok) (if (allow) "已允许电脑执行" else "已拒绝") else "请求已过期或网络失败")
        }
    }

    private fun requestNotifyPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 991) }
        }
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

    fun toggleDrawer() {
        // 打开抽屉前先收键盘：否则键盘会盖在抽屉上，怎么点都关不掉
        if (!drawer.isShowing) hideIme()
        drawer.toggle()
    }

    private fun closeDrawerIfOpen(): Boolean {
        if (drawer.isShowing) {
            drawer.hide()
            return true
        }
        return false
    }

    // ------------------------------------------------------------------ 对话

    private fun sendToCloudAgent(text: String, hidden: String?) {
        val full = if (hidden.isNullOrBlank()) text else text + "\n\n" + hidden
        ChatController.sendCloud(full) { history ->
            withContext(Dispatchers.IO) {
                if (!OceanAccount.loggedIn(this@MainActivity)) {
                    return@withContext CloudReply(false, error = "请先登录 Ocean 账号（设置 → 账号与登录）")
                }
                val pr = CloudPc.pcs(this@MainActivity)
                if (!pr.ok) return@withContext CloudReply(false, error = pr.error)
                val pc = pr.pcs.firstOrNull { it.online } ?: pr.pcs.firstOrNull()
                    ?: return@withContext CloudReply(false, error = "还没有绑定家里的电脑：点顶部的 Ocean 云端状态条或「设置 → 云端电脑」输入配对码。")
                val r = CloudPc.chat(this@MainActivity, full, pc.id, history)
                if (r.ok) r.copy(pcName = pc.name) else r
            }
        }
    }

    fun sendToAgent(message: String) {
        // 发出去就收键盘，把地方还给对话
        hideIme()
        val hidden = listOfNotNull(pendingImageDesc, pendingFileText)
            .joinToString("\n\n").ifBlank { null }
        // 只发了图、没写字：给个默认问法，别让发送按钮变成哑巴
        val text = message.trim().ifEmpty {
            if (hidden != null) "帮我看看这张照片" else ""
        }
        if (text.isEmpty()) return
        pendingImageDesc = null
        pendingFileText = null
        startPage.setAttachment(null)

        // 云端模式：主页面直接交给家里的电脑（经中继）
        if (CloudModeStore.enabled(this)) {
            sendToCloudAgent(text, hidden)
            return
        }

        // 协作模式：按成员顺序依次发言
        if (CollabStore.isEnabled(this)) {
            val members = CollabStore.enabledMembers(this)
            if (members.isNotEmpty()) {
                ChatController.sendMulti(
                    userText = text,
                    members = members,
                    profileOf = { p ->
                        val base = if (p.profileId.isBlank()) AiProfileStore.active()
                        else AiProfileStore.all().firstOrNull { it.id == p.profileId }
                            ?: AiProfileStore.active()
                        // 每个成员可以单独指定模型：同一个 Key 也能用不同模型
                        if (base != null && p.model.isNotBlank()) base.copy(model = p.model)
                        else base
                    },
                    tools = buildTools(),
                    confirmer = toolConfirmer(),
                    systemProvider = { buildSystemPrompt() },
                    hiddenContext = hidden.orEmpty()
                )
                return
            }
        }

        val img = pendingImageDataUrl
        pendingImageDataUrl = null

        ChatController.send(
            userText = text,
            tools = buildTools(),
            confirmer = toolConfirmer(),
            systemPromptProvider = { buildSystemPrompt() },
            hiddenContext = hidden.orEmpty(),
            imageDataUrl = img
        )
    }

    /** 用户点了附件条上的 ✕。 */
    fun detachImage() {
        pendingImageDesc = null
        pendingImageDataUrl = null
        pendingFileText = null
    }

    /**
     * 两级菜单：先选接口配置，再选这套接口下的模型。
     * 配置里只挂了一个模型时，直接应用，不再多弹一层。
     */
    /** 第一级：底部抽屉，列出所有接口 */
    fun showModelPicker() {
        val profiles = AiProfileStore.all()
        if (profiles.isEmpty()) {
            toast("还没有配置接口")
            return
        }
        val activeId = AiProfileStore.active()?.id
        val sheet = bottomSheet("选择接口")
        profiles.forEach { p ->
            val n = p.modelChoices().size
            val mark = if (p.id == activeId) "　✓" else ""
            val countText = when {
                n > 1 -> "（" + n + " 个模型）"
                p.customPath.isNotBlank() -> "（单模型接口）"
                else -> ""
            }
            sheet.addView(sheetRow(p.name + countText + mark) {
                hideCurrentSheet()
                showModelSheet(p)
            })
        }
        showSheet(sheet)
    }

    /** 第二级：同一个抽屉里换成模型列表 */
    private fun showModelSheet(p: AiProfile) {
        val models = p.modelChoices()
        if (models.size <= 1) {
            applyModelChoice(p, models.firstOrNull() ?: p.model)
            return
        }
        val sheet = bottomSheet(p.name + " · 选择模型")
        models.forEach { m ->
            val maint = com.aibrowser.app.data.OceanPresets.isMaintenance(m)
            val mark = when {
                maint -> "　（维护中）"
                m == p.model -> "　✓"
                else -> ""
            }
            val row = sheetRow(com.aibrowser.app.data.OceanPresets.displayName(m) + mark) {
                if (maint) {
                    hideCurrentSheet()
                    toast("Lolita 维护中，暂时用不了，先选 Cadence")
                    return@sheetRow
                }
                hideCurrentSheet()
                applyModelChoice(p, m)
            }
            if (maint) row.alpha = 0.45f
            sheet.addView(row)
        }
        showSheet(sheet)
    }

    // ------------------------------------------------------------------ 底部抽屉小工具

    private var activeSheet: com.google.android.material.bottomsheet.BottomSheetDialog? = null

    private fun bottomSheet(title: String): android.widget.LinearLayout {
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(24))
        }
        box.addView(android.widget.TextView(this).apply {
            text = title
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface))
            setPadding(dp(6), 0, 0, dp(8))
        })
        return box
    }

    private fun sheetRow(label: String, onClick: () -> Unit): android.widget.TextView =
        android.widget.TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_section_card)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            setOnClickListener { onClick() }
        }

    private fun showSheet(content: android.view.View) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val scroll = android.widget.ScrollView(this).apply { addView(content) }
        sheet.setContentView(scroll)
        sheet.behavior.peekHeight = dp(420)
        activeSheet = sheet
        sheet.show()
    }

    private fun hideCurrentSheet() {
        runCatching { activeSheet?.dismiss() }
        activeSheet = null
    }

    private fun applyModelChoice(p: AiProfile, model: String) {
        AiProfileStore.setActive(p.id)
        if (model.isNotBlank() && model != p.model) {
            // Ocean 的两个模型行为不同（分条 / 代码），切模型要同步派生字段
            val next = if (com.aibrowser.app.data.OceanPresets.isOcean(p.name))
                com.aibrowser.app.data.OceanPresets.applyModel(p, model)
            else p.copy(model = model)
            AiProfileStore.upsert(next)
        }
        cachedTools = null
        startPage.refresh()
        toast("已切到 " + com.aibrowser.app.data.OceanPresets.displayName(model.ifBlank { p.name }))
    }

    /**
     * 开新对话前：把当前对话浓缩成用户画像，再清空。
     * 浓缩失败不影响开新对话，只是少记几条。
     */
    fun distillThenNewSession() {
        val items = ChatController.itemsSnapshot()
        val transcript = com.aibrowser.app.ai.ProfileDistiller.transcriptOf(items)
        if (transcript.length < 120) {
            ChatController.newSession()
            return
        }
        toast("正在整理用户画像…")
        lifecycleScope.launch {
            val added = runCatching {
                com.aibrowser.app.ai.ProfileDistiller.distill(transcript)
            }.getOrDefault(emptyList())
            if (added.isNotEmpty()) {
                com.aibrowser.app.data.UserProfileStore.merge(this@MainActivity, added)
            }
            ChatController.newSession()
            toast(
                if (added.isEmpty()) "新对话已开始"
                else "已记住 " + added.size + " 条关于你的信息"
            )
        }
    }

    // ------------------------------------------------------------------ 自动更新

    /** 启动时静默检查一次（12 小时内不重复），有新版才弹窗 */
    fun checkUpdateOnLaunch() {
        if (!com.aibrowser.app.update.UpdateChecker.shouldAutoCheck(this)) return
        lifecycleScope.launch {
                val info = withContext(Dispatchers.IO) {
                    runCatching {
                        com.aibrowser.app.update.UpdateChecker.check(
                            this@MainActivity, BuildConfig.VERSION_NAME
                        )
                    }.getOrNull()
                } ?: return@launch
            showUpdateDialog(info)
        }
    }

    // ------------------------------------------------------------------ 聊天记录导入导出

    private val exportLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) writeExport(uri, false) }

    private val exportMdLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri -> if (uri != null) writeExport(uri, true) }

    private val importLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) doImport(uri) }

    fun exportChats(markdown: Boolean) {
        if (ChatStore.all().isEmpty()) {
            toast("还没有可导出的对话")
            return
        }
        val name = "free-link-chats-" +
                java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                    .format(java.util.Date()) + if (markdown) ".md" else ".json"
        runCatching {
            if (markdown) exportMdLauncher.launch(name) else exportLauncher.launch(name)
        }.onFailure { toast("打不开保存对话框：${it.message}") }
    }

    private fun writeExport(uri: android.net.Uri, markdown: Boolean) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val body = if (markdown) com.aibrowser.app.ai.ChatIO.exportMarkdown()
                    else com.aibrowser.app.ai.ChatIO.exportJson()
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(body.toByteArray(Charsets.UTF_8))
                    }
                    true
                }.getOrDefault(false)
            }
            toast(if (ok) "已导出" else "导出失败")
        }
    }

    fun importChats() {
        runCatching { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
            .onFailure { toast("打不开文件选择器：${it.message}") }
    }

    private fun doImport(uri: android.net.Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    }.orEmpty()
                    com.aibrowser.app.ai.ChatIO.parse(raw)
                }
            }
            result.onSuccess { res ->
                var n = 0
                res.sessions.forEach { s ->
                    runCatching {
                        ChatStore.save(
                            com.aibrowser.app.ai.ChatSession(
                                id = s.id.ifBlank { java.util.UUID.randomUUID().toString() },
                                title = s.title,
                                createdAt = s.createdAt,
                                updatedAt = s.updatedAt,
                                messages = s.messages
                            )
                        )
                        n++
                    }
                }
                startPage.refresh()
                val warn = if (res.warnings.isEmpty()) ""
                else "\n（" + res.warnings.take(3).joinToString("；") + "）"
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("导入完成")
                    .setMessage("格式：${res.format}\n导入 $n 个对话$warn")
                    .setPositiveButton("好", null)
                    .show()
            }.onFailure {
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("导入失败")
                    .setMessage(it.message ?: "认不出这个文件的格式")
                    .setPositiveButton("好", null)
                    .show()
            }
        }
    }

    fun checkUpdateManually() {
        toast("正在检查更新…")
        lifecycleScope.launch {
                val info = withContext(Dispatchers.IO) {
                    runCatching {
                        com.aibrowser.app.update.UpdateChecker.check(
                            this@MainActivity, BuildConfig.VERSION_NAME
                        )
                    }.getOrNull()
                }
            if (info == null) toast("已是最新版本（" + BuildConfig.VERSION_NAME + "）")
            else showUpdateDialog(info)
        }
    }

    private fun showUpdateDialog(info: com.aibrowser.app.update.UpdateChecker.Info) {
        if (isFinishing) return
        val body = buildString {
            if (info.notes.isNotBlank()) append(info.notes).append("\n\n")
            append("当前版本 ").append(BuildConfig.VERSION_NAME)
            append(" → 新版本 ").append(info.latest)
            if (info.force) {
                append("\n\n这是一次必须完成的更新，旧版本将无法使用。")
            }
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (info.force) "需要更新到 " + info.latest else "发现新版本 " + info.latest)
            .setMessage(body)
            .setPositiveButton("立即更新") { _, _ -> startUpdateDownload(info) }
        // 强制更新：不给「稍后」
        if (!info.force) builder.setNegativeButton("稍后", null)
        builder.setCancelable(!info.force).show()
    }

    private fun startUpdateDownload(info: com.aibrowser.app.update.UpdateChecker.Info) {
        val progress = android.app.ProgressDialog(this).apply {
            setMessage("正在下载 " + info.latest + "…")
            setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            setCancelable(false)
            show()
        }
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                com.aibrowser.app.update.UpdateChecker.download(this@MainActivity, info) { pct ->
                    runOnUiThread { runCatching { progress.progress = pct } }
                }
            }
            runCatching { progress.dismiss() }
            if (file == null) {
                toast("下载失败，所有镜像都没连上，稍后再试")
                return@launch
            }
            installApk(file)
        }
    }

    private fun installApk(file: java.io.File) {
        // Android 8+ 需要「安装未知应用」权限
        if (android.os.Build.VERSION.SDK_INT >= 26 &&
            !packageManager.canRequestPackageInstalls()
        ) {
            MaterialAlertDialogBuilder(this)
                .setTitle("需要安装权限")
                .setMessage("允许本应用安装应用后，会继续安装新版本。")
                .setPositiveButton("去授权") { _, _ ->
                    runCatching {
                        startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                android.net.Uri.parse("package:$packageName")
                            )
                        )
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file
            )
            startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    )
            )
        }.onFailure { toast("打开安装器失败：" + it.message) }
    }

    fun currentMode(): ChatMode = ChatModeStore.current(this)

    /** 列表里怎么显示配置：内置 Candy AI 不暴露底层模型名。 */
    private fun profileLabel(p: AiProfile): String =
        p.name + " " + com.aibrowser.app.data.OceanPresets.displayName(p.model)

    /** 悬浮胶囊只在「无障碍」模式挂出来；其它模式一律用应用内胶囊。 */
    private fun syncCapsuleOverlay() {
        val want = currentMode() == ChatMode.ACCESS && CapsuleOverlayService.canOverlay(this)
        runCatching {
            if (want) CapsuleOverlayService.start(this) else CapsuleOverlayService.stop(this)
        }
    }

    /**
     * 模式选择：底部抽屉，分两段
     *  - 权限模式：互斥，只能选一个
     *  - 能力：可多选，叠加在权限之上
     */
    fun showModePicker() {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(20))
        }

        fun sectionTitle(text: String) {
            box.addView(android.widget.TextView(this).apply {
                this.text = text
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface_variant))
                setPadding(dp(6), dp(12), dp(6), dp(6))
            })
        }

        fun card(bottom: Int = 8): android.widget.LinearLayout =
            android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(14), dp(11), dp(14), dp(11))
                isClickable = true
                isFocusable = true
                setBackgroundResource(R.drawable.bg_section_card)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(bottom) }
            }

        box.addView(android.widget.TextView(this).apply {
            text = "模式"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface))
            setPadding(dp(4), 0, 0, dp(4))
        })

        // ---------- 云端 / 本地
        sectionTitle("云端 / 本地")
        val cloudOn = CloudModeStore.enabled(this)
        val cloudRow = card()
        cloudRow.addView(android.widget.TextView(this).apply {
            text = "Ocean 云端（家里的电脑）" + if (cloudOn) "　✓" else ""
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, if (cloudOn) R.color.brand_primary else R.color.on_surface))
        })
        cloudRow.addView(android.widget.TextView(this).apply {
            text = "主页面直接交给家里的电脑：看文件、跑命令、截屏、看屏幕、开应用；权限请求会弹到手机确认，电脑和手机消息实时同步。想用手机自己的 AI，就选下面的本地模式。"
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface_variant))
        })
        cloudRow.setOnClickListener {
            CloudModeStore.set(this, true)
            cachedTools = null
            startPage.refreshMode()
            syncCapsuleOverlay()
            toast("已切到 Ocean 云端")
            runCatching { sheet.dismiss() }
        }
        box.addView(cloudRow)

        val manageRow = card()
        manageRow.addView(android.widget.TextView(this).apply {
            text = "配对 / 管理云端电脑 →"
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.brand_primary))
        })
        manageRow.addView(android.widget.TextView(this).apply {
            text = "查看在线状态、输入 6 位配对码"
            textSize = 12f
            setPadding(0, dp(3), 0, 0)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface_variant))
        })
        manageRow.setOnClickListener {
            runCatching { sheet.dismiss() }
            openCloudPcPairing()
        }
        box.addView(manageRow)

        // ---------- 权限模式（本地；单选，点完即关）
        sectionTitle("本地 · 权限（选一个）")
        val cur = currentMode()
        ChatMode.entries.forEach { mode ->
            val row = card()
            val isCur = mode == cur
            row.addView(android.widget.TextView(this).apply {
                text = mode.label + if (isCur) "　✓" else ""
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isCur) R.color.brand_primary else R.color.on_surface
                    )
                )
            })
            row.addView(android.widget.TextView(this).apply {
                text = mode.desc
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface_variant))
            })
            row.setOnClickListener {
                ChatModeStore.set(this, mode)
                CloudModeStore.set(this, false)
                cachedTools = null
                startPage.refreshMode()
                syncCapsuleOverlay()
                toast("本地 · " + mode.label)
                runCatching { sheet.dismiss() }
            }
            box.addView(row)
        }

        // ---------- 能力（多选，点了不关）
        sectionTitle("能力（可多选，叠加在上面的权限之上）")
        fun flagRow(title: String, desc: String, get: () -> Boolean, set: (Boolean) -> Unit) {
            val row = card()
            val head = android.widget.TextView(this).apply {
                text = (if (get()) "☑ " else "☐ ") + title
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(BuildContextColor(get()))
            }
            row.addView(head)
            row.addView(android.widget.TextView(this).apply {
                text = desc
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface_variant))
            })
            row.setOnClickListener {
                set(!get())
                head.text = (if (get()) "☑ " else "☐ ") + title
                head.setTextColor(BuildContextColor(get()))
                cachedTools = null
                startPage.refreshMode()
            }
            box.addView(row)
        }

        flagRow(
            "自构造", "能改自己的源码、跑脚本、执行 shell（改动仍要你确认）",
            { com.aibrowser.app.data.ChatFlags.selfBuild(this@MainActivity) },
            { com.aibrowser.app.data.ChatFlags.setSelfBuild(this, it) }
        )
        flagRow(
            "PTC", "能写一整段脚本一次跑完，适合批处理",
            { com.aibrowser.app.data.ChatFlags.ptc(this) },
            { com.aibrowser.app.data.ChatFlags.setPtc(this, it) }
        )
        flagRow(
            "拟人", "说话像真人：短句、口语、不列清单（重层，与极限互斥）",
            { com.aibrowser.app.data.ChatFlags.human(this) },
            {
                com.aibrowser.app.data.ChatFlags.setHuman(this, it)
                if (it && com.aibrowser.app.data.ChatFlags.extreme(this)) {
                    com.aibrowser.app.data.ChatFlags.setExtreme(this, false)
                    toast("拟人与极限互斥，已关掉极限")
                }
            }
        )
        flagRow(
            "极限", "极致省 token：英文思考、最多 3 句、不挂工具",
            { com.aibrowser.app.data.ChatFlags.extreme(this) },
            { com.aibrowser.app.data.ChatFlags.setExtreme(this, it) }
        )

        // 协作入口
        box.addView(android.widget.TextView(this).apply {
            text = collabLabel()
            textSize = 14f
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            setBackgroundResource(R.drawable.bg_section_card)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.brand_primary))
            setOnClickListener { runCatching { sheet.dismiss() }; openCollab() }
        })

        sheet.setContentView(android.widget.ScrollView(this).apply { addView(box) })
        sheet.show()
    }

    private fun BuildContextColor(on: Boolean) = ContextCompat.getColor(
        this, if (on) R.color.brand_primary else R.color.on_surface
    )

    /** 模式弹窗底部的协作入口文案。 */
    private fun collabLabel(): String {
        val n = CollabStore.enabledMembers(this).size
        return if (CollabStore.isEnabled(this)) "协作：$n 人在岗" else "多 AI 协作"
    }


    fun openCloud() = startActivity(Intent(this, CloudActivity::class.java))

    fun openJoyAi() = startActivity(Intent(this, JoyAiActivity::class.java))

    /** 云端模式全部统一到主页面：直接在首页对话里指挥家里的电脑（含截图/多轮/多命令）。 */
    fun openCloudHome() {
        switchTab(0)
        runCatching { CloudModeStore.set(this, true) }
        cachedTools = null
        startPage.refreshMode()
        syncCapsuleOverlay()
        if (!OceanAccount.loggedIn(this)) {
            toast("先登录 Ocean 账号（设置 → 账号与登录）")
        }
        startPage.focusInput()
    }

    /** 仅配对/管理电脑时进入的独立页（输入 6 位配对码、查看在线状态）。 */
    fun openCloudPcPairing() = startActivity(Intent(this, CloudPcActivity::class.java))

    fun openCloudPc() = openCloudHome()

    fun openFiles() = startActivity(Intent(this, FilesActivity::class.java))

    fun openAutomation() = startActivity(Intent(this, AutomationActivity::class.java))

    fun openCollab() = startActivity(Intent(this, CollabActivity::class.java))

    fun openGlassPreview() = startActivity(Intent(this, GlassPreviewActivity::class.java))

    // ------------------------------------------------------------------ 看图

    fun pickImageForAi() {
        val p = AiProfileStore.active()
        if (p?.supportsVision == true) {
            toast("挑一张照片，直接发给 ${p.model}")
        } else {
            toast("挑一张照片，先用本地 YOLO 看看里面有什么")
        }
        runCatching { imagePicker.launch("image/*") }
            .onFailure { toast("打不开相册：${it.message}") }
    }

    fun pickFileForAi() {
        runCatching { filePicker.launch(arrayOf("*/*")) }
            .onFailure { toast("打不开文件选择器：${it.message}") }
    }

    private fun onFilePicked(uri: Uri) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryFileName(uri)
                    val text = contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(200 * 1024)
                        val n = input.read(buf)
                        if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
                    }.orEmpty()
                    name to text
                }.getOrNull()
            }
            if (res == null || res.second.isBlank()) {
                toast("这个文件读不出文字（可能是二进制），暂时只支持文本类")
                return@launch
            }
            pendingFileText = "【用户附加的文件：${res.first}】\n" + res.second
            startPage.setAttachment("已附加文件：${res.first}（${res.second.length} 字符）")
            toast("文件已附上，说句话一起发出去")
        }
    }

    private fun queryFileName(uri: Uri): String {
        return runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "文件"
    }

    private fun analyzeImage(uri: Uri) {
        // 多模态：缩到 1024、压 JPEG、转 base64，随消息直接上传
        if (AiProfileStore.active()?.supportsVision == true) {
            lifecycleScope.launch {
                val dataUrl = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it)
                        } ?: throw IllegalStateException("图片读不出来")
                        val bmp = downscale(raw, 1024)
                        val bos = java.io.ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                        val b64 = android.util.Base64.encodeToString(
                            bos.toByteArray(), android.util.Base64.NO_WRAP
                        )
                        "data:image/jpeg;base64," + b64
                    }
                }
                dataUrl.onSuccess { url ->
                    pendingImageDataUrl = url
                    val kb = url.length * 3 / 4 / 1024
                    startPage.setAttachment("照片已就绪（约 " + kb + "KB，直接发给模型）")
                    toast("图片已附上，说句话一起发出去")
                }.onFailure {
                    toast("读取图片失败：" + it.message)
                }
            }
            return
        }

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
                pendingImageDesc = it
                val n = Regex("识别到 (\\d+) 个物体").find(it)?.groupValues?.get(1)
                startPage.setAttachment(
                    if (n != null) "已识别 $n 个物体" else "照片已识别"
                )
                toast("识别完成，说句话我再一起发出去")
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
        val host = binding.historyHost
        val box = binding.historyBox
        val list = binding.historyList
        list.removeAllViews()

        val sessions = ChatStore.all()
        binding.txtHistoryEmpty.visibility = if (sessions.isEmpty()) View.VISIBLE else View.GONE

        sessions.forEach { s ->
            val rounds = s.messages.count { it.role == "user" }
            val row = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                isClickable = true
                isFocusable = true
                setBackgroundResource(R.drawable.bg_section_card)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            row.addView(android.widget.TextView(this).apply {
                text = s.title
                textSize = 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface))
            })
            row.addView(android.widget.TextView(this).apply {
                text = "$rounds 轮 · " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(s.updatedAt))
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.on_surface_variant))
                setPadding(0, dp(3), 0, 0)
            })
            row.setOnClickListener {
                hideChatHistory()
                continueChat(s.id)
            }
            list.addView(row)
        }

        binding.historyScrim.setOnClickListener { hideChatHistory() }
        binding.btnHistoryImport.setOnClickListener {
            hideChatHistory()
            importChats()
        }
        binding.btnHistoryExport.setOnClickListener {
            hideChatHistory()
            MaterialAlertDialogBuilder(this)
                .setTitle("导出聊天记录")
                .setItems(arrayOf("JSON（可再导入）", "Markdown（给人看）")) { _, which ->
                    exportChats(which == 1)
                }
                .show()
        }
        binding.btnHistoryAgent.setOnClickListener {
            hideChatHistory()
            com.aibrowser.app.ui.AgentActivity.start(this)
        }

        binding.btnHistoryClear.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("清空所有历史对话？")
                .setMessage("此操作不可恢复。")
                .setPositiveButton("清空") { _, _ ->
                    ChatController.clearAllSessions()
                    startPage.refresh()
                    hideChatHistory()
                    toast("已清空")
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // 先摆到屏幕外再显示，否则会有一帧停在原位 → 肉眼看到「闪一下」
        val wpx = dp(300).toFloat()
        box.translationX = -wpx
        host.visibility = View.VISIBLE
        binding.historyScrim.alpha = 0f
        binding.historyScrim.animate().alpha(1f).setDuration(180).start()
        box.animate().translationX(0f).setDuration(220).start()
    }

    private fun hideChatHistory() {
        val host = binding.historyHost
        if (host.visibility != View.VISIBLE) return
        val box = binding.historyBox
        val wpx = box.width.toFloat().takeIf { it > 0f } ?: 900f
        box.animate().translationX(-wpx).setDuration(180)
            .withEndAction {
                host.visibility = View.GONE
                box.translationX = 0f
            }
            .start()
        binding.historyScrim.animate().alpha(0f).setDuration(180).start()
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
        // Ocean 洛丽塔只能聊天：不挂任何工具（说明第二条）
        // 其它接口按自己的 supportsTools 标记决定
        val activeNow = AiProfileStore.active()
        // Cadence 2.8 Green 支持全部工具调用（40+ 个工具）；只有洛丽塔仍不挂工具
        val lolitaOnly = activeNow != null &&
                com.aibrowser.app.data.OceanPresets.isLolitaModel(activeNow.model)
        if (lolitaOnly || activeNow?.supportsTools == false) {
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
        // 极限：不挂任何工具，纯省 token
        if (com.aibrowser.app.data.ChatFlags.extreme(this)) {
            val pure = Tools(listOf(askUserTool()))
            cachedTools = pure
            return pure
        }
        // Cadence 2.8 Green 支持全部工具调用：shell / 脚本 / self_patch 也全部暴露。
        // 危险工具仍由 toolConfirmer() 逐个确认（shell_exec / script_run / self_patch 永远要确认）。
        val selfBuild = com.aibrowser.app.data.ChatFlags.selfBuild(this@MainActivity)
        list.addAll(shellTools.create())
        list.addAll(scriptTools.create(forSelfBuild = selfBuild))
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
                // 完全权限：其余工具不再确认
                (currentMode() == ChatMode.FULL || com.aibrowser.app.data.ChatFlags.selfBuild(this@MainActivity)) &&
                        tool.name != "shell_exec" && tool.name != "script_run" &&
                        tool.name != "self_patch" ->
                    ConfirmDecision.ALLOW
                // shell_exec 能跑任意命令，任何模式下都必须确认
                tool.name == "shell_exec" || tool.name == "script_run" ||
                        tool.name == "self_patch" -> confirmDeviceAction(tool, args)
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
        val base = if (!custom.isNullOrEmpty()) "$custom\n\n$env"
        else Prompts.DEFAULT_SYSTEM + "\n\n" + env
        // 有用户画像就接在后面，新对话一上来就知道对方是谁
        val persona = com.aibrowser.app.data.UserProfileStore.promptSection(this)
        var out = if (persona.isBlank()) base else base + "\n\n" + persona
        if (com.aibrowser.app.data.ChatFlags.human(this)) {
            out += "\n\n" + com.aibrowser.app.data.PersonaStore.promptSection(
                com.aibrowser.app.data.PersonaStore.get(this)
            )
        }
        if (com.aibrowser.app.data.ChatFlags.human(this)) {
            out += "\n\n" + com.aibrowser.app.data.PersonaStore.promptSection(
                com.aibrowser.app.data.PersonaStore.get(this)
            )
        }
        if (com.aibrowser.app.data.ChatFlags.extreme(this)) {
            out += "\n\n[极限模式] 用英文思考，最多 3 句，不要寒暄和铺垫；" +
                    "末尾输出「【中文】」+ 同样内容的中文。不要调用工具。"
        }
        return out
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
                        "开启步骤：\n1. 点击下面的「去开启」\n2. 在系统列表里找到「${Brand.SERVICE}」\n3. 打开开关并确认\n\n" +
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
            .setTitle("欢迎使用 " + com.aibrowser.app.Brand.NAME)
            .setMessage(
                "先选一个开始方式，之后随时能在「设置 → AI 接口配置」里改。\n\n" +
                        "· 还没配：去填接口地址和 Key\n" +
                        "· 已经配好：直接开聊"
            )
            .setPositiveButton("去配置接口") { _, _ ->
                startActivity(Intent(this, AiProfileActivity::class.java))
            }
            .setNegativeButton("以后再说", null)
            .setCancelable(true)
            .show()
    }

    // ------------------------------------------------------------------ 小工具


    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ 底部导航

    private var currentTab = 0

    private fun setupBottomNav() {
        val nav = findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(
            com.aibrowser.app.R.id.bottomNav
        ) ?: return
        nav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                com.aibrowser.app.R.id.nav_chat -> switchTab(0)
                com.aibrowser.app.R.id.nav_tools -> switchTab(1)
                com.aibrowser.app.R.id.nav_smart -> switchTab(3)
                com.aibrowser.app.R.id.nav_settings -> switchTab(2)
            }
            true
        }
        nav.selectedItemId = com.aibrowser.app.R.id.nav_chat
        // 底部 Dock 入场：从下方轻微浮起
        nav.alpha = 0f
        nav.translationY = 28f * resources.displayMetrics.density
        nav.animate().alpha(1f).translationY(0f).setStartDelay(180).setDuration(620)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2.0f)).start()

        fun click(id: Int, action: () -> Unit) {
            findViewById<android.view.View>(id)?.setOnClickListener { action() }
        }
        // 工具页
        click(com.aibrowser.app.R.id.toolAutomation) { openAutomation() }
        click(com.aibrowser.app.R.id.toolCollab) { openCollab() }
        click(com.aibrowser.app.R.id.toolFiles) { openFiles() }
        click(com.aibrowser.app.R.id.toolCloud) { openCloud() }
        click(com.aibrowser.app.R.id.toolCloudPc) { openCloudPc() }
        click(com.aibrowser.app.R.id.toolDesktop) { openDesktopWorkbench() }
        click(com.aibrowser.app.R.id.toolAccess) { openAccessibilitySettings() }
        click(com.aibrowser.app.R.id.toolGlass) { openGlassPreview() }
        click(com.aibrowser.app.R.id.toolJoyAi) { openJoyAi() }
        // 设置页
        click(com.aibrowser.app.R.id.setAuth) { startActivity(android.content.Intent(this, AuthActivity::class.java)) }
        click(com.aibrowser.app.R.id.setAppearance) { openSettings() }
        click(com.aibrowser.app.R.id.setAiProfiles) { openAiProfiles() }
        click(com.aibrowser.app.R.id.setSwitchProfile) { showProfilePicker() }
        click(com.aibrowser.app.R.id.setMode) { showModePicker() }
        click(com.aibrowser.app.R.id.setPermissions) { openAccessibilitySettings() }
        click(com.aibrowser.app.R.id.setAdvanced) { openSettings() }
        // Ocean 3.0：整页按钮都带弹簧按压 + 触感
        listOf(
            com.aibrowser.app.R.id.toolAutomation, com.aibrowser.app.R.id.toolCollab,
            com.aibrowser.app.R.id.toolFiles, com.aibrowser.app.R.id.toolCloud,
            com.aibrowser.app.R.id.toolCloudPc, com.aibrowser.app.R.id.toolDesktop,
            com.aibrowser.app.R.id.toolAccess, com.aibrowser.app.R.id.toolGlass,
            com.aibrowser.app.R.id.setAuth, com.aibrowser.app.R.id.setAiProfiles,
            com.aibrowser.app.R.id.setSwitchProfile, com.aibrowser.app.R.id.setMode,
            com.aibrowser.app.R.id.setPermissions, com.aibrowser.app.R.id.setAppearance,
            com.aibrowser.app.R.id.setAdvanced, com.aibrowser.app.R.id.toolJoyAi
        ).forEach { id -> OceanMotion.press(findViewById(id), 0.965f) }
    }

    private fun switchTab(index: Int) {
        currentTab = index
        if (index != 0) hideIme()
        val ids = intArrayOf(
            com.aibrowser.app.R.id.startPage, com.aibrowser.app.R.id.toolsPage,
            com.aibrowser.app.R.id.settingsPage, com.aibrowser.app.R.id.smartPage
        )
        val target = findViewById<android.view.View>(ids[index])
        ids.forEach { id ->
            val v = findViewById<android.view.View>(id) ?: return@forEach
            if (v === target) {
                v.visibility = android.view.View.VISIBLE
                v.alpha = 0f
                v.translationY = 16f * resources.displayMetrics.density
                v.animate().alpha(1f).translationY(0f).setDuration(360)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2.2f)).start()
            } else {
                v.visibility = android.view.View.GONE
            }
        }
        runCatching { findViewById<android.view.View>(com.aibrowser.app.R.id.bottomNav)?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP) }
        if (index != 3) smartPanel?.onPause()
        if (index == 3) {
            smartPanel?.let { if (!smartBuilt) { it.build(); smartBuilt = true } }
            smartPanel?.onResume()
        }
        // 回到对话页不要把空的胶囊显示出来；有任务时 onTaskChanged 会自己显示
        if (index != 0) {
            findViewById<android.view.View>(com.aibrowser.app.R.id.capsuleHolder)
                ?.visibility = android.view.View.GONE
        }
    }


    /** 上次崩溃过就把堆栈弹出来，方便直接截图反馈。 */
    private fun showLastCrash() {
        runCatching {
            val f = java.io.File(filesDir, "crash/last.txt")
            if (!f.isFile) return
            val text = f.readText(Charsets.UTF_8)
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("上次崩溃了")
                .setMessage(text.take(3000))
                .setPositiveButton("复制", null)
                .setNegativeButton("删除", null)
                .create()
                .apply {
                    setOnShowListener {
                        getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                    as android.content.ClipboardManager
                            cm.setPrimaryClip(
                                android.content.ClipData.newPlainText("crash", text)
                            )
                            toast("已复制，发给开发者就行")
                        }
                        getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener {
                            f.delete()
                            dismiss()
                        }
                    }
                    show()
                }
        }
    }

}
