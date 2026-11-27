package com.aibrowser.app.ai

import com.aibrowser.app.data.UserProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 把一段对话浓缩成「用户画像」条目。
 *
 * 走的是当前生效的接口，一次性、非流式、低温度。
 * 输出要求给得很死：最多 5 条、每条不超过 20 字、只写稳定特征；
 * 模型如果觉得没什么可记的，就输出「无」。
 */
object ProfileDistiller {

    private val SYSTEM = """
你是一个「用户画像整理器」。你会读到一段用户与 AI 的对话，任务是提炼关于**用户本人**的稳定特征。

只写这几类（有才写）：
- 性格与沟通偏好（喜欢简短还是详细、爱不爱被反问、语气偏好）
- 工作或学习领域、常做的任务类型
- 表达习惯（常用中文/英文、爱用口语、专业术语多）
- 明确的长期偏好（比如固定要 Markdown、讨厌客套话）

绝对不要写：
- 一次性信息（今天几号、这次要改哪个文件、临时的数字和链接）
- 敏感属性（种族、宗教、健康、性取向、政治倾向），也不要猜测年龄性别
- 对用户评价性的判断（比如「他很急躁」）

输出格式：每行一条，以「- 」开头，每条不超过 20 个汉字，最多 5 条。
如果这段对话里没有任何值得长期记住的信息，只输出：无
""".trimIndent()

    /**
     * @return 提炼出的条目；没有内容时返回空列表
     */
    suspend fun distill(transcript: String): List<String> = withContext(Dispatchers.IO) {
        // 优先用内置 Candy 做浓缩，省用户自己接口的额度
        val profile = AiProfileStore.all().firstOrNull { it.name.startsWith("Candy AI") }
            ?: AiProfileStore.active()
            ?: return@withContext emptyList()
        if (transcript.length < 120) return@withContext emptyList()

        val client = OpenAiClient(profile)
        val result = client.chat(
            messages = listOf(
                ApiMessage(role = "system", content = SYSTEM),
                ApiMessage(role = "user", content = transcript.take(12000))
            ),
            toolSchemas = null
        )
        parse(result.content)
    }

    private fun parse(raw: String): List<String> {
        val text = raw.trim()
        if (text.isEmpty() || text == "无" || text.startsWith("无")) return emptyList()
        return text.split('\n')
            .map { it.trim() }
            .filter { it.startsWith("-") || it.startsWith("•") || it.startsWith("*") }
            .map { it.removePrefix("-").removePrefix("•").removePrefix("*").trim() }
            .filter { it.isNotEmpty() && it.length <= 60 }
            .distinct()
            .take(5)
    }

    /** 用历史记录拼出可读的对话文本，供浓缩使用。 */
    fun transcriptOf(items: List<ChatItem>): String {
        val sb = StringBuilder()
        items.forEach { item ->
            when (item) {
                is ChatItem.User ->
                    sb.append("用户：").append(item.text).append('\n')
                is ChatItem.Assistant -> {
                    if (!item.thinking && item.text.isNotBlank()) {
                        val who = if (item.author.isBlank()) "AI" else item.author
                        sb.append(who).append("：").append(item.text.take(800)).append('\n')
                    }
                }
                else -> Unit
            }
        }
        return sb.toString().trim()
    }
}
