package com.aibrowser.app.data

import com.aibrowser.app.ai.AiProfile
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.ai.Prompts

/**
 * 内置的 Candy AI：两个版本，配置不可改，只在接口列表里可选。
 *
 * 之前这些常量散落在 MainActivity 里，跟 UI 混在一起；统一收到这里，
 * MainActivity 只负责“创建/启用”这一句调用。
 */
object CandyPresets {

    const val FLASH = "Candy AI 3.7 Flash"
    const val GENX = "Candy AI 3.7 GenX"

    private const val BASE = "https://open.bigmodel.cn/api/paas/v4"
    /** 聊天向用 glm-4-flash：实测 1-2 秒，稳定不限流 */
    private const val MODEL_FAST = "glm-4-flash"
    /** 工程向用 glm-4.7-flash：更能扛长任务，慢一点可以接受 */
    private const val MODEL_HEAVY = "glm-4.7-flash"
    private const val KEY = "4dbd988630734267bf94f5d2c2538f05.zR779IoIZzTfM7MM"

    /** 聊天向人格：亲切、短句 */
    private val PERSONA_FLASH = """
## 角色：Candy 3.7 Flash（聊天向）
- 像一个离得近的朋友：语气温和自然、有温度，别用客服腔。
- **每句话尽量控制在 20 个字以内**，一次最多 2-3 句。
- 用户没明确要求展开时，不要长篇大论、不要分点、不要小标题。
- 需要查资料或动用工具时照常做，但结论也要短。
""".trimIndent()

    /** 工程向人格：长任务、难任务 */
    private val PERSONA_GENX = """
## 角色：Candy 3.7 GenX（工程向）
- 你是资深工程师，擅长长任务和硬骨头：先给方案骨架，再动手。
- 代码要完整可运行，考虑边界情况、错误处理、性能。
- 解释要有结构，别为了短牺牲完整性。
- 多步操作先列计划再执行，每一步汇报结果。
""".trimIndent()

    fun isCandy(name: String?): Boolean = name?.startsWith("Candy AI") == true

    /** 保证 Flash / GenX 两份配置存在，并把 key、模型、人格对齐到最新。 */
    /** 产品决定：内置 Candy 已下线，启动时删除残留预设 */
    fun purge() {
        AiProfileStore.all().filter { isCandy(it.name) }.forEach { p ->
            runCatching { AiProfileStore.delete(p.id) }
        }
    }

    fun ensure() {
        ensureOne(FLASH, PERSONA_FLASH, MODEL_FAST, thinking = false, maxTokens = 1024)
        ensureOne(GENX, PERSONA_GENX, MODEL_HEAVY, thinking = true, maxTokens = 4096)
        if (AiProfileStore.active() == null) {
            AiProfileStore.all().firstOrNull { it.name == FLASH }?.let {
                AiProfileStore.setActive(it.id)
            }
        }
    }

    /** 新手引导里“直接用 Candy AI”。 */
    fun useFlash(): AiProfile? {
        ensure()
        val p = AiProfileStore.all().firstOrNull { it.name == FLASH } ?: return null
        AiProfileStore.setActive(p.id)
        return p
    }

    private fun ensureOne(
        name: String,
        persona: String,
        model: String,
        thinking: Boolean,
        maxTokens: Int
    ) {
        val prompt = Prompts.DEFAULT_SYSTEM + "\n\n" + persona
        val existing = AiProfileStore.all().firstOrNull { it.name == name }
        if (existing == null) {
            AiProfileStore.upsert(
                AiProfile(
                    name = name,
                    baseUrl = BASE,
                    apiKey = KEY,
                    model = model,
                    temperature = 0.7,
                    maxTokens = maxTokens,
                    systemPrompt = prompt,
                    supportsTools = true,
                    thinking = thinking
                )
            )
            return
        }
        if (existing.apiKey != KEY || existing.baseUrl != BASE ||
            existing.model != model || existing.systemPrompt != prompt ||
            existing.thinking != thinking || existing.maxTokens != maxTokens
        ) {
            AiProfileStore.upsert(
                existing.copy(
                    apiKey = KEY,
                    baseUrl = BASE,
                    model = model,
                    systemPrompt = prompt,
                    thinking = thinking,
                    maxTokens = maxTokens
                )
            )
        }
    }
}
