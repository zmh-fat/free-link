package com.aibrowser.app.ui

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aibrowser.app.R
import com.aibrowser.app.data.OceanAccount
import com.aibrowser.app.databinding.ActivityCloudPcBinding
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 「Ocean 云端」——手机通过中继服务器（189.24.78.12）连家里的电脑。
 *
 * 电脑端：Ocean App → 顶部「手机」→ 显示 6 位配对码。
 * 手机端：输入配对码绑定后，直接说「截个屏 / 看看桌面文件 / 在桌面写个文件 / 打开微信 …」，
 * 中继上的 AI 把话变成工具调用，发回电脑真实执行。
 */
class CloudPcActivity : BaseActivity() {

    private lateinit var b: ActivityCloudPcBinding

    private val base = "http://189.24.78.12"
    private var pcId = ""
    private var pcName = ""
    private var busy = false
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCloudPcBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Ocean：深海色状态栏 + 浅色图标
        runCatching {
            window.statusBarColor = Color.parseColor("#04101A")
            window.navigationBarColor = Color.parseColor("#04101A")
            window.decorView.systemUiVisibility = 0
        }

        b.btnBack.setOnClickListener { finish() }
        b.btnRefresh.setOnClickListener { loadPcs(true) }
        b.btnPair.setOnClickListener { pair() }
        b.btnSend.setOnClickListener { sendFromInput() }
        b.edInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                sendFromInput(); true
            } else false
        }
        b.btnQuickShot.setOnClickListener { send("截个屏") }
        b.btnQuickLook.setOnClickListener { send("看看我电脑屏幕上是什么") }
        b.btnQuickFiles.setOnClickListener { send("看看我电脑桌面上有什么文件") }
        b.btnQuickWechat.setOnClickListener { send("在电脑上打开微信") }
        b.btnQuickInfo.setOnClickListener { send("看看电脑的系统信息") }

        addBubble("绑好电脑后，直接说「截个屏」「看看屏幕」「看看桌面文件」，Ocean 会替你做。\n电脑端打开 Ocean → 顶部「手机」→ 把 6 位配对码填在上面。", false)
        loadPcs(false)
    }

    override fun onResume() {
        super.onResume()
        if (loaded) loadPcs(false)
    }

    // ------------------------------------------------------------------ 网络

    private fun api(method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 30000): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8000
                readTimeout = timeoutMs
                val tk = OceanAccount.token(this@CloudPcActivity)
                if (tk.isNotBlank()) setRequestProperty("X-Token", tk)
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val s = if (code in 200..299) conn.inputStream else conn.errorStream
            code to (s?.bufferedReader()?.use { it.readText() }.orEmpty())
        } catch (e: Exception) {
            -1 to (e.message ?: "网络错误")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun detailOf(text: String): String {
        return runCatching { JSONObject(text).optString("detail") }.getOrDefault("").ifBlank { text.take(160) }
    }

    private fun loadPcs(toast: Boolean) {
        if (!OceanAccount.loggedIn(this)) {
            txtPair("还没有登录 Ocean 账号", "请先到 设置 → 账号与登录 登录（root 账号 00000000000 可用）")
            return
        }
        Thread {
            val (code, text) = api("GET", "/api/cloud/pcs", null, 15000)
            runOnUiThread {
                if (!isFinishing) {
                    loaded = true
                    if (code == 200) {
                        val arr = runCatching { JSONObject(text).optJSONArray("pcs") }.getOrNull()
                        if (arr == null || arr.length() == 0) {
                            pcId = ""; pcName = ""
                            txtPair("还没有绑定电脑", "在电脑上打开 Ocean → 顶部「手机」→ 把 6 位配对码填在下面。")
                            if (toast) toast("还没有绑定电脑")
                        } else {
                            val p = arr.optJSONObject(0)
                            pcId = p?.optString("id").orEmpty()
                            pcName = p?.optString("name").orEmpty().ifBlank { "家里的电脑" }
                            val online = p?.optBoolean("online", false) ?: false
                            b.pairRow.visibility = View.GONE
                            b.txtPcName.text = pcName
                            b.txtOnline.text = if (online) "● 在线" else "● 离线"
                            b.txtOnline.setTextColor(Color.parseColor(if (online) "#6FF2D2" else "#FF8E99"))
                            b.txtPairHint.text = "已通过 189.24.78.12 中继连接；离线时请确认电脑端 Ocean 已打开。"
                            if (toast) toast(if (online) "电脑在线" else "电脑离线")
                        }
                    } else if (code == 401) {
                        txtPair("还没有登录 Ocean 账号", "请先到 设置 → 账号与登录 登录（root 账号 00000000000 可用）")
                    } else {
                        if (toast) toast("连不上中继：${detailOf(text)}")
                    }
                }
            }
        }.start()
    }

    private fun txtPair(name: String, hint: String) {
        b.txtPcName.text = name
        b.txtOnline.text = "未连接"
        b.txtOnline.setTextColor(Color.parseColor("#7F98A8"))
        b.txtPairHint.text = hint
        b.pairRow.visibility = View.VISIBLE
    }

    private fun pair() {
        val code = b.edCode.text?.toString().orEmpty().trim()
        if (code.length != 6) {
            toast("请输入 6 位配对码"); return
        }
        b.btnPair.isEnabled = false
        Thread {
            val (c, text) = api("POST", "/api/cloud/pair", JSONObject().put("code", code), 20000)
            runOnUiThread {
                b.btnPair.isEnabled = true
                if (c == 200) {
                    b.edCode.setText("")
                    toast("连接成功")
                    addBubble("已绑定电脑，可以开始让我做事了。", false)
                    loadPcs(false)
                } else {
                    toast(if (c == 401) "请先登录 Ocean 账号" else detailOf(text))
                }
            }
        }.start()
    }

    private fun sendFromInput() {
        val text = b.edInput.text?.toString().orEmpty().trim()
        if (text.isEmpty()) return
        b.edInput.setText("")
        send(text)
    }

    private fun send(text: String) {
        if (busy) { toast("上一件事还没做完，等一下"); return }
        if (pcId.isEmpty()) { toast("先绑定家里的电脑"); return }
        busy = true
        addBubble(text, true)
        val thinking = addBubble("Ocean 正在处理…", false)
        Thread {
            val (code, resp) = api("POST", "/api/cloud/chat",
                JSONObject().put("text", text).put("pc_id", pcId), 180000)
            runOnUiThread {
                busy = false
                if (isFinishing) return@runOnUiThread
                thinking.visibility = View.GONE
                if (code == 200) {
                    val j = runCatching { JSONObject(resp) }.getOrNull()
                    val reply = j?.optString("reply").orEmpty().ifBlank { "好了。" }
                    addBubble(reply, false)
                    val steps = j?.optJSONArray("steps")?.length() ?: 0
                    if (steps > 0) {
                        val act = TextView(this@CloudPcActivity).apply {
                            this.text = "已执行 $steps 个操作" + (j?.optString("model").orEmpty().let { if (it.isNotBlank()) " · $it" else "" })
                            textSize = 11f
                            setTextColor(Color.parseColor("#6B8798"))
                            setPadding(dp(6f), dp(2f), dp(6f), dp(8f))
                        }
                        b.msgList.addView(act)
                    }
                    val cards = j?.optJSONArray("cards")
                    if (cards != null) {
                        for (i in 0 until cards.length()) {
                            val cobj = cards.optJSONObject(i) ?: continue
                            if (cobj.optString("type") == "image") {
                                val u = cobj.optString("url").let { if (it.startsWith("/")) base + it else it }
                                loadImage(u)
                            }
                        }
                    }
                    scrollDown()
                } else if (code == 401) {
                    addBubble("需要先登录 Ocean 账号（设置 → 账号与登录）。", false)
                } else {
                    addBubble("没做成：${detailOf(resp)}", false)
                }
            }
        }.start()
    }

    private fun loadImage(url: String) {
        Thread {
            val bmp = runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            runOnUiThread {
                if (bmp == null || isFinishing) return@runOnUiThread
                val iv = ImageView(this@CloudPcActivity).apply {
                    setImageBitmap(bmp)
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.topMargin = dp(4f)
                b.msgList.addView(iv, lp)
                scrollDown()
            }
        }.start()
    }

    // ------------------------------------------------------------------ UI 小工具

    private fun addBubble(text: String, user: Boolean): TextView {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 14f
            setLineSpacing(dp(2.5f).toFloat(), 1f)
            setTextColor(Color.parseColor(if (user) "#F2FCFF" else "#E4F1F8"))
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            setBackgroundResource(if (user) R.drawable.bg_ocean_bubble_user else R.drawable.bg_ocean_bubble_ai)
        }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.gravity = if (user) Gravity.END else Gravity.START
        lp.topMargin = dp(6f)
        lp.leftMargin = dp(4f); lp.rightMargin = dp(4f)
        tv.maxWidth = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        b.msgList.addView(tv, lp)
        scrollDown()
        return tv
    }

    private fun scrollDown() {
        b.scrollChat.post { b.scrollChat.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
