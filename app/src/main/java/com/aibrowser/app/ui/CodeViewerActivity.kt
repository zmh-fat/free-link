package com.aibrowser.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.aibrowser.app.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File

/**
 * 内置代码查看器。
 *
 * 左侧行号、右侧代码，横向 + 纵向都能滚，支持按扩展名自动语法高亮。
 * 文件可以是本地路径，也可以是别的应用通过 ACTION_VIEW 传进来的 uri。
 */
class CodeViewerActivity : AppCompatActivity() {

    private lateinit var titleBar: TextView
    private lateinit var gutter: TextView
    private lateinit var codeView: TextView
    private lateinit var hScroll: HorizontalScrollView

    private var fileName = "文件"
    private var content = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF1E1E1E.toInt())
        }
        setContentView(root)

        // 顶栏
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(8), dp(10))
            setBackgroundColor(0xFF252526.toInt())
        }
        val back = TextView(this).apply {
            text = "←"
            textSize = 20f
            setTextColor(0xFFD4D4D4.toInt())
            setPadding(dp(8), dp(4), dp(12), dp(4))
            setOnClickListener { finish() }
        }
        titleBar = TextView(this).apply {
            text = "文件"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFD4D4D4.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val lang = TextView(this).apply {
            text = ""
            textSize = 11f
            setTextColor(0xFF7A7A7A.toInt())
            setPadding(dp(6), 0, dp(6), 0)
        }
        val copy = TextView(this).apply {
            text = "复制"
            textSize = 13f
            setTextColor(0xFF7AA2F7.toInt())
            // 圆角按钮：深底 + 1dp 描边，与顶栏区分开
            setBackgroundResource(R.drawable.bg_code_btn)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("code", content))
                Toast.makeText(this@CodeViewerActivity, "已复制全文", Toast.LENGTH_SHORT).show()
            }
        }
        bar.addView(back)
        bar.addView(titleBar)
        bar.addView(lang)
        bar.addView(copy)
        root.addView(bar)

        // 代码区：横向 ScrollView 里放「行号 + 代码」
        hScroll = HorizontalScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val vScroll = ScrollView(this).apply { isFillViewport = true }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(10), dp(16), dp(40))
        }
        gutter = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFF5A5A5A.toInt())
            gravity = Gravity.END
            setPadding(0, 0, dp(10), 0)
        }
        codeView = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(CodeHighlighter.colorOfPlain())
            setTextIsSelectable(true)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        inner.addView(gutter)
        inner.addView(codeView)
        vScroll.addView(inner)
        hScroll.addView(vScroll)
        root.addView(hScroll)

        loadFromIntent(intent)
    }

    private fun loadFromIntent(i: Intent?) {
        if (i == null) {
            finish()
            return
        }
        val path = i.getStringExtra(EXTRA_PATH)
        if (!path.isNullOrBlank()) {
            val f = File(path)
            fileName = f.name
            content = runCatching { f.readText() }.getOrElse {
                fileName = f.name
                "读取失败：${it.message}"
            }
            render()
            return
        }

        val uri = i.data
        if (uri != null) {
            content = runCatching {
                contentResolver.openInputStream(uri)?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                }.orEmpty()
            }.getOrDefault("")
            fileName = runCatching {
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                }
            }.getOrNull() ?: uri.lastPathSegment ?: "文件"
            render()
            return
        }
        finish()
    }

    private fun render() {
        titleBar.text = fileName
        val langName = CodeHighlighter.displayName(fileName)
        (codeView.parent?.parent as? LinearLayout) // no-op, keep structure

        // 语言标签
        val bar = (titleBar.parent as? LinearLayout)
        if (bar != null && bar.childCount >= 3) {
            (bar.getChildAt(2) as? TextView)?.text = langName
        }

        if (content.length > 400_000) {
            val cut = content.take(400_000)
            MaterialAlertDialogBuilder(this)
                .setTitle("文件较大")
                .setMessage("只显示前 400KB（原文 ${content.length} 字符）。")
                .setPositiveButton("好", null)
                .show()
            applyCode(cut)
            return
        }
        applyCode(content)
    }

    private fun applyCode(text: String) {
        val lang = CodeHighlighter.languageOf(fileName)
        codeView.text = CodeHighlighter.highlight(text, lang)

        val lines = text.count { it == '\n' } + 1
        gutter.text = (1..lines).joinToString("\n")

        // 长行不折行，靠横向滚动
        codeView.isSingleLine = false
        codeView.maxLines = Int.MAX_VALUE
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_PATH = "path"

        fun openFile(ctx: Context, file: File) {
            ctx.startActivity(
                Intent(ctx, CodeViewerActivity::class.java)
                    .putExtra(EXTRA_PATH, file.absolutePath)
            )
        }
    }
}
