package com.aibrowser.app.data

/**
 * 统一输入的「这一句到底该干嘛」判断。
 *
 * 地址栏、起始页、AI 面板共用同一套规则，保证三处手感一致：
 *   像网址  -> 交给 AI，由 AI 去打开（不再直接跳转）
 *   像问题  -> 交给 AI
 *   其余    -> 网页搜索
 *
 * 注意：只有「用户手打进来的内容」走这套规则。
 * 点书签/常用网站/历史、或从别的 App 分享过来的链接，仍然是直接打开。
 */
object InputRouter {

    enum class Route { URL, AI, SEARCH }

    private val CN_QUESTION_MARKERS = listOf(
        "怎么", "如何", "为什么", "为何", "什么是", "是什么", "哪些", "哪个", "多少",
        "能不能", "可不可以", "是否", "帮我", "请帮", "给我", "解释", "翻译", "总结",
        "对比", "区别", "推荐", "介绍一下", "教我", "写一", "生成一", "整理", "分析"
    )

    private val EN_QUESTION_MARKERS = listOf(
        "how ", "why ", "what ", "who ", "when ", "where ", "which ",
        "explain", "translate", "summarize", "summarise", "help me",
        "can you", "could you", "tell me", "difference between"
    )

    /** 是否像一个可以直接打开的网址。 */
    fun isUrlLike(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty() || t.contains(' ')) return false
        val lower = t.lowercase()
        for (scheme in listOf(
            "http://", "https://", "file://", "content://", "about:",
            "data:", "blob:", "ftp://", "ws://", "wss:", "javascript:"
        )) {
            if (lower.startsWith(scheme)) return true
        }
        if (Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?(/.*)?$").matches(t)) return true
        return looksLikeHost(t)
    }

    private fun looksLikeHost(input: String): Boolean {
        val hostPart = input.substringBefore('/').substringBefore('?').substringBefore('#')
        if (hostPart.isEmpty() || hostPart.endsWith('.')) return false
        val tld = hostPart.substringAfterLast('.', "")
        if (tld.length < 2 || !tld.all { it.isLetter() }) return false
        val name = hostPart.substringBeforeLast('.', "")
        return name.isNotEmpty() && !name.startsWith('.') && !name.endsWith('.')
    }

    /** 是否像一句"要 AI 干活"的话，而不是搜索关键词。 */
    fun looksLikeQuestion(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return false
        if (t.contains('?') || t.contains('？')) return true

        for (m in CN_QUESTION_MARKERS) if (t.contains(m)) return true

        val lower = t.lowercase()
        for (m in EN_QUESTION_MARKERS) if (lower.contains(m)) return true

        // 没有明显关键词，但句子够长，通常也是在"说话"而不是"搜索"
        val cjkCount = t.count { it.code in 0x4E00..0x9FFF }
        if (cjkCount >= 12) return true
        if (t.length >= 42) return true

        return false
    }

    fun route(raw: String): Route {
        val t = raw.trim()
        if (t.isEmpty()) return Route.AI
        if (isUrlLike(t)) return Route.URL
        return if (looksLikeQuestion(t)) Route.AI else Route.SEARCH
    }

    /** 补全协议前缀。 */
    fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        val lower = t.lowercase()
        for (scheme in listOf("http://", "https://", "file://", "content://", "about:", "data:", "blob:")) {
            if (lower.startsWith(scheme)) return t
        }
        return "https://$t"
    }

    /**
     * 把用户敲进来的东西转成发给 AI 的一句话。
     * 网址会包一层明确的指令，保证模型是"去打开"而不是对着网址聊天。
     */
    fun toAgentMessage(raw: String): String {
        val t = raw.trim()
        if (!isUrlLike(t)) return t
        return "打开这个网址：${normalizeUrl(t)}"
    }
}
