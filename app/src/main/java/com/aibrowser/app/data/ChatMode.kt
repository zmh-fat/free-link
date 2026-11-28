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
    ),
    SELF_BUILD(
        "selfbuild", "自构造", "自造",
        "可以改自己的源码：读代码、写补丁到自构造工作区、跑脚本验证。" +
                "手机端不编译，改完要回电脑端合并构建。"
    ),
    EXTREME(
        "extreme", "极限", "极限",
        "极致省 token：不调用工具，极简回复，英文思考后只给中文结论。"
    ),
    PTC(
        "ptc", "PTC 模式", "PTC",
        "把任务写成一段完整脚本，一次性跑完再返回结果。" +
                "适合批量处理，比一条条命令快得多。"
    );

    companion object {
        fun byId(id: String?): ChatMode =
            entries.firstOrNull { it.id == id } ?: ASK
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
