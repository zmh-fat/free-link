package com.aibrowser.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * 三段式圆角滑块：关 / 标准 / 深度。
 *
 * 为什么不用 Material Slider：那个滑块在横向 weight 里拖不动（只能点），
 * 而且方角和小拇指看着不像 GPT。这个自己画，拖动和点击都走同一套坐标换算。
 */
class ReasonPicker @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val labels = arrayOf("关", "标准", "深度")

    /** 0 / 1 / 2 */
    var level: Int = 1
        set(value) {
            val v = value.coerceIn(0, 2)
            if (v == field) return
            field = v
            animateTo(v)
            onLevelChange?.invoke(v)
        }

    var onLevelChange: ((Int) -> Unit)? = null

    private var visualPos = 1f      // 高亮块的连续位置，用于动画
    private var animator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1F000000
    }
    private val highPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(11.5f)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val highRect = RectF()

    private val radius = dp(16).toFloat()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = dp(32)
        setMeasuredDimension(w, h.coerceAtLeast(suggestedMinimumHeight))
    }

    private fun animateTo(target: Int) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(visualPos, target.toFloat()).apply {
            duration = 220
            addUpdateListener {
                visualPos = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val seg = w / 3f

        // 轨道
        rect.set(0f, 0f, w, h)
        trackPaint.color = 0x14000000
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        // 高亮块
        val left = seg * visualPos
        highRect.set(
            left + dp(2), dp(2).toFloat(),
            left + seg - dp(2), h - dp(2)
        )
        highPaint.color = context.brandColor()
        canvas.drawRoundRect(highRect, radius - dp(2), radius - dp(2), highPaint)

        // 文字
        val cy = h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        labels.forEachIndexed { i, s ->
            val cx = seg * i + seg / 2f
            val near = kotlin.math.abs(visualPos - i) < 0.5f
            textPaint.color = if (near) 0xFFFFFFFF.toInt() else 0x99000000.toInt()
            canvas.drawText(s, cx, cy, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val seg = width / 3f
                if (seg <= 0f) return true
                val idx = (event.x / seg).toInt().coerceIn(0, 2)
                if (idx != level) level = idx
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun sp(v: Float): Float = v * resources.displayMetrics.scaledDensity
}
