package com.aibrowser.app.tools

import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 联网工具。
 *
 * 手机端已经没有浏览器了，所以 AI 读网页靠这里：
 *   - net_fetch：抓一个网址，把 HTML 洗成纯文本
 *   - net_search：用搜索引擎查一下，返回若干条标题 + 链接 + 摘要
 */
class NetTools(private val host: ToolHost) {

    private val ua =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0 Mobile Safari/537.36"

    fun create(): List<AiTool> = listOf(fetchTool(), searchTool())

    // ------------------------------------------------------------------ 工具

    private fun fetchTool() = AiTool(
        name = "net_fetch",
        description = "打开一个网址并把网页正文取回来（已去掉 HTML 标签）。看新闻、查资料、读某个页面时用它。",
        parameters = P.obj(
            mapOf(
                "url" to P.str("完整网址，例如 https://example.com"),
                "max_chars" to P.int("最多返回多少字，默认 6000", 6000, 500, 20000)
            ),
            listOf("url")
        ),
        summarize = { Args.str(it, "url") ?: "" },
        executor = { args ->
            val url = Args.str(args, "url") ?: return@AiTool "缺少 url"
            val max = Args.int(args, "max_chars", 6000)
            withContext(Dispatchers.IO) {
                runCatching {
                    val html = httpGet(url)
                    val text = stripHtml(html)
                    if (text.isBlank()) "这个页面没有抓到正文（可能是脚本渲染的）。"
                    else text.take(max) + if (text.length > max) "\n\n…（已截断）" else ""
                }.getOrElse { "抓取失败：${it.message}" }
            }
        }
    )

    private fun searchTool() = AiTool(
        name = "net_search",
        description = "用搜索引擎查一条，返回结果标题、链接和摘要。需要最新信息（新闻、价格、天气、比分、版本）时先搜再读。",
        parameters = P.obj(
            mapOf("query" to P.str("搜索词")),
            listOf("query")
        ),
        summarize = { Args.str(it, "query") ?: "" },
        executor = { args ->
            val q = Args.str(args, "query") ?: return@AiTool "缺少 query"
            withContext(Dispatchers.IO) {
                runCatching { search(q) }.getOrElse { "搜索失败：${it.message}" }
            }
        }
    )

    // ------------------------------------------------------------------ 实现

    private fun search(query: String): String {
        val q = URLEncoder.encode(query, "UTF-8")
        val engines = listOf(
            "https://lite.duckduckgo.com/lite/?q=$q",
            "https://www.bing.com/search?q=$q&setlang=zh-CN"
        )
        for (engine in engines) {
            val html = runCatching { httpGet(engine) }.getOrNull() ?: continue
            val hits = if (engine.contains("duckduckgo")) parseDdg(html) else parseBing(html)
            if (hits.isNotEmpty()) {
                return buildString {
                    append("搜索「").append(query).append("」的结果：\n")
                    hits.take(8).forEachIndexed { i, h ->
                        append("\n").append(i + 1).append(". ").append(h.title).append("\n")
                        append("   ").append(h.url).append("\n")
                        if (h.snippet.isNotBlank()) append("   ").append(h.snippet).append("\n")
                    }
                }
            }
        }
        return "没搜到结果（网络不通或搜索引擎改版了）。可以先直接回答，并说明信息可能不是最新的。"
    }

    private data class Hit(val title: String, val url: String, val snippet: String)

    private fun parseDdg(html: String): List<Hit> {
        val out = ArrayList<Hit>()
        // lite 版：结果链接在 <a rel="nofollow" href="...">标题</a>
        val linkRe = Regex(
            """<a[^>]+href="(https?://[^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRe = Regex("""class="result-snippet"[^>]*>(.*?)</td>""", RegexOption.DOT_MATCHES_ALL)
        val snippets = snippetRe.findAll(html).map { clean(it.groupValues[1]) }.toList()
        var i = 0
        for (m in linkRe.findAll(html)) {
            val url = m.groupValues[1]
            val title = clean(m.groupValues[2])
            if (title.length < 2 || url.contains("duckduckgo.com")) continue
            out.add(Hit(title, url, snippets.getOrElse(i) { "" }))
            i++
            if (out.size >= 8) break
        }
        return out
    }

    private fun parseBing(html: String): List<Hit> {
        val out = ArrayList<Hit>()
        val blockRe = Regex("""<li class="b_algo".*?</li>""", RegexOption.DOT_MATCHES_ALL)
        val linkRe = Regex("""<a[^>]+href="(https?://[^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val pRe = Regex("""<p[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        for (block in blockRe.findAll(html)) {
            val b = block.value
            val link = linkRe.find(b) ?: continue
            val url = link.groupValues[1]
            if (url.contains("bing.com") || url.contains("microsoft.com")) continue
            out.add(
                Hit(
                    clean(link.groupValues[2]),
                    url,
                    clean(pRe.find(b)?.groupValues?.get(1) ?: "")
                )
            )
            if (out.size >= 8) break
        }
        return out
    }

    private fun httpGet(rawUrl: String): String {
        var url = rawUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", ua)
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
            setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.readBytes() ?: ByteArray(0)
            val charset = conn.contentType
                ?.substringAfter("charset=", "")
                ?.substringBefore(";")
                ?.trim()
                ?.takeIf { it.isNotEmpty() } ?: "UTF-8"
            runCatching { String(bytes, charset(charset)) }
                .getOrElse { String(bytes, Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }

    private fun charset(name: String): java.nio.charset.Charset =
        runCatching { java.nio.charset.Charset.forName(name) }
            .getOrDefault(Charsets.UTF_8)

    private fun clean(html: String): String =
        html.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun stripHtml(html: String): String {
        var s = html
        // 去掉脚本、样式、注释
        s = s.replace(Regex("(?is)<script.*?</script>"), " ")
        s = s.replace(Regex("(?is)<style.*?</style>"), " ")
        s = s.replace(Regex("(?is)<!--.*?-->"), " ")
        // 块级标签转换行
        s = s.replace(Regex("(?i)<(br|/p|/div|/li|/h[1-6]|/tr)[^>]*>"), "\n")
        s = s.replace(Regex("<[^>]+>"), " ")
        s = s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        // 折叠空白
        s = s.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        s = s.replace(Regex("\\n\\s*\\n+"), "\n\n")
        return s.trim()
    }
}
