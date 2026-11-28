package com.aibrowser.app.data

import android.content.Context

/**
 * 能力开关（多选）。
 *
 * 和「权限模式」是两回事：
 *  - 权限模式决定「能不能动手、动手前问不问」—— 互斥，只能选一个
 *  - 能力开关决定「多给哪些手段」—— 可以任意叠加
 *
 * 比如：完全权限 + 自构造（能改自己代码）、询问 + PTC（能跑脚本但仍要确认）、
 * 任何模式 + 极限（省 token，但同时不挂工具）。
 */
object ChatFlags {

    private const val PREF = "chat_flags"
    private const val K_SELF_BUILD = "self_build"
    private const val K_PTC = "ptc"
    private const val K_EXTREME = "extreme"
    private const val K_HUMAN = "human"
    private const val K_SPLIT = "split"

    /** 能读写自己的源码 */
    fun selfBuild(ctx: Context): Boolean = get(ctx, K_SELF_BUILD)

    /** 能跑整段脚本（script_run） */
    fun ptc(ctx: Context): Boolean = get(ctx, K_PTC)

    /** 极限省 token：英文思考 + 极简 + 不挂工具 */
    fun extreme(ctx: Context): Boolean = get(ctx, K_EXTREME)

    fun set(ctx: Context, key: String, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(key, on).apply()
    }

    /** 拟人：说话像真人（重层） */
    fun human(ctx: Context): Boolean = get(ctx, K_HUMAN)

    /** 分段连发：一条回复拆成几条发出去（默认关） */
    fun splitMessages(ctx: Context): Boolean = get(ctx, K_SPLIT)

    fun setHuman(ctx: Context, on: Boolean) = set(ctx, K_HUMAN, on)
    fun setSplitMessages(ctx: Context, on: Boolean) = set(ctx, K_SPLIT, on)

    fun setSelfBuild(ctx: Context, on: Boolean) = set(ctx, K_SELF_BUILD, on)
    fun setPtc(ctx: Context, on: Boolean) = set(ctx, K_PTC, on)
    fun setExtreme(ctx: Context, on: Boolean) = set(ctx, K_EXTREME, on)

    private fun get(ctx: Context, key: String): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(key, false)

    /** 给模式按钮用的后缀，例如「+自造 +极限」；没有则空串 */
    fun suffix(ctx: Context): String = buildString {
        if (selfBuild(ctx)) append(" +自造")
        if (ptc(ctx)) append(" +PTC")
        if (extreme(ctx)) append(" +极限")
        if (human(ctx)) append(" +拟人")
    }
}
