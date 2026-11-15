package com.aibrowser.app.ui

/**
 * 把常见的 LaTeX 公式转成 Unicode 纯文本。
 *
 * 手机端没有 WebView / KaTeX，所以不追求排版引擎级别，只保证**看得懂**：
 * 分式写成 a/b 或 (a)/(b)，根号用 √，上下标能转就转成 ² ₃，转不了就写成 ^(..) _(..)。
 * 希腊字母、积分、求和、关系符号全都映射成正经的数学符号。
 */
object Latex {

    private val GREEK = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε",
        "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ",
        "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν",
        "xi" to "ξ", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ",
        "upsilon" to "υ", "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ",
        "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ",
        "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ",
        "Omega" to "Ω"
    )

    private val SYMBOLS = mapOf(
        "times" to "×", "div" to "÷", "cdot" to "·", "pm" to "±", "mp" to "∓",
        "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠",
        "approx" to "≈", "equiv" to "≡", "sim" to "∼", "propto" to "∝",
        "infty" to "∞", "partial" to "∂", "nabla" to "∇",
        "to" to "→", "rightarrow" to "→", "Rightarrow" to "⇒", "leftarrow" to "←",
        "Leftarrow" to "⇐", "leftrightarrow" to "↔", "Leftrightarrow" to "⇔",
        "in" to "∈", "notin" to "∉", "subset" to "⊂", "supset" to "⊃",
        "subseteq" to "⊆", "supseteq" to "⊇", "cup" to "∪", "cap" to "∩",
        "emptyset" to "∅", "varnothing" to "∅", "forall" to "∀", "exists" to "∃",
        "neg" to "¬", "land" to "∧", "lor" to "∨", "therefore" to "∴", "because" to "∵",
        "sum" to "∑", "prod" to "∏", "int" to "∫", "iint" to "∬", "oint" to "∮",
        "angle" to "∠", "perp" to "⊥", "parallel" to "∥", "degree" to "°", "circ" to "°",
        "ldots" to "…", "cdots" to "⋯", "dots" to "…", "vdots" to "⋮", "ddots" to "⋱",
        "prime" to "′", "hbar" to "ℏ", "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ",
        "aleph" to "ℵ", "star" to "⋆", "ast" to "∗", "bullet" to "•",
        "mid" to "∣", "vert" to "|", "Vert" to "‖"
    )

    /** 这些是「函数名」，原样保留但去掉反斜杠。 */
    private val FUNCS = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan",
        "sinh", "cosh", "tanh", "log", "ln", "lg", "exp", "lim", "max", "min",
        "sup", "inf", "det", "dim", "ker", "deg", "gcd", "Pr", "mod", "bmod"
    )

    private val SUP = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵',
        '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹', '+' to '⁺', '-' to '⁻',
        '=' to '⁼', '(' to '⁽', ')' to '⁾', 'n' to 'ⁿ', 'i' to 'ⁱ'
    )

    private val SUB = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅',
        '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉', '+' to '₊', '-' to '₋',
        '=' to '₌', '(' to '₍', ')' to '₎', 'a' to 'ₐ', 'e' to 'ₑ', 'o' to 'ₒ',
        'x' to 'ₓ', 'h' to 'ₕ', 'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ',
        'p' to 'ₚ', 's' to 'ₛ', 't' to 'ₜ', 'i' to 'ᵢ', 'j' to 'ⱼ'
    )

    fun toUnicode(latex: String): String {
        var s = latex.trim()
        // 去掉环境标记
        s = s.replace(Regex("""\\begin\{[^}]*\}"""), "")
        s = s.replace(Regex("""\\end\{[^}]*\}"""), " ")
        // 矩阵/多行：\\ 转换行，& 转空格
        s = s.replace("\\\\", "\n")
        s = s.replace("&", "  ")
        // \left \right 直接去掉
        s = s.replace(Regex("""\\(left|right)\s*"""), "")
        // \text{..} / \mathrm{..} / \mathbf{..} 等：只留内容
        s = s.replace(Regex("""\\(text|mathrm|mathbf|mathit|operatorname|mbox)\{([^{}]*)\}""")) { it.groupValues[2] }
        // 转义符号
        s = s.replace("\\{", "{").replace("\\}", "}").replace("\\%", "%").replace("\\$", "$")
        s = s.replace("\\_", "_").replace("\\&", "&").replace("\\#", "#")

        // 反复处理分式和根号，支持嵌套
        s = expandFrac(s, depth = 0)
        s = expandSqrt(s)

        // 上下标
        s = expandScript(s, '^')
        s = expandScript(s, '_')

        // 单个命令替换
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1].isLetter()) {
                var j = i + 1
                while (j < s.length && s[j].isLetter()) j++
                val name = s.substring(i + 1, j)
                when {
                    GREEK.containsKey(name) -> sb.append(GREEK[name])
                    SYMBOLS.containsKey(name) -> sb.append(SYMBOLS[name])
                    FUNCS.contains(name) -> sb.append(name)
                    name == "frac" || name == "sqrt" || name == "text" -> sb.append(name)
                    else -> sb.append(name)
                }
                i = j
                // 吃掉命令后紧跟的空格
                if (i < s.length && s[i] == ' ') i++
            } else {
                sb.append(c)
                i++
            }
        }
        var out = sb.toString()
        // 剩下的花括号去掉（分组用）
        out = out.replace(Regex("""\{([^{}]*)\}""")) { it.groupValues[1] }
        out = out.replace("{", "").replace("}", "")
        // 压缩多余空格
        out = out.replace(Regex("[ \\t]+"), " ")
        out = out.replace(Regex("\\n\\s*\\n+"), "\n")
        return out.trim()
    }

    // ------------------------------------------------------------------ 分式

    private fun expandFrac(src: String, depth: Int): String {
        if (depth > 4) return src
        val key = "\\frac"
        if (!src.contains(key)) return src
        val sb = StringBuilder()
        var i = 0
        var changed = false
        while (i < src.length) {
            val idx = src.indexOf(key, i)
            if (idx < 0) {
                sb.append(src, i, src.length)
                break
            }
            sb.append(src, i, idx)
            val numStart = skipSpace(src, idx + key.length)
            val num = readGroup(src, numStart)
            if (num == null) {
                sb.append(key)
                i = idx + key.length
                continue
            }
            val denStart = skipSpace(src, num.end)
            val den = readGroup(src, denStart)
            if (den == null) {
                sb.append(key)
                i = idx + key.length
                continue
            }
            val a = num.text
            val b = den.text
            val simpleA = a.length <= 1 || a.all { it.isLetterOrDigit() }
            val simpleB = b.length <= 1 || b.all { it.isLetterOrDigit() }
            if (simpleA && simpleB) sb.append(a).append("/").append(b)
            else sb.append("(").append(a).append(")/(").append(b).append(")")
            i = den.end
            changed = true
        }
        val out = sb.toString()
        return if (changed) expandFrac(out, depth + 1) else out
    }

    private class Group(val text: String, val end: Int)

    private fun readGroup(src: String, start: Int): Group? {
        if (start >= src.length) return null
        if (src[start] == '{') {
            var depth = 0
            var i = start
            while (i < src.length) {
                when (src[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return Group(src.substring(start + 1, i), i + 1)
                    }
                }
                i++
            }
            return null
        }
        // 单个字符
        return Group(src[start].toString(), start + 1)
    }

    private fun skipSpace(src: String, i: Int): Int {
        var k = i
        while (k < src.length && src[k] == ' ') k++
        return k
    }

    // ------------------------------------------------------------------ 根号

    private fun expandSqrt(src: String): String {
        var s = src
        val key = "\\sqrt"
        var guard = 0
        while (s.contains(key) && guard++ < 20) {
            val idx = s.indexOf(key)
            var p = skipSpace(s, idx + key.length)
            var index = ""
            if (p < s.length && s[p] == '[') {
                val close = s.indexOf(']', p)
                if (close > 0) {
                    index = s.substring(p + 1, close)
                    p = skipSpace(s, close + 1)
                }
            }
            val g = readGroup(s, p) ?: break
            val head = if (index.isBlank()) "√" else superscript(index) + "√"
            val body = if (g.text.length <= 1) g.text else "(" + g.text + ")"
            s = s.substring(0, idx) + head + body + s.substring(g.end)
        }
        return s
    }

    // ------------------------------------------------------------------ 上下标

    private fun expandScript(src: String, mark: Char): String {
        val sb = StringBuilder()
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (c != mark || i + 1 >= src.length || src[i + 1] == mark) {
                sb.append(c)
                i++
                continue
            }
            val g = readGroup(src, skipSpace(src, i + 1))
            if (g == null) {
                sb.append(c)
                i++
                continue
            }
            val text = g.text
            val mapped = if (mark == '^') superscript(text) else subscript(text)
            if (mapped != null) {
                sb.append(mapped)
            } else {
                sb.append(if (mark == '^') "⁽" else "₍")
                sb.append(text)
                sb.append(if (mark == '^') "⁾" else "₎")
            }
            i = g.end
        }
        return sb.toString()
    }

    private fun superscript(text: String): String? {
        val sb = StringBuilder()
        for (ch in text) {
            val m = SUP[ch] ?: return null
            sb.append(m)
        }
        return sb.toString()
    }

    private fun subscript(text: String): String? {
        val sb = StringBuilder()
        for (ch in text) {
            val m = SUB[ch] ?: return null
            sb.append(m)
        }
        return sb.toString()
    }
}
