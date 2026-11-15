package com.aibrowser.app.ui

/**
 * 从回复里把**代码块**拆出来。
 *
 * 规矩：
 *  - HTML / SVG（能渲染的）→ 进预览窗
 *  - 明确是某种语言的代码 → 进代码查看窗
 *  - 没标语言、也不像代码的普通文本块 → 留在正文里当等宽文本显示，**不占用代码查看器**
 */
data class CodeArtifact(val lang: String, val code: String) {

    val isRenderable: Boolean
        get() {
            val l = lang.lowercase()
            if (l in setOf("html", "htm", "xhtml", "svg")) return true
            val head = code.trimStart().take(80).lowercase()
            return head.startsWith("<!doctype") || head.startsWith("<html") || head.startsWith("<svg")
        }

    val isCode: Boolean
        get() = lang.lowercase() in CODE_LANGS

    fun label(): String = when {
        lang.lowercase() == "svg" -> "图表 / 图形"
        isRenderable -> "生成的内容"
        else -> lang + " 代码"
    }

    fun action(): String = if (isRenderable) "▶ 预览" else "〈/〉 查看"

    companion object {
        val CODE_LANGS = setOf(
            "kotlin", "kt", "kts", "java", "python", "py", "js", "javascript", "ts",
            "typescript", "jsx", "tsx", "sh", "bash", "shell", "zsh", "ps1", "powershell",
            "json", "jsonc", "xml", "yaml", "yml", "toml", "ini", "properties",
            "html", "htm", "xhtml", "svg", "css", "scss", "less",
            "sql", "c", "h", "cpp", "c++", "cc", "cs", "csharp", "go", "golang",
            "rust", "rs", "php", "ruby", "rb", "swift", "dart", "lua", "perl", "pl",
            "r", "matlab", "gradle", "groovy", "makefile", "dockerfile", "cmake"
        )
    }
}

object Artifacts {

    private val fence = Regex("```([A-Za-z0-9_+.#-]*)[ \\t]*\\n([\\s\\S]*?)```")

    /**
     * 一次性拆开：返回「去掉代码块后的正文」和「需要开窗的条目」。
     * 普通文本块原样留在正文里。
     */
    fun split(text: String): Pair<String, List<CodeArtifact>> {
        if (text.isBlank() || !text.contains("```")) return text to emptyList()
        val arts = ArrayList<CodeArtifact>()
        val sb = StringBuilder()
        var last = 0
        for (m in fence.findAll(text)) {
            val a = CodeArtifact(
                m.groupValues[1].trim().lowercase(),
                m.groupValues[2].trim()
            )
            val keep = a.code.isNotBlank() && (a.isRenderable || a.isCode)
            if (!keep) continue
            sb.append(text, last, m.range.first)
            last = m.range.last + 1
            arts.add(a)
        }
        if (arts.isEmpty()) return text to emptyList()
        sb.append(text, last, text.length)
        val shown = sb.toString().replace(Regex("\\n{3,}"), "\n\n").trim()
        return shown to arts
    }
}
