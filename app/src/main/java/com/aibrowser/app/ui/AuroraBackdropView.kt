package com.aibrowser.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Ocean Glass 3.0 的动态极光背景。
 * 深海渐变 + 缓慢漂移极光团 + 斜向流光 + 微粒 + 暗角；只在本 View 可见时运行。
 */
class AuroraBackdropView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignette = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 28000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!anim.isStarted) anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            if (!anim.isStarted) anim.start()
        } else if (visibility != VISIBLE) {
            anim.cancel()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val a = t * 2f * Math.PI.toFloat()

        val baseColors: IntArray = intArrayOf(0xFF081627.toInt(), 0xFF050C18.toInt(), 0xFF02060D.toInt())
        basePaint.shader = LinearGradient(0f, 0f, w * 0.9f, h, baseColors,
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, basePaint)

        // 极光团：蓝 / 青 / 紫，缓慢漂移
        blob(canvas, w * 0.86f + sin(a + 0.4f) * w * 0.05f, h * 0.10f + cos(a * 0.8f) * h * 0.035f, w * 0.70f, 0x884D8DFF.toInt(), 0x004D8DFF)
        blob(canvas, w * 0.08f + cos(a * 0.9f + 1.2f) * w * 0.05f, h * 0.80f + sin(a + 0.7f) * h * 0.04f, w * 0.66f, 0x6635E3C6.toInt(), 0x0035E3C6)
        blob(canvas, w * 0.55f + sin(a * 0.6f + 2.1f) * w * 0.08f, h * 0.42f + cos(a * 0.7f) * h * 0.08f, w * 0.52f, 0x4D6A5CFF.toInt(), 0x006A5CFF)

        // 斜向流光带（从右上缓慢扫过）
        val sweep = ((t + 0.15f) % 1f) * 1.8f - 0.4f
        val bandX = w * sweep
        val rayColors: IntArray = intArrayOf(0x00000000, 0x1FFFFFFF, 0x00000000)
        rayPaint.shader = LinearGradient(bandX - w * 0.24f, 0f, bandX + w * 0.24f, h * 0.9f,
            rayColors, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.save()
        canvas.rotate(-22f, w * 0.5f, h * 0.35f)
        canvas.drawRect(-w * 0.4f, -h * 0.2f, w * 1.4f, h * 1.2f, rayPaint)
        canvas.restore()

        // 漂浮微粒（确定性伪随机，不闪烁）
        for (i in 0 until 26) {
            val px = (0.08f + 0.84f * frac(i * 0.6180339f + 0.13f)) * w + kotlin.math.sin(a * (0.5f + (i % 3) * 0.15f) + i) * 18f
            val py = (0.06f + 0.80f * frac(i * 0.381966f + 0.27f)) * h + kotlin.math.cos(a * 0.6f + i * 1.7f) * 22f
            val alpha = (0.10f + 0.16f * (0.5f + 0.5f * kotlin.math.sin(a * 1.4f + i * 2.3f))).coerceIn(0f, 1f)
            val r = 1.2f + (i % 4) * 0.7f
            particlePaint.color = if (i % 3 == 0) Color.argb((alpha * 255).toInt(), 127, 233, 255)
            else Color.argb((alpha * 255).toInt(), 200, 226, 255)
            canvas.drawCircle(px, py, r * resources.displayMetrics.density, particlePaint)
        }

        // 暗角，让中心内容更聚焦
        val rad = max(w, h) * 0.78f
        val vigColors: IntArray = intArrayOf(0x00000000, 0x00000000, 0x8802060D.toInt())
        vignette.shader = RadialGradient(w * 0.5f, h * 0.46f, rad, vigColors,
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, vignette)
    }

    private fun blob(canvas: Canvas, cx: Float, cy: Float, radius: Float, center: Int, edge: Int) {
        val cols: IntArray = intArrayOf(center, edge)
        paint.shader = RadialGradient(cx, cy, radius, cols, floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun frac(v: Float): Float = v - kotlin.math.floor(v)

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
