package com.aibrowser.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import com.aibrowser.app.databinding.ActivityHtmlPreviewBinding

/**
 * 预览 AI 生成的 HTML。
 *
 * 没有多模态、不画图，所以「生成图片 / 生成动画」= 让模型写一段 HTML + CSS/JS，
 * 这里把它渲染出来。这个 WebView 只用来跑生成物，不是浏览器。
 */
class HtmlPreviewActivity : BaseActivity() {

    private lateinit var b: ActivityHtmlPreviewBinding
    private var html: String = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityHtmlPreviewBinding.inflate(layoutInflater)
        setContentView(b.root)

        html = intent.getStringExtra(EXTRA_HTML).orEmpty()
        b.txtTitle.text = intent.getStringExtra(EXTRA_TITLE) ?: "预览"
        b.btnClose.setOnClickListener { finish() }
        b.btnReload.setOnClickListener { render() }

        b.web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
        }
        b.web.setBackgroundColor(android.graphics.Color.TRANSPARENT)

        if (html.isBlank()) {
            toast("没有可预览的内容")
            finish()
            return
        }
        render()
    }

    private fun render() {
        b.web.loadDataWithBaseURL("https://local.preview/", html, "text/html", "UTF-8", null)
    }

    override fun onDestroy() {
        runCatching {
            b.web.loadUrl("about:blank")
            b.web.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_HTML = "html"
        private const val EXTRA_TITLE = "title"

        /** 非 HTML 的代码：包一层等宽页给同一个预览窗看。 */
        fun startCode(ctx: Context, code: String, lang: String) {
            val body = code.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val page = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0;background:#0f1115;color:#e6e8ee;
font:13px/1.65 ui-monospace,Consolas,monospace}
pre{margin:0;padding:16px;white-space:pre-wrap;word-break:break-word}</style>
</head><body><pre>$body</pre></body></html>"""
            start(ctx, page, lang + " 代码")
        }

        fun start(ctx: Context, html: String, title: String = "预览") {
            ctx.startActivity(
                Intent(ctx, HtmlPreviewActivity::class.java)
                    .putExtra(EXTRA_HTML, html)
                    .putExtra(EXTRA_TITLE, title)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/** 从一段回复里抠出可渲染的 HTML。 */
object HtmlExtract {

    private val fence = Regex("```(?:html|HTML)?\\s*\\n([\\s\\S]*?)```")

    fun from(text: String): String? {
        if (text.isBlank()) return null
        for (m in fence.findAll(text)) {
            val body = m.groupValues[1].trim()
            if (body.startsWith("<")) return body
        }
        val i = text.indexOf("<!DOCTYPE", ignoreCase = true)
        if (i >= 0) return text.substring(i).trim()
        val j = text.indexOf("<html", ignoreCase = true)
        if (j >= 0) return text.substring(j).trim()
        return null
    }
}
