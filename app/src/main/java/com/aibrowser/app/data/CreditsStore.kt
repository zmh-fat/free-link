package com.aibrowser.app.data

import android.content.Context

/**
 * Candy AI 的内置额度，单位 Credits。
 *
 * 这是本地的用量台账，不是服务端账单 —— 每次成功回答扣 1 Credit，
 * 用完会提示用户切到自己的接口。数据存在本地，卸载重装会复位。
 */
object CreditsStore {

    private const val PREF = "candy_credits"
    private const val KEY_BALANCE = "balance"
    private const val KEY_USED = "used"

    /** 初始赠送额度 */
    const val INITIAL = 1000

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun balance(ctx: Context): Int = prefs(ctx).getInt(KEY_BALANCE, INITIAL)

    fun used(ctx: Context): Int = prefs(ctx).getInt(KEY_USED, 0)

    /** 扣额度，返回扣完剩下的。不会扣成负数。 */
    fun spend(ctx: Context, amount: Int = 1): Int {
        val p = prefs(ctx)
        val left = (p.getInt(KEY_BALANCE, INITIAL) - amount).coerceAtLeast(0)
        p.edit()
            .putInt(KEY_BALANCE, left)
            .putInt(KEY_USED, p.getInt(KEY_USED, 0) + amount)
            .apply()
        return left
    }

    fun reset(ctx: Context) {
        prefs(ctx).edit().putInt(KEY_BALANCE, INITIAL).putInt(KEY_USED, 0).apply()
    }

    fun summary(ctx: Context): String =
        "剩余 ${balance(ctx)} Credits（已用 ${used(ctx)}）"
}
