package com.aibrowser.app.ui

import android.animation.AnimatorInflater
import android.view.View
import android.view.ViewGroup
import com.aibrowser.app.R

/**
 * 动效系统。
 *
 * 用 StateListAnimator 做按压弹簧，而不是 OnTouchListener ——
 * 后者要吞掉触摸事件，很容易把 RecyclerView / 链接点击弄坏。
 */
object Motion {

    /** 给这个 View 装上「按下缩小、松手弹回」。 */
    fun spring(v: View) {
        runCatching {
            v.stateListAnimator = AnimatorInflater.loadStateListAnimator(
                v.context, R.animator.press_spring
            )
        }
    }

    /** 递归给所有可点击控件装上弹簧。 */
    fun installAll(root: View) {
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) installAll(root.getChildAt(i))
        }
        if (root.isClickable && root.stateListAnimator == null) spring(root)
    }
}
