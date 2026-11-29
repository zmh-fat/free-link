package com.aibrowser.app.data

import com.aibrowser.app.ai.AiProfile
import com.aibrowser.app.ai.AiProfileStore

/**
 * 内置的 Ocean AI（自有模型）。
 *
 * 和 CandyPresets 同构：两份预设，一份聊天向、一份工程向。
 *
 * ⚠️ 目前是**空配置**：BASE / KEY / 模型名都还没填。
 * 在它们被填上之前，ensure() 会直接返回，不会创建任何预设、
 * 也不会影响现有 Candy AI —— 相当于这段代码不存在。
 *
 * 训练师给出参数后，只需要改下面这 5 个常量，其他逻辑不用动。
 */
object OceanPresets {

    const val LOLITA = "Ocean Lolita"
    const val CODE = "Ocean Code"

    // ---------------------------------------------------------------- 待填
    /** 例如 https://api.oceanai.com/v1 （是否已含 /v1 见注释） */
    private const val BASE = "https://uu950717-ibqmgzri3orlwbfoaedywyigiliz8ozb-984d-84ff8bef.bjb1.seetacloud.com:8443/v1"

    /** 鉴权用的 key；留空则整套预设不生效 */
    private const val KEY = "dev_mock"

    /** 聊天向用的模型 id */
    private const val MODEL_LITE = "lolita-latest"

    /** 工程向用的模型 id */
    private const val MODEL_PRO = "code-latest"

    /** 该接口是否接受 temperature（不接受的模型要关掉） */
    private const val SEND_TEMPERATURE = true

    /** 是否支持 OpenAI 的 function calling */
    private const val SUPPORTS_TOOLS = true

    /** 是否支持看图 */
    private const val SUPPORTS_VISION = false

    /** 是否支持流式 SSE */
    private const val STREAM = true
    // ---------------------------------------------------------------- 待填结束

    private val PERSONA_LITE = """
## 角色：Ocean Lite（聊天向）
- 像一个靠得住的朋友：语气自然、有温度，别用客服腔。
- 每句话尽量控制在 20 个字以内，一次最多 2-3 句。
- 用户没明确要求展开时，不要长篇大论、不要分点、不要小标题。
- 需要查资料或调用工具时照常做，但结论也要短。
""".trimIndent()

    private val PERSONA_PRO = """
## 角色：Ocean Pro（工程向）
- 你是资深工程师，擅长长任务和硬骨头：先给方案骨架，再动手。
- 代码要完整可运行，考虑边界情况、错误处理、性能。
- 解释要有结构，别为了简短牺牲完整性。
- 多步操作先列计划再执行，每一步汇报结果。
""".trimIndent()

    /** 配置是否完整：只要 baseUrl / key / 模型名任一为空，就视为未配置 */
    fun isConfigured(): Boolean =
        BASE.isNotBlank() && KEY.isNotBlank() && MODEL_LITE.isNotBlank()

    fun isOcean(name: String?): Boolean = name?.startsWith("Ocean") == true

    /** 保证两份预设存在；未配置时什么都不做 */
    fun ensure() {
        if (!isConfigured()) return
        // Lolita：纯聊天，人设由服务端注入，不传 system
        ensureOne(LOLITA, persona = "", model = MODEL_LITE, maxTokens = 64, lolita = true)
        // Code：代码补全，标准 OpenAI 结构，不走分条
        ensureOne(CODE, persona = PERSONA_PRO, model = MODEL_PRO, maxTokens = 2048, lolita = false)

        // 默认走 Lolita：没有生效配置，或者还停在 Candy 上时切过来
        val cur = AiProfileStore.active()
        if (cur == null || CandyPresets.isCandy(cur.name)) {
            AiProfileStore.all().firstOrNull { it.name == LOLITA }?.let {
                AiProfileStore.setActive(it.id)
            }
        }
    }

    fun useLite(): AiProfile? {
        ensure()
        val p = AiProfileStore.all().firstOrNull { it.name == LOLITA } ?: return null
        AiProfileStore.setActive(p.id)
        return p
    }

    private fun ensureOne(
        name: String,
        persona: String,
        model: String,
        maxTokens: Int,
        lolita: Boolean
    ) {
        val existing = AiProfileStore.all().firstOrNull { it.name == name }
        val profile = existing ?: AiProfile().apply { this.name = name }
        profile.baseUrl = BASE
        // key 用户填过就用用户的，没填才用内置
        if (profile.apiKey.isBlank()) profile.apiKey = KEY
        profile.model = model
        profile.systemPrompt = persona
        profile.stream = STREAM
        profile.supportsTools = SUPPORTS_TOOLS
        profile.supportsVision = SUPPORTS_VISION
        profile.omitTemperature = !SEND_TEMPERATURE || lolita
        profile.isLolita = lolita
        // Code 模型必须带 language，默认 python，用户可在接口编辑里改
        profile.codeLanguage = if (lolita) "" else "python"
        profile.maxTokens = maxTokens
        profile.iconKey = existing?.iconKey
        AiProfileStore.upsert(profile)
    }
}
