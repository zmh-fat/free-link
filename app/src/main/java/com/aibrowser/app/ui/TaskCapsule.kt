package com.aibrowser.app.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import com.aibrowser.app.R
import com.aibrowser.app.ai.ChatController
import com.aibrowser.app.ai.TaskState
import com.aibrowser.app.databinding.ViewTaskCapsuleBinding

/**
 * 实时任务胶囊的渲染器。纯展示 + 一个停止按钮，状态由外部推进来，
 * 这样同一份 UI 既能放在 Activity 里，也能塞进系统悬浮窗。
 */
class TaskCapsule(
    private val b: ViewTaskCapsuleBinding,
    private val onClickCapsule: (() -> Unit)? = null
) {

    private var pulse: ObjectAnimator? = null
    private var showing = false

    init {
        b.capsuleStop.setOnClickListener { ChatController.stop() }
        if (onClickCapsule != null) {
            b.capsuleRoot.setOnClickListener { onClickCapsule.invoke() }
        }
    }

    fun render(state: TaskState) {
        // 圆点跟随当前配色
        runCatching {
            b.capsuleDot.backgroundTintList = b.root.context.brandColorState()
        }
        if (!state.visible) {
            hide()
            return
        }

        b.capsuleTitle.text = state.title.ifBlank { "AI 正在工作" }
        b.capsuleDetail.text = state.detail
        b.capsuleDetail.visibility = if (state.detail.isBlank()) View.GONE else View.VISIBLE
        b.capsuleStep.text = if (state.maxSteps > 0) "${state.step}/${state.maxSteps}" else ""
        b.capsuleRoot.isSelected = state.waitingConfirm

        if (!showing) {
            showing = true
            b.capsuleRoot.animate().cancel()
            b.capsuleRoot.visibility = View.VISIBLE
            b.capsuleRoot.alpha = 0f
            b.capsuleRoot.translationY = -dp(18).toFloat()
            b.capsuleRoot.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220)
                .start()
            startPulse()
        }
    }

    fun hide() {
        if (!showing) {
            b.capsuleRoot.visibility = View.GONE
            return
        }
        showing = false
        stopPulse()
        b.capsuleRoot.animate().cancel()
        b.capsuleRoot.animate()
            .alpha(0f)
            .translationY(-dp(18).toFloat())
            .setDuration(150)
            .withEndAction { b.capsuleRoot.visibility = View.GONE }
            .start()
    }

    fun destroy() {
        stopPulse()
    }

    private fun startPulse() {
        if (pulse != null) return
        pulse = ObjectAnimator.ofFloat(b.capsuleDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 620L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        b.capsuleDot.alpha = 1f
    }

    private fun dp(v: Int): Int =
        (v * b.root.resources.displayMetrics.density).toInt()
}
