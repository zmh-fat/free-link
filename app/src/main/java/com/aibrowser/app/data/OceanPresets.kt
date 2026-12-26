package com.aibrowser.app.data

import com.aibrowser.app.ai.AiProfile
import com.aibrowser.app.ai.AiProfileStore
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 内置 Ocean AI（v1.0 接入说明）。
 *
 * 一个地址、两个模型：
 *   ocean-lolita-latest  拟人对话（角色 HUA），分条连发，**只能聊天**
 *   ocean-cadence-1      通用对话（Qwen3-14B），一句话完整回复，**可执行任何任务**
 *
 * 注意：
 *  - 目前无鉴权，地址本身就是凭证，别外传（说明第八条第 1 点）
 *  - 地址是 AutoDL 端口映射，实例变化就换；所以只在这里放常量，别散落到别处
 *  - GPU 实例空闲会关机，此时 /v1/health 里两个模型都是 down:xxx
 */
object OceanPresets {

    const val NAME = "Ocean AI"

    /** v1.0 公网地址（不含 /v1，路径里自己带） */
    private const val HOST = "http://189.24.78.12"

    const val MODEL_LOLITA = "ocean-lolita-latest"
    const val MODEL_CADENCE = "ocean-cadence-1"
    const val NAME_HOMER = "Cadence Homer（手机端）"

    /**
     * 维护开关（kill switch）。
     * 2026-12-05 训练师一度把 Lolita 下线，现已按产品要求开放 —— 留空。
     * 以后再遇到某个模型不可用，把模型名加进这个集合即可，不用改别处。
     */
    private val MAINTENANCE = emptySet<String>()

    fun isMaintenance(model: String?): Boolean = model != null && MAINTENANCE.contains(model)

    /** 拟人模型：只聊天，走分条协议 */
    fun isLolitaModel(model: String?): Boolean =
        model?.contains("lolita", ignoreCase = true) == true

    /** 通用模型：可以挂工具、执行任务 */
    fun isCadenceModel(model: String?): Boolean =
        model?.contains("cadence", ignoreCase = true) == true

    /** 保留：早期 code-latest 模型已下线，判断仍留给 language 字段用 */
    fun isCodeModel(model: String?): Boolean =
        model?.contains("code", ignoreCase = true) == true

    fun isOcean(name: String?): Boolean = name?.startsWith("Ocean") == true

    /** 拟人角色说明（合规：虚构人物、非真人） */
    const val LOLITA_NOTICE = "由程序生成 · 角色为虚构人物，以某种说话方式为参照训练，非真人"

    private val PERSONA_CADENCE = """
## 角色：Ocean Cadence
- 你是通用助手，可以执行任何任务：查资料、写代码、改文件、多步操作。
- 先给结论，再给必要的细节；代码要完整可运行。
- 多步任务先列计划再执行，每步汇报结果。
""".trimIndent()

    /**
     * 保证「一份 Ocean 接口」存在，清掉历史遗留的多份预设，
     * 并**删除内置 Candy AI 的全部预设**（产品决定：只用自有模型）。
     */
    fun ensure() {
        // 1) 清掉历史遗留的 Ocean 预设（v0.2/v0.3 时期建过两三份）
        val stale = AiProfileStore.all().filter { isOcean(it.name) && it.name != NAME }
        val activeNow = AiProfileStore.active()
        val activeWasStale = activeNow != null && stale.any { it.id == activeNow.id }
        stale.forEach { p -> runCatching { AiProfileStore.delete(p.id) } }

        // 2) 删掉 Candy 的两份预设
        AiProfileStore.all().filter { it.name.startsWith("Candy AI") }
            .forEach { p -> runCatching { AiProfileStore.delete(p.id) } }

        // 2.5) 手机端 Homer：独立接口，路径 /phone/v1/chat/completions，不需要 model 字段
        runCatching {
            val h = AiProfileStore.all().firstOrNull { it.name == NAME_HOMER }
                ?: AiProfile().apply { name = NAME_HOMER }
            h.baseUrl = "$HOST"
            h.customPath = "/phone/v1/chat/completions"
            h.model = ""
            h.apiKey = ""
            h.stream = true
            h.supportsTools = false   // 手机端 llama.cpp 不认 tools，一挂就空
            h.omitTemperature = true
            h.maxTokens = 200
            h.timeoutSec = 300          // 4 字/秒，200 字要 50 秒
            h.isLolita = false
            h.systemPrompt = ""
            AiProfileStore.upsert(h)
        }

        // 3) 建或更新唯一那份
        val existing = AiProfileStore.all().firstOrNull { it.name == NAME }
        val profile = existing ?: AiProfile().apply { name = NAME }

        profile.baseUrl = "$HOST/v1"
        profile.apiKey = ""          // 无鉴权
        profile.models = listOf(MODEL_LOLITA, MODEL_CADENCE)
        if (profile.model.isBlank() || profile.models?.contains(profile.model) != true ||
            isMaintenance(profile.model)
        ) {
            profile.model = MODEL_LOLITA
        }
        // Ocean 两个模型都不支持 function calling，一律不挂工具
        profile.supportsTools = true    // 网关已支持 function calling
        profile.supportsVision = false
        // Cadence 会忽略 stream:true 直接返回整包 JSON，
        // 所以 Ocean 接口一律用非流式；洛丽塔有自己的 SSE 客户端，不受影响
        profile.stream = false
        profile.omitTemperature = true   // 采样参数由服务端固定
        profile.maxTokens = 2048
        profile.personaId = if (isCadenceModel(profile.model)) "cadence" else "hua"
        profile.isLolita = isLolitaModel(profile.model)
        profile.systemPrompt = if (isCadenceModel(profile.model)) PERSONA_CADENCE else ""

        AiProfileStore.upsert(profile)

        // 4) 默认通道
        val cur = AiProfileStore.active()
        if (cur == null || cur.name != NAME || activeWasStale) {
            AiProfileStore.all().firstOrNull { it.name == NAME }?.let {
                AiProfileStore.setActive(it.id)
            }
        }
    }

    /** 切模型时同步派生字段 */
    fun applyModel(profile: AiProfile, model: String): AiProfile = profile.copy(
        model = model,
        personaId = if (isCadenceModel(model)) "cadence" else "hua",
        stream = true,
        // 云端两个模型现在都支持 function calling；洛丽塔只聊天，不给工具
        supportsTools = isCadenceModel(model) && !isLolitaModel(model),
        isLolita = isLolitaModel(model),
        systemPrompt = if (isCadenceModel(model)) PERSONA_CADENCE else ""
    )

    // ------------------------------------------------------------------ 健康检查

    /** 引擎在线状态 */
    data class Health(val ok: Boolean, val detail: String)

    /**
     * 请求 /v1/health，判断两个模型是否在线。
     * 说明第 7 条：值是 "down: xxx" 就是没起来；不是就能用。
     */
    fun checkHealth(): Health {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$HOST/v1/health").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 6000
                requestMethod = "GET"
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return Health(false, if (code == 503) "算力紧张" else "服务异常（$code）")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val lolita = json.optString("lolita")
            val cadence = json.optString("cadence")
            val online = listOf(lolita, cadence).count {
                it.isNotBlank() && !it.startsWith("down")
            }
            when {
                online == 0 -> Health(false, "算力紧张")
                online == 1 -> Health(true, "部分模型在线")
                else -> Health(true, "在线")
            }
        } catch (e: Exception) {
            Health(false, "连不上")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
