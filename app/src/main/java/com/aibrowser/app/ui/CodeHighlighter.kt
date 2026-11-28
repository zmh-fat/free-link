package com.aibrowser.app.ui

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import java.util.Locale

/**
 * 极简语法高亮。
 *
 * 不引第三方库：一次正则扫描分出「注释 / 字符串 / 数字 / 标识符」四类，
 * 标识符再按各语言的关键字表上色。够用、够快，也不会有几千行代码卡死。
 *
 * 支持：Kotlin/Java、Python、JS/TS、C/C++、C#、Go、Rust、Swift、PHP、Ruby、
 *       HTML/XML、CSS、JSON、YAML、SQL、Shell、Markdown、纯文本
 */
object CodeHighlighter {

    // 深色主题配色
    private const val C_KEYWORD = 0xFFCF8EF4.toInt()
    private const val C_STRING = 0xFF9ECE6A.toInt()
    private const val C_COMMENT = 0xFF6B7280.toInt()
    private const val C_NUMBER = 0xFFE0AF68.toInt()
    private const val C_TYPE = 0xFF7AA2F7.toInt()
    private const val C_TAG = 0xFF7DCFFF.toInt()
    private const val C_PLAIN = 0xFFD4D4D4.toInt()

    private val COMMON = """
        if else for while do return break continue switch case default
        try catch finally throw throws new class interface enum extends implements
        import package public private protected static final void int long double float
        boolean char byte short var val fun const let null true false this super
        in is as typeof instanceof async await yield
    """.trim().split(Regex("\\s+")).toSet()

    private val KEYWORDS: Map<String, Set<String>> = mapOf(
        "kotlin" to (COMMON + """
            object when data sealed override open internal lateinit companion
            suspend inline reified by where init get set lateinit required val var
            String Int Boolean Double Float Long Unit Any Nothing List Map Set
        """.trim().split(Regex("\\s+"))).toSet(),
        "python" to (COMMON + """
            def elif lambda None True False and or not pass raise with global nonlocal
            assert del yield from print self cls import as
        """.trim().split(Regex("\\s+"))).toSet(),
        "javascript" to (COMMON + """
            function const let var of from export default undefined NaN
            console window document require module
        """.trim().split(Regex("\\s+"))).toSet(),
        "c" to (COMMON + """
            struct union typedef sizeof unsigned signed volatile extern register
            goto include define ifdef ifndef endif pragma
        """.trim().split(Regex("\\s+"))).toSet(),
        "go" to (COMMON + """
            func package import defer go chan select map struct type range nil
            uint8 uint16 uint32 uint64 int8 int16 int32 int64 error
        """.trim().split(Regex("\\s+"))).toSet(),
        "rust" to (COMMON + """
            fn let mut impl trait struct enum match loop use mod pub crate
            Some None Ok Err Self self
        """.trim().split(Regex("\\s+"))).toSet(),
        "swift" to (COMMON + """
            func let var guard defer protocol extension struct enum case
            optional init deinit self Self
        """.trim().split(Regex("\\s+"))).toSet(),
        "php" to (COMMON + """
            function echo isset unset foreach as use namespace require include
            $this -> new
        """.trim().split(Regex("\\s+"))).toSet(),
        "ruby" to (COMMON + """
            def end module require include attr_accessor nil puts
        """.trim().split(Regex("\\s+"))).toSet(),
        "sql" to """
            select from where insert into values update set delete create table
            drop alter add index join left right inner outer on group by order having
            limit offset distinct as and or not null primary key foreign references
            begin commit rollback
        """.trim().split(Regex("\\s+")).toSet()
    )

    private val TYPE_WORDS = """
        String Int Long Double Float Boolean Char Byte List Map Set Array
        ArrayList HashMap Vector Text View Activity Fragment Intent Bundle
        JSONObject JSONArray
    """.trim().split(Regex("\\s+")).toSet()

    // ------------------------------------------------------------------ 语言识别

    fun languageOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "kt", "kts" -> "kotlin"
            "java" -> "kotlin"
            "py", "pyw" -> "python"
            "js", "jsx", "mjs", "cjs", "ts", "tsx", "vue" -> "javascript"
            "c", "h", "cpp", "cc", "cxx", "hpp", "m", "mm" -> "c"
            "cs" -> "c"
            "go" -> "go"
            "rs" -> "rust"
            "swift" -> "swift"
            "php" -> "php"
            "rb" -> "ruby"
            "sql" -> "sql"
            "html", "htm", "xml", "svg", "gradle", "kts.xml" -> "markup"
            "css", "scss", "less" -> "css"
            "json" -> "json"
            "yml", "yaml", "toml", "ini", "conf", "properties" -> "yaml"
            "sh", "bash", "zsh", "ps1", "bat", "cmd" -> "shell"
            "md", "markdown" -> "markdown"
            "txt", "log", "csv" -> "plain"
            else -> "plain"
        }
    }

    fun displayName(name: String): String {
        val lang = languageOf(name)
        return name.substringAfterLast('.', "").uppercase(Locale.US).ifBlank { lang.uppercase(Locale.US) }
    }

    fun isText(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in setOf(
            "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "c", "h", "cpp", "hpp",
            "cs", "go", "rs", "swift", "php", "rb", "sql", "html", "htm", "xml", "svg",
            "css", "scss", "json", "yml", "yaml", "toml", "ini", "conf", "properties",
            "sh", "bash", "zsh", "ps1", "bat", "cmd", "md", "markdown", "txt", "log",
            "csv", "gradle", "pro", "gitignore", "env", "lock", ""
        )
    }

    // ------------------------------------------------------------------ 高亮

    fun highlight(code: String, lang: String): CharSequence {
        val sb = SpannableStringBuilder(code)
        val kws = KEYWORDS[lang] ?: KEYWORDS["kotlin"]!!

        // 词法扫描：注释、字符串、数字、标识符，按出现顺序推进，避免互相覆盖
        val re = Regex(
            """(//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/|<!--[\s\S]*?-->)|("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`[^`]*`)|\b(0[xX][0-9a-fA-F]+|\d+\.?\d*[fFlLdD]?)\b|([A-Za-z_][A-Za-z0-9_]*)"""
        )

        fun paint(start: Int, end: Int, color: Int) {
            if (start < 0 || end > sb.length || start >= end) return
            sb.setSpan(
                ForegroundColorSpan(color), start, end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }

        for (m in re.findAll(code)) {
            val g = m.groups
            val (start, end) = m.range.first to m.range.last + 1
            when {
                g[1] != null -> paint(start, end, C_COMMENT)
                g[2] != null -> paint(start, end, C_STRING)
                g[3] != null -> paint(start, end, C_NUMBER)
                g[4] != null -> {
                    val word = m.value
                    when {
                        lang == "markup" -> paint(start, end, C_TAG)
                        kws.contains(word) -> paint(start, end, C_KEYWORD)
                        TYPE_WORDS.contains(word) -> paint(start, end, C_TYPE)
                        word.first().isUpperCase() -> paint(start, end, C_TYPE)
                    }
                }
            }
        }
        return sb
    }

    fun colorOfPlain(): Int = C_PLAIN
}
