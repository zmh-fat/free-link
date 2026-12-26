package com.aibrowser.app.ui

import com.aibrowser.app.Brand

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.aibrowser.app.databinding.ActivityDesktopBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 「电脑工作台」—— 手机连电脑版用的专用界面。
 *
 * 这里只有一个 WebView，没有任何浏览器功能（没有标签页、书签、历史、下载、地址联想），
 * 只做一件事：把电脑上那个工作台显示出来。
 */
class DesktopActivity : BaseActivity() {

    private lateinit var b: ActivityDesktopBinding

    private val prefs get() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var url: String
        get() = prefs.getString(KEY_URL, "").orEmpty()
        set(v) = prefs.edit().putString(KEY_URL, v).apply()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityDesktopBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener {
            if (b.web.canGoBack()) b.web.goBack() else finish()
        }
        b.btnReload.setOnClickListener { if (b.web.visibility == View.VISIBLE) b.web.reload() }
        b.btnChange.setOnClickListener { askAddress() }
        b.btnSetAddress.setOnClickListener { askAddress() }

        b.web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            mediaPlaybackRequiresUserGesture = true
        }
        b.web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, u: String) {
                b.progress.visibility = View.GONE
                b.txtUrl.text = u.removePrefix("http://").removePrefix("https://")
            }
        }
        b.web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                b.progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                b.progress.progress = newProgress
            }
        }

        if (url.isBlank()) {
            showEmpty()
        } else {
            load(url)
        }
    }

    override fun onBackPressed() {
        if (b.web.visibility == View.VISIBLE && b.web.canGoBack()) {
            b.web.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun showEmpty() {
        b.empty.visibility = View.VISIBLE
        b.web.visibility = View.GONE
        b.txtUrl.text = "还没设置电脑地址"
    }

    private fun load(u: String) {
        b.empty.visibility = View.GONE
        b.web.visibility = View.VISIBLE
        b.txtUrl.text = u.removePrefix("http://").removePrefix("https://")
        b.web.loadUrl(u)
    }

    private fun askAddress() {
        val input = EditText(this).apply {
            setText(url)
            setSelection(text.length)
            hint = "http://192.168.1.92:8788"
            setSingleLine(true)
        }
        val box = FrameLayout(this).apply {
            val pad = dp(20)
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("电脑工作台地址")
            .setMessage("在电脑上启动 ${Brand.SHORT} 工作台，设置里打开「允许局域网访问」，把那里的地址填进来。")
            .setView(box)
            .setPositiveButton("连接") { _, _ ->
                var u = input.text?.toString().orEmpty().trim()
                if (u.isEmpty()) return@setPositiveButton
                if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
                url = u.trimEnd('/')
                load(url)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "desktop_workbench"
        private const val KEY_URL = "url"
    }
}
