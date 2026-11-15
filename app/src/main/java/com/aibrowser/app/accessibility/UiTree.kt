package com.aibrowser.app.accessibility

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

/** 一次屏幕快照：给模型看的文本 + 下标到节点的映射表。 */
class UiSnapshot(
    val text: String,
    val nodes: List<AccessibilityNodeInfo>,
    val packageName: String?,
    val activityClass: String?
)

/**
 * 把无障碍节点树压缩成 token 友好的文本。
 *
 * 只保留"有意义"的节点（有文字 / 可点击 / 可编辑 / 可滚动 / 有 id），
 * 并给每个节点编一个下标，AI 之后用 device_tap_element(index) 精确点击。
 */
object UiTree {

    private const val MAX_TEXT = 70

    fun dump(root: AccessibilityNodeInfo?, maxNodes: Int = 150, includeAll: Boolean = false): UiSnapshot {
        root ?: return UiSnapshot(
            "错误：拿不到当前屏幕的控件树。可能是无障碍服务刚被系统重启，或者当前界面不允许读取。",
            emptyList(), null, null
        )

        val nodes = ArrayList<AccessibilityNodeInfo>(maxNodes)
        val lines = ArrayList<String>(maxNodes)

        var pkg: String? = null
        var cls: String? = null

        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0

        while (stack.isNotEmpty() && nodes.size < maxNodes && visited < 3000) {
            val (node, depth) = stack.removeLast()
            visited++

            if (pkg == null) {
                node.packageName?.let { pkg = it.toString() }
            }

            if (isInteresting(node) || includeAll) {
                if (cls == null && node.isFocusable) {
                    node.className?.let { cls = it.toString() }
                }
                val idx = nodes.size
                nodes.add(node)
                lines.add(describe(idx, node))
            }

            // 后进先出：为了保持视觉顺序，子节点倒序压栈
            for (i in node.childCount - 1 downTo 0) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                stack.addLast(child to (depth + 1))
            }
        }

        val header = buildString {
            append("当前前台应用：").append(pkg ?: "未知").append('\n')
            append("屏幕上识别到 ").append(nodes.size).append(" 个关键控件")
            if (nodes.size >= maxNodes) append("（已截断，界面内容比这更多）")
            append('\n')
        }

        return UiSnapshot(header + lines.joinToString("\n"), nodes, pkg, cls)
    }

    private fun isInteresting(n: AccessibilityNodeInfo): Boolean {
        if (n.isClickable || n.isLongClickable || n.isEditable || n.isScrollable || n.isCheckable) return true
        if (!label(n).isNullOrEmpty()) return true
        val id = n.viewIdResourceName
        return !id.isNullOrEmpty() && (n.isFocusable || n.isEnabled)
    }

    private fun label(n: AccessibilityNodeInfo): String? {
        sequenceOf(
            runCatching { n.text?.toString() }.getOrNull(),
            runCatching { n.contentDescription?.toString() }.getOrNull(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { n.hintText?.toString() }.getOrNull()
            } else null
        ).forEach { raw ->
            val t = raw?.trim()
            if (!t.isNullOrEmpty()) return t
        }
        return null
    }

    private fun describe(index: Int, n: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        sb.append('[').append(index).append("] ")

        val cls = n.className?.toString()?.substringAfterLast('.') ?: "View"
        sb.append(cls)

        val text = label(n)
        if (!text.isNullOrEmpty()) {
            sb.append(" \"").append(text.take(MAX_TEXT).replace('\n', ' ')).append('"')
        }

        n.viewIdResourceName?.let { full ->
            val short = full.substringAfterLast('/')
            if (short.isNotEmpty()) sb.append(" #").append(short)
        }

        val flags = StringBuilder()
        if (n.isClickable) flags.append("click,")
        if (n.isLongClickable) flags.append("long,")
        if (n.isEditable) flags.append("edit,")
        if (n.isScrollable) flags.append("scroll,")
        if (n.isCheckable) flags.append(if (n.isChecked) "checked," else "unchecked,")
        if (n.isSelected) flags.append("selected,")
        if (!n.isEnabled) flags.append("disabled,")
        if (!n.isVisibleToUser) flags.append("offscreen,")
        if (flags.isNotEmpty()) {
            sb.append(" [").append(flags.toString().trimEnd(',')).append(']')
        }

        val rect = Rect()
        runCatching { n.getBoundsInScreen(rect) }
        sb.append(" @").append(rect.exactCenterX().toInt()).append(',').append(rect.exactCenterY().toInt())
        if (n.isScrollable || rect.width() > 400) {
            sb.append(" ").append(rect.width()).append('x').append(rect.height())
        }
        return sb.toString()
    }

    /** 在树里按文本查找节点（用于 tap_text / find_text）。 */
    fun findByText(root: AccessibilityNodeInfo?, text: String, exact: Boolean): List<AccessibilityNodeInfo> {
        root ?: return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        val needle = text.trim().lowercase()
        if (needle.isEmpty()) return out

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && out.size < 20 && visited < 3000) {
            val n = queue.removeFirst()
            visited++
            val l = label(n)?.lowercase()
            if (l != null) {
                val hit = if (exact) l == needle else l.contains(needle)
                if (hit) out.add(n)
            }
            for (i in 0 until n.childCount) {
                runCatching { n.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        return out
    }

    /** 按 viewId 短名查找。 */
    fun findById(root: AccessibilityNodeInfo?, id: String): List<AccessibilityNodeInfo> {
        root ?: return emptyList()
        val needle = id.substringAfterLast('/')
        return runCatching {
            root.findAccessibilityNodeInfosByViewId(needle)
        }.getOrNull() ?: emptyList()
    }
}
