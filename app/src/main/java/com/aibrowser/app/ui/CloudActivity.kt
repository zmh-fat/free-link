package com.aibrowser.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aibrowser.app.R
import com.aibrowser.app.cloud.NasClient
import com.aibrowser.app.cloud.NasEntry
import com.aibrowser.app.cloud.NasStatus
import com.aibrowser.app.cloud.NasStore
import com.aibrowser.app.databinding.ActivityCloudBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 云空间：浏览和读写那台 NAS。
 *
 * 后端就是设备上的 /nas/simple_server.py（HTTP JSON 接口）。
 * 状态卡显示在线情况、容量、文件数、运行时长。
 */
class CloudActivity : BaseActivity() {

    private lateinit var b: ActivityCloudBinding
    private lateinit var adapter: EntryAdapter

    private var base: String = ""
    private var path: String = "/"
    private var status: NasStatus? = null
    private var docs: MutableList<NasEntry> = ArrayList()

    private val scope get() = lifecycleScope

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) upload(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCloudBinding.inflate(layoutInflater)
        setContentView(b.root)

        base = NasStore.baseUrl(this)

        adapter = EntryAdapter()
        b.fileList.layoutManager = LinearLayoutManager(this)
        b.fileList.adapter = adapter
        b.fileList.itemAnimator = null

        b.btnBack.setOnClickListener { goUp() }
        b.btnRefresh.setOnClickListener { loadAll() }
        b.btnSettings.setOnClickListener { showAddressDialog() }
        b.statusCard.setOnClickListener { showAddressDialog() }
        b.btnUpload.setOnClickListener { pickFile.launch(arrayOf("*/*")) }
        b.btnMkdir.setOnClickListener { showMkdirDialog() }

        loadAll()
    }

    override fun onBackPressed() {
        if (path != "/") {
            goUp()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // ------------------------------------------------------------------ 数据

    private fun loadAll() {
        b.txtStatus.text = getString(R.string.cloud_connecting)
        setOnline(false)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { NasClient.status(base) }
            }
            result.onSuccess {
                status = it
                renderStatus(it)
                loadList(path)
            }.onFailure {
                status = null
                renderOffline(it)
            }
        }
    }

    private fun loadList(target: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { NasClient.list(base, target) }
            }
            result.onSuccess { list ->
                path = target
                docs.clear()
                docs.addAll(list)
                adapter.notifyDataSetChanged()
                b.txtPath.text = if (path == "/") "根目录  /" else "目录  $path"
                if (list.isEmpty()) toast(getString(R.string.cloud_empty))
            }.onFailure { toast("读取目录失败：${it.message}") }
        }
    }

    private fun renderStatus(s: NasStatus) {
        setOnline(true)
        b.txtStatus.text = getString(R.string.cloud_online)
        b.txtHost.text = "${s.host} · ${s.ip}"
        b.barStorage.progress = (s.usedRatio * 1000).toInt()
        b.txtStorage.text = String.format(
            Locale.getDefault(),
            "已用 %s / 共 %s · 可用 %s",
            size(s.usedBytes), size(s.totalBytes), size(s.freeBytes)
        )
        val up = s.uptimeSec
        val upText = when {
            up >= 86400 -> "${up / 86400} 天 ${(up % 86400) / 3600} 小时"
            up >= 3600 -> "${up / 3600} 小时 ${(up % 3600) / 60} 分"
            else -> "${up / 60} 分钟"
        }
        b.txtMeta.text = "${s.fileCount} 个文件 · 已运行 $upText · v${s.version}"
    }

    private fun renderOffline(e: Throwable) {
        setOnline(false)
        b.txtStatus.text = getString(R.string.cloud_offline)
        b.txtHost.text = base
        b.barStorage.progress = 0
        b.txtStorage.text = e.message ?: "连接失败"
        b.txtMeta.text = "检查设备是否插在电脑上、地址是否正确"
        b.txtPath.text = ""
        docs.clear()
        adapter.notifyDataSetChanged()
    }

    private fun setOnline(on: Boolean) {
        b.dotStatus.backgroundTintList = ContextCompat.getColorStateList(
            this,
            if (on) R.color.success_green else R.color.error_red
        )
    }

    // ------------------------------------------------------------------ 交互

    private fun goUp() {
        if (path == "/") {
            finish()
            return
        }
        val parent = path.trimEnd('/').substringBeforeLast('/', "")
        loadList(if (parent.isNullOrEmpty()) "/" else parent)
        if (status != null) loadAll()
    }

    private fun enter(entry: NasEntry) {
        if (entry.isDir) loadList(entry.path) else openFile(entry)
    }

    private fun openFile(entry: NasEntry) {
        toast("正在下载 ${entry.name}…")
        scope.launch {
            val file = File(cacheDir, "nas/${entry.name}")
            val r = withContext(Dispatchers.IO) {
                runCatching { NasClient.downloadTo(base, entry.path, file) }
            }
            r.onSuccess {
                runCatching { openWith(file) }.onFailure {
                    toast("没有能打开这种文件的应用")
                }
            }.onFailure { toast("下载失败：${it.message}") }
        }
    }

    private fun openWith(file: File) {
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, "打开方式"))
    }

    private fun upload(uri: Uri) {
        val name = queryName(uri) ?: ("upload_" + System.currentTimeMillis())
        toast("正在上传 $name…")
        val dir = path
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val size = contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                    val body = UriRequestBody(this@CloudActivity, uri, size)
                    NasClient.uploadStream(base, dir, name, body)
                }
            }
            r.onSuccess {
                toast("已上传 $name")
                loadList(dir)
                loadAll()
            }.onFailure { toast("上传失败：${it.message}") }
        }
    }

    private fun queryName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun showMkdirDialog() {
        val input = EditText(this).apply {
            hint = "文件夹名"
            setSingleLine(true)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.cloud_new_folder))
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) return@setPositiveButton
                scope.launch {
                    val dir = path
                    val r = withContext(Dispatchers.IO) {
                        runCatching { NasClient.mkdir(base, join(dir, name)) }
                    }
                    r.onSuccess { loadList(dir) }.onFailure { e ->
                        toast("新建失败：${e.message}")
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAddressDialog() {
        val input = EditText(this).apply {
            setText(base)
            setSingleLine(true)
            setSelection(text.length)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.cloud_change_address))
            .setMessage("填 NAS 的 HTTP 地址，例如 http://192.168.1.92:18000")
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val url = input.text?.toString()?.trim().orEmpty()
                if (url.isNotEmpty()) {
                    base = url.trimEnd('/')
                    NasStore.setBaseUrl(this, base)
                    path = "/"
                    loadAll()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(entry: NasEntry) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除 ${entry.name}？")
            .setMessage("删除后无法恢复。")
            .setPositiveButton(R.string.action_delete) { _, _ ->
                scope.launch {
                    val dir = path
                    val r = withContext(Dispatchers.IO) {
                        runCatching { NasClient.delete(base, entry.path) }
                    }
                    r.onSuccess { loadList(dir); loadAll() }.onFailure { toast("删除失败：${it.message}") }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ 小工具

    private fun join(dir: String, name: String): String =
        if (dir == "/") "/$name" else "$dir/$name"

    private fun size(bytes: Long): String {
        var v = bytes.toDouble()
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var i = 0
        while (v >= 1024 && i < units.size - 1) {
            v /= 1024.0
            i++
        }
        return if (i == 0) "${v.toLong()} B" else String.format(Locale.getDefault(), "%.1f %s", v, units[i])
    }

    private fun time(ms: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms * 1000))

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------ 列表

    private inner class EntryAdapter : RecyclerView.Adapter<EntryHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EntryHolder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_nas_entry, parent, false)
            return EntryHolder(v)
        }

        override fun getItemCount(): Int = docs.size

        override fun onBindViewHolder(holder: EntryHolder, position: Int) {
            val e = docs[position]
            holder.icon.setImageResource(if (e.isDir) R.drawable.ic_folder else R.drawable.ic_download)
            holder.icon.imageTintList = if (e.isDir) this@CloudActivity.brandColorState()
            else ContextCompat.getColorStateList(this@CloudActivity, R.color.on_surface_variant)
            holder.name.text = e.name
            holder.info.text = if (e.isDir) "文件夹" else "${size(e.size)} · ${time(e.mtime)}"
            holder.itemView.setOnClickListener { enter(e) }
            holder.itemView.setOnLongClickListener {
                confirmDelete(e)
                true
            }
        }
    }

    private class EntryHolder(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.imgIcon)
        val name: TextView = v.findViewById(R.id.txtName)
        val info: TextView = v.findViewById(R.id.txtInfo)
    }

    /** 让 OkHttp 直接从 content:// 流式读，不用先读进内存。 */
    private class UriRequestBody(
        private val ctx: CloudActivity,
        private val uri: Uri,
        private val length: Long
    ) : RequestBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun contentLength(): Long = if (length > 0) length else -1L
        override fun writeTo(sink: BufferedSink) {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                sink.writeAll(input.source())
            } ?: throw RuntimeException("打不开选中的文件")
        }
    }
}
