package com.aibrowser.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.MotionEvent
import kotlin.math.abs
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aibrowser.app.R
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.ai.ChatController
import com.aibrowser.app.ai.ChatObserver
import com.aibrowser.app.ai.TaskState
import com.aibrowser.app.data.ChatModeStore
import com.aibrowser.app.data.CloudModeStore
import com.aibrowser.app.data.OceanAccount
import com.aibrowser.app.cloud.CloudPc
import com.aibrowser.app.cloud.PcsResult
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.aibrowser.app.data.Skill
import com.aibrowser.app.data.Skills
import com.aibrowser.app.databinding.ActivityMainBinding
import com.aibrowser.app.databinding.ViewStartPageBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 对话页 —— 手机端唯一的主界面。
 *
 * 大标题 + 功能卡片网格 + 底部输入框；有对话后就变成消息列表。
 */
class StartPage(
    private val host: MainActivity,
    private val root: ActivityMainBinding
) : ChatObserver {

    private val b: ViewStartPageBinding get() = root.startPage

    private lateinit var input: UnifiedInput
    private val chatAdapter = ChatAdapter { text -> host.copyText("AI 回复", text) }

    // 云端状态条（半透明，进入显示、滑动隐藏）
    private var cloudJob: Job? = null
    private var cloudPcs: List<com.aibrowser.app.cloud.CloudPcInfo> = emptyList()
    private var cloudLoaded = false
    private var cloudError = ""
    private var cloudBannerHidden = false
    private val defaultHint: String by lazy { b.startInput.inputField.hint?.toString().orEmpty() }

    // ------------------------------------------------------------------ 功能卡片

    private val skillAdapter = object : RecyclerView.Adapter<SkillHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SkillHolder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_skill, parent, false)
            return SkillHolder(v)
        }

        override fun getItemCount(): Int = Skills.all.size

        override fun onBindViewHolder(holder: SkillHolder, position: Int) {
            val skill = Skills.all.getOrNull(position) ?: return
            val color = runCatching { Color.parseColor(skill.tintHex) }
                .getOrDefault(Color.parseColor("#3D5AFE"))
            holder.icon.setImageResource(skill.iconRes)
            holder.icon.setColorFilter(color)
            holder.tile.backgroundTintList =
                ColorStateList.valueOf((color and 0x00FFFFFF) or 0x1F000000)
            holder.name.text = skill.name
            holder.itemView.setOnClickListener { applySkill(skill) }
        }
    }

    class SkillHolder(v: View) : RecyclerView.ViewHolder(v) {
        val tile: View = v.findViewById(R.id.skillTile)
        val icon: ImageView = v.findViewById(R.id.imgSkill)
        val name: TextView = v.findViewById(R.id.txtSkill)
    }

    // ------------------------------------------------------------------ 初始化

    fun init() {
        b.skillGrid.layoutManager = GridLayoutManager(host, 4)
        b.skillGrid.adapter = skillAdapter

        b.messageList.layoutManager = LinearLayoutManager(host)
        b.messageList.adapter = chatAdapter
        b.messageList.itemAnimator = null

        input = UnifiedInput(b.startInput, host) { text -> handleSubmit(text) }
        input.init()

        // 左上角只负责历史对话；抽屉挪到长按
        setupScrollTools()
        b.modelChip.setOnClickListener { host.showModelPicker() }
        b.btnModeTop.setOnClickListener { host.showModePicker() }
        setupReasoning()
        b.btnUsage.setOnClickListener { showUsage() }
        pickGreeting()
        setupCloudBanner()
        startCloudPolling()
        b.btnStartDrawer.setOnClickListener { host.showChatHistory() }
        b.btnStartDrawer.setOnLongClickListener {
            host.toggleDrawer()
            true
        }
        b.btnImageClear.setOnClickListener { clearAttachment() }
        setupHeroMotion()
        b.setupCard.setOnClickListener {
            host.startActivity(android.content.Intent(host, AiProfileActivity::class.java))
        }
        b.btnStartNewChat.setOnClickListener {
            MaterialAlertDialogBuilder(host)
                .setTitle("开始新对话？")
                .setMessage("当前对话会保存到历史记录，并提炼对你的了解存入用户画像。")
                .setPositiveButton("新建") { _, _ -> host.distillThenNewSession() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        ChatController.attach(chatAdapter)
        ChatController.attachObserver(this)
        syncState()
    }

    fun detach() {
        cloudJob?.cancel()
        cloudJob = null
        ChatController.detach(this)
        ChatController.detach(chatAdapter)
        input.detach()
        chatAdapter.release()
    }

    // ------------------------------------------------------------------ 状态

    fun refresh() {
        refreshMode()
        val profile = AiProfileStore.active()
        b.setupCard.visibility =
            if (!CloudModeStore.enabled(host) && (profile == null || !profile.isValid())) View.VISIBLE else View.GONE
        syncState()
    }


    /** 图片附件：只显示一句概括，识别正文不写进输入框。 */
    fun setAttachment(summary: String?) {
        if (summary.isNullOrBlank()) {
            b.imageChip.visibility = View.GONE
        } else {
            b.imageChip.visibility = View.VISIBLE
            b.txtImage.text = "📷 " + summary + " · 会一起发给 AI"
        }
    }

    fun clearAttachment() {
        b.imageChip.visibility = View.GONE
        host.detachImage()
    }

    fun refreshMode() {
        val cloudOn = CloudModeStore.enabled(host)
        input.setModeLabel(if (cloudOn) "云端" else ChatModeStore.current(host).label)
        // 协作状态单独一行，放在输入框上方
        val on = com.aibrowser.app.data.CollabStore.isEnabled(host)
        val members = com.aibrowser.app.data.CollabStore.enabledMembers(host)
        if (on && members.isNotEmpty()) {
            b.txtCollabBar.visibility = android.view.View.VISIBLE
            b.txtCollabBar.text = "协作 · " + members.size + " 人在岗：" +
                    members.joinToString(" · ") { com.aibrowser.app.data.CollabRoles.label(it.role) }
            b.txtCollabBar.setOnClickListener { host.openCollab() }
        } else {
            b.txtCollabBar.visibility = android.view.View.GONE
        }
        val ap = AiProfileStore.active()
        // 这里显示「模型名」而不是接口配置名：用户关心的是在用哪个模型
        // 合规：所有通道都标「由程序生成」；Lolita 额外说明不是真人
        b.txtAiDisclosure.text = when {
            cloudOn -> "由程序生成 · 家里的电脑执行"
            ap?.isLolita == true || com.aibrowser.app.data.OceanPresets.isLolitaModel(ap?.model) ->
                "由程序生成 · 以某种说话方式为参照训练，非真人"
            else -> "由程序生成"
        }
        b.btnModeTop.text = if (cloudOn) "云端" else
            com.aibrowser.app.data.ChatModeStore.current(host).label +
                com.aibrowser.app.data.ChatFlags.suffix(host)
        input.hideModeChip()
        b.startInput.inputField.hint = if (cloudOn) "让 Ocean 云端做点什么…" else defaultHint
        bindQuickActions(cloudOn)
        b.modelText.text = if (cloudOn) {
            val pc = cloudPcs.firstOrNull { it.online } ?: cloudPcs.firstOrNull()
            when {
                !OceanAccount.loggedIn(host) -> "未登录"
                pc == null -> "云端"
                pc.online -> pc.name
                else -> pc.name + " · 离线"
            }
        } else when {
            ap == null -> "未配置"
            ap.model.isNotBlank() -> com.aibrowser.app.data.OceanPresets.displayName(ap.model.trim())
            ap.customPath.isNotBlank() -> ap.name
            else -> shortName(ap.name)
        }
        if (cloudOn && ChatController.items.isEmpty() && b.cloudBanner.visibility != View.VISIBLE) showCloudBanner()
    }

    /** 标签位置窄，长名字截一下。 */
    private fun shortName(name: String): String {
        val n = name.trim()
        return if (n.length <= 10) n else n.take(9) + "…"
    }


    // ------------------------------------------------------------------ 云端状态条

    private fun dp(v: Int): Int = (v * host.resources.displayMetrics.density + 0.5f).toInt()

    private fun setupCloudBanner() {
        b.cloudBanner.setOnClickListener {
            if (cloudPcs.any { it.online }) host.openCloudHome() else host.openCloudPcPairing()
        }
        b.heroScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (scrollY > 6) hideCloudBanner() else showCloudBanner()
        }
        b.heroScroll.setOnTouchListener(object : View.OnTouchListener {
            private var y0 = 0f
            override fun onTouch(v: View?, e: MotionEvent?): Boolean {
                if (e == null) return false
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> y0 = e.y
                    MotionEvent.ACTION_MOVE -> if (abs(e.y - y0) > dp(14)) hideCloudBanner()
                }
                return false
            }
        })
    }

    private fun hideCloudBanner() {
        if (b.cloudBanner.visibility != View.VISIBLE) return
        cloudBannerHidden = true
        b.cloudBanner.animate().alpha(0f).translationY(-dp(10).toFloat()).setDuration(180)
            .withEndAction { b.cloudBanner.visibility = View.GONE }.start()
    }

    private fun showCloudBanner() {
        if (!cloudBannerHidden && b.cloudBanner.visibility == View.VISIBLE) return
        cloudBannerHidden = false
        b.cloudBanner.visibility = View.VISIBLE
        b.cloudBanner.alpha = 0f
        b.cloudBanner.translationY = -dp(10).toFloat()
        b.cloudBanner.animate().alpha(1f).translationY(0f).setDuration(240).start()
    }

    private fun renderCloudBanner() {
        val txt = b.cloudBannerText
        val dot = b.cloudBannerDot
        val mint = Color.parseColor("#6FF2D2")
        val amber = Color.parseColor("#FFD27A")
        val dim = Color.parseColor("#8AA3B4")
        when {
            !OceanAccount.loggedIn(host) -> { txt.text = "Ocean 云端 · 未登录 · 点此"; dot.setTextColor(amber) }
            !cloudLoaded -> { txt.text = "Ocean 云端 · 检查中…"; dot.setTextColor(dim) }
            cloudError.isNotBlank() -> {
                txt.text = if (cloudError.contains("登录")) "Ocean 云端 · 未登录 · 点此" else "Ocean 云端 · 连不上中继 · 点此"
                dot.setTextColor(amber)
            }
            else -> {
                val pc = cloudPcs.firstOrNull { it.online } ?: cloudPcs.firstOrNull()
                when {
                    pc == null -> { txt.text = "Ocean 云端 · 未连接 · 点此配对"; dot.setTextColor(amber) }
                    pc.online -> { txt.text = "Ocean 云端 · " + pc.name + " 在线"; dot.setTextColor(mint) }
                    else -> { txt.text = "Ocean 云端 · " + pc.name + " 离线"; dot.setTextColor(amber) }
                }
            }
        }
        if (CloudModeStore.enabled(host) && ChatController.items.isEmpty() && b.cloudBanner.visibility != View.VISIBLE && !cloudBannerHidden) showCloudBanner()
    }

    private fun startCloudPolling() {
        cloudJob?.cancel()
        cloudJob = host.lifecycleScope.launch {
            while (isActive) {
                val res: PcsResult = withContext(Dispatchers.IO) { CloudPc.pcs(host) }
                cloudLoaded = true
                if (res.ok) {
                    val changed = cloudPcs != res.pcs
                    cloudPcs = res.pcs
                    cloudError = ""
                    if (changed && CloudModeStore.enabled(host)) refreshMode()
                } else {
                    cloudError = res.error
                    if (res.error.contains("登录")) cloudPcs = emptyList()
                }
                renderCloudBanner()
                // 电脑 ↔ 手机 消息/进度同步：把未读的共享线程消息并入当前对话
                val tr = withContext(Dispatchers.IO) { CloudPc.thread(host, 0, 60) }
                if (tr.ok && tr.entries.isNotEmpty()) {
                    val added = ChatController.syncThreadEntries(tr.entries)
                    if (added > 0) {
                        syncState()
                        scrollToBottom()
                    }
                }
                delay(3000)
            }
        }
    }

    private fun syncState() {
        val hasMessages = ChatController.items.isNotEmpty()
        b.heroScroll.visibility = if (hasMessages) View.GONE else View.VISIBLE
        b.messageList.visibility = if (hasMessages) View.VISIBLE else View.GONE
        if (hasMessages) {
            b.cloudBanner.visibility = View.GONE
            b.scrollTools.visibility = View.GONE
        }
    }

    fun focusInput() = input.focus()

    fun setInput(text: String) = input.setText(text)

    /** 在已有内容后面接一段（用来看图之后的描述）。 */
    fun appendInput(text: String) {
        val cur = input.currentText()
        input.setText(if (cur.isEmpty()) text else cur + "\n\n" + text)
        input.focus()
    }

    fun submitCurrentInput() {
        val text = input.currentText()
        if (text.isEmpty()) return
        handleSubmit(text)
    }

    fun clearInputFocus() {
        b.startInput.inputField.clearFocus()
        val imm = host.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(b.root.windowToken, 0)
    }

    // ------------------------------------------------------------------ 功能卡片点击

    private fun applySkill(skill: Skill) {
        if (skill.submitDirectly) {
            handleSubmit(skill.template)
            return
        }
        val t = skill.template
        input.setText(t)
        input.focus()
        val field = b.startInput.inputField
        val mark = t.indexOf("「」")
        field.setSelection(if (mark >= 0) mark + 1 else t.length)
    }

    // ------------------------------------------------------------------ 提交

    private fun handleSubmit(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        input.clear()
        host.sendToAgent(t)
        scrollToBottom()
    }

    /** 往上翻之后出现「上一条 / 顶部」两个圆角按钮。 */
    private fun setupScrollTools() {
        b.messageList.addOnScrollListener(object :
            androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                updateScrollTools()
                if (dy != 0) hideCloudBanner()
                if (dy < 0 && !rv.canScrollVertically(-1)) showCloudBanner()
            }
        })

        b.btnScrollPrev.setOnClickListener {
            val pos = currentFirstVisible()
            b.messageList.smoothScrollToPosition((pos - 1).coerceAtLeast(0))
        }
        b.btnScrollTop.setOnClickListener {
            b.messageList.smoothScrollToPosition(0)
        }
        b.btnScrollBottom.setOnClickListener { scrollToBottom() }
    }

    private fun currentFirstVisible(): Int {
        val lm = b.messageList.layoutManager
                as? androidx.recyclerview.widget.LinearLayoutManager ?: return 0
        return lm.findFirstVisibleItemPosition().coerceAtLeast(0)
    }

    private fun updateScrollTools() {
        val lm = b.messageList.layoutManager
                as? androidx.recyclerview.widget.LinearLayoutManager ?: return
        val total = chatAdapter.itemCount
        if (total <= 1) {
            b.scrollTools.visibility = View.GONE
            return
        }
        val last = lm.findLastVisibleItemPosition()
        // 已经贴底就不显示，往上翻了才显示
        val scrolledUp = last < total - 1
        b.scrollTools.visibility = if (scrolledUp) View.VISIBLE else View.GONE
    }

    private fun scrollToBottom() {
        if (chatAdapter.itemCount == 0) return
        b.messageList.post {
            // 瞬时贴底，避免 smoothScroll 与新气泡高度变化互相打断造成上下跳
            runCatching { b.messageList.scrollToPosition(chatAdapter.itemCount - 1) }
        }
    }

    private var followScheduled = false

    /**
     * 流式输出时的跟随：每帧最多执行一次，且用瞬时滚动。
     * 之前每来一个 token 就调一次 smoothScroll，动画互相打断，看起来就是上下横跳。
     */
    private fun followBottom() {
        if (followScheduled) return
        followScheduled = true
        b.messageList.post {
            followScheduled = false
            val n = chatAdapter.itemCount
            if (n > 0) runCatching { b.messageList.scrollToPosition(n - 1) }
        }
    }

    // ------------------------------------------------------------------ ChatObserver

    override fun onItemsReset() {
        pickGreeting()
        syncState()
        scrollToBottom()
    }

    override fun onItemInserted(index: Int) {
        syncState()
        scrollToBottom()
    }

    override fun onItemChanged(index: Int) {
        if (b.messageList.visibility != View.VISIBLE) syncState()
        // 正在生成的那条在末尾才跟随；用瞬时滚动，避免和 smoothScroll 打架
        if (index >= chatAdapter.itemCount - 1) followBottom()
    }

    override fun onItemRemoved(index: Int) {
        if (b.messageList.visibility != View.VISIBLE) syncState()
    }

    override fun onBusyChanged(busy: Boolean) = Unit
    override fun onStatusChanged(text: String) = Unit
    override fun onTaskChanged(state: TaskState) = Unit

    // ------------------------------------------------------------------ 问候 & 推理

    /** 每次新会话随机抽一句问候。 */
    private fun pickGreeting() {
        runCatching {
            val hour = java.util.Calendar.getInstance()
                .get(java.util.Calendar.HOUR_OF_DAY)
            val prefix = when (hour) {
                in 5..10 -> "早上好"
                in 11..13 -> "中午好"
                in 14..17 -> "下午好"
                else -> "晚上好"
            }
            val arr = host.resources.getStringArray(com.aibrowser.app.R.array.greetings)
            if (arr.isNotEmpty()) {
                // 文案本身以「你好，」开头，换掉前缀
                val tail = arr.random().removePrefix("你好，")
                b.txtGreeting.text = prefix + "，" + tail
            }
        }
    }

    // ------------------------------------------------------------------ Ocean 3.0 光影与动效
    private fun setupHeroMotion() {
        OceanMotion.reveal(b.txtHeroTag, 120, 14f, 0.92f, 520)
        OceanMotion.reveal(b.txtGreeting, 190, 18f)
        OceanMotion.reveal(b.txtHeroSub, 300, 14f)
        OceanMotion.reveal(b.quickActions, 390, 16f)
        OceanMotion.reveal(b.startInput.root, 470, 22f, 0.98f)
        OceanMotion.press(b.btnStartDrawer)
        OceanMotion.press(b.btnStartNewChat)
        OceanMotion.press(b.btnModeTop)
        OceanMotion.press(b.modelChip)
        OceanMotion.press(b.btnUsage)
        OceanMotion.press(b.quick1); OceanMotion.press(b.quick2)
        OceanMotion.press(b.quick3); OceanMotion.press(b.quick4)
        bindQuickActions(CloudModeStore.enabled(host))
    }

    /** 主页面快捷提问：云端模式=直接指挥电脑；本地模式=通用能力 + 长思考。 */
    private fun bindQuickActions(cloud: Boolean) {
        val items: List<Pair<String, String>> = if (cloud) listOf(
            "看看屏幕" to "看看我电脑屏幕上是什么",
            "截个屏" to "截个屏",
            "桌面文件" to "看看我电脑桌面上有什么文件",
            "打开微信" to "在电脑上打开微信"
        ) else listOf(
            "看看屏幕" to "帮我看看电脑屏幕，告诉我现在是什么界面。",
            "写段代码" to "写一个 Python 函数：列表去重并保持原顺序。给出完整可运行代码。",
            "整理桌面" to "帮我把桌面整理一下：按文件类型分类，先告诉我你打算怎么做。",
            "长思考" to "用长思考方式回答：怎样把一件复杂的事真正做好？请分步骤、给可执行的检查清单。"
        )
        val views = listOf(b.quick1, b.quick2, b.quick3, b.quick4)
        views.forEachIndexed { i, v ->
            val (label, prompt) = items[i]
            v.text = label
            v.setOnClickListener { quickAsk(prompt) }
            val accent = (!cloud && i == 3)
            v.setTextColor(androidx.core.content.ContextCompat.getColor(host, if (accent) R.color.brand_secondary else R.color.chip_selected_text))
            v.setTypeface(null, if (accent) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun quickAsk(text: String) {
        OceanMotion.pop(b.quickActions)
        input.setText(text)
        submitCurrentInput()
    }

    /** 推理强度滑块：0 关 / 1 标准 / 2 深度。 */
    private fun setupReasoning() {
        val level = com.aibrowser.app.data.ReasoningPref.level(host)
        b.pickerReason.level = level
        b.pickerReason.onLevelChange = { lv ->
            com.aibrowser.app.data.ReasoningPref.set(host, lv)
            host.toast("推理强度：" + com.aibrowser.app.data.ReasoningPref.label(lv) +
                if (lv == 2) "（长思考奖励已开启）" else "")
        }
    }


    /** 用量 / 余额面板。 */
    private fun showUsage() {
        val ap = com.aibrowser.app.ai.AiProfileStore.active()
        val items = com.aibrowser.app.ai.ChatController.itemsSnapshot()
        var chars = 0
        items.forEach {
            when (it) {
                is com.aibrowser.app.ai.ChatItem.User -> chars += it.text.length
                is com.aibrowser.app.ai.ChatItem.Assistant -> chars += it.text.length
                else -> Unit
            }
        }
        val tokens = (chars / 2.5).toInt()
        val level = com.aibrowser.app.data.ReasoningPref.level(host)
        val sb = StringBuilder()
        sb.append("接口：").append(ap?.name ?: "未配置").append("\n")
        sb.append("模型：").append(ap?.model ?: "-").append("\n")
        sb.append("推理强度：").append(com.aibrowser.app.data.ReasoningPref.label(level)).append("\n\n")
        sb.append("本次会话：").append(items.size).append(" 条消息\n")
        sb.append("上下文约：").append(chars).append(" 字 ≈ ").append(tokens).append(" tokens\n")
        sb.append("\n自定义接口：实际用量以服务商账单为准\n")
        com.google.android.material.dialog.MaterialAlertDialogBuilder(host)
            .setTitle("用量与余额")
            .setMessage(sb.toString())
            .setPositiveButton("知道了", null)
            .show()
    }

}
