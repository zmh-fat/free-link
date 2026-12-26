package com.aibrowser.app

/**
 * 品牌名集中地。
 *
 * 主版本是「Free net悦联」，特别版是「touchfish AI」。
 * 两个版本代码完全一样，只有 applicationId / 应用名 / 品牌文案不同，
 * 由 build flavor 决定，可以同时装在手机上互不干扰。
 */
object Brand {
    val IS_TOUCHFISH: Boolean = BuildConfig.EDITION == "touchfish"

    /** 完整名：Free net悦联 / touchfish AI */
    val NAME: String = if (IS_TOUCHFISH) "touchfish AI" else "Free net悦联"

    /** 短名：Free net / touchfish */
    val SHORT: String = if (IS_TOUCHFISH) "touchfish" else "Free net"

    /** 无障碍服务名 */
    val SERVICE: String = "$NAME 手机操控"
}
