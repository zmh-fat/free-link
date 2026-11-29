package com.aibrowser.app.data

import com.aibrowser.app.ai.AiProfile
import com.aibrowser.app.ai.AiProfileStore

/**
 * 内置的 Ocean AI。
 *
 * v0.3 起是**一个接口、两个模型**：
 *   lolita-latest  → 拟人对话（分条协议，前端不发 system）
 *   code-latest    → 代码补全（标准 OpenAI 结构，必须带 language）
 *
 * 所以这里只建**一份**接口配置，模型列表里挂两个模型，
 * 用户在模型选择器里切换即可 —— 不需要两个独立接口。
 */
object OceanPresets {

    const val NAME = "Ocean AI"

    private const val BASE =
        "https://uu950717-ibqmgzri3orlwbfoaedywyigiliz8ozb-984d-84ff8bef.bjb1.seetacloud.com:8443/v1"

    /** 联调期服务端不校验，正式 key 由训练师签发后覆盖 */
    private const val KEY = "dev_mock"

    const val MODEL_LOLITA = "lolita-latest"
    const val MODEL_CODE = "code-latest"

    /** 走不走拟人分条协议 */
    fun isLolitaModel(model: String?): Boolean = model?.startsWith("lolita") == true

    /** 是不是代码模型（需要 language 字段） */
    fun isCodeModel(model: String?): Boolean = model?.startsWith("code") == true

    private val PERSONA_CODE = """
## 角色：Ocean Code（工程向）
- 你是资深工程师：先给方案骨架，再给完整可运行的代码。
- 代码要考虑边界情况、错误处理。
- 解释要有结构，别为了简短牺牲完整性。
- 多步操作先列计划再执行，每一步汇报结果。
""".trimIndent()

    fun isOcean(name: String?): Boolean = name?.startsWith("Ocean") == true

    /**
     * 保证「一份 Ocean 接口」存在，并把历史遗留的多份预设合并进来
     * （v0.2 建过 Ocean Lolita / Ocean Code，都会并到 Ocean AI）。
     */
    fun ensure() {
        // 1) 清掉旧的多份预设
        val stale = AiProfileStore.all().filter { isOcean(it.name) && it.name != NAME }
        if (stale.isNotEmpty()) {
            val activeNow = AiProfileStore.active()
            val activeWasStale = activeNow != null && stale.any { it.id == activeNow.id }
            stale.forEach { p -> runCatching { AiProfileStore.delete(p.id) } }
            if (activeWasStale) {
                val target = AiProfileStore.all().firstOrNull { it.name == NAME }
                if (target != null) AiProfileStore.setActive(target.id)
            }
        }

        // 2) 建或更新唯一那份
        val existing = AiProfileStore.all().firstOrNull { it.name == NAME }
        val profile = existing ?: AiProfile().apply { name = NAME }

        profile.baseUrl = BASE
        if (profile.apiKey.isBlank()) profile.apiKey = KEY
        profile.models = listOf(MODEL_LOLITA, MODEL_CODE)
        if (profile.model.isBlank() || profile.models?.contains(profile.model) != true) {
            profile.model = MODEL_LOLITA
        }
        // 两个模型都不吃工具循环
        profile.supportsTools = false
        profile.supportsVision = false
        profile.stream = true
        profile.omitTemperature = true
        profile.codeLanguage = "python"
        profile.maxTokens = 2048
        profile.personaId = "haiyumeng"
        // 分条与否由当前 model 决定
        profile.isLolita = isLolitaModel(profile.model)
        profile.systemPrompt = if (isCodeModel(profile.model)) PERSONA_CODE else ""

        AiProfileStore.upsert(profile)

        // 3) 默认通道
        val cur = AiProfileStore.active()
        if (cur == null || CandyPresets.isCandy(cur.name)) {
            AiProfileStore.all().firstOrNull { it.name == NAME }?.let {
                AiProfileStore.setActive(it.id)
            }
        }
    }

    /** 切模型时同步派生字段（isLolita / systemPrompt） */
    fun applyModel(profile: AiProfile, model: String): AiProfile = profile.copy(
        model = model,
        isLolita = isLolitaModel(model),
        systemPrompt = if (isCodeModel(model)) PERSONA_CODE else ""
    )
}
