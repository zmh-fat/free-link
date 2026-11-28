package com.aibrowser.app.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.aibrowser.app.R
import com.aibrowser.app.ai.ChatController
import com.aibrowser.app.ai.ChatObserver
import com.aibrowser.app.ai.TaskState
import com.aibrowser.app.databinding.ViewUnifiedInputBinding

/**
 * 统一输入框。
 *
 * 手机端没有浏览器了，所以这里不再有「搜索 / AI」分流 —— 输入什么都交给 AI。
 */
class UnifiedInput(
    private val b: ViewUnifiedInputBinding,
    private val host: MainActivity,
    private val onSubmit: (text: String) -> Unit
) : ChatObserver {

    fun init() {
        b.btnSubmit.setOnClickListener { submit() }
        b.modeChip.setOnClickListener { host.showModePicker() }
        b.btnPhoto.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(host)
                .setTitle("添加")
                .setItems(arrayOf("图片（相册 / 拍照）", "文件（文本类）")) { _, which ->
                    if (which == 0) host.pickImageForAi() else host.pickFileForAi()
                }
                .show()
        }

        b.inputField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND ||
                actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_DONE
            ) {
                submit()
                true
            } else false
        }

        b.inputField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                refreshSubmitIcon()
            }
        })

        b.inputField.setOnFocusChangeListener { _, hasFocus ->
            b.unifiedRoot.setBackgroundResource(
                if (hasFocus) R.drawable.bg_search_field_focused else R.drawable.bg_search_field
            )
        }

        ChatController.attachObserver(this)
        refreshSubmitIcon()
    }

    fun detach() {
        ChatController.detach(this)
    }

    /** 模式选择已挪到顶部，输入框里这个胶囊不再显示 */
    fun hideModeChip() {
        b.modeChip.visibility = android.view.View.GONE
    }

    fun currentText(): String = b.inputField.text?.toString().orEmpty().trim()

    fun setText(text: String) {
        b.inputField.setText(text)
        b.inputField.setSelection(text.length)
    }

    fun clear() {
        b.inputField.setText("")
    }

    fun focus() {
        b.inputField.requestFocus()
        b.inputField.post {
            val imm = host.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(b.inputField, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun triggerSubmit() = submit()

    /** 刷新左侧模式标签（聊天 / 询问 / 完全权限 / 无障碍）。 */
    fun setModeLabel(label: String) {
        b.modeText.text = label
    }


    fun setInputEnabled(enabled: Boolean) {
        b.inputField.isEnabled = enabled
    }

    private fun submit() {
        // AI 正在干活时，这个按钮变成"停止"
        if (ChatController.busy) {
            ChatController.stop()
            return
        }
        val text = currentText()
        if (text.isEmpty()) {
            focus()
            return
        }
        onSubmit(text)
    }

    private fun refreshSubmitIcon() {
        b.btnSubmit.setImageResource(
            if (ChatController.busy) R.drawable.ic_stop_circle else R.drawable.ic_ai
        )
    }

    override fun onItemsReset() = Unit
    override fun onItemInserted(index: Int) = Unit
    override fun onItemChanged(index: Int) = Unit
    override fun onStatusChanged(text: String) = Unit
    override fun onTaskChanged(state: TaskState) = Unit

    override fun onBusyChanged(busy: Boolean) {
        refreshSubmitIcon()
    }
}
