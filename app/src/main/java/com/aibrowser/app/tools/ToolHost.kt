package com.aibrowser.app.tools

import android.app.Activity

/**
 * 工具层与界面之间的桥梁。由 MainActivity 实现，工具本身只管调用。
 */
interface ToolHost {

    val activity: Activity

    fun toast(message: String)

    /** 弹一个输入框问用户问题，挂起直到用户回答。 */
    suspend fun askUser(question: String): String

    /** 展示一张截图（AI 刚截的手机屏幕）。 */
    fun showImage(path: String, title: String)

    /** 无障碍服务是否已开启。 */
    fun accessibilityEnabled(): Boolean

    /** 引导用户去开无障碍服务。 */
    fun promptEnableAccessibility()

    /** 当前前台应用包名（用于上下文）。 */
    fun foregroundPackage(): String?

    /** 申请运行时权限，等用户点完再返回；已授权时直接返回 true。 */
    suspend fun ensurePermissions(vararg permissions: String): Boolean
}
