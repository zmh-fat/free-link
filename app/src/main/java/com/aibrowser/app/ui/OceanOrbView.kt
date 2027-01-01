package com.aibrowser.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * 首页的「Ocean 能量球」：多层径向渐变球体 + 虹彩边缘 + 旋转光环 + 轨道星点 + 呼吸浮动。
 * 全部用 Canvas 渐变绘制，不依赖图片/模糊，低端机也能跑。
 */
class OceanOrbView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var t = 0f
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 14000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!anim.isStarted) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) { if (!anim.isStarted) anim.start() }
        else if (visibility != VISIBLE) anim.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val a = t * 2f * Math.PI.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f + sin(a) * h * 0.022f
        val r = kotlin.math.min(w, h) * 0.27f

        // 外层柔光
        val haloColors: IntArray = intArrayOf(0x664D8DFF, 0x3335E3C6, 0x006A5CFF)
        haloPaint.shader = RadialGradient(cx, cy, r * 1.80f, haloColors,
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r * 1.80f, haloPaint)

        // 呼吸光环
        val breathe = 1f + sin(a * 1.5f) * 0.035f
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = dp(1.2f)
        val ringColors: IntArray = intArrayOf(0x00FFFFFF, 0x66A9E7FF, 0x004D8DFF, 0x6635E3C6, 0x00FFFFFF)
        ringPaint.shader = SweepGradient(cx, cy, ringColors,
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f))
        canvas.save()
        canvas.rotate(t * 360f * 0.35f, cx, cy)
        canvas.drawCircle(cx, cy, r * 1.36f * breathe, ringPaint)
        canvas.restore()
        ringPaint.strokeWidth = dp(0.8f)
        ringPaint.alpha = 90
        canvas.save()
        canvas.rotate(-t * 360f * 0.22f + 40f, cx, cy)
        canvas.drawArc(cx - r * 1.62f, cy - r * 1.62f, cx + r * 1.62f, cy + r * 1.62f, 0f, 240f, false, ringPaint)
        canvas.restore()
        ringPaint.alpha = 255

        // 球体：多色径向渐变（左上高光 → 蓝 → 靛 → 深）
        val sphereColors: IntArray = intArrayOf(
            0xFFF2FBFF.toInt(), 0xFF9FE8FF.toInt(), 0xFF5AA7FF.toInt(),
            0xFF4D6DFF.toInt(), 0xFF3D3BE0.toInt(), 0xFF101A4A.toInt()
        )
        spherePaint.shader = RadialGradient(cx - r * 0.34f, cy - r * 0.42f, r * 2.05f,
            sphereColors, floatArrayOf(0f, 0.16f, 0.36f, 0.58f, 0.80f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, spherePaint)

        // 球体边缘的折射亮边（右下青色反光）
        val rimColors: IntArray = intArrayOf(0x00000000, 0x0035E3C6, 0xCC7FF2FF.toInt(), 0x004D8DFF, 0x00000000)
        rimPaint.shader = SweepGradient(cx, cy, rimColors,
            floatArrayOf(0f, 0.32f, 0.52f, 0.72f, 1f))
        rimPaint.style = Paint.Style.STROKE
        rimPaint.strokeWidth = dp(2.0f)
        canvas.drawCircle(cx, cy, r - dp(1f), rimPaint)

        // 内部斜向流光
        val sweepColors: IntArray = intArrayOf(0x00FFFFFF, 0x33FFFFFF, 0x00FFFFFF)
        hiPaint.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r,
            sweepColors, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.save()
        canvas.clipPath(android.graphics.Path().apply { addCircle(cx, cy, r, android.graphics.Path.Direction.CW) })
        val sx = cx - r * 1.2f + ((t * 1.6f) % 1f) * r * 2.6f
        canvas.drawRect(sx - r * 0.35f, cy - r * 1.4f, sx + r * 0.35f, cy + r * 1.4f, hiPaint)
        canvas.restore()

        // 顶部镜面高光
        val specColors: IntArray = intArrayOf(0xCCFFFFFF.toInt(), 0x33FFFFFF, 0x00FFFFFF)
        hiPaint.shader = RadialGradient(cx - r * 0.32f, cy - r * 0.44f, r * 0.62f,
            specColors, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawOval(cx - r * 0.64f, cy - r * 0.82f, cx + r * 0.10f, cy - r * 0.22f, hiPaint)

        // 轨道星点
        for (i in 0 until 5) {
            val ang = a * (0.7f + i * 0.14f) + i * 1.35f
            val rr = r * (1.35f + (i % 2) * 0.22f)
            val dx = cx + kotlin.math.cos(ang) * rr
            val dy = cy + kotlin.math.sin(ang) * rr * 0.7f
            dotPaint.color = Color.argb((130 + 90 * (0.5f + 0.5f * sin(a * 2 + i))).toInt(), 200, 240, 255)
            canvas.drawCircle(dx, dy, dp(1.4f + (i % 3) * 0.5f), dotPaint)
        }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
