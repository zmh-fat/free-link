package com.aibrowser.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import com.aibrowser.app.databinding.ActivityGlassPreviewBinding
import com.opiumfive.liquidglass.LiquidGlassConfig
import com.opiumfive.liquidglass.LiquidGlassView

/**
 * 液态玻璃预览。
 *
 * 为什么先做这个页：每个玻璃面板都要抓取背景、跑一条渲染管线，
 * 全 App 铺满会直接把帧率打穿。先在真机上确认观感与性能，再决定铺多少。
 *
 * 光栅化策略由库自己选：Android 13+ 走 AGSL 实时折射，
 * 13 以下退到 SurfaceTexture 采样（没有折射，只有模糊 + 高光）。
 */
class GlassPreviewActivity : BaseActivity() {

    private lateinit var b: ActivityGlassPreviewBinding
    private var panelCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityGlassPreviewBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }
        b.contentFrame.background = android.graphics.drawable.BitmapDrawable(
            resources, makeBackdrop(1080, 1800)
        )
        b.txtInfo.text = buildInfo()

        configureGlass()
        buildPanels()
    }

    // ------------------------------------------------------------------ 配置

    private fun configureGlass() {
        runCatching {
            val ov = LiquidGlassConfig.Overrides()
                .cornerRadiusPx(dp(26).toFloat())
                .refractionHeightPx(dp(34).toFloat())
                .refractionAmountPx(dp(22).toFloat())
                .contrast(0.12f)
                .captureScale(0.5f)
                .pixelCopy(false)
                .surfaceView(false)
            LiquidGlassConfig.configure(this, ov)
            // 面板尺寸是全局静态量，同一次配置内保持一致
            LiquidGlassConfig.WIDTH = dp(240)
            LiquidGlassConfig.HEIGHT = dp(150)
            b.txtInfo.append(
                "\n面板尺寸 ${dp(240)}×${dp(150)}px，圆角 ${dp(26)}px"
            )
        }.onFailure {
            b.txtInfo.append("\n液态玻璃初始化失败：${it.message}")
        }
    }

    private fun buildInfo(): String {
        val sdk = Build.VERSION.SDK_INT
        val mode = if (sdk >= 33) "AGSL 实时折射（Android 13+）"
        else "SurfaceTexture 降级采样（无折射）"
        return "当前系统：Android $sdk\n渲染管线：$mode"
    }

    // ------------------------------------------------------------------ 面板

    private fun buildPanels() {
        // 1) 静态面板
        val p1 = newPanel()
        place(p1, x = dp(28), y = dp(150))
        addLabel(p1, "静态玻璃面板\n拖不放，纯展示")

        // 2) 第二个，错开摆
        val p2 = newPanel()
        place(p2, x = dp(64), y = dp(340))
        addLabel(p2, "边缘色散 + 高光\n（拖动看折射）")

        // 3) 可拖拽面板，松手回弹
        val p3 = newPanel()
        place(p3, x = dp(40), y = dp(540))
        addLabel(p3, "按住拖动\n松手弹性归位")
        makeDraggable(p3)
    }

    private fun newPanel(): LiquidGlassView {
        val glass = LiquidGlassView(this)
        // 抓背景：target 必须是位于它下方的那层内容
        runCatching { glass.init(b.contentFrame) }
        val lp = FrameLayout.LayoutParams(LiquidGlassConfig.WIDTH, LiquidGlassConfig.HEIGHT)
        glass.layoutParams = lp
        b.glassLayer.addView(glass)
        panelCount++
        return glass
    }

    private fun place(v: View, x: Int, y: Int) {
        v.translationX = x.toFloat()
        v.translationY = y.toFloat()
    }

    private fun addLabel(host: FrameLayout, text: String) {
        host.addView(
            TextView(this).apply {
                this.text = text
                textSize = 13f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setLineSpacing(dp(3).toFloat(), 1f)
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
    }

    /** 拖动时跟手，松手用 Overshoot 弹回原位。 */
    private fun makeDraggable(panel: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0f
        var startY = 0f
        val homeX = panel.translationX
        val homeY = panel.translationY

        panel.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = v.translationX
                    startY = v.translationY
                    v.animate().cancel()
                    v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(140).start()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    v.translationX = startX + (e.rawX - downX)
                    v.translationY = startY + (e.rawY - downY)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
                    v.animate()
                        .translationX(homeX)
                        .translationY(homeY)
                        .setDuration(520)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                    true
                }

                else -> false
            }
        }
    }

    // ------------------------------------------------------------------ 背景

    /** 画一张彩色背景：玻璃必须有东西可折射，纯色看不出效果。 */
    private fun makeBackdrop(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#0E1020"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val blobs = listOf(
            Triple(w * 0.20f, h * 0.15f, w * 0.55f) to Color.parseColor("#4A6CFF"),
            Triple(w * 0.85f, h * 0.28f, w * 0.50f) to Color.parseColor("#FF6B9A"),
            Triple(w * 0.30f, h * 0.62f, w * 0.60f) to Color.parseColor("#00C2A8"),
            Triple(w * 0.80f, h * 0.85f, w * 0.55f) to Color.parseColor("#FFB020")
        )
        blobs.forEach { (geo, color) ->
            val (cx, cy, r) = geo
            paint.shader = RadialGradient(
                cx, cy, r, color, Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
            c.drawCircle(cx, cy, r, paint)
        }
        paint.shader = null
        return bmp
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
