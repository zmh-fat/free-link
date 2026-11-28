package com.aibrowser.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aibrowser.app.R
import com.aibrowser.app.data.FileStore
import com.aibrowser.app.databinding.ActivityFilesBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 我的文件 —— AI 写出来的文本、文档、脚本都在这儿。
 *
 * 点一下用系统应用打开，长按分享 / 删除。
 */
class FilesActivity : BaseActivity() {

    private lateinit var b: ActivityFilesBinding
    private lateinit var adapter: Adapter
    private var files: List<File> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityFilesBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }
        adapter = Adapter()
        b.fileList.layoutManager = LinearLayoutManager(this)
        b.fileList.adapter = adapter
        b.fileList.itemAnimator = null

        load()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        files = runCatching { FileStore.list(this) }.getOrDefault(emptyList())
        adapter.notifyDataSetChanged()
        b.fileList.visibility = if (files.isEmpty()) View.GONE else View.VISIBLE
        b.txtEmpty.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
        b.txtHint.text = "共 ${files.size} 个文件 · 存在 ${FileStore.dir(this).absolutePath}"
    }

    private fun open(file: File) {
        // 代码/文本先用内置查看器（带高亮），其它类型再交给系统
        if (CodeHighlighter.isText(file.name) && file.length() <= 2 * 1024 * 1024) {
            CodeViewerActivity.openFile(this, file)
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, FileStore.mimeOf(file.name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, "打开方式"))
        }.onFailure { toast("没有能打开这种文件的应用") }
    }

    private fun share(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND)
                .setType(FileStore.mimeOf(file.name))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, "分享文件"))
        }.onFailure { toast("分享失败：${it.message}") }
    }

    private fun more(file: File, uriText: Uri) {
        val items = arrayOf("用其它应用打开", "分享", "复制路径", "删除")
        MaterialAlertDialogBuilder(this)
            .setTitle(file.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> open(file)
                    1 -> share(file)
                    2 -> {
                        copyText("文件路径", uriText.toString())
                        toast("路径已复制")
                    }
                    else -> confirmDelete(file)
                }
            }
            .show()
    }

    private fun confirmDelete(file: File) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除 ${file.name}？")
            .setMessage("删除后无法恢复。")
            .setPositiveButton("删除") { _, _ ->
                runCatching {
                    file.delete()
                    load()
                    toast("已删除")
                }.onFailure { toast("删除失败：${it.message}") }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun iconOf(name: String): Int {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "md", "txt", "log" -> R.drawable.ic_edit
            "py", "js", "ts", "sh", "java", "kt", "go", "rs", "c", "cpp", "sql" -> R.drawable.ic_code
            "csv", "json", "xml", "yml", "yaml" -> R.drawable.ic_list_check
            "html", "htm" -> R.drawable.ic_globe
            else -> R.drawable.ic_edit
        }
    }

    private fun time(ms: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

    private fun toast(msg: String) = toast2(msg)

    private fun toast2(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------ 列表

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_file, parent, false)
            return Holder(v)
        }

        override fun getItemCount(): Int = files.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val f = files[position]
            holder.name.text = FileStore.rel(this@FilesActivity, f)
            holder.info.text = "${FileStore.humanSize(f.length())} · ${time(f.lastModified())}"
            holder.icon.setImageResource(iconOf(f.name))
            holder.icon.imageTintList = this@FilesActivity.brandColorState()
            holder.itemView.setOnClickListener { open(f) }
            holder.itemView.setOnLongClickListener {
                more(f, Uri.fromFile(f))
                true
            }
        }
    }

    private class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.imgIcon)
        val name: TextView = v.findViewById(R.id.txtName)
        val info: TextView = v.findViewById(R.id.txtInfo)
    }
}
