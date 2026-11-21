package com.aibrowser.app.data

/**
 * 主流 AI 服务的默认接入参数。
 *
 * 用户只需要粘一个 Key —— 地址和模型名都填好了。全部是 OpenAI 兼容协议，
 * 所以共用同一套客户端实现。
 */
data class ApiPreset(
    val brand: String,
    val label: String,
    val baseUrl: String,
    val model: String,
    val note: String
)

object ApiPresets {

    val all: List<ApiPreset> = listOf(
        ApiPreset("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", "便宜、中文强"),
        ApiPreset("openai", "OpenAI / ChatGPT", "https://api.openai.com/v1", "gpt-4o-mini", "通用"),
        ApiPreset("anthropic", "Claude", "https://api.anthropic.com/v1", "claude-sonnet-4", "长文强，需中转"),
        ApiPreset("google", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash", "快"),
        ApiPreset("zhipu", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash", "国内直连，免费用量"),
        ApiPreset("qwen", "通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", "国内直连"),
        ApiPreset("moonshot", "Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k", "国内直连"),
        ApiPreset("xai", "Grok", "https://api.x.ai/v1", "grok-2-latest", "需海外网络"),
        ApiPreset("mistral", "Mistral", "https://api.mistral.ai/v1", "mistral-large-latest", "欧洲"),
        ApiPreset("meta", "Meta Llama", "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct", "走 Together"),
        ApiPreset("local", "本地 Ollama", "http://127.0.0.1:11434/v1", "llama3.2", "本机跑，无需 Key")
    )

    fun byBrand(key: String): ApiPreset? = all.firstOrNull { it.brand == key }
}
