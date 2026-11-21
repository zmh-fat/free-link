package com.aibrowser.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.aibrowser.app.data.AppTheme

/**
 * 所有界面的基类：先把「配色方案」对应的主题套上，再走正常生命周期。
 */
abstract class BaseActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(AppTheme.styleRes(this))
        super.onCreate(savedInstanceState)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        // 全局按压弹簧：只装一次，不改任何触摸逻辑
        runCatching { Motion.installAll(window.decorView) }
    }
}
