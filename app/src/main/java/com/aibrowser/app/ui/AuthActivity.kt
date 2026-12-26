package com.aibrowser.app.ui

import android.content.Intent
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.aibrowser.app.Brand
import com.aibrowser.app.R
import com.aibrowser.app.data.OceanAccount
import com.aibrowser.app.data.TouchFishAuth
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 账号与登录 —— 一个账号登录全部 TouchFish AI 服务。
 *
 * 两种身份：
 *   1. TouchFish 账号（OIDC，支持 TouchFish 账号 / GitHub / Google）
 *   2. Ocean 账号（手机号或邮箱，用于云端对话与名额）
 */
class AuthActivity : AppCompatActivity() {

    private lateinit var tfStatus: TextView
    private lateinit var oceanStatus: TextView
    private lateinit var clientIdView: TextView
    private lateinit var oceanInput: EditText

    private val webLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            toast("TouchFish 账号已登录：" + TouchFishAuth.displayName(this))
        }
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_auth)

        // 光斑高斯模糊：API 31+ 才有 RenderEffect，低版本保留半透明光晕
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for (id in listOf(R.id.authGlowA, R.id.authGlowB)) {
                findViewById<View>(id)?.setRenderEffect(
                    RenderEffect.createBlurEffect(80f, 80f, Shader.TileMode.CLAMP)
                )
            }
        }

        findViewById<View>(R.id.authBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.authBrand).text = Brand.NAME

        tfStatus = findViewById(R.id.authTfStatus)
        oceanStatus = findViewById(R.id.authOceanStatus)
        clientIdView = findViewById(R.id.authClientId)
        oceanInput = findViewById(R.id.authOceanInput)

        findViewById<View>(R.id.authTouchFishBtn).setOnClickListener {
            if (TouchFishAuth.loggedIn(this)) {
                accountDialog()
            } else {
                startTouchFish()
            }
        }
        findViewById<View>(R.id.authGithub).setOnClickListener {
            startTouchFish("github")
        }
        findViewById<View>(R.id.authGoogle).setOnClickListener {
            startTouchFish("google")
        }
        findViewById<View>(R.id.authClientId).setOnClickListener { editClientId() }
        findViewById<View>(R.id.authTerms).setOnClickListener {
            toast("请在 TouchFish Auth 站点登录页查看用户协议")
        }
        findViewById<View>(R.id.authOceanBtn).setOnClickListener { loginOcean() }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    // ------------------------------------------------------------------ 状态

    private fun refresh() {
        if (TouchFishAuth.loggedIn(this)) {
            val extra = listOf(TouchFishAuth.email(this), TouchFishAuth.sub(this))
                .filter { it.isNotBlank() }.joinToString(" · ")
            tfStatus.visibility = View.VISIBLE
            tfStatus.text = "已登录：" + TouchFishAuth.displayName(this) +
                    (if (extra.isNotBlank()) "\n$extra" else "") +
                    "\n点上面的按钮可退出或切换账号"
        } else {
            tfStatus.visibility = View.VISIBLE
            tfStatus.text = "未登录。登录后，所有 TouchFish AI 服务共用这个身份。"
        }
        oceanStatus.text = if (OceanAccount.loggedIn(this)) {
            "已登录：" + OceanAccount.contact(this) +
                    "（" + OceanAccount.userId(this) + "）"
        } else {
            "未登录 Ocean 账号"
        }
        val cid = TouchFishAuth.clientId(this)
        clientIdView.text = if (cid.isBlank()) {
            "client_id：未配置（点击填写，先在控制台新建应用）"
        } else {
            "client_id：" + cid.take(10) + "…（点击修改）"
        }
    }

    // ------------------------------------------------------------------ TouchFish

    private fun startTouchFish(provider: String? = null) {
        if (TouchFishAuth.clientId(this).isBlank()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("先填 client_id")
                .setMessage(
                    "TouchFish Auth 登录需要一个应用 client_id。\n\n" +
                            "1. 打开 https://auth.ils.touchfish.xin/ 控制台\n" +
                            "2. 「新建应用」，回调地址填：\n   " + TouchFishAuth.REDIRECT + "\n" +
                            "3. 把拿到的 client_id 填到这里"
                )
                .setPositiveButton("去填写") { _, _ -> editClientId() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        try {
            val url = if (provider == null) null else TouchFishAuth.providerStart(this, provider)
            webLauncher.launch(Intent(this, AuthWebActivity::class.java).apply {
                if (url != null) putExtra(AuthWebActivity.EXTRA_URL, url)
            })
        } catch (e: Exception) {
            toast("打不开登录页：" + (e.message ?: ""))
        }
    }

    private fun editClientId() {
        val input = EditText(this).apply {
            setText(TouchFishAuth.clientId(this@AuthActivity))
            hint = "client_id"
            textSize = 14f
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("TouchFish client_id")
            .setMessage("在 https://auth.ils.touchfish.xin/ 控制台新建应用后获得。\n回调地址：" +
                    TouchFishAuth.REDIRECT)
            .setView(FrameLayout(this).apply {
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(input)
            })
            .setPositiveButton("保存") { _, _ ->
                TouchFishAuth.setClientId(this, input.text.toString())
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun accountDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("TouchFish 账号")
            .setMessage(
                "当前账号：" + TouchFishAuth.displayName(this) +
                        (if (TouchFishAuth.email(this).isNotBlank())
                            "\n邮箱：" + TouchFishAuth.email(this) else "")
            )
            .setPositiveButton("退出登录") { _, _ ->
                TouchFishAuth.logout(this)
                toast("已退出 TouchFish 账号")
                refresh()
            }
            .setNeutralButton("切换账号") { _, _ ->
                TouchFishAuth.logout(this)
                startTouchFish()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    // ------------------------------------------------------------------ Ocean

    private fun loginOcean() {
        val contact = oceanInput.text.toString().trim()
        if (contact.isEmpty()) {
            toast("请输入手机号或邮箱")
            return
        }
        toast("正在登录 Ocean…")
        Thread {
            val r = OceanAccount.login(this, contact)
            runOnUiThread {
                toast(r.message)
                if (r.ok) oceanInput.setText("")
                refresh()
            }
        }.start()
    }

    // ------------------------------------------------------------------ 工具

    private fun toast(msg: String) = android.widget.Toast.makeText(
        this, msg, android.widget.Toast.LENGTH_SHORT
    ).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
