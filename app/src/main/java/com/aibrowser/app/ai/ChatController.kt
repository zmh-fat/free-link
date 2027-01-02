package com.aibrowser.app.ai

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import com.aibrowser.app.cloud.CloudReply

// ------------------------------------------------------------------ 界面条目模型

/** 每条消息的时间戳，显示在气泡右下角。 */
private fun nowTime(): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date())

sealed class ChatItem {
    abstract val key: String

    class User(
        override val key: String,
        val text: String,
        val time: String = nowTime()
    ) : ChatItem()

    class Assistant(
        override val key: String,
        var text: String,
        var streaming: Boolean = false,
        /** 底部那行小字：模型 + Credits / tokens */
        var meta: String = "",
        /** 等待首个字时的「AI 思考 N 秒」占位 */
        var thinking: Boolean = false,
        /** 多 AI 协作时，这句话是谁说的 */
        var author: String = "",
        /** 品牌 key，用来画对应图标 */
        var brand: String = "",
        /** 气泡右下角的时间 */
        val time: String = nowTime(),
        /** 云端返回的截图/图片（主页面直接展示） */
        val images: List<String> = emptyList()
    ) : ChatItem()

    /** 本轮生成/修改的文件清单 */
    class Files(override val key: String, val paths: List<String>) : ChatItem()

    class ToolUse(
        override val key: String,
        val toolName: String,
        val title: String,
        val argsSummary: String,
        var status: Int = STATUS_RUNNING,
        var result: String = ""
    ) : ChatItem() {
        companion object {
            const val STATUS_RUNNING = 0
            const val STATUS_OK = 1
            const val STATUS_FAILED = 2
            const val STATUS_DENIED = 3
        }
    }

    class Note(
        override val key: String,
        val text: String,
        val error: Boolean = false
    ) : ChatItem()
}

/** 任务胶囊要显示的东西。 */
data class TaskState(
    val visible: Boolean = false,
    val title: String = "",
    val detail: String = "",
    val step: Int = 0,
    val maxSteps: Int = 0,
    val waitingConfirm: Boolean = false
)

/** 对话界面的观察者。用增量通知，避免流式输出时反复整表刷新。 */
interface ChatObserver {
    fun onItemsReset()
    fun onItemInserted(index: Int)
    fun onItemChanged(index: Int)
    fun onItemRemoved(index: Int) {}
    fun onBusyChanged(busy: Boolean)
    fun onStatusChanged(text: String)

    /** 任务胶囊用；不关心的话不用实现。 */
    fun onTaskChanged(state: TaskState) {}
}

/**
 * 整个 AI 对话的调度中心（进程级单例）。
 *
 * 之所以用单例而不是 ViewModel：MainActivity 声明了 configChanges，
 * 旋转/分屏不会重建界面，单例既能跨界面共享，又省掉一堆生命周期样板。
 */
object ChatController {

    private const val TAG = "ChatController"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _items = ArrayList<ChatItem>()
    val items: List<ChatItem> get() = _items

    private val observers = java.util.concurrent.CopyOnWriteArrayList<ChatObserver>()

    private var running: Job? = null

    var busy: Boolean = false
        private set

    var statusText: String = ""
        private set

    private var session: ChatSession = ChatStore.create()
    val currentSessionId: String get() = session.id

    /** 不含 system 消息的对话历史，会持久化。 */
    private val apiMessages = ArrayList<ApiMessage>()

    private var keyCounter = 0
    private fun nextKey(): String = "k${keyCounter++}"

    // ------------------------------------------------------------------ 观察者

    /** 注册并立刻同步一次当前状态。 */
    fun attach(o: ChatObserver) {
        if (!observers.contains(o)) observers.add(o)
        o.onItemsReset()
        o.onBusyChanged(busy)
        o.onStatusChanged(statusText)
        o.onTaskChanged(taskState)
    }

    /** 只注册，不触发初始回调（界面自己已经渲染过一遍时用）。 */
    fun attachObserver(o: ChatObserver) {
        if (!observers.contains(o)) observers.add(o)
    }

    fun detach(o: ChatObserver) {
        observers.remove(o)
    }

    fun detachObserver(o: ChatObserver) {
        observers.remove(o)
    }

    private fun notifyReset() {
        observers.forEach { it.onItemsReset() }
    }

    private fun notifyInsert(index: Int) {
        observers.forEach { it.onItemInserted(index) }
    }

    private fun notifyChange(index: Int) {
        observers.forEach { it.onItemChanged(index) }
    }

    private fun notifyRemove(index: Int) {
        observers.forEach { it.onItemRemoved(index) }
    }

    private fun notifyBusy(b: Boolean) {
        observers.forEach { it.onBusyChanged(b) }
    }

    private fun notifyStatus(s: String) {
        observers.forEach { it.onStatusChanged(s) }
    }

    private fun notifyTask(state: TaskState) {
        observers.forEach { it.onTaskChanged(state) }
    }

    // ------------------------------------------------------------------ 任务胶囊状态

    var taskState: TaskState = TaskState()
        private set

    // ------------------------------------------------------------------ 本轮是否只是"帮用户打开网址"

    /** 最近一轮是不是由"用户敲了个网址"触发的。 */
    var lastTurnWasUrlOpen: Boolean = false
        private set

    /** 最近一轮里 AI 是否真的调用了 browser_open_url。 */
    var lastTurnOpenedUrl: Boolean = false
        private set

    /** 最近一轮 AI 最终回答的字数。 */
    var lastTurnAnswerChars: Int = 0
        private set

    /**
     * 用户只是想让 AI 帮忙打开一个网址时，面板应该让位给页面本身。
     * 条件：本轮是网址触发 + 确实打开了 + 回答很短（没有长篇内容会被藏掉）。
     */
    fun shouldYieldToPage(): Boolean =
        lastTurnWasUrlOpen && lastTurnOpenedUrl && lastTurnAnswerChars <= 60

    private fun setTask(state: TaskState) {
        taskState = state
        notifyTask(state)
    }

    /** AI 正卡在确认弹窗上等用户点按钮。 */
    fun noteWaitingConfirm(toolName: String) {
        setTask(
            taskState.copy(
                visible = true,
                title = "等待你确认",
                detail = friendlyTitle(toolName),
                waitingConfirm = true
            )
        )
    }

    fun clearWaitingConfirm() {
        if (taskState.waitingConfirm) {
            setTask(taskState.copy(waitingConfirm = false))
        }
    }

    // ------------------------------------------------------------------ 会话

    fun newSession(): ChatSession {
        stop()
        session = ChatStore.create()
        apiMessages.clear()
        _items.clear()
        keyCounter = 0
        setStatus("")
        notifyReset()
        return session
    }

    fun loadSession(id: String) {
        val loaded = ChatStore.get(id) ?: return
        stop()
        session = loaded
        apiMessages.clear()
        loaded.messages.forEach { apiMessages.add(it) }
        rebuildItemsFromMessages()
        setStatus("")
    }

    fun deleteSession(id: String) {
        ChatStore.delete(id)
        if (id == session.id) newSession()
    }

    fun clearAllSessions() {
        stop()
        ChatStore.clear()
        newSession()
    }

    /** 把历史消息还原成界面气泡（不还原工具调用的细节文本，只保留摘要）。 */
    private fun rebuildItemsFromMessages() {
        _items.clear()
        keyCounter = 0
        for (m in apiMessages) {
            when (m.role) {
                "user" -> _items.add(ChatItem.User(nextKey(), m.content.orEmpty()))
                "assistant" -> {
                    if (!m.content.isNullOrBlank()) {
                        _items.add(ChatItem.Assistant(nextKey(), m.content!!, false))
                    }
                    m.toolCalls?.forEach { call ->
                        _items.add(
                            ChatItem.ToolUse(
                                key = nextKey(),
                                toolName = call.name,
                                title = call.name,
                                argsSummary = call.arguments.take(200),
                                status = ChatItem.ToolUse.STATUS_OK,
                                result = "（历史记录，结果未保存）"
                            )
                        )
                    }
                }
            }
        }
        notifyReset()
    }

    private fun persist() {
        // system 提示词不入库，每次发送重新生成
        session.messages = ArrayList(apiMessages.filter { it.role != "system" })
        if (apiMessages.any { it.role == "user" }) {
            session.title = session.derivedTitle()
        }
        ChatStore.save(session)
    }

    // ------------------------------------------------------------------ 发送

    fun send(
        userText: String,
        tools: Tools,
        confirmer: ToolConfirmer,
        systemPromptProvider: () -> String,
        urlOpenMode: Boolean = false,
        /** 只在发给模型时附带，不显示在气泡里（比如照片的识别结果） */
        hiddenContext: String = "",
        /** 多模态：直接随消息上传的图片（data URL） */
        imageDataUrl: String? = null
    ) {
        val text = userText.trim()
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send.enter",
            "busy=" + busy + " len=" + text.length
        )
        if (text.isEmpty()) {
            addItem(ChatItem.Note(nextKey(), "没读到输入内容，请重新输入", true))
            return
        }
        if (busy) {
            addItem(
                ChatItem.Note(
                    nextKey(),
                    "上一轮还没结束（busy=true），这次的发送被跳过。稍等几秒再发。",
                    true
                )
            )
            return
        }

        var activeProf = AiProfileStore.active()
        if (activeProf == null) {
            addItem(ChatItem.Note(nextKey(), "还没有配置 AI 接口。请到「设置 → AI 接口配置」添加一个。", true))
            return
        }
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send.profile",
            "name=" + activeProf.name + " model=" + activeProf.model +
                    " base=" + activeProf.baseUrl + " path=" + activeProf.customPath
        )
        // 自愈：手机端单模型接口（Homer）不需要 model，早期配置可能缺 customPath
        if (!activeProf.isValid() && activeProf.model.isBlank() && activeProf.customPath.isBlank()) {
            val candidate = activeProf
            runCatching {
                val fixed = candidate.copy(
                    baseUrl = candidate.baseUrl.ifBlank { "http://189.24.78.12" },
                    customPath = if (candidate.name.contains("Homer", true)) {
                        "/phone/v1/chat/completions"
                    } else ""
                )
                if (fixed.customPath.isNotBlank()) {
                    AiProfileStore.upsert(fixed)
                    activeProf = AiProfileStore.get(fixed.id) ?: fixed
                }
            }
        }
        val profile = activeProf ?: return
        if (!profile.isValid()) {
            addItem(
                ChatItem.Note(
                    nextKey(),
                    "接口配置不完整：\n" +
                            "名称：" + profile.name + "\n" +
                            "地址：" + profile.baseUrl.ifBlank { "（空）" } + "\n" +
                            "模型：" + profile.model.ifBlank { "（空）" } + "\n" +
                            "路径：" + profile.customPath.ifBlank { "（空，会按 /v1 拼）" } + "\n" +
                            "模型名与自定义路径至少要有一个。",
                    true
                )
            )
            return
        }

        lastTurnWasUrlOpen = urlOpenMode
        lastTurnOpenedUrl = false
        lastTurnAnswerChars = 0
        filesThisTurn.clear()

        addItem(ChatItem.User(nextKey(), text))
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send.user", "用户气泡已加入"
        )

        // Ocean Lolita 通道：走分条协议，完全不走 OpenAI 兼容层
        val lolitaProfile = profile
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send.branch",
            "byFlag=" + (lolitaProfile.isLolita) + " byModel=" +
                    com.aibrowser.app.data.OceanPresets.isLolitaModel(lolitaProfile.model)
        )
        if (lolitaProfile?.isLolita == true ||
            com.aibrowser.app.data.OceanPresets.isLolitaModel(lolitaProfile?.model)
        ) {
            apiMessages.add(ApiMessage(role = "user", content = text))
            persist()
            runLolita(lolitaProfile, text)
            return
        }
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send.openai", "走 OpenAI 兼容路径"
        )
        val payload = if (hiddenContext.isBlank()) text else text + "\n\n" + hiddenContext
        // 极限模式：让模型用英文思考、极简回答，最后给一段中文
        val finalPayload = if (com.aibrowser.app.data.ChatFlags.extreme(
                com.aibrowser.app.App.ctx
            )
        ) {
            payload + "\n\n[Mode: EXTREME] Think in English, answer in at most 3 short " +
                    "sentences with no preamble or filler. Then output \"【中文】\" followed by " +
                    "a Chinese translation of exactly the same content."
        } else payload
        apiMessages.add(ApiMessage(role = "user", content = finalPayload, imageDataUrl = imageDataUrl))

        // system 消息每次发送都刷新，保证当前网址等信息是最新的
        val systemText = systemPromptProvider()
        if (apiMessages.isNotEmpty() && apiMessages[0].role == "system") {
            apiMessages[0] = ApiMessage(role = "system", content = systemText)
        } else {
            apiMessages.add(0, ApiMessage(role = "system", content = systemText))
        }

        persist()

        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "openai.launch", "准备发起请求"
        )
        running = scope.launch {
            // 单 AI 对话也要设品牌：头像按当前接口的模型走
            currentAuthor = ""
            currentBrand = profile.iconKey
                ?: com.aibrowser.app.data.AiBrands.of(profile.model, profile.baseUrl).key
            setBusy(true)
            setStatus("正在请求 ${profile.name}…")
            startThinking()
            val engine = AgentEngine(tools, confirmer, listener)
            val outcome = try {
                engine.run(profile, apiMessages)
            } catch (e: CancellationException) {
                RunOutcome.Cancelled
            } catch (e: Throwable) {
                Log.e(TAG, "Agent 运行失败", e)
                RunOutcome.Failed(e.message ?: e.javaClass.simpleName)
            }

            when (outcome) {
                is RunOutcome.Failed -> {
                    com.aibrowser.app.diag.NetLog.log(
                        com.aibrowser.app.App.ctx, "openai.failed",
                        "原因=" + outcome.message
                    )
                    // 已经生成的部分保留下来，别让气泡一直闪着「生成中」
                    val idx = _items.indexOfLast {
                        it is ChatItem.Assistant && it.streaming
                    }
                    if (idx >= 0) {
                        (_items[idx] as ChatItem.Assistant).streaming = false
                        notifyChange(idx)
                    }
                    addItem(
                        ChatItem.Note(
                            nextKey(),
                            run { val msg = outcome.message.orEmpty(); if (msg.contains("开放") || msg.contains("名额") || msg.contains("登录") || msg.contains("手机端") || msg.contains("服务器暂时无法使用") || msg.contains("上下文")) msg else "网络中断，回答不完整：${msg}\n可以直接再发一次，或者往上滑看看已经生成的部分。" },
                            true
                        )
                    )
                }
                RunOutcome.Cancelled -> {
                    addItem(ChatItem.Note(nextKey(), "已停止生成。", false))
                }
                else -> Unit
            }

            dropThinking()
            flushFiles()
            // 图片只用于当次请求，不落历史
            apiMessages.forEach { it.imageDataUrl = null }
            setBusy(false)
            setStatus("")
            persist()
        }
    }


    /**
     * 云端模式：主页面直接把消息交给家里的电脑（经 189.24.78.12 中继）。
     * 连续发送多条时进入队列逐条执行（之前 busy 会丢掉后面的命令）。
     */
    private val cloudQueue = ArrayDeque<String>()
    private var cloudChat: (suspend (List<Pair<String, String>>) -> CloudReply)? = null

    fun sendCloud(userText: String, chat: suspend (List<Pair<String, String>>) -> CloudReply) {
        val text = userText.trim()
        if (text.isEmpty()) return
        cloudChat = chat
        if (busy) {
            cloudQueue.addLast(text)
            addItem(ChatItem.User(nextKey(), text))
            addItem(ChatItem.Note(nextKey(), "已排队（前面还有 " + cloudQueue.size + " 条），上一条做完接着执行。", false))
            persist()
            return
        }
        startCloudTurn(text, chat, alreadyShown = false)
    }

    private fun startCloudTurn(text: String, chat: suspend (List<Pair<String, String>>) -> CloudReply, alreadyShown: Boolean) {
        if (!alreadyShown) addItem(ChatItem.User(nextKey(), text))
        apiMessages.add(ApiMessage(role = "user", content = text))
        persist()
        running = scope.launch {
            currentAuthor = ""
            currentBrand = "ocean"
            setBusy(true)
            setStatus("正在连家里的电脑…")
            startThinking()
            try {
                val history = apiMessages.dropLast(1)
                    .filter { it.role == "user" || it.role == "assistant" }
                    .takeLast(8)
                    .map { it.role to (it.content ?: "") }
                val r = chat(history)
                if (r.threadIds.isNotEmpty()) markThreadSynced(r.threadIds)
                dropThinking()
                if (r.ok) {
                    val body = r.reply.ifBlank { if (r.cards.isNotEmpty()) "截图已返回，见下图。" else "好了。" }
                    val meta = buildString {
                        append("Ocean 云端")
                        if (r.pcName.isNotBlank()) append(" · ").append(r.pcName)
                        if (r.model.isNotBlank()) append(" · ").append(r.model)
                    }
                    addItem(
                        ChatItem.Assistant(
                            nextKey(), body, streaming = false, meta = meta, brand = "ocean",
                            images = r.cards
                        )
                    )
                    apiMessages.add(ApiMessage(role = "assistant", content = body))
                    lastTurnAnswerChars = body.length
                    persist()
                } else {
                    addItem(ChatItem.Note(nextKey(), r.error.ifBlank { "家里的电脑没做成，稍后再试。" }, true))
                }
            } catch (e: CancellationException) {
                dropThinking()
                addItem(ChatItem.Note(nextKey(), "已停止。", false))
            } catch (e: Throwable) {
                dropThinking()
                Log.e(TAG, "云端发送失败", e)
                addItem(ChatItem.Note(nextKey(), "云端发送失败：" + (e.message ?: e.javaClass.simpleName), true))
            } finally {
                dropThinking()
                setBusy(false)
                setStatus("")
                persist()
                if (cloudQueue.isNotEmpty()) {
                    val next = cloudQueue.removeFirst()
                    val c = cloudChat
                    if (c != null) {
                        scope.launch {
                            delay(120)
                            startCloudTurn(next, c, alreadyShown = true)
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ 电脑 ↔ 手机 共享线程同步
    private val syncPrefs by lazy {
        com.aibrowser.app.App.ctx.getSharedPreferences("ocean_cloud_sync", android.content.Context.MODE_PRIVATE)
    }
    private val syncedThreadIds: MutableSet<String> by lazy {
        syncPrefs.getStringSet("ids", emptySet())?.toMutableSet() ?: HashSet()
    }

    fun markThreadSynced(ids: List<String>) {
        if (ids.isEmpty()) return
        syncedThreadIds.addAll(ids.map { it.toString() })
        syncPrefs.edit().putStringSet("ids", syncedThreadIds).apply()
    }

    private fun parseThreadMeta(raw: String): Pair<List<String>, String> {
        val imgs = ArrayList<String>()
        val m = Regex("imgs=([^\\s·]+)").find(raw)
        if (m != null) {
            for (u in m.groupValues[1].split(",")) {
                val t = u.trim()
                if (t.isNotEmpty()) imgs.add(if (t.startsWith("/")) com.aibrowser.app.cloud.CloudPc.BASE + t else t)
            }
        }
        val clean = raw.replace(Regex("\\s*·?\\s*imgs=\\S+"), "").trim().trim('·', ' ').trim()
        return imgs to clean
    }

    /** 把电脑上/其它端发的消息并入当前对话（含截图，多轮/多次发送都落在主页面），返回新增条数。 */
    fun syncThreadEntries(entries: List<com.aibrowser.app.cloud.CloudThreadEntry>): Int {
        if (entries.isEmpty()) return 0
        var added = 0
        for (e in entries) {
            val sid = e.id.toString()
            if (sid in syncedThreadIds) continue
            syncedThreadIds.add(sid)
            if (e.role == "user") {
                if (e.text.isBlank()) continue
                if (e.source == "pc") addItem(ChatItem.Note(nextKey(), "💻 电脑上发来的消息", false))
                addItem(ChatItem.User(nextKey(), e.text))
                apiMessages.add(ApiMessage(role = "user", content = e.text))
                added++
            } else if (e.role == "assistant") {
                val (imgs, cleanMeta) = parseThreadMeta(e.meta)
                if (e.text.isBlank() && imgs.isEmpty()) continue
                val meta = buildString {
                    append(if (e.source == "pc") "电脑" else if (e.source == "phone") "手机" else "云端")
                    if (cleanMeta.isNotBlank()) append(" · ").append(cleanMeta)
                }
                val txt = e.text.ifBlank { "截图已返回，见下图。" }
                addItem(ChatItem.Assistant(nextKey(), txt, streaming = false, meta = meta, brand = "ocean", images = imgs))
                apiMessages.add(ApiMessage(role = "assistant", content = txt))
                added++
            }
        }
        if (added > 0) {
            syncPrefs.edit().putStringSet("ids", syncedThreadIds).apply()
            persist()
        }
        return added
    }

    fun stop() {
        // 先断网络：阻塞读不打断的话，取消协程看起来像没反应
        runCatching { OpenAiClient.cancelActive() }
        if (cloudQueue.isNotEmpty()) {
            cloudQueue.clear()
            addItem(ChatItem.Note(nextKey(), "已停止，后面的排队消息已取消。", false))
        }
        running?.cancel()
        running = null
        setBusy(false)
        setStatus("")
    }

    // ------------------------------------------------------------------ 内部工具

    /** 给界面算用量用的一份快照。 */
    fun itemsSnapshot(): List<ChatItem> = _items.toList()

    /** 本轮写过文件就追加一张卡片，点开能预览。 */
    private fun flushFiles() {
        if (filesThisTurn.isEmpty()) return
        addItem(ChatItem.Files(nextKey(), filesThisTurn.toList()))
        filesThisTurn.clear()
    }

    /**
     * Ocean Lolita 通道。
     *
     * 与普通路径的区别：不发 system、不做工具循环、多条气泡逐条落地，
     * 失败也不降级到别家（换模型会让用户以为人格崩了）。
     */
    private fun runLolita(profile: AiProfile, text: String) {
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "lolita.enter",
            "model=" + profile.model + " base=" + profile.baseUrl
        )
        setBusy(true)
        // 看门狗：35 秒内没有 done/error，强制收尾并说明，避免静默卡死
        val watchdog = android.os.Handler(android.os.Looper.getMainLooper())
        val watchdogTask = Runnable {
            com.aibrowser.app.diag.NetLog.log(
                com.aibrowser.app.App.ctx, "lolita", "看门狗触发：35 秒无 done"
            )
            setStatus("")
            setBusy(false)
            addItem(
                ChatItem.Note(
                    nextKey(),
                    "服务器暂时无法使用",
                    true
                )
            )
        }
        watchdog.postDelayed(watchdogTask, 35_000L)
        setStatus("她正在输入…")

        val history = ArrayList<Pair<String, String>>()
        apiMessages.filter { it.role != "system" }.takeLast(24).forEach { m ->
            val c = m.content
            if (!c.isNullOrBlank()) history.add(m.role to c)
        }
        if (history.isEmpty() || history.last().first != "user") history.add("user" to text)

        val base = profile.chatEndpoint().removeSuffix("/chat/completions")
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send",
            "base=" + base + " model=" + profile.model + " persona=" + profile.personaId +
                    " msgs=" + history.size
        )
        val buffers = HashMap<Int, StringBuilder>()
        val addedKeys = ArrayList<String>()
        val client = LolitaClient(base, profile.apiKey)

        client.send(history, profile.personaId, object : LolitaClient.Callback {
            override fun onMeta(turnId: String, model: String, trainedAt: String, personaId: String) {
                // 记下来给反馈接口用
                lastLolitaTurnId = turnId
                lastLolitaModel = model
            }

            override fun onMessageStart(index: Int, typingMs: Int) {
                setStatus(if (typingMs > 600) "她正在输入…" else "")
            }

            override fun onDelta(index: Int, delta: String) {
                buffers.getOrPut(index) { StringBuilder() }.append(delta)
            }

            override fun onBreak(index: Int) = Unit

            override fun onMessageEnd(index: Int) {
                val body = buffers[index]?.toString()?.trim().orEmpty()
                buffers[index] = StringBuilder()
                if (body.isEmpty()) return
                val k = nextKey()
                addedKeys.add(k)
                addItem(
                    ChatItem.Assistant(
                        k, body,
                        streaming = false,
                        meta = (lastLolitaModel.ifBlank { "lolita-latest" }) + " · " + profile.personaId,
                        brand = "ocean"
                    )
                )
                setStatus("")
            }

            override fun onDone(messages: List<String>, typingMs: List<Int>, completionTokens: Int) {
                watchdog.removeCallbacks(watchdogTask)
                setStatus("")
                // 兜底：如果流式过程里一条都没落地，用 done 帧的 split_messages 渲染
                if (addedKeys.isEmpty()) {
                    val fallback = messages.filter { it.isNotBlank() }
                    if (fallback.isEmpty()) {
                        val tail = com.aibrowser.app.diag.NetLog.tail(
                            com.aibrowser.app.App.ctx, 12
                        )
                        addItem(
                            ChatItem.Note(
                                nextKey(),
                                "对方没有回复，可以再发一次",
                                true
                            )
                        )
                    } else {
                        fallback.forEach { body ->
                            addItem(
                                ChatItem.Assistant(
                                    nextKey(), body,
                                    streaming = false,
                                    meta = (lastLolitaModel.ifBlank { "ocean-lolita" }) + " · " + profile.personaId,
                                    brand = "ocean"
                                )
                            )
                        }
                    }
                }
                setBusy(false)
                persist()
            }

            override fun onError(message: String) {
                watchdog.removeCallbacks(watchdogTask)
                setStatus("")
                setBusy(false)
                addItem(ChatItem.Note(nextKey(), message, true))

                // 连接级失败（服务地址失效/网络不通），不是模型拒绝：
                // 临时把下一条切到备用接口，避免整个 App 不可用。
                // 只切「下一条」，不是静默替换本轮结果；用户可以一键切回。
                val connectionLevel = message.contains("失效") ||
                        message.contains("网络不通") || message.contains("404")
                if (connectionLevel) {
                    val fallback = AiProfileStore.all().firstOrNull {
                        !com.aibrowser.app.data.OceanPresets.isOcean(it.name) && it.isValid()
                    }
                    if (fallback != null) {
                        AiProfileStore.setActive(fallback.id)
                        addItem(
                            ChatItem.Note(
                                nextKey(),
                                "已临时切到「" + fallback.name + "」，下一条会用它。" +
                                        "想回到 Ocean 点输入框上方的模型按钮。",
                                false
                            )
                        )
                    }
                }
            }
        })
    }

    /** 反馈要用：最近一轮的 turn_id / 模型版本 */
    var lastLolitaTurnId: String = ""
        private set
    var lastLolitaModel: String = ""
        private set

    private fun addItem(item: ChatItem) {
        _items.add(item)
        notifyInsert(_items.size - 1)
    }

    private fun setBusy(b: Boolean) {
        if (busy == b) return
        busy = b
        notifyBusy(b)
        if (!b) setTask(TaskState())
    }

    private fun setStatus(s: String) {
        statusText = s
        notifyStatus(s)
    }

    private fun currentIndexOf(key: String): Int = _items.indexOfFirst { it.key == key }

    private fun notifyChanged(key: String) {
        val i = currentIndexOf(key)
        if (i >= 0) notifyChange(i)
    }

    // ------------------------------------------------------------------ Agent 回调

    private var thinkingKey: String? = null
    /** 本轮写过的文件（file_write / file_mkdir） */
    private val filesThisTurn = ArrayList<String>()
    /** 当前正在发言的成员（协作模式用） */
    private var currentAuthor: String = ""
    private var currentBrand: String = ""
    /** 上一轮的完整回答，供协作模式串上下文 */
    private var lastAnswer: String = ""
    /** 本轮开始时刻，用来算「一共用时多久」 */
    private var turnStartAt = 0L

    /** 8.4s / 1m20s */
    private fun fmtDuration(ms: Long): String {
        val s = ms / 1000.0
        return if (s < 60) String.format(java.util.Locale.US, "%.1fs", s)
        else {
            val m = (ms / 60000).toInt()
            val rest = ((ms % 60000) / 1000).toInt()
            "${m}m${rest}s"
        }
    }
    private val listener = object : AgentListener {

        private var assistantKey: String? = null
        private var assistantBuffer = StringBuilder()
        private var toolKey: String? = null
        private var deltaAccum = 0

        override fun onRoundStart(round: Int, maxRounds: Int) {
            setStatus("第 $round / $maxRounds 步")
            setTask(taskState.copy(visible = true, step = round, maxSteps = maxRounds))
        }

        override fun onAssistantStart() {
            com.aibrowser.app.diag.NetLog.log(
                com.aibrowser.app.App.ctx, "cb.start", "items=" + _items.size
            )
            assistantKey = null
            assistantBuffer = StringBuilder()
            toolKey = null
            deltaAccum = 0
            setTask(
                taskState.copy(
                    visible = true,
                    title = "正在思考…",
                    detail = "",
                    waitingConfirm = false
                )
            )
        }

        override fun onAssistantDelta(text: String) {
            com.aibrowser.app.diag.NetLog.log(
                com.aibrowser.app.App.ctx, "cb.delta",
                "len=" + text.length + " key=" + (assistantKey ?: "null")
            )
            dropThinking()
            val key = assistantKey
            if (key == null) {
                val item = ChatItem.Assistant(
            nextKey(), text, true,
            author = currentAuthor, brand = currentBrand
        )
                assistantKey = item.key
                _items.add(item)
                notifyInsert(_items.size - 1)
            } else {
                val i = currentIndexOf(key)
                if (i >= 0) {
                    val item = _items[i] as? ChatItem.Assistant
                    if (item != null) {
                        item.text += text
                        notifyChange(i)
                        // 胶囊里同步滚动显示正在生成的内容（节流，避免每个 token 都刷）
                        deltaAccum += text.length
                        if (deltaAccum >= 24) {
                            deltaAccum = 0
                            setTask(
                                taskState.copy(
                                    title = "正在回答…",
                                    detail = item.text.takeLast(70).replace('\n', ' ')
                                )
                            )
                        }
                    }
                }
            }
        }

        override fun onReasoningDelta(text: String) {
            // 思维链直接拼到状态栏，避免污染对话气泡
            val preview = text.trim().replace('\n', ' ')
            if (preview.isNotEmpty()) {
                setStatus("思考中… " + preview.takeLast(60))
            }
        }

        override fun onAssistantEnd(fullText: String) {
            com.aibrowser.app.diag.NetLog.log(
                com.aibrowser.app.App.ctx, "cb.end",
                "len=" + fullText.length + " key=" + (assistantKey ?: "null") +
                        " items=" + _items.size
            )
            dropThinking()
            if (fullText.isNotBlank()) lastAnswer = fullText
            if (fullText.isNotBlank()) lastTurnAnswerChars = fullText.length
            val elapsed = if (turnStartAt > 0)
                android.os.SystemClock.elapsedRealtime() - turnStartAt else 0L
            val activeProfile = AiProfileStore.active()
            val meta = buildMeta(activeProfile?.name, fullText.length, false, elapsed)
            val key = assistantKey
            if (key != null) {
                val i = currentIndexOf(key)
                if (i >= 0) {
                    val item = _items[i] as? ChatItem.Assistant
                    if (item != null) {
                        item.streaming = false
                        item.meta = meta
                        if (item.text.isBlank() && fullText.isNotBlank()) item.text = fullText
                        if (item.text.isBlank()) {
                            // 没有任何文字（纯工具调用轮），移除空气泡
                            _items.removeAt(i)
                            notifyRemove(i)
                        } else {
                            notifyChange(i)
                        }
                    }
                }
            } else if (fullText.isNotBlank()) {
                addItem(
                    ChatItem.Assistant(
                        nextKey(), fullText, false, meta,
                        author = currentAuthor, brand = currentBrand
                    )
                )
            }
            assistantKey = null
            toolKey = null
        }

        override fun onToolStart(tool: AiTool, args: JSONObject) {
            if (tool.name == "file_write" || tool.name == "file_mkdir") {
                val path = args.optString("path").trim()
                if (path.isNotEmpty() && !filesThisTurn.contains(path)) filesThisTurn.add(path)
            }
            val summary = tool.describe(args)
            val item = ChatItem.ToolUse(
                key = nextKey(),
                toolName = tool.name,
                title = friendlyTitle(tool.name),
                argsSummary = summary,
                status = ChatItem.ToolUse.STATUS_RUNNING
            )
            toolKey = item.key
            _items.add(item)
            notifyInsert(_items.size - 1)
            setStatus("正在执行：${friendlyTitle(tool.name)}")
            setTask(
                TaskState(
                    visible = true,
                    title = "正在${friendlyTitle(tool.name)}",
                    detail = summary,
                    step = taskState.step,
                    maxSteps = taskState.maxSteps,
                    waitingConfirm = false
                )
            )
        }

        override fun onToolEnd(tool: AiTool, result: String, ok: Boolean) {
            val key = toolKey ?: return
            val i = currentIndexOf(key)
            if (i >= 0) {
                val item = _items[i] as? ChatItem.ToolUse
                if (item != null) {
                    item.status = if (ok) ChatItem.ToolUse.STATUS_OK else ChatItem.ToolUse.STATUS_FAILED
                    item.result = result
                    notifyChange(i)
                }
            }
            toolKey = null
            if (ok && tool.name == "browser_open_url") lastTurnOpenedUrl = true
            setTask(
                taskState.copy(
                    detail = if (ok) "完成" else result.lineSequence().firstOrNull().orEmpty().take(70),
                    waitingConfirm = false
                )
            )
        }

        override fun onNote(text: String, error: Boolean) {
            addItem(ChatItem.Note(nextKey(), text, error))
        }

        override fun onUsage(promptTokens: Int, completionTokens: Int) {
            if (promptTokens > 0 || completionTokens > 0) {
                setStatus("本次用量：输入 $promptTokens / 输出 $completionTokens tokens")
            }
        }
    }

    // ------------------------------------------------------------------ 文案

    fun friendlyTitle(toolName: String): String = when (toolName) {
        "browser_open_url" -> "打开网页"
        "browser_search" -> "联网搜索"
        "browser_read_page" -> "读取页面"
        "browser_list_elements" -> "识别页面元素"
        "browser_click" -> "点击页面元素"
        "browser_type" -> "填写表单"
        "browser_scroll" -> "滚动页面"
        "browser_go_back" -> "后退"
        "browser_go_forward" -> "前进"
        "browser_reload" -> "刷新页面"
        "browser_wait_for_load" -> "等待加载"
        "browser_list_tabs" -> "查看标签页"
        "browser_new_tab" -> "新建标签页"
        "browser_switch_tab" -> "切换标签页"
        "browser_close_tab" -> "关闭标签页"
        "browser_get_links" -> "提取链接"
        "browser_find_in_page" -> "页内查找"
        "browser_get_html" -> "读取源码"
        "browser_wait" -> "等待"
        "browser_get_state" -> "查看浏览器状态"
        "device_screen_tree" -> "读取手机屏幕"
        "device_current_app" -> "查看前台应用"
        "device_tap" -> "点击屏幕"
        "device_tap_element" -> "点击控件"
        "device_tap_text" -> "点击文字"
        "device_long_press" -> "长按屏幕"
        "device_swipe" -> "滑动屏幕"
        "device_scroll" -> "滚动界面"
        "device_input_text" -> "输入文字"
        "device_press_key" -> "按下系统键"
        "device_open_app" -> "启动应用"
        "device_list_apps" -> "列出应用"
        "device_screenshot" -> "截取屏幕"
        "device_wait" -> "等待界面"
        "device_notifications" -> "查看通知"
        "device_clipboard_get" -> "读取剪贴板"
        "device_clipboard_set" -> "写入剪贴板"
        "device_find_text" -> "查找屏幕文字"
        "system_device_info" -> "读取设备信息"
        "system_dial" -> "打开拨号盘"
        "system_call" -> "拨打电话"
        "system_send_sms" -> "发送短信"
        "system_open_settings" -> "打开系统设置"
        "system_set_volume" -> "调整音量"
        "system_get_volume" -> "读取音量"
        "system_set_brightness" -> "调整亮度"
        "system_flashlight" -> "手电筒"
        "system_tts_speak" -> "语音朗读"
        "system_vibrate" -> "震动"
        "system_share" -> "系统分享"
        "system_open_url" -> "用其它应用打开"
        "ask_user" -> "向你提问"
        else -> toolName
    }

    /** 供界面显示的用量提示。 */
    fun hasSession(): Boolean = apiMessages.any { it.role == "user" }

    fun accessibilityHint(): String =
        if (com.aibrowser.app.accessibility.AutoAccessibilityService.isEnabled()) ""
        else "无障碍服务未开启，AI 暂时只能操作浏览器。点这里去开启。"

    fun confirmMessage(tool: AiTool, args: JSONObject): String {
        val detail = tool.describe(args)
        return "AI 想要执行：${friendlyTitle(tool.name)}\n\n$detail"
    }
    /** 底部小字：用的哪个模型、这次花了多少 Credit / token。 */
    private fun buildMeta(
        name: String?,
        answerChars: Int,
        isCandy: Boolean,
        elapsedMs: Long
    ): String {
        val model = when {
            name == null -> "未配置"
            isCandy -> name
            else -> name
        }
        val tokens = (answerChars / 2.5).toInt().coerceAtLeast(1)
        val base = if (isCandy) "$model · 1 Credit"
        else "$model · 约 $tokens tokens"
        return if (elapsedMs <= 0) base else base + " · " + fmtDuration(elapsedMs)
    }


    /** 「AI 思考 N 秒」占位：每秒跳一次，轮到第一个字就撤掉。 */
    private fun startThinking() {
        turnStartAt = android.os.SystemClock.elapsedRealtime()
        dropThinking()
        val key = nextKey()
        thinkingKey = key
        val who = if (currentAuthor.isBlank()) "AI" else currentAuthor
        addItem(
            ChatItem.Assistant(
                key, "$who 思考 0 秒", true, "", true,
                author = currentAuthor, brand = currentBrand
            )
        )
        scope.launch {
            var secs = 0
            while (true) {
                delay(1000)
                secs++
                val i = currentIndexOf(key)
                if (i < 0) break
                val item = _items.getOrNull(i) as? ChatItem.Assistant ?: break
                if (!item.thinking) break
                val who = if (currentAuthor.isBlank()) "AI" else currentAuthor
                val cloudTurn = runCatching { com.aibrowser.app.data.CloudModeStore.enabled(com.aibrowser.app.App.ctx) }.getOrDefault(false)
                item.text = if (cloudTurn) {
                    if (secs >= 20) "$who 仍在处理（${secs}s）· 电脑操作/截图/权限确认中，请稍候"
                    else "$who 正在连家里的电脑 · ${secs}s"
                } else if (secs >= 20) {
                    "$who 仍在等待（${secs}s）· 该接口可能无法直连，建议换中转或换模型"
                } else {
                    "$who 思考 $secs 秒"
                }
                notifyChange(i)
            }
        }
    }

    private fun dropThinking() {
        val key = thinkingKey ?: return
        thinkingKey = null
        val i = currentIndexOf(key)
        if (i >= 0) {
            _items.removeAt(i)
            notifyRemove(i)
        }
    }


    /**
     * 多 AI 协作：按成员顺序依次发言，后一个人能看到前面所有人说过的话。
     *
     * 每个成员用自己的接口和职位提示词，所以可以是「经理用 A 家的模型，
     * 开发用 B 家的，测试用 C 家的」。
     */
    /**
     * 把界面上已有的对话整理成历史消息。
     *
     * 协作模式原本每轮都是「无记忆」的，追问会丢上下文。
     * 这里直接从 _items 反推：用户说的 + 每个 AI 说过的（带名字），
     * 这样历史天然跟着聊天记录一起持久化，不用再单独存一份。
     */
    private fun buildHistoryMessages(maxMessages: Int = 12): List<ApiMessage> {
        val out = ArrayList<ApiMessage>()
        for (item in _items) {
            when (item) {
                is ChatItem.User -> out.add(ApiMessage(role = "user", content = item.text))
                is ChatItem.Assistant -> {
                    if (!item.thinking && item.text.isNotBlank()) {
                        val label = if (item.author.isBlank()) "" else "【" + item.author + "】"
                        out.add(
                            ApiMessage(
                                role = "assistant",
                                content = label + item.text.take(2000)
                            )
                        )
                    }
                }
                else -> Unit
            }
        }
        return if (out.size > maxMessages) out.takeLast(maxMessages) else out
    }

    fun sendMulti(
        userText: String,
        members: List<com.aibrowser.app.data.Participant>,
        profileOf: (com.aibrowser.app.data.Participant) -> com.aibrowser.app.ai.AiProfile?,
        tools: Tools,
        confirmer: ToolConfirmer,
        systemProvider: () -> String,
        hiddenContext: String = ""
    ) {
        val text = userText.trim()
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send.enter",
            "busy=" + busy + " len=" + text.length
        )
        if (text.isEmpty()) {
            addItem(ChatItem.Note(nextKey(), "没读到输入内容，请重新输入", true))
            return
        }
        if (busy) {
            addItem(
                ChatItem.Note(
                    nextKey(),
                    "上一轮还没结束（busy=true），这次的发送被跳过。稍等几秒再发。",
                    true
                )
            )
            return
        }

        val usable = members.mapNotNull { p -> profileOf(p)?.let { p to it } }
        if (usable.isEmpty()) {
            addItem(ChatItem.Note(nextKey(), "协作小组里没有可用的接口，请先去「多 AI 协作」配置。", true))
            return
        }

        lastTurnWasUrlOpen = false
        lastTurnOpenedUrl = false
        lastTurnAnswerChars = 0
        filesThisTurn.clear()

        // 先把历史抓下来（此时还没插入本轮消息）
        val prior = buildHistoryMessages()
        addItem(ChatItem.User(nextKey(), text))
        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "send.openai", "走 OpenAI 兼容路径"
        )
        val payload = if (hiddenContext.isBlank()) text else text + "\n\n" + hiddenContext
        persist()

        com.aibrowser.app.diag.NetLog.log(
            com.aibrowser.app.App.ctx, "openai.launch", "准备发起请求"
        )
        running = scope.launch {
            setBusy(true)
            val answers = LinkedHashMap<String, String>()

            // ---- 第一轮：同一个问题，同时发给每个人，各自独立回答 ----
            for ((p, profile) in usable) {
                currentAuthor = p.displayName()
                currentBrand = when {
                    p.iconKey.isNotBlank() -> p.iconKey
                    !profile.iconKey.isNullOrBlank() -> profile.iconKey!!
                    else -> com.aibrowser.app.data.AiBrands.of(profile.model, profile.baseUrl).key
                }
                lastAnswer = ""
                setStatus(p.displayName() + "（" + p.roleLabel() + "）正在回答…")
                startThinking()

                val sys = buildString {
                    append(systemProvider())
                    append("\n\n## 你在协作小组里的身份\n")
                    append("你是「").append(p.displayName()).append("」，职位是")
                    append(p.roleLabel()).append("。\n")
                    append(com.aibrowser.app.data.CollabRoles.prompt(p.role)).append("\n")
                    append("- 这一轮每位成员是**同时**收到同一个问题的，你看不到别人此刻的回答，先给出你自己的判断。")
                }
                val msgs = ArrayList<ApiMessage>()
                msgs.add(ApiMessage(role = "system", content = sys))
                msgs.addAll(prior)
                msgs.add(ApiMessage(role = "user", content = payload))

                try {
                    AgentEngine(tools, confirmer, listener).run(profile, msgs)
                } catch (e: CancellationException) {
                    dropThinking()
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "成员 " + p.displayName() + " 回答失败", e)
                    dropThinking()
                    addItem(ChatItem.Note(nextKey(), p.displayName() + " 没能回答：" + (e.message ?: "未知错误"), true))
                    continue
                }
                dropThinking()
                if (lastAnswer.isNotBlank()) answers[p.displayName()] = lastAnswer
            }

            // ---- 第二轮：把所有人的回答摊开，让他们互相交流 ----
            if (answers.size >= 2) {
                for ((p, profile) in usable) {
                    val others = answers.filterKeys { it != p.displayName() }
                    if (others.isEmpty()) continue

                    currentAuthor = p.displayName()
                    currentBrand = profile.iconKey
                        ?: com.aibrowser.app.data.AiBrands.of(profile.model, profile.baseUrl).key
                    lastAnswer = ""
                    setStatus(p.displayName() + " 正在回应其他成员…")
                    // 第二轮只在状态栏显示，不再插「思考 N 秒」气泡

                    val sys = buildString {
                        append(systemProvider())
                        append("\n\n## 你在协作小组里的身份\n")
                        append("你是「").append(p.displayName()).append("」，职位是")
                        append(p.roleLabel()).append("。\n")
                        append(com.aibrowser.app.data.CollabRoles.prompt(p.role)).append("\n")
                        append("- 你已经给出了自己的回答。现在你看到了其他成员的回答，")
                        append("请**针对他们**回应：同意的点一下，不同意的说清理由，漏掉的补上。")
                        append("不要重复自己上一轮已经说过的话，控制在 3 句以内。")
                    }
                    val othersText = buildString {
                        append("其他成员的回答如下：\n\n")
                        others.forEach { (name, content) ->
                            append("【").append(name).append("】\n").append(content).append("\n\n")
                        }
                    }
                    val msgs = ArrayList<ApiMessage>()
                    msgs.add(ApiMessage(role = "system", content = sys))
                    msgs.addAll(prior)
                    msgs.add(ApiMessage(role = "user", content = payload))
                    msgs.add(ApiMessage(role = "user", content = othersText))

                    try {
                        AgentEngine(tools, confirmer, listener).run(profile, msgs)
                    } catch (e: CancellationException) {
                        dropThinking()
                        throw e
                    } catch (e: Throwable) {
                        Log.e(TAG, "成员 " + p.displayName() + " 讨论失败", e)
                        dropThinking()
                        continue
                    }
                    dropThinking()
                }
            }

            currentAuthor = ""
            currentBrand = ""
            dropThinking()
            flushFiles()
            // 图片只用于当次请求，不落历史
            apiMessages.forEach { it.imageDataUrl = null }
            setBusy(false)
            setStatus("")
            persist()
        }
    }

}
