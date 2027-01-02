package com.aibrowser.app.ui

import android.os.Handler
import android.os.Looper
import android.text.util.Linkify
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aibrowser.app.R
import com.aibrowser.app.ai.ChatController
import com.aibrowser.app.ai.ChatItem
import com.aibrowser.app.ai.ChatObserver

/**
 * 对话气泡适配器。直接监听 ChatController 的增量事件，
 * 流式输出时只刷新变化的那一条，不会整表重绘。
 */
class ChatAdapter(
    private val onCopy: (String) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), ChatObserver {

    companion object {
        private const val TYPE_USER = 0
        private const val TYPE_AI = 1
        private const val TYPE_TOOL = 2
        private const val TYPE_NOTE = 3
private const val TYPE_FILES = 4
    }

    private val items: List<ChatItem> get() = ChatController.items
    /** 只给「第一次出现」的条目做入场动画；流式/重绑定不再重置位移，避免回答框上下跳。 */
    private val seenKeys = HashSet<String>()

    private val blinkHandler = Handler(Looper.getMainLooper())
    private var blinkOn = true
    private var blinking = false

    private val blinkRunnable = object : Runnable {
        override fun run() {
            blinkOn = !blinkOn
            val idx = items.indexOfFirst { it is ChatItem.Assistant && it.streaming }
            if (idx >= 0) notifyItemChanged(idx)
            blinkHandler.postDelayed(this, 520L)
        }
    }

    class UserHolder(v: View) : RecyclerView.ViewHolder(v) {
        val text: TextView = v.findViewById(R.id.txtUser)
        val time: TextView = v.findViewById(R.id.txtUserTime)
    }

    class AiHolder(v: View) : RecyclerView.ViewHolder(v) {
        val avatarBox: android.widget.FrameLayout = v.findViewById(R.id.avatarBox)
        val avatar: TextView = v.findViewById(R.id.txtAvatar)
        val brandIcon: ImageView = v.findViewById(R.id.imgBrand)
        val author: TextView = v.findViewById(R.id.txtAuthor)
        val time: TextView = v.findViewById(R.id.txtTime)
        val text: TextView = v.findViewById(R.id.txtAi)
        val images: android.widget.LinearLayout = v.findViewById(R.id.aiImages)
        val artifacts: android.widget.LinearLayout = v.findViewById(R.id.artifactRow)
        val meta: TextView = v.findViewById(R.id.txtMeta)
        val actionRow: android.widget.LinearLayout = v.findViewById(R.id.actionRow)
        val btnCopy: TextView = v.findViewById(R.id.btnCopy)
        val btnSelectAll: TextView = v.findViewById(R.id.btnSelectAll)
        val btnSelect: TextView = v.findViewById(R.id.btnSelect)
    }

    class FilesHolder(v: View) : RecyclerView.ViewHolder(v) {
        val row: android.widget.LinearLayout = v.findViewById(R.id.fileRow)
        val header: TextView = v.findViewById(R.id.txtFilesHeader)
    }

    class ToolHolder(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.imgToolState)
        val title: TextView = v.findViewById(R.id.txtToolTitle)
        val state: TextView = v.findViewById(R.id.txtToolState)
        val row: View = v.findViewById(R.id.toolRow)
    }

    class NoteHolder(v: View) : RecyclerView.ViewHolder(v) {
        val text: TextView = v.findViewById(R.id.txtNote)
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = when (items.getOrNull(position)) {
        is ChatItem.User -> TYPE_USER
        is ChatItem.Assistant -> TYPE_AI
        is ChatItem.ToolUse -> TYPE_TOOL
        is ChatItem.Files -> TYPE_FILES
        else -> TYPE_NOTE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_USER -> UserHolder(inflater.inflate(R.layout.item_chat_user, parent, false))
            TYPE_AI -> AiHolder(inflater.inflate(R.layout.item_chat_ai, parent, false))
            TYPE_FILES -> FilesHolder(
                inflater.inflate(R.layout.item_chat_files, parent, false)
            )
            TYPE_TOOL -> ToolHolder(inflater.inflate(R.layout.item_chat_tool, parent, false))
            else -> NoteHolder(inflater.inflate(R.layout.item_chat_note, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items.getOrNull(position) ?: return
        val ctx = holder.itemView.context
        // Ocean 3.0：仅新条目做一次轻微上浮淡入；更新/流式重绑定保持原位，避免回答框上下跳动
        holder.itemView.animate().cancel()
        if (seenKeys.add(item.key)) {
            val d = ctx.resources.displayMetrics.density
            holder.itemView.alpha = 0f
            holder.itemView.translationY = 10f * d
            holder.itemView.animate().alpha(1f).translationY(0f).setDuration(280)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2.2f)).start()
        } else {
            holder.itemView.alpha = 1f
            holder.itemView.translationY = 0f
        }
        try {

        when (holder) {
            is UserHolder -> {
                val m = item as? ChatItem.User ?: return
                holder.text.text = m.text
                holder.time.text = m.time
                holder.text.setOnLongClickListener {
                    onCopy(m.text)
                    true
                }
            }

            is AiHolder -> {
                val m = item as? ChatItem.Assistant ?: return
                // 连续多条 AI 消息只在第一条上显示头像，视觉上更干净
                holder.text.setTextIsSelectable(false)
                val prev = items.getOrNull(position - 1)
                // 找不到就用「当前接口」的品牌兜底，别直接掉到通用图标
                val brand = com.aibrowser.app.data.AiBrands.byKey(m.brand)
                    ?: run {
                        val ap = com.aibrowser.app.ai.AiProfileStore.active()
                        com.aibrowser.app.data.AiBrands.byKey(ap?.iconKey)
                            ?: com.aibrowser.app.data.AiBrands.of(ap?.model, ap?.baseUrl)
                    }
                // 复用前先复位，避免上一个 holder 的图标/底色残留在这一条上
                holder.brandIcon.imageTintList = null
                holder.brandIcon.setPadding(0, 0, 0, 0)
                holder.brandIcon.visibility = View.GONE
                holder.avatarBox.clipToOutline = false
                holder.avatarBox.visibility = View.VISIBLE

                holder.avatar.text = brand.mark
                holder.avatar.setTextColor(com.aibrowser.app.data.AiBrands.argbOn(brand))
                if (brand.image != 0) {
                    // 彩色图标：不 tint、不盖底色、不做 outline 裁剪
                    // （之前用 clipToOutline + 圆角背景，某些机型上 outline 为空会把图整块裁没）
                    holder.avatarBox.background = null
                    holder.avatarBox.clipToOutline = false
                    holder.brandIcon.imageTintList = null
                    holder.brandIcon.setImageResource(brand.image)
                    holder.brandIcon.setPadding(0, 0, 0, 0)
                    holder.brandIcon.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    holder.brandIcon.visibility = View.VISIBLE
                    holder.avatar.visibility = View.GONE
                } else if (brand.icon != 0) {
                    holder.avatarBox.background = com.aibrowser.app.data.AiBrands.badge(
                        brand, ctx.dp(32), ctx.dp(10)
                    )
                    holder.avatarBox.clipToOutline = false
                    holder.brandIcon.imageTintList = android.content.res.ColorStateList.valueOf(
                        android.graphics.Color.WHITE
                    )
                    holder.brandIcon.setPadding(ctx.dp(7), ctx.dp(7), ctx.dp(7), ctx.dp(7))
                    holder.brandIcon.setImageResource(brand.icon)
                    holder.brandIcon.visibility = View.VISIBLE
                    holder.avatar.visibility = View.GONE
                } else {
                    holder.avatarBox.background = com.aibrowser.app.data.AiBrands.badge(
                        brand, ctx.dp(32), ctx.dp(10)
                    )
                    holder.avatarBox.clipToOutline = false
                    holder.brandIcon.visibility = View.GONE
                    holder.avatar.visibility = View.VISIBLE
                }
                // 只有「上一条是同一个人说的」才隐藏头像；
                // 不同 AI 连续发言时各自显示自己的头像
                // 单聊里同一人连续发言可以省头像；
                // 协作模式下每条都必须显示，否则看起来像「图标没加载」
                val sameAuthor = (prev as? ChatItem.Assistant)?.author == m.author
                val forceShow = m.author.isNotBlank()
                holder.avatarBox.visibility =
                    if (sameAuthor && !forceShow) View.INVISIBLE else View.VISIBLE
                holder.avatarBox.setOnLongClickListener {
                    android.widget.Toast.makeText(
                        ctx,
                        "品牌=" + m.brand + " / 解析=" + brand.name + " / 作者=" + m.author,
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    true
                }

                holder.time.text = m.time
                // 协作模式下标出是谁在说话
                if (m.author.isBlank()) {
                    holder.author.visibility = View.GONE
                } else {
                    holder.author.visibility = View.VISIBLE
                    holder.author.text = m.author + " · " + brand.name
                    holder.author.setTextColor(brand.color)
                }

                // 「AI 思考 N 秒」：纯文字 + 闪烁点，不解析 Markdown，也不挂按钮
                if (m.thinking) {
                    holder.text.text = m.text + if (blinkOn) " ·" else "  "
                    holder.meta.visibility = View.GONE
                    holder.actionRow.visibility = View.GONE
                    holder.artifacts.visibility = View.GONE
                    holder.images.removeAllViews()
                    holder.images.visibility = View.GONE
                    return
                }

                // 代码块不直接铺在聊天里：抽出来做成预览卡
                val split = if (m.streaming) (m.text to emptyList<CodeArtifact>())
                else runCatching { Artifacts.split(m.text) }
                    .getOrElse { m.text to emptyList<CodeArtifact>() }
                val arts = split.second
                val shown = split.first
                val rendered = runCatching {
                    Markdown.render(
                        shown,
                        ctx.brandColor(),
                        ContextCompat.getColor(ctx, R.color.tool_card_text)
                    )
                }.getOrElse {
                    // 渲染失败就退回纯文本，不让一条消息炸掉整个列表
                    android.util.Log.e("ChatAdapter", "Markdown 渲染失败", it)
                    shown
                }
                holder.text.text = rendered
                holder.text.movementMethod = android.text.method.LinkMovementMethod.getInstance()
                holder.text.linksClickable = true
                Linkify.addLinks(holder.text, Linkify.WEB_URLS)
                if (m.streaming) {
                    holder.text.append(if (blinkOn) " ▌" else "  ")
                }
                holder.text.setOnLongClickListener {
                    onCopy(m.text)
                    true
                }
                // 每个代码块一张卡：可渲染的给预览，其它进代码查看窗
                // 底部小字 + 复制按钮
                holder.meta.text = m.meta
                holder.meta.visibility = if (m.meta.isBlank()) View.GONE else View.VISIBLE
                holder.actionRow.visibility = if (m.streaming) View.GONE else View.VISIBLE
                holder.btnCopy.setOnClickListener { onCopy(m.text) }
                holder.btnSelectAll.setOnClickListener {
                    holder.text.setTextIsSelectable(true)
                    holder.text.movementMethod = null
                    holder.text.requestFocus()
                    val s = holder.text.text
                    if (s is android.text.Spannable) {
                        android.text.Selection.selectAll(s)
                    }
                    holder.text.invalidate()
                }
                holder.btnSelect.setOnClickListener {
                    holder.text.setTextIsSelectable(true)
                    holder.text.movementMethod = null
                    holder.text.requestFocus()
                    android.widget.Toast.makeText(
                        ctx, "按住文字拖动，就能选一段", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }

                holder.artifacts.removeAllViews()
                holder.artifacts.visibility = if (arts.isEmpty()) View.GONE else View.VISIBLE
                if (arts.isNotEmpty()) {
                    val pad = (ctx.resources.displayMetrics.density * 12).toInt()
                    val gap = (ctx.resources.displayMetrics.density * 6).toInt()
                    arts.forEach { a ->
                        val chip = TextView(ctx).apply {
                            text = a.action() + "　" + a.label()
                            textSize = 12.5f
                            setTextColor(ContextCompat.getColor(ctx, R.color.chip_selected_text))
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            background = ContextCompat.getDrawable(ctx, R.drawable.bg_mode_chip)
                            setPadding(pad, gap, pad, gap)
                            val lp = android.widget.LinearLayout.LayoutParams(
                                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = gap }
                            layoutParams = lp
                            isClickable = true
                            setOnClickListener {
                                if (a.isRenderable) {
                                    HtmlPreviewActivity.start(ctx, a.code, a.label())
                                } else {
                                    HtmlPreviewActivity.startCode(ctx, a.code, a.lang.ifBlank { "代码" })
                                }
                            }
                        }
                        holder.artifacts.addView(chip)
                    }
                }

                // 云端返回的截图/多张图片：直接在主页面气泡里展示，点击全屏
                holder.images.removeAllViews()
                if (m.images.isEmpty()) {
                    holder.images.visibility = View.GONE
                } else {
                    holder.images.visibility = View.VISIBLE
                    val iw = ctx.dp(252)
                    m.images.forEach { url ->
                        val iv = ImageView(ctx).apply {
                            adjustViewBounds = true
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            maxHeight = ctx.dp(420)
                            background = ContextCompat.getDrawable(ctx, R.drawable.bg_ocean_glass)
                            clipToOutline = true
                            contentDescription = "云端截图"
                            layoutParams = android.widget.LinearLayout.LayoutParams(
                                iw, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = ctx.dp(7) }
                            setOnClickListener { CloudImageLoader.preview(ctx, url) }
                        }
                        holder.images.addView(iv)
                        CloudImageLoader.load(url, iv)
                    }
                }
            }

            is FilesHolder -> {
                val m = item as? ChatItem.Files ?: return
                holder.row.removeAllViews()
                holder.header.text = "本轮生成的文件 · " + m.paths.size + " 个"
                m.paths.forEach { path ->
                    val tv = TextView(ctx).apply {
                        text = "📄 " + path
                        textSize = 13f
                        setTextColor(ctx.brandColor())
                        setPadding(0, ctx.dp(7), 0, ctx.dp(7))
                        isClickable = true
                        setOnClickListener { FilePreview.start(ctx, path) }
                    }
                    holder.row.addView(tv)
                }
            }

            is ToolHolder -> {
                val m = item as? ChatItem.ToolUse ?: return
                // 单行显示：工具名 + 参数摘要
                holder.title.text = if (m.argsSummary.isBlank()) m.title
                else m.title + " · " + m.argsSummary
                when (m.status) {
                    ChatItem.ToolUse.STATUS_RUNNING -> {
                        holder.state.text = "进行中"
                        holder.icon.setImageResource(R.drawable.ic_refresh)
                        holder.icon.setColorFilter(
                            ContextCompat.getColor(ctx, R.color.tool_card_text)
                        )
                    }
                    ChatItem.ToolUse.STATUS_OK -> {
                        holder.state.text = "完成"
                        holder.icon.setImageResource(R.drawable.ic_check_circle)
                        holder.icon.setColorFilter(
                            ContextCompat.getColor(ctx, R.color.success_green)
                        )
                    }
                    ChatItem.ToolUse.STATUS_DENIED -> {
                        holder.state.text = "已拒绝"
                        holder.icon.setImageResource(R.drawable.ic_close)
                        holder.icon.setColorFilter(
                            ContextCompat.getColor(ctx, R.color.on_surface_variant)
                        )
                    }
                    else -> {
                        holder.state.text = "失败"
                        holder.icon.setImageResource(R.drawable.ic_error_circle)
                        holder.icon.setColorFilter(ContextCompat.getColor(ctx, R.color.error_red))
                    }
                }
                // 有返回内容时，点这一行弹窗看详情（长按复制）
                val hasResult = m.result.isNotBlank()
                holder.row.setOnClickListener(
                    if (!hasResult) null else View.OnClickListener {
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                            .setTitle(m.title)
                            .setMessage(m.result.take(6000))
                            .setPositiveButton("关闭", null)
                            .show()
                    }
                )
                holder.row.setOnLongClickListener {
                    if (hasResult) onCopy(m.result)
                    true
                }
            }

            is NoteHolder -> {
                val m = item as? ChatItem.Note ?: return
                holder.text.text = m.text
                holder.text.setTextColor(
                    ContextCompat.getColor(
                        ctx,
                        if (m.error) R.color.error_red else R.color.on_surface_variant
                    )
                )
            }
        }
        } catch (t: Throwable) {
            android.util.Log.e("ChatAdapter", "绑定失败", t)
        }
    }

    // ------------------------------------------------------------ 观察者回调

    override fun onItemsReset() {
        notifyDataSetChanged()
        syncBlink()
    }

    override fun onItemInserted(index: Int) {
        if (index in 0 until itemCount) notifyItemInserted(index) else notifyDataSetChanged()
        syncBlink()
    }

    override fun onItemChanged(index: Int) {
        if (index in 0 until itemCount) notifyItemChanged(index) else notifyDataSetChanged()
        syncBlink()
    }

    override fun onItemRemoved(index: Int) {
        if (index in 0..itemCount) notifyItemRemoved(index) else notifyDataSetChanged()
        syncBlink()
    }

    override fun onBusyChanged(busy: Boolean) = Unit

    override fun onStatusChanged(text: String) = Unit

    // ------------------------------------------------------------ 光标闪烁

    private fun syncBlink() {
        val shouldBlink = items.any { it is ChatItem.Assistant && it.streaming }
        if (shouldBlink && !blinking) {
            blinking = true
            blinkOn = true
            blinkHandler.postDelayed(blinkRunnable, 520L)
        } else if (!shouldBlink && blinking) {
            blinking = false
            blinkHandler.removeCallbacks(blinkRunnable)
        }
    }

    fun release() {
        blinking = false
        blinkHandler.removeCallbacks(blinkRunnable)
    }
}
