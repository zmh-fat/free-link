package com.aibrowser.app.tools

import com.aibrowser.app.Brand

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.aibrowser.app.accessibility.AutoAccessibilityService
import com.aibrowser.app.accessibility.UiTree
import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 通过无障碍服务操控手机。
 *
 * 这些工具会真正改变手机状態，因此每个都标记 requiresConfirmation = true，
 * 由 AgentEngine 在执行前弹窗征求用户同意（用户可在设置里关掉确认）。
 */
class DeviceTools(private val host: ToolHost) {

    private var lastNodes: List<AccessibilityNodeInfo> = emptyList()
    private var lastPackage: String? = null

    private data class AppEntry(val label: String, val packageName: String, val activity: String)

    private var appCache: List<AppEntry>? = null

    private fun service(): AutoAccessibilityService? = AutoAccessibilityService.instance

    private fun noService(): String =
        "错误：无障碍服务没有开启，读不到也操作不了屏幕。" +
                "请先请用户打开「${Brand.NAME} → 设置 → 手机操控权限」开启服务，然后再试。"

    private fun err(msg: String) = "错误：$msg"

    // ------------------------------------------------------------------ 工具集合

    fun create(): List<AiTool> = listOf(
        screenTree(), currentApp(), tap(), tapElement(), tapText(), longPress(), swipe(),
        scroll(), inputText(), pressKey(), openApp(), listApps(), screenshot(), wait(),
        notifications(), clipboardGet(), clipboardSet(), findText()
    )

    // ------------------------------------------------------------------ 只读

    private fun screenTree() = AiTool(
        name = "device_screen_tree",
        description = "读取当前手机屏幕上的控件树（文字、按钮、输入框、可滚动区域），" +
                "每个控件带一个下标和屏幕坐标。操作手机前先用它看清当前界面。",
        parameters = P.obj(
            mapOf(
                "include_all" to P.bool("是否包含没有文字也不可交互的布局节点，默认 false", default = false)
            )
        ),
        summarize = { "读取当前屏幕" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            svc.refresh()
            val snap = UiTree.dump(
                svc.rootNode,
                includeAll = Args.bool(args, "include_all", false)
            )
            lastNodes = snap.nodes
            lastPackage = snap.packageName
            snap.text
        }
    )

    private fun currentApp() = AiTool(
        name = "device_current_app",
        description = "查看当前前台应用是什么。",
        parameters = P.obj(emptyMap()),
        summarize = { "查看当前前台应用" },
        executor = {
            val svc = service() ?: return@AiTool noService()
            val pkg = svc.currentPackage ?: svc.rootNode?.packageName?.toString()
            val label = pkg?.let { runCatching {
                val pm = host.activity.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString()
            }.getOrNull() }
            "当前前台应用：${label ?: "未知"}${if (pkg != null) "（$pkg）" else ""}"
        }
    )

    private fun listApps() = AiTool(
        name = "device_list_apps",
        description = "列出手机上已安装的应用（名称 + 包名），可以用来确认应用的确切名字。",
        parameters = P.obj(
            mapOf("query" to P.str("按名称或包名过滤，可省略"))
        ),
        summarize = { "列出已安装应用" },
        executor = { args ->
            val q = Args.str(args, "query")?.lowercase()
            val apps = loadApps()
            val filtered = if (q.isNullOrBlank()) apps
            else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
            if (filtered.isEmpty()) return@AiTool "没有匹配「${Args.str(args, "query")}」的应用"
            val sb = StringBuilder("共 ${filtered.size} 个应用：\n")
            filtered.take(120).forEach { sb.append(it.label).append(" — ").append(it.packageName).append('\n') }
            if (filtered.size > 120) sb.append("…（还有 ${filtered.size - 120} 个，可用 query 缩小范围）")
            sb.toString()
        }
    )

    private fun screenshot() = AiTool(
        name = "device_screenshot",
        description = "截取当前手机屏幕并展示给用户。注意：截图会显示在用户界面上，你自己看不到图片内容，" +
                "要看界面结构请用 device_screen_tree。",
        parameters = P.obj(emptyMap()),
        summarize = { "截屏" },
        executor = {
            val svc = service() ?: return@AiTool noService()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                return@AiTool err("截图需要 Android 11 及以上系统")
            }
            val dir = File(host.activity.cacheDir, "screenshots").apply { mkdirs() }
            val file = File(dir, "shot_${System.currentTimeMillis()}.png")
            val bmp = svc.screenshot(file)
            if (bmp == null) {
                err("截图失败，可能是当前界面禁止截屏（例如支付页面）")
            } else {
                withContext(Dispatchers.Main) { host.showImage(file.absolutePath, "AI 截屏") }
                "已截屏并展示给用户：${file.absolutePath}（${bmp.width}x${bmp.height}）"
            }
        }
    )

    private fun wait() = AiTool(
        name = "device_wait",
        description = "等待若干毫秒，用于让界面动画 / 加载完成后再继续。",
        parameters = P.obj(
            mapOf("ms" to P.int("等待毫秒数，默认 800", default = 800, min = 100, max = 15000))
        ),
        summarize = { "等待 " + it.optInt("ms", 800) + "ms" },
        executor = { args ->
            val ms = Args.int(args, "ms", 800).coerceIn(100, 15000)
            delay(ms.toLong())
            "已等待 ${ms}ms"
        }
    )

    private fun notifications() = AiTool(
        name = "device_notifications",
        description = "查看最近收到的通知内容（需要无障碍服务已开启一段时间才会积累）。",
        parameters = P.obj(emptyMap()),
        summarize = { "查看最近的手机通知" },
        executor = {
            service() ?: return@AiTool noService()
            val list = AutoAccessibilityService.notifications()
            if (list.isEmpty()) "最近没有捕获到通知。"
            else "最近 ${list.size} 条通知：\n" + list.joinToString("\n") { "• $it" }
        }
    )

    private fun clipboardGet() = AiTool(
        name = "device_clipboard_get",
        description = "读取手机剪贴板里的文字。",
        parameters = P.obj(emptyMap()),
        summarize = { "读取剪贴板" },
        executor = {
            val cm = host.activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
            val clip = cm.primaryClip
            if (clip == null || clip.itemCount == 0) "剪贴板是空的"
            else {
                val text = clip.getItemAt(0).coerceToText(host.activity).toString()
                if (text.isBlank()) "剪贴板里没有文字内容" else "剪贴板内容：\n$text"
            }
        }
    )

    private fun clipboardSet() = AiTool(
        name = "device_clipboard_set",
        description = "把一段文字写入手机剪贴板，方便用户在别的应用里粘贴。",
        parameters = P.obj(
            mapOf("text" to P.str("要写入剪贴板的文字")),
            listOf("text")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "写入剪贴板：" + it.optString("text").take(30) },
        executor = { args ->
            val text = Args.str(args, "text") ?: return@AiTool err("缺少 text 参数")
            val cm = host.activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText(Brand.NAME, text))
            "已写入剪贴板"
        }
    )

    private fun findText() = AiTool(
        name = "device_find_text",
        description = "在当前屏幕的控件树里查找包含指定文字的控件，返回它们的下标和坐标。",
        parameters = P.obj(
            mapOf(
                "text" to P.str("要查找的文字"),
                "exact" to P.bool("是否完全相等，默认 false", default = false)
            ),
            listOf("text")
        ),
        summarize = { "屏幕上查找「" + it.optString("text").take(30) + "」" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val text = Args.str(args, "text") ?: return@AiTool err("缺少 text 参数")
            svc.refresh()
            val snap = UiTree.dump(svc.rootNode)
            lastNodes = snap.nodes
            val exact = Args.bool(args, "exact", false)
            val matches = snap.nodes.withIndex().filter { (_, n) ->
                val label = nodeLabel(n)?.lowercase() ?: return@filter false
                val needle = text.lowercase()
                if (exact) label == needle else label.contains(needle)
            }
            if (matches.isEmpty()) return@AiTool "屏幕上没有找到包含「$text」的控件"
            val sb = StringBuilder("找到 ${matches.size} 个匹配：\n")
            matches.take(20).forEach { (i, n) ->
                val r = android.graphics.Rect()
                n.getBoundsInScreen(r)
                sb.append('[').append(i).append("] \"").append(nodeLabel(n)).append("\" @(")
                    .append(r.exactCenterX().toInt()).append(',').append(r.exactCenterY()).append(")\n")
            }
            sb.toString()
        }
    )

    // ------------------------------------------------------------------ 会改变状态

    private fun tap() = AiTool(
        name = "device_tap",
        description = "点击手机屏幕上的指定坐标。坐标要基于 device_screen_tree 给出的屏幕尺寸。",
        parameters = P.obj(
            mapOf(
                "x" to P.int("横坐标像素", min = 0),
                "y" to P.int("纵坐标像素", min = 0)
            ),
            listOf("x", "y")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "点击坐标 (" + it.optInt("x") + "," + it.optInt("y") + ")" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val x = Args.int(args, "x", -1).toFloat()
            val y = Args.int(args, "y", -1).toFloat()
            if (x < 0 || y < 0) return@AiTool err("x、y 必须是非负整数")
            val ok = svc.tap(x, y)
            if (ok) "已点击 ($x, $y)。建议接着用 device_screen_tree 确认结果。" else err("点击手势没有被系统接受")
        }
    )

    private fun tapElement() = AiTool(
        name = "device_tap_element",
        description = "点击 device_screen_tree 列出的第 index 个控件。这比按坐标点击更可靠。",
        parameters = P.obj(
            mapOf("index" to P.int("控件下标，来自 device_screen_tree", min = 0)),
            listOf("index")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "点击控件 #" + it.optInt("index") },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val idx = Args.int(args, "index", -1)
            if (idx < 0 || idx >= lastNodes.size) {
                return@AiTool err("控件下标 $idx 无效。请先调用 device_screen_tree 获取最新的控件列表。")
            }
            val node = lastNodes[idx]
            val label = nodeLabel(node)
            val ok = svc.clickNode(node)
            if (ok) "已点击控件 #$idx${if (label.isNullOrBlank()) "" else "「$label」"}。建议接着读一次屏幕确认结果。"
            else err("控件 #$idx 点击失败，可能界面已经变化，请重新读取屏幕")
        }
    )

    private fun tapText() = AiTool(
        name = "device_tap_text",
        description = "在当前屏幕上找到包含指定文字的控件并点击它。",
        parameters = P.obj(
            mapOf(
                "text" to P.str("控件上的文字"),
                "exact" to P.bool("是否完全相等，默认 false", default = false)
            ),
            listOf("text")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "点击「" + it.optString("text").take(30) + "」" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val text = Args.str(args, "text") ?: return@AiTool err("缺少 text 参数")
            svc.refresh()
            val matches = UiTree.findByText(svc.rootNode, text, Args.bool(args, "exact", false))
            if (matches.isEmpty()) return@AiTool err("屏幕上没有找到包含「$text」的控件，请先用 device_screen_tree 看看当前界面")
            val node = matches.first()
            val label = nodeLabel(node)
            val ok = svc.clickNode(node)
            if (ok) "已点击「${label ?: text}」" else err("找到控件但点击失败，请重试或改用坐标点击")
        }
    )

    private fun longPress() = AiTool(
        name = "device_long_press",
        description = "长按屏幕上的指定坐标。",
        parameters = P.obj(
            mapOf(
                "x" to P.int("横坐标像素", min = 0),
                "y" to P.int("纵坐标像素", min = 0),
                "duration_ms" to P.int("按住时长，默认 700", default = 700, min = 300, max = 5000)
            ),
            listOf("x", "y")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "长按 (" + it.optInt("x") + "," + it.optInt("y") + ")" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val x = Args.int(args, "x", -1).toFloat()
            val y = Args.int(args, "y", -1).toFloat()
            if (x < 0 || y < 0) return@AiTool err("x、y 必须是非负整数")
            val ok = svc.longPress(x, y, Args.int(args, "duration_ms", 700).toLong())
            if (ok) "已长按 ($x, $y)" else err("长按手势没有被系统接受")
        }
    )

    private fun swipe() = AiTool(
        name = "device_swipe",
        description = "在屏幕上滑动，从 (x1,y1) 划到 (x2,y2)。",
        parameters = P.obj(
            mapOf(
                "x1" to P.int("起点横坐标", min = 0),
                "y1" to P.int("起点纵坐标", min = 0),
                "x2" to P.int("终点横坐标", min = 0),
                "y2" to P.int("终点纵坐标", min = 0),
                "duration_ms" to P.int("滑动时长，默认 320", default = 320, min = 50, max = 5000)
            ),
            listOf("x1", "y1", "x2", "y2")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "从 (" + it.optInt("x1") + "," + it.optInt("y1") + ") 滑到 (" + it.optInt("x2") + "," + it.optInt("y2") + ")" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val ok = svc.swipe(
                Args.int(args, "x1", -1).toFloat(),
                Args.int(args, "y1", -1).toFloat(),
                Args.int(args, "x2", -1).toFloat(),
                Args.int(args, "y2", -1).toFloat(),
                Args.int(args, "duration_ms", 320).toLong()
            )
            if (ok) "已滑动" else err("滑动手势没有被系统接受")
        }
    )

    private fun scroll() = AiTool(
        name = "device_scroll",
        description = "在当前界面上下滚动。优先使用界面的可滚动容器；没有可滚动容器时退化成滑动手势。",
        parameters = P.obj(
            mapOf(
                "direction" to P.str("滚动方向", enum = listOf("down", "up", "top", "bottom"))
            ),
            listOf("direction")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "界面向" + it.optString("direction") + "滚动" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val dir = (Args.str(args, "direction") ?: "down").lowercase()
            svc.refresh()
            val scrollable = svc.findScrollable()
            if (scrollable != null && (dir == "down" || dir == "up")) {
                val ok = svc.scrollNode(scrollable, forward = dir == "down")
                if (ok) return@AiTool "已滚动界面（${if (dir == "down") "向下" else "向上"}）"
            }
            // 手势兜底
            val dm = host.activity.resources.displayMetrics
            val cx = dm.widthPixels / 2f
            val top = dm.heightPixels * 0.28f
            val bottom = dm.heightPixels * 0.76f
            val ok = when (dir) {
                "up" -> svc.swipe(cx, top, cx, bottom, 300)
                "top" -> svc.swipe(cx, top, cx, bottom, 120)
                "bottom" -> svc.swipe(cx, bottom, cx, top, 120)
                else -> svc.swipe(cx, bottom, cx, top, 300)
            }
            if (ok) "已滑动手势滚动界面" else err("滚动失败，界面可能不能滚动")
        }
    )

    private fun inputText() = AiTool(
        name = "device_input_text",
        description = "往当前聚焦的输入框写入文字。使用前请先用 device_tap 点一下输入框让它获得焦点。",
        parameters = P.obj(
            mapOf(
                "text" to P.str("要输入的文字"),
                "submit" to P.bool("输入后是否按回车/搜索，默认 false", default = false)
            ),
            listOf("text")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "输入「" + it.optString("text").take(30) + "」" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val text = Args.str(args, "text") ?: return@AiTool err("缺少 text 参数")
            val focused = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: return@AiTool err("当前没有聚焦的输入框。请先用 device_tap 点一下输入框，再调用本工具。")
            val ok = svc.setText(focused, text)
            if (!ok) return@AiTool err("写入文字失败，该输入框可能不允许通过无障碍设置文本")
            var extra = ""
            if (Args.bool(args, "submit", false)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val submitted = runCatching {
                        focused.performAction(
                            AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                        )
                    }.getOrDefault(false)
                    extra = if (submitted) "，并已按下回车" else "（回车未能发送，可改用 device_press_key 或点击搜索按钮）"
                } else {
                    extra = "（当前系统版本不支持模拟回车，请点击搜索按钮）"
                }
            }
            "已输入「$text」$extra"
        }
    )

    private fun pressKey() = AiTool(
        name = "device_press_key",
        description = "按下系统按键：back（返回）、home（回桌面）、recents（最近任务）、notifications（下拉通知栏）。",
        parameters = P.obj(
            mapOf(
                "key" to P.str("要按的键", enum = listOf("back", "home", "recents", "notifications"))
            ),
            listOf("key")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "按下 " + it.optString("key") + " 键" },
        executor = { args ->
            val svc = service() ?: return@AiTool noService()
            val action = when ((Args.str(args, "key") ?: "").lowercase()) {
                "back" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                "home" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                "recents" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
                "notifications" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                else -> return@AiTool err("key 只支持 back / home / recents / notifications")
            }
            val ok = svc.performGlobalAction(action)
            if (ok) "已按键" else err("按键没有被系统接受")
        }
    )

    private fun openApp() = AiTool(
        name = "device_open_app",
        description = "启动一个已安装的应用。传应用名称（中文或英文）或包名均可。",
        parameters = P.obj(
            mapOf("name" to P.str("应用名称或包名，例如「微信」「com.tencent.mm」")),
            listOf("name")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "启动应用「" + it.optString("name").take(30) + "」" },
        executor = { args ->
            val name = Args.str(args, "name") ?: return@AiTool err("缺少 name 参数")
            val apps = loadApps()
            val needle = name.lowercase().trim()
            val target = apps.firstOrNull { it.packageName.equals(name, true) }
                ?: apps.firstOrNull { it.label.equals(name, true) }
                ?: apps.firstOrNull { it.label.lowercase().contains(needle) }
                ?: return@AiTool err("没有找到叫「$name」的应用。可以用 device_list_apps 查看已安装应用。")
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(target.packageName, target.activity)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            val ok = runCatching { host.activity.startActivity(intent) }.isSuccess
            if (ok) "已启动「${target.label}」。稍等片刻后用 device_screen_tree 看看界面。"
            else err("启动「${target.label}」失败")
        }
    )

    // ------------------------------------------------------------------ 辅助

    private fun nodeLabel(n: AccessibilityNodeInfo): String? {
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            n.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    private fun loadApps(): List<AppEntry> {
        appCache?.let { return it }
        val pm = host.activity.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrElse { emptyList() }

        val list = resolved.mapNotNull { ri ->
            val activityName = ri.activityInfo?.name ?: return@mapNotNull null
            val pkg = ri.activityInfo.packageName ?: return@mapNotNull null
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            AppEntry(label, pkg, activityName)
        }.distinctBy { it.packageName }
            .sortedBy { it.label }

        appCache = list
        return list
    }

    /** 供外部（例如对话界面）复用 */
    fun invalidateAppCache() {
        appCache = null
    }

    companion object {
        fun isReady(): Boolean = AutoAccessibilityService.isEnabled()
    }
}
