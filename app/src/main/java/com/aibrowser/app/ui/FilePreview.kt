package com.aibrowser.app.ui

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import com.aibrowser.app.data.FileStore

/**
 * 文件预览：AI 生成的东西点一下就能看。
 *
 * 图片直接塞进 WebView（base64），文本/代码用等宽页渲染，
 * 其它类型（pdf、zip…）交给系统里的应用。
 */
object FilePreview {

    fun start(ctx: Context, relPath: String) {
        val f = runCatching { FileStore.resolve(ctx, relPath) }.getOrNull()
        if (f == null || !f.isFile) {
            Toast.makeText(ctx, "文件不存在：$relPath", Toast.LENGTH_SHORT).show()
            return
        }
        val mime = FileStore.mimeOf(f.name)
        runCatching {
            when {
                mime.startsWith("image/") -> {
                    val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                    val html = """
                        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
                        <style>html,body{margin:0;height:100%;background:#111}
                        body{display:flex;align-items:center;justify-content:center}
                        img{max-width:100%;max-height:100%;object-fit:contain}</style></head>
                        <body><img src="data:$mime;base64,$b64"></body></html>
                    """.trimIndent()
                    HtmlPreviewActivity.start(ctx, html, f.name)
                }

                mime.startsWith("text/") || mime.contains("json") ||
                        mime.contains("xml") || mime.contains("javascript") -> {
                    HtmlPreviewActivity.startCode(ctx, f.readText(Charsets.UTF_8), f.name)
                }

                else -> {
                    // 其它类型：交给系统应用
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                    val intent = Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(
                        Intent.createChooser(intent, "打开 ${f.name}")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }.onFailure {
            Toast.makeText(ctx, "打不开：${it.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
