package com.aibrowser.app.ui

import android.app.Activity
import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.Toast

/**
 * 界面层的小工具。
 *
 * 之所以收在这里：之前每个 Activity 都各写一份 dp()/toast()，键盘收起逻辑又散落在各处，
 * 于是出现了“开抽屉键盘不收”“发完消息键盘不收”这类问题。统一走这里。
 */

/** 收起软键盘并清掉焦点。抽抽屉、发消息、切页面前都该调一次。 */
fun Activity.hideIme() {
    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    val token = (currentFocus ?: window?.decorView)?.windowToken
    if (imm != null && token != null) {
        runCatching { imm.hideSoftInputFromWindow(token, 0) }
    }
    runCatching { currentFocus?.clearFocus() }
}

/** 弹一下软键盘（点输入框时才需要）。 */
fun Activity.showIme() {
    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
    val target = currentFocus ?: return
    runCatching { imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT) }
}

fun Context.toastShort(message: String) {
    if (message.isBlank()) return
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

