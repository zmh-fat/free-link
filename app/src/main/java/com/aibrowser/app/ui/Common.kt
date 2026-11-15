package com.aibrowser.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Layout
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.widget.Toast
import android.content.res.ColorStateList
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ------------------------------------------------------------------ 通用小工具

fun Context.toast(message: String) {
    if (message.isBlank()) return
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

fun Context.longToast(message: String) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}

fun Context.copyText(label: String, text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    toast("已复制")
}

fun Context.shareText(text: String, title: String = "分享") {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { startActivity(Intent.createChooser(intent, title)) }
}

fun Context.openExternally(url: String) {
    runCatching {
        startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure { toast("没有应用能打开这个链接") }
}

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

private val timeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

fun formatTime(ts: Long): String = timeFormat.format(Date(ts))

// ------------------------------------------------------------------ 主题色

/** 取当前主题的主色（会跟着「配色方案」变）。 */
fun Context.brandColor(): Int {
    val ta = obtainStyledAttributes(intArrayOf(com.aibrowser.app.R.attr.brandColor))
    val c = ta.getColor(0, ContextCompat.getColor(this, com.aibrowser.app.R.color.brand_primary))
    ta.recycle()
    return c
}

fun Context.brandColorState(): ColorStateList = ColorStateList.valueOf(brandColor())

// ------------------------------------------------------------------ 轻量 Markdown

/**
 * 手机端的富文本渲染。支持：
 *   **粗体**、`行内代码`、[文字](链接)、# 标题、- 列表
 *   ``` 代码块 ```（等宽 + 底色）
 *   $行内公式$、$$块级公式$$、\\(..\\)、\\[..\\]（转成 Unicode 数学符号）
 *   | 表格 |（等宽对齐）
 */
object Markdown {

    fun render(src: String, @ColorInt linkColor: Int, @ColorInt codeColor: Int): CharSequence {
        val sb = SpannableStringBuilder()
        var i = 0
        val n = src.length

        while (i < n) {
            // 1) 代码块
            if (src.startsWith("```", i) && atLineStart(src, i)) {
                val firstLineEnd = src.indexOf('\n', i)
                if (firstLineEnd > 0) {
                    val close = src.indexOf("```", firstLineEnd)
                    if (close > 0) {
                        appendCode(sb, src.substring(firstLineEnd + 1, close), codeColor)
                        i = close + 3
                        if (i < n && src[i] == '\n') i++
                        continue
                    }
                }
            }

            // 2) 块级公式
            if ((src.startsWith("$$", i) || src.startsWith("\\[", i)) && atLineStart(src, i)) {
                val open = if (src.startsWith("$$", i)) "$$" else "\\["
                val closeTok = if (open == "$$") "$$" else "\\]"
                val close = src.indexOf(closeTok, i + open.length)
                if (close > 0) {
                    appendMath(sb, src.substring(i + open.length, close), display = true)
                    i = close + closeTok.length
                    if (i < n && src[i] == '\n') i++
                    continue
                }
            }

            // 3) 表格
            if (src[i] == '|' && atLineStart(src, i)) {
                val end = tableEnd(src, i)
                if (end > i) {
                    appendTable(sb, src.substring(i, end), codeColor)
                    i = end
                    continue
                }
            }

            // 4) 普通文本
            val next = nextSpecial(src, i)
            appendInline(sb, src.substring(i, next), linkColor, codeColor)
            i = next
        }
        return sb
    }

    private fun atLineStart(src: String, i: Int): Boolean = i == 0 || src[i - 1] == '\n'

    private fun nextSpecial(src: String, from: Int): Int {
        var i = from
        while (i < src.length) {
            if (src[i] == '\n' && i + 1 < src.length) {
                val j = i + 1
                if (src.startsWith("```", j) || src.startsWith("$$", j) ||
                    src.startsWith("\\[", j) || src[j] == '|'
                ) return j
            }
            i++
        }
        return src.length
    }

    private fun tableEnd(src: String, from: Int): Int {
        var i = from
        var last = from
        while (i < src.length) {
            val lineEnd = src.indexOf('\n', i).let { if (it < 0) src.length else it }
            val line = src.substring(i, lineEnd).trim()
            if (!line.startsWith("|")) break
            last = lineEnd
            i = lineEnd + 1
            if (i >= src.length) break
        }
        return last
    }

    // ------------------------------------------------------------------ 各种块

    private fun appendCode(sb: SpannableStringBuilder, code: String, codeColor: Int) {
        val body = code.trimEnd('\n')
        sb.append('\n')
        val start = sb.length
        sb.append(body)
        val end = sb.length
        sb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(codeColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(BackgroundColorSpan(0x12000000), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(AbsoluteSizeSpan(13, true), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append('\n')
    }

    private fun appendMath(sb: SpannableStringBuilder, tex: String, display: Boolean) {
        val text = Latex.toUnicode(tex)
        if (text.isBlank()) return
        if (display) sb.append('\n')
        val start = sb.length
        sb.append(text)
        val end = sb.length
        sb.setSpan(TypefaceSpan("serif"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(
            StyleSpan(android.graphics.Typeface.ITALIC),
            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        if (display) {
            sb.setSpan(AbsoluteSizeSpan(18, true), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(
                AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            sb.append('\n')
        }
    }

    private fun appendTable(sb: SpannableStringBuilder, block: String, codeColor: Int) {
        val raw = block.split('\n')
            .map { it.trim() }
            .filter { it.startsWith("|") }
            .map { line -> line.trim('|').split('|').map { it.trim() } }
        val body = raw.filterNot { row ->
            row.isNotEmpty() && row.all { cell -> cell.isEmpty() || cell.all { c -> c == '-' || c == ':' } }
        }
        if (body.isEmpty()) {
            sb.append(block)
            return
        }
        val cols = body.maxOf { it.size }
        val widths = IntArray(cols) { c -> body.maxOf { it.getOrElse(c) { "" }.length } }
        sb.append('\n')
        val start = sb.length
        body.forEach { row ->
            for (c in 0 until cols) {
                val cell = row.getOrElse(c) { "" }
                if (c > 0) sb.append("  ")
                sb.append(cell)
                val pad = widths[c] - cell.length
                if (pad > 0) sb.append(" ".repeat(pad))
            }
            sb.append('\n')
        }
        val end = sb.length
        // 第一行（表头）加粗
        val headerEnd = start + body.first().let { row ->
            var len = 0
            for (c in 0 until cols) {
                val cell = row.getOrElse(c) { "" }
                if (c > 0) len += 2
                len += cell.length + (widths[c] - cell.length).coerceAtLeast(0)
            }
            len
        }
        if (headerEnd > start && headerEnd <= sb.length) {
            sb.setSpan(
                StyleSpan(android.graphics.Typeface.BOLD),
                start, headerEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        sb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(AbsoluteSizeSpan(12, true), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append('\n')
    }

    // ------------------------------------------------------------------ 行内

    private fun appendInline(
        sb: SpannableStringBuilder,
        text: String,
        @ColorInt linkColor: Int,
        @ColorInt codeColor: Int
    ) {
        var i = 0
        val n = text.length
        var lineStart = sb.length == 0 || sb[sb.length - 1] == '\n'

        while (i < n) {
            val c = text[i]

            // 行首 "- " / "* " 转成圆点
            if (lineStart && (c == '-' || c == '*') && i + 1 < n && text[i + 1] == ' ') {
                sb.append("• ")
                i += 2
                lineStart = false
                continue
            }

            // 行首 "#" 标题：去掉井号
            if (lineStart && c == '#') {
                var j = i
                while (j < n && text[j] == '#') j++
                if (j < n && text[j] == ' ') {
                    i = j + 1
                    lineStart = false
                    continue
                }
            }

            // 行首 ">" 引用
            if (lineStart && c == '>' && i + 1 < n && text[i + 1] == ' ') {
                sb.append("│ ")
                i += 2
                lineStart = false
                continue
            }

            // $行内公式$
            if (c == '$' && i + 1 < n && text[i + 1] != '$') {
                val close = text.indexOf('$', i + 1)
                if (close > i + 1) {
                    appendMath(sb, text.substring(i + 1, close), display = false)
                    i = close + 1
                    lineStart = false
                    continue
                }
            }

            // \( .. \)
            if (c == '\\' && i + 1 < n && text[i + 1] == '(') {
                val close = text.indexOf("\\)", i + 2)
                if (close > 0) {
                    appendMath(sb, text.substring(i + 2, close), display = false)
                    i = close + 2
                    lineStart = false
                    continue
                }
            }

            // **粗体**
            if (c == '*' && i + 1 < n && text[i + 1] == '*') {
                val end = text.indexOf("**", i + 2)
                if (end > 0) {
                    val start = sb.length
                    sb.append(text, i + 2, end)
                    sb.setSpan(
                        StyleSpan(android.graphics.Typeface.BOLD),
                        start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    i = end + 2
                    lineStart = false
                    continue
                }
            }

            // `行内代码`
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > 0) {
                    val start = sb.length
                    sb.append(text, i + 1, end)
                    sb.setSpan(
                        TypefaceSpan("monospace"),
                        start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    sb.setSpan(
                        ForegroundColorSpan(codeColor),
                        start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    i = end + 1
                    lineStart = false
                    continue
                }
            }

            // [文字](链接)
            if (c == '[') {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket > 0 && closeBracket + 1 < n && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen > 0) {
                        val label = text.substring(i + 1, closeBracket)
                        val url = text.substring(closeBracket + 2, closeParen)
                        val start = sb.length
                        sb.append(label)
                        val end = sb.length
                        sb.setSpan(object : ClickableSpan() {
                            override fun onClick(widget: View) {
                                runCatching {
                                    widget.context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }

                            override fun updateDrawState(ds: android.text.TextPaint) {
                                ds.color = linkColor
                                ds.isUnderlineText = false
                            }
                        }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        i = closeParen + 1
                        lineStart = false
                        continue
                    }
                }
            }

            sb.append(c)
            lineStart = c == '\n'
            i++
        }
    }
}

// ------------------------------------------------------------------ RecyclerView 简洁适配

/**
 * 把「一个布局文件 + 一个绑定回调」写成 ListAdapter 的替代品，
 * 避免为几个简单列表各写一遍模板代码。
 */
class SimpleHolder(val view: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(view)

abstract class SimpleAdapter<T>(
    private val layoutId: Int,
    private val itemsProvider: () -> List<T>
) : androidx.recyclerview.widget.RecyclerView.Adapter<SimpleHolder>() {

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): SimpleHolder {
        val view = android.view.LayoutInflater.from(parent.context)
            .inflate(layoutId, parent, false)
        return SimpleHolder(view)
    }

    override fun getItemCount(): Int = itemsProvider().size

    override fun onBindViewHolder(holder: SimpleHolder, position: Int) {
        val list = itemsProvider()
        if (position !in list.indices) return
        bind(holder.view, list[position], position)
    }

    abstract fun bind(view: View, item: T, position: Int)
}
