package com.aibrowser.app.data

import android.content.Context
import java.io.File

/**
 * AI 自己写的文件。
 *
 * 都存在 App 的外部私有目录里（不需要任何存储权限），
 * 用户在「我的文件」里能看到、能打开、能分享出去。
 */
object FileStore {

    private fun root(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: File(ctx.filesDir, "ext")
        val dir = File(base, "docs")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun dir(ctx: Context): File = root(ctx)

    /** 相对路径 → 绝对文件，越界一律拒绝。 */
    fun resolve(ctx: Context, rel: String): File {
        val r = root(ctx)
        val clean = (rel ?: "").replace("\\", "/").trim().trimStart('/')
        val f = File(r, clean)
        val canonRoot = r.canonicalPath
        val canon = f.canonicalPath
        if (canon != canonRoot && !canon.startsWith(canonRoot + File.separator)) {
            throw SecurityException("路径越界：$rel")
        }
        return f
    }

    fun rel(ctx: Context, f: File): String {
        val r = root(ctx).canonicalPath
        return f.canonicalPath.removePrefix(r).trimStart(File.separatorChar)
    }

    fun list(ctx: Context): List<File> {
        val r = root(ctx)
        return r.walkTopDown()
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .take(300)
            .toList()
    }

    fun write(ctx: Context, rel: String, content: String, append: Boolean = false): File {
        val f = resolve(ctx, rel)
        f.parentFile?.mkdirs()
        if (append && f.exists()) f.appendText(content, Charsets.UTF_8)
        else f.writeText(content, Charsets.UTF_8)
        return f
    }

    fun read(ctx: Context, rel: String, maxChars: Int = 20000): String {
        val f = resolve(ctx, rel)
        if (!f.isFile) throw java.io.FileNotFoundException("文件不存在：$rel")
        val text = f.readText(Charsets.UTF_8)
        return if (text.length > maxChars) text.take(maxChars) + "\n…（已截断）" else text
    }

    fun delete(ctx: Context, rel: String) {
        val f = resolve(ctx, rel)
        if (f == root(ctx)) throw SecurityException("不能删除根目录")
        if (!f.deleteRecursively()) throw java.io.IOException("删除失败：$rel")
    }

    fun mkdir(ctx: Context, rel: String): File {
        val f = resolve(ctx, rel)
        f.mkdirs()
        return f
    }

    fun humanSize(bytes: Long): String {
        var v = bytes.toDouble()
        val units = arrayOf("B", "KB", "MB", "GB")
        var i = 0
        while (v >= 1024 && i < units.size - 1) {
            v /= 1024.0
            i++
        }
        return if (i == 0) "${v.toLong()} B" else String.format("%.1f %s", v, units[i])
    }

    fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "md", "markdown" -> "text/markdown"
            "txt", "log" -> "text/plain"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "html", "htm" -> "text/html"
            "xml" -> "text/xml"
            "py" -> "text/x-python"
            "js" -> "application/javascript"
            "ts" -> "application/typescript"
            "sh" -> "application/x-sh"
            "yml", "yaml" -> "text/yaml"
            "java", "kt", "c", "cpp", "go", "rs", "sql" -> "text/plain"
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "svg" -> "image/svg+xml"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            else -> "text/plain"
        }
    }
}
