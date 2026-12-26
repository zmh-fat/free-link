package com.aibrowser.app.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.aibrowser.app.R
import com.aibrowser.app.data.TouchFishAuth
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * TouchFish Auth 登录页（内嵌 WebView）。
 *
 * 打开 /authorize，用户在页面里选账号密码 / TouchFish V5 / GitHub / Google，
 * 授权后跳回 loopback 回调，这里拦下来拿 code 换 token。
 */
class AuthWebActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URL = "url"
    }

    private lateinit var web: WebView
    private lateinit var progress: ProgressBar

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_auth_web)

        web = findViewById(R.id.authWeb)
        progress = findViewById(R.id.authProgress)
        val title = findViewById<TextView>(R.id.authWebTitle)
        title.text = "TouchFish 账号登录"

        findViewById<android.view.View>(R.id.authWebClose)?.setOnClickListener { finish() }

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.userAgentString = web.settings.userAgentString + " TouchFishAI/Android"

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (handleCallback(url)) return true
                return false
            }

            @Deprecated("兼容旧 WebView")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url != null && handleCallback(url)) return true
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = android.view.View.GONE
            }
        }

        val clientId = TouchFishAuth.clientId(this)
        if (clientId.isBlank()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("还缺 client_id")
                .setMessage(
                    "TouchFish Auth 登录需要一个应用 client_id。\n\n" +
                            "去 https://auth.ils.touchfish.xin/ 控制台「新建应用」，\n" +
                            "回调地址填：\n" + TouchFishAuth.REDIRECT + "\n\n" +
                            "拿到 client_id 后在登录页填入即可。"
                )
                .setPositiveButton("知道了") { _, _ -> finish() }
                .setCancelable(false)
                .show()
            return
        }
        val custom = intent.getStringExtra(EXTRA_URL)
        web.loadUrl(if (!custom.isNullOrBlank()) custom else TouchFishAuth.startUrl(this))
    }

    /** 拦截回调：/callback?code=...&state=... */
    private fun handleCallback(url: String): Boolean {
        if (!url.startsWith(TouchFishAuth.REDIRECT)) return false
        val uri = Uri.parse(url)
        val err = uri.getQueryParameter("error")
        if (!err.isNullOrBlank()) {
            fail("登录被拒绝：" + (uri.getQueryParameter("error_description") ?: err))
            return true
        }
        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        if (code.isNullOrBlank()) {
            fail("回调里没有 code")
            return true
        }
        if (!TouchFishAuth.checkState(this, state ?: "")) {
            fail("state 不匹配，可能是重放攻击，已中止")
            return true
        }
        progress.visibility = android.view.View.VISIBLE
        Thread {
            val error = TouchFishAuth.exchange(this, code)
            runOnUiThread {
                progress.visibility = android.view.View.GONE
                if (error == null) {
                    setResult(RESULT_OK)
                    finish()
                } else {
                    fail(error)
                }
            }
        }.start()
        return true
    }

    private fun fail(msg: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("登录失败")
            .setMessage(msg)
            .setPositiveButton("重试") { _, _ -> web.reload() }
            .setNegativeButton("关闭") { _, _ -> finish() }
            .show()
    }

    @Deprecated("兼容旧 WebView")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
