package com.aibrowser.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.aibrowser.app.databinding.ActivityScreenViewBinding
import java.io.File

/**
 * 展示 AI 截下来的手机画面。
 */
class ScreenViewActivity : BaseActivity() {

    private lateinit var binding: ActivityScreenViewBinding
    private var path: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScreenViewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        path = intent.getStringExtra(EXTRA_PATH)
        binding.txtTitle.text = intent.getStringExtra(EXTRA_TITLE) ?: "截图"

        binding.btnClose.setOnClickListener { finish() }
        binding.btnShare.setOnClickListener { share() }

        val p = path
        if (p == null) {
            toast("没有图片可显示")
            finish()
            return
        }
        val bitmap = runCatching { BitmapFactory.decodeFile(p) }.getOrNull()
        if (bitmap == null) {
            toast("图片读取失败")
            finish()
            return
        }
        binding.imgScreen.setImageBitmap(bitmap)
    }

    private fun share() {
        val p = path ?: return
        val file = File(p)
        if (!file.exists()) {
            toast("图片已不存在")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "分享截图"))
        }.onFailure { toast("分享失败：${it.message}") }
    }

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_TITLE = "title"

        fun intent(context: Context, path: String, title: String): Intent =
            Intent(context, ScreenViewActivity::class.java)
                .putExtra(EXTRA_PATH, path)
                .putExtra(EXTRA_TITLE, title)
    }
}
