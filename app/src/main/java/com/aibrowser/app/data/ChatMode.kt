package com.aibrowser.app.data

import android.content.Context

/**
 * 对话模式。决定「AI 能做什么」和「做之前要不要问你」。
 */
enum class ChatMode(
    val id: String,
    val label: String,
    val short: String,
    val desc: String
) {
    CHAT(
        "chat", "聊天", "聊天",
        "只用文字回答，不调用任何工具。速度最快，也最安全。"
    ),
    ASK(
        "ask", "询问", "询问",
        "每次要动手（看屏幕、点击、拨号、写文件）之前都先弹窗问你。"
    ),
    FULL(
        "full", "完全权限", "全权",
        "所有操作直接执行，不再确认。只在你完全信任当前对话时用。"
    ),
    ACCESS(
        "access", "无障碍", "无障碍",
        "专为操控手机：读屏、点击、滑动、输入、启动应用免确认；" +
                "拨号、发短信、删除文件这类仍然会问你。"
    );

    companion object {
        fun byId(id: String?): ChatMode = when (id) {
            // 老版本把能力存成了模式，映射到最接近的权限
            "selfbuild" -> FULL
            "ptc", "extreme", "pc" -> ASK
            else -> entries.firstOrNull { it.id == id } ?: ASK
        }
    }
}

object ChatModeStore {

    private const val PREF = "chat_mode"
    private const val KEY = "current"

    fun current(ctx: Context): ChatMode =
        ChatMode.byId(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null))

    fun set(ctx: Context, mode: ChatMode) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, mode.id).apply()
    }
}
