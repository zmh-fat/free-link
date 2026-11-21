package com.aibrowser.app.data

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable

/**
 * 模型品牌识别。
 *
 * 不用各家官方 Logo —— 一是商标风险，二是要画一堆矢量图。
 * 这里用「品牌色圆角徽章 + 字母标」，任何新模型都能自动落到某个品牌或通用样式，
 * 不会出现「图标是空白」的情况。
 */
data class AiBrand(
    val key: String,
    val name: String,
    val mark: String,
    val color: Int
)

object AiBrands {

    private val ZHIPU = AiBrand("zhipu", "智谱 GLM", "GLM", 0xFF3B5BDB.toInt())
    private val OPENAI = AiBrand("openai", "OpenAI", "AI", 0xFF10A37F.toInt())
    private val ANTHROPIC = AiBrand("anthropic", "Claude", "C", 0xFFD97757.toInt())
    private val GOOGLE = AiBrand("google", "Gemini", "G", 0xFF4285F4.toInt())
    private val DEEPSEEK = AiBrand("deepseek", "DeepSeek", "DS", 0xFF4D6BFE.toInt())
    private val QWEN = AiBrand("qwen", "通义千问", "QW", 0xFF615CED.toInt())
    private val MOONSHOT = AiBrand("moonshot", "Kimi", "K", 0xFF1F1F1F.toInt())
    private val XAI = AiBrand("xai", "Grok", "X", 0xFF111111.toInt())
    private val MISTRAL = AiBrand("mistral", "Mistral", "M", 0xFFFF7000.toInt())
    private val META = AiBrand("meta", "Llama", "L", 0xFF0866FF.toInt())
    private val LOCAL = AiBrand("local", "本地模型", "⌂", 0xFF5F6368.toInt())
    private val OTHER = AiBrand("other", "AI", "AI", 0xFF4A6CFF.toInt())

    val all: List<AiBrand> = listOf(
        OPENAI, ANTHROPIC, GOOGLE, DEEPSEEK, ZHIPU, QWEN,
        MOONSHOT, XAI, MISTRAL, META, LOCAL, OTHER
    )

    /** 按模型名 + Base URL 猜品牌。先看模型名，再看域名。 */
    fun of(model: String?, baseUrl: String? = null): AiBrand {
        val m = (model ?: "").lowercase()
        val u = (baseUrl ?: "").lowercase()

        fun has(vararg keys: String) = keys.any { m.contains(it) || u.contains(it) }

        return when {
            has("deepseek") -> DEEPSEEK
            has("glm", "chatglm", "bigmodel", "zhipu", "z.ai") -> ZHIPU
            has("qwen", "tongyi", "dashscope") -> QWEN
            has("moonshot", "kimi") -> MOONSHOT
            has("grok", "x.ai", "xai") -> XAI
            has("mistral") -> MISTRAL
            has("llama", "meta-llama") -> META
            has("claude", "anthropic") -> ANTHROPIC
            has("gemini", "palm", "generativelanguage") -> GOOGLE
            has("gpt", "openai", "o1", "o3", "o4", "davinci") -> OPENAI
            has("ollama", "localhost", "127.0.0.1", "lmstudio", "vllm") -> LOCAL
            else -> OTHER
        }
    }

    fun forModel(model: String?): AiBrand = of(model, null)

    /** 圆形/圆角徽章。 */
    fun badge(brand: AiBrand, sizePx: Int, cornerPx: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerPx.toFloat()
            setColor(brand.color)
            setSize(sizePx, sizePx)
        }

    /** 给徽章挑个可读的前景色：亮底用深字。 */
    fun argbOn(brand: AiBrand): Int {
        val r = Color.red(brand.color)
        val g = Color.green(brand.color)
        val b = Color.blue(brand.color)
        val luma = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
        return if (luma > 0.68) Color.BLACK else Color.WHITE
    }
}
