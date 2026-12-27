package com.aibrowser.app.ai

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.aibrowser.app.App
import com.aibrowser.app.data.Settings
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.util.UUID

/**
 * 一套自定义 AI 接口配置。用户想加几套就加几套，随时切换。
 */
data class AiProfile(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "默认配置",
    /** 基础地址，例如 https://api.openai.com/v1 */
    var baseUrl: String = "https://api.openai.com/v1",
    var apiKey: String = "",
    var model: String = "gpt-4o-mini",
    /**
     * 这套接口下可选的模型列表（多选）。
     * 用可空类型：Gson 反序列化老配置时缺这个字段会给 null，
     * 声明成非空会导致 NPE。访问一律走 modelChoices()。
     */
    var models: List<String>? = null,
    var temperature: Double = 0.3,
    /**
     * 不发送 temperature 参数。
     * 有些模型/中转直接拒绝这个字段（例如 Claude Opus 5.5 走 OpenAI 兼容层），
     * 打开后请求体里就不会出现 temperature。默认 false，老配置行为不变。
     */
    var omitTemperature: Boolean = false,
    var maxTokens: Int = 4096,
    /** 上下文窗口（token）；0=不裁剪。Ocean 2.8 为 49152，App 据此自动裁剪历史 */
    var contextTokens: Int = 0,
    /** 留空则使用内置的 Agent 系统提示词。 */
    var systemPrompt: String = "",
    var stream: Boolean = true,
    /** true 表示 baseUrl 已经是完整的 chat/completions 端点。 */
    var urlIsComplete: Boolean = false,
    /** 该接口是否支持 function calling；不支持时自动退化成「零工具」纯聊天。 */
    /** 自定义图标：存品牌 key（deepseek/openai/...）；空则按模型名自动判断 */
    var iconKey: String? = null,
    var supportsTools: Boolean = true,
    /** 该模型支持看图（多模态）：开了就直接传图，否则走本地 YOLO 转文字 */
    var supportsVision: Boolean = false,
    /** Ocean Lolita 通道：不发 system、返回多气泡、采样参数固定 */
    var isLolita: Boolean = false,
    /** Lolita 的人设 id，由服务端注入 */
    var personaId: String = "haiyumeng",
    /** Ocean Code 专用：请求体里的 language 字段，不带服务端默认 python */
    var codeLanguage: String = "",
    /** 自定义请求路径（如 Homer 的 /phone/v1/chat/completions）；空则按 chatEndpoint() 拼 */
    var customPath: String = "",
    /** 智谱 4.5+ 的思考模式：开着更聪明但慢很多（实测 20s+），聊天场景要关 */
    var thinking: Boolean = false,
    /** 额外请求头，每行一条 Key: Value */
    var extraHeadersText: String = "",
    var timeoutSec: Int = 180
) {

    /** 这套接口能选的所有模型；model 本身一定在里面。 */
    fun modelChoices(): List<String> =
        (models.orEmpty() + model)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun chatEndpoint(): String {
        val b = baseUrl.trim().trimEnd('/')
        if (b.isNotEmpty() && customPath.isNotBlank()) {
            return b + "/" + customPath.trim().trimStart('/')
        }
        if (b.isEmpty()) return ""
        if (urlIsComplete || b.endsWith("/chat/completions")) return b
        // 已带版本段（/v1 /v2 /v4 …）就直接接 chat/completions
        // 智谱的 https://open.bigmodel.cn/api/paas/v4 不能再补一个 /v1
        if (Regex("/v\\d+$").containsMatchIn(b) || b.contains("/v1/")) return "$b/chat/completions"
        return "$b/v1/chat/completions"
    }

    fun modelsEndpoint(): String {
        val b = baseUrl.trim().trimEnd('/')
        if (b.isEmpty()) return ""
        if (b.endsWith("/chat/completions")) return b.removeSuffix("/chat/completions") + "/models"
        if (Regex("/v\\d+$").containsMatchIn(b) || b.contains("/v1/")) return "$b/models"
        return "$b/v1/models"
    }

    fun extraHeaders(): Map<String, String> {        if (extraHeadersText.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        extraHeadersText.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@forEach
            val i = t.indexOf(':')
            if (i > 0) {
                out[t.substring(0, i).trim()] = t.substring(i + 1).trim()
            }
        }
        return out
    }

    /** 展示用摘要，永远不显示完整 Key。 */
    fun maskedKey(): String {
        if (apiKey.isBlank()) return "未填写"
        if (apiKey.length <= 10) return "••••"
        return apiKey.substring(0, 6) + "…" + apiKey.takeLast(4)
    }

    // 单模型接口（如 Homer 的 /phone/...）不需要 model 字段，
    // 只要配了 customPath 也算有效
    fun isValid(): Boolean = baseUrl.isNotBlank() &&
            (model.isNotBlank() || customPath.isNotBlank())

    /** 界面上显示的名字：没有 model 就用配置名 */
    fun displayModel(): String = model.ifBlank {
        if (customPath.isNotBlank()) name else ""
    }
}

object AiProfileStore {

    private val gson = Gson()
    private val lock = Any()

    private val _live = MutableLiveData<List<AiProfile>>(emptyList())
    val live: LiveData<List<AiProfile>> get() = _live

    private var cache: MutableList<AiProfile>? = null

    private val file: File get() = File(App.ctx.filesDir, "ai_profiles.json")

    private fun load(): MutableList<AiProfile> {
        cache?.let { return it }
        val list: MutableList<AiProfile> = runCatching {
            if (file.exists()) {
                gson.fromJson<MutableList<AiProfile>>(
                    file.readText(),
                    object : TypeToken<MutableList<AiProfile>>() {}.type
                ) ?: mutableListOf()
            } else mutableListOf()
        }.getOrElse { mutableListOf() }
        cache = list
        return list
    }

    private fun persist() {
        runCatching {
            file.writeText(
                gson.toJson(
                    load(),
                    object : TypeToken<MutableList<AiProfile>>() {}.type
                )
            )
        }
        _live.postValue(load().toList())
    }

    fun all(): List<AiProfile> = synchronized(lock) {
        // Ocean 的两个通道永远排最前，其余保持原顺序
        load().toList().sortedBy {
            if (com.aibrowser.app.data.OceanPresets.isOcean(it.name)) 0 else 1
        }
    }

    fun get(id: String): AiProfile? = synchronized(lock) { load().firstOrNull { it.id == id } }

    fun upsert(profile: AiProfile) = synchronized(lock) {
        val list = load()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) list[idx] = profile else list.add(profile)
        persist()
    }

    fun delete(id: String) = synchronized(lock) {
        load().removeAll { it.id == id }
        persist()
        if (Settings.activeProfileId == id) {
            Settings.activeProfileId = load().firstOrNull()?.id ?: ""
        }
    }

    fun duplicate(id: String): AiProfile? = synchronized(lock) {
        val src = load().firstOrNull { it.id == id } ?: return null
        val copy = src.copy(id = UUID.randomUUID().toString(), name = src.name + " 副本")
        load().add(copy)
        persist()
        copy
    }

    /** 当前生效的配置；没有则返回第一个；再没有就返回 null。 */
    fun active(): AiProfile? = synchronized(lock) {
        val list = load()
        if (list.isEmpty()) return null
        val id = Settings.activeProfileId
        list.firstOrNull { it.id == id } ?: list.first().also { Settings.activeProfileId = it.id }
    }

    fun setActive(id: String) {
        Settings.activeProfileId = id
        _live.postValue(all())
    }

    fun refresh() {
        _live.postValue(all())
    }
}
