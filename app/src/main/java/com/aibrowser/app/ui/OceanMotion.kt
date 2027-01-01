package com.aibrowser.app.ui

import android.animation.TimeInterpolator
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.max

/** Ocean 3.0 动效工具：弹簧按压、错峰入场、呼吸脉冲、触感反馈。 */
object OceanMotion {
    private val spring = OvershootInterpolator(1.35f)
    private val decel = DecelerateInterpolator(2.2f)

    fun press(view: View?, scale: Float = 0.955f) {
        if (view == null) return
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(scale).scaleY(scale).setDuration(110)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f).setDuration(280)
                        .setInterpolator(spring).start()
                    if (e.actionMasked == MotionEvent.ACTION_UP) {
                        runCatching { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                    }
                }
            }
            false
        }
    }

    fun reveal(view: View?, delay: Long = 0L, fromY: Float = 22f, fromScale: Float = 1f, duration: Long = 560L, interpolator: TimeInterpolator = decel) {
        if (view == null) return
        val d = view.resources.displayMetrics.density
        view.alpha = 0f
        view.translationY = fromY * d
        view.scaleX = fromScale; view.scaleY = fromScale
        view.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(delay).setDuration(duration).setInterpolator(interpolator).start()
    }

    fun pop(view: View?) {
        if (view == null) return
        view.animate().cancel()
        view.animate().scaleX(1.08f).scaleY(1.08f).setDuration(160).setInterpolator(spring)
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(260)
                    .setInterpolator(spring).start()
            }.start()
    }

    fun pulse(view: View?, amount: Float = 0.07f) {
        if (view == null) return
        view.animate().cancel()
        view.animate().scaleX(1f + amount).scaleY(1f + amount).setDuration(900)
            .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(900)
                    .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction { pulse(view, amount) }.start()
            }.start()
    }

    fun stopPulse(view: View?) {
        view?.animate()?.cancel()
        view?.scaleX = 1f; view?.scaleY = 1f
    }
}
