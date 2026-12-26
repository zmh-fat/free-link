package com.aibrowser.app.ui

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.aibrowser.app.BuildConfig
import com.aibrowser.app.R
import com.aibrowser.app.accessibility.AutoAccessibilityService
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.data.AppTheme
import com.aibrowser.app.data.Settings
import com.aibrowser.app.databinding.ActivitySettingsBinding
import com.aibrowser.app.overlay.CapsuleOverlayService
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.provider.Settings as AndroidSettings

/**
 * 设置页。选项较多，用代码拼装成"分组卡片"，比一整个大 XML 更好维护，
 * 视觉上也比一堆裸行更整齐。
 */
class SettingsActivity : BaseActivity() {

    private lateinit var binding: ActivitySettingsBinding

    /** 当前分组卡片；addRow / addSwitch 都往它里面塞。 */
    private var group: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.btnBack.setOnClickListener { finish() }
        build()
    }

    override fun onResume() {
        super.onResume()
        build()
    }

    // ------------------------------------------------------------------ 页面装配

    private fun build() {
        binding.container.removeAllViews()
        group = null

        // ---------------- Ocean 账号 ----------------
        section("Ocean 账号", R.drawable.ic_set_wave)
        val tfOn = com.aibrowser.app.data.TouchFishAuth.loggedIn(this)
        addRow(
            title = "账号与登录",
            summary = if (tfOn) "TouchFish 账号：" + com.aibrowser.app.data.TouchFishAuth.displayName(this) +
                    "（GitHub / Google 均可）"
            else "一个账号登录所有 TouchFish AI 服务，支持 GitHub / Google",
            value = if (tfOn) "已登录" else "去登录",
            icon = R.drawable.ic_set_wave,
            onClick = { startActivity(android.content.Intent(this, AuthActivity::class.java)) }
        )
        val logged = com.aibrowser.app.data.OceanAccount.loggedIn(this)
        val contact = com.aibrowser.app.data.OceanAccount.contact(this)
        addRow(
            title = "登录状态",
            icon = R.drawable.ic_set_key,
            summary = if (logged) "已登录：" + contact + "（" +
                    com.aibrowser.app.data.OceanAccount.userId(this) + "）"
            else "未登录。对话需要先登录，点这里输入手机号或邮箱。",
            value = if (logged) "退出" else "登录",
            onClick = {
                if (logged) {
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle("退出登录？")
                        .setMessage("退出后需要重新登录才能对话。")
                        .setPositiveButton("退出") { _, _ ->
                            com.aibrowser.app.data.OceanAccount.logoutRemote(this)
                            build()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    showLoginDialog()
                }
            }
        )
        addRow(
            title = "本周名额",
            icon = R.drawable.ic_set_ticket,
            summary = "对话仅在每周六 18:00–22:00 开放，每周 20 个名额。点开查看与抢名额。",
            value = "查看",
            onClick = { showSlotDialog() }
        )

        // ---------------- AI 接口 ----------------
        section("AI 接口", R.drawable.ic_set_plug)
        val active = AiProfileStore.active()
        addRow(
            title = "接口配置",
            icon = R.drawable.ic_set_plug,
            summary = "可以保存多套配置随时切换",
            value = active?.name ?: "未配置",
            onClick = { startActivity(Intent(this, AiProfileActivity::class.java)) }
        )
        addSwitch(
            title = "操控手机前需要我确认",
            icon = R.drawable.ic_set_shield,
            summary = "关闭后 AI 执行点击、发短信等操作将不再询问",
            get = { Settings.confirmDeviceActions },
            set = { Settings.confirmDeviceActions = it }
        )
        addRow(
            title = "Agent 最大步数",
            icon = R.drawable.ic_set_steps,
            summary = "一次提问里 AI 最多连续执行多少步操作",
            value = Settings.agentMaxSteps.toString(),
            onClick = {
                askNumber("Agent 最大步数", Settings.agentMaxSteps, 1, 60) {
                    Settings.agentMaxSteps = it
                    build()
                }
            }
        )
        addRow(
            title = "每步之间的等待时间",
            icon = R.drawable.ic_set_clock,
            summary = "让页面 / 界面稳定下来再继续，单位毫秒",
            value = "${Settings.agentSettleMs} ms",
            onClick = {
                askNumber("等待时间（毫秒）", Settings.agentSettleMs, 0, 5000) {
                    Settings.agentSettleMs = it
                    build()
                }
            }
        )

        // ---------------- 手机操控 ----------------
        section("手机操控权限", R.drawable.ic_set_phone)
        val accOn = AutoAccessibilityService.isEnabled()
        addRow(
            title = "无障碍服务",
            icon = R.drawable.ic_set_hand,
            summary = if (accOn) {
                "已开启，AI 可以读屏、点击、滑动、输入。每次改变手机状态的操作都会先问你。"
            } else {
                "未开启。开启后 AI 才能操作手机上的其它应用。"
            },
            value = if (accOn) "已开启" else "去开启",
            onClick = { openAccessibilitySettings() }
        )

        val overlayOn = CapsuleOverlayService.canOverlay(this)
        addRow(
            title = "悬浮任务胶囊",
            icon = R.drawable.ic_set_capsule,
            summary = if (overlayOn) {
                "已授权。AI 在微信等其它应用里操作时，屏幕顶部会显示实时进度，可随时喊停。"
            } else {
                "未授权。授权后即使 AI 切到别的应用，你也能看到它在做什么。"
            },
            value = if (overlayOn) "已开启" else "去授权",
            onClick = { CapsuleOverlayService.openPermissionPage(this) }
        )

        val rootOn = com.aibrowser.app.data.ShellPref.useRoot(this)
        val suExists = com.aibrowser.app.data.ShellPref.hasSu()
        addRow(
            title = "以 root 执行 shell",
            icon = R.drawable.ic_set_lock,
            summary = when {
                !suExists -> "本机没检测到 su。开启后会自动退回普通权限执行。"
                rootOn -> "已开启。shell 命令会通过 su 执行，首次需要你的 root 管理器授权。"
                else -> "关闭。命令以普通应用权限执行，碰不到 /data 里别的应用。"
            },
            value = if (rootOn) "已开启" else "关闭",
            onClick = {
                MaterialAlertDialogBuilder(this)
                    .setTitle(if (rootOn) "关闭 root 执行？" else "开启 root 执行？")
                    .setMessage(
                        if (rootOn) {
                            "关闭后 shell 命令回到普通应用权限。"
                        } else {
                            "开启后，「完全权限」模式里的 shell 命令会尝试 su -c。" +
                                    "首次执行时你的 root 管理器会弹授权框。\n\n" +
                                    "每次执行仍然会先问你确认。"
                        }
                    )
                    .setPositiveButton("确定") { _, _ ->
                        com.aibrowser.app.data.ShellPref.setUseRoot(this, !rootOn)
                        build()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        )

        // ---------------- 拟人 ----------------
        section("拟人", R.drawable.ic_set_mask)
        val humanOn = com.aibrowser.app.data.ChatFlags.human(this)
        val persona = com.aibrowser.app.data.PersonaStore.get(this)
        addRow(
            title = "拟人模式",
            icon = R.drawable.ic_set_mask,
            summary = if (humanOn) "已开启。说话像真人：短句、口语、不列清单。"
            else "关闭。开启后 AI 会用日常语气聊天，而不是输出报告。",
            value = if (humanOn) "已开启" else "关闭",
            onClick = {
                com.aibrowser.app.data.ChatFlags.setHuman(this, !humanOn)
                if (!humanOn && com.aibrowser.app.data.ChatFlags.extreme(this)) {
                    com.aibrowser.app.data.ChatFlags.setExtreme(this, false)
                }
                build()
            }
        )
        addRow(
            title = "人格设定",
            icon = R.drawable.ic_set_dna,
            summary = "名字「" + persona.name + "」· 口头禅「" + persona.catchphrase +
                    "」· " + if (persona.style == "short") "短句" else "口语",
            value = "编辑",
            onClick = { editPersona() }
        )
        addRow(
            title = "分段连发",
            icon = R.drawable.ic_set_chat,
            summary = "开着的话，一条回复会拆成几条发出去，像真人连发微信。默认关。",
            value = if (com.aibrowser.app.data.ChatFlags.splitMessages(this)) "开" else "关",
            onClick = {
                val on = com.aibrowser.app.data.ChatFlags.splitMessages(this)
                com.aibrowser.app.data.ChatFlags.setSplitMessages(this, !on)
                build()
            }
        )

        // ---------------- 诊断 ----------------
        section("诊断", R.drawable.ic_set_pulse)
        addRow(
            title = "网络日志",
            icon = R.drawable.ic_set_doc,
            summary = "记录每次请求的状态码与收到的原始帧。出问题时点开复制给我。当前 " +
                    com.aibrowser.app.diag.NetLog.sizeText(this),
            value = "查看",
            onClick = {
                val body = com.aibrowser.app.diag.NetLog.tail(this, 300)
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("网络日志（最近 300 行）")
                    .setMessage(body)
                    .setPositiveButton("复制") { _, _ ->
                        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("netlog", body))
                        android.widget.Toast.makeText(
                            this, "已复制，发给我就行",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNeutralButton("清空") { _, _ ->
                        com.aibrowser.app.diag.NetLog.clear(this)
                        build()
                    }
                    .setNegativeButton("关闭", null)
                    .show()
            }
        )

        // ---------------- 记忆 ----------------
        section("记忆", R.drawable.ic_set_brain)
        val upCount = com.aibrowser.app.data.UserProfileStore.count(this)
        addRow(
            title = "用户画像",
            icon = R.drawable.ic_set_brain,
            summary = if (upCount == 0)
                "还没有记录。开新对话时会自动从上一段对话里提炼你的偏好与习惯。"
            else
                "已记住 $upCount 条，每次新对话都会带给 AI。点开可查看或清空。",
            value = if (upCount == 0) "" else "$upCount 条",
            onClick = { showUserProfile() }
        )

        // ---------------- 外观 ----------------
        section("外观", R.drawable.ic_set_palette)
        val themeModes = listOf(
            AppTheme.MODE_SYSTEM to "跟随系统",
            AppTheme.MODE_LIGHT to "浅色",
            AppTheme.MODE_DARK to "深色"
        )
        val curMode = AppTheme.mode(this)
        addRow(
            title = "主题",
            icon = R.drawable.ic_set_theme,
            summary = "深色 / 浅色 / 跟随系统",
            value = themeModes.firstOrNull { it.first == curMode }?.second ?: "跟随系统",
            onClick = {
                val labels = themeModes.map { it.second }.toTypedArray()
                val checked = themeModes.indexOfFirst { it.first == curMode }.coerceAtLeast(0)
                MaterialAlertDialogBuilder(this)
                    .setTitle("主题")
                    .setSingleChoiceItems(labels, checked) { d, which ->
                        AppTheme.setMode(this, themeModes[which].first)
                        d.dismiss()
                    }
                    .show()
            }
        )
        addRow(
            title = "配色方案",
            icon = R.drawable.ic_set_palette,
            summary = "整个 App 的主色，按钮、图标、胶囊一起变",
            value = AppTheme.paletteName(),
            onClick = {
                val items = AppTheme.PALETTES.map { it.second }.toTypedArray()
                val checked = AppTheme.PALETTES
                    .indexOfFirst { it.first == AppTheme.palette(this) }.coerceAtLeast(0)
                MaterialAlertDialogBuilder(this)
                    .setTitle("配色方案")
                    .setSingleChoiceItems(items, checked) { d, which ->
                        AppTheme.setPalette(this, AppTheme.PALETTES[which].first)
                        d.dismiss()
                        recreate()
                    }
                    .show()
            }
        )

        // ---------------- 关于 ----------------
        section("关于", R.drawable.ic_set_info)
        addRow(
            title = "检查更新",
            icon = R.drawable.ic_set_update,
            summary = "启动时自动检查（12 小时内不重复），走加速镜像，不直连 GitHub",
            value = com.aibrowser.app.BuildConfig.VERSION_NAME,
            onClick = {
                startActivity(
                    android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/zmh-fat/free-link/releases")
                    )
                )
            }
        )
        addRow(
            title = "版本号",
            icon = R.drawable.ic_set_tag,
            summary = "构建号 " + BuildConfig.VERSION_CODE +
                    " · " + BuildConfig.BUILD_TYPE + " · 长期支持版本",
            value = BuildConfig.VERSION_NAME + " LTS"
        )
        addRow(
            title = "安装标识",
            icon = R.drawable.ic_set_phone,
            summary = "排查问题时可以提供给开发者",
            value = Settings.installId.take(8)
        )
    }


    // ------------------------------------------------------------------ 分组与行

    private fun section(title: String, icon: Int = 0) {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(8))
        }
        if (icon != 0) {
            head.addView(android.widget.ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(brandColor())
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                    marginEnd = dp(8)
                }
            })
        }
        head.addView(TextView(this).apply {
            text = title
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(this@SettingsActivity.brandColor())
        })
        binding.container.addView(head)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_section_card)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            }
        }
        binding.container.addView(card)
        group = card
    }

    private fun addRow(
        title: String,
        summary: String? = null,
        value: String? = null,
        onClick: (() -> Unit)? = null,
        trailing: View? = null,
        icon: Int = 0
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(14), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setBackgroundDrawable(selectableBackground())
                setOnClickListener { onClick() }
            }
        }

        // 左侧图标：自绘矢量，统一 20dp，颜色跟随次要文字
        if (icon != 0) {
            row.addView(android.widget.ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(ContextCompat.getColor(
                    this@SettingsActivity, R.color.on_surface_variant
                ))
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                    marginEnd = dp(14)
                }
            })
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        column.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.on_surface))
        })
        if (!summary.isNullOrBlank()) {
            column.addView(TextView(this).apply {
                text = summary
                textSize = 12f
                setPadding(0, dp(3), 0, 0)
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.on_surface_variant))
            })
        }
        row.addView(column)

        if (value != null) {
            row.addView(TextView(this).apply {
                text = value
                textSize = 13f
                setPadding(dp(10), 0, dp(4), 0)
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.on_surface_variant))
            })
        }
        if (trailing != null) row.addView(trailing)

        appendToGroup(row)
        addDivider()
    }

    private fun addSwitch(
        title: String,
        summary: String? = null,
        get: () -> Boolean,
        set: (Boolean) -> Unit,
        icon: Int = 0
    ) {
        val switch = SwitchCompat(this).apply {
            isChecked = get()
            setOnCheckedChangeListener { _, value -> set(value) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(14), dp(10))
            isClickable = true
            setBackgroundDrawable(selectableBackground())
            setOnClickListener { switch.isChecked = !switch.isChecked }
        }
        // 左侧图标：自绘矢量，统一 20dp，颜色跟随次要文字
        if (icon != 0) {
            row.addView(android.widget.ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(ContextCompat.getColor(
                    this@SettingsActivity, R.color.on_surface_variant
                ))
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                    marginEnd = dp(14)
                }
            })
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        column.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.on_surface))
        })
        if (!summary.isNullOrBlank()) {
            column.addView(TextView(this).apply {
                text = summary
                textSize = 12f
                setPadding(0, dp(3), dp(8), 0)
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.on_surface_variant))
            })
        }
        row.addView(column)
        row.addView(switch)
        appendToGroup(row)
        addDivider()
    }

    private fun appendToGroup(view: View) {
        val target = group ?: binding.container
        target.addView(view)
    }

    private fun addDivider() {
        val target = group ?: binding.container
        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            }
            setBackgroundColor(ContextCompat.getColor(this@SettingsActivity, R.color.outline))
            alpha = 0.3f
        }
        target.addView(divider)
    }

    private fun selectableBackground(): Drawable? {
        val out = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
        return if (out.resourceId != 0) ContextCompat.getDrawable(this, out.resourceId) else null
    }

    // ------------------------------------------------------------------ 输入对话框

    private fun askText(title: String, current: String, hint: String, onSet: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(current)
            this.hint = hint
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("保存") { _, _ -> onSet(input.text?.toString().orEmpty()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askMultiline(title: String, current: String, hint: String, onSet: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(current)
            this.hint = hint
            minLines = 4
            gravity = Gravity.TOP
            setInputType(
                android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            )
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("保存") { _, _ -> onSet(input.text?.toString().orEmpty()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askNumber(title: String, current: Int, min: Int, max: Int, onSet: (Int) -> Unit) {
        val input = EditText(this).apply {
            setText(current.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage("范围 $min ~ $max")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val v = input.text?.toString()?.toIntOrNull()
                if (v == null || v < min || v > max) toast("请输入 $min ~ $max 之间的整数")
                else onSet(v)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }



    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        }.onFailure { toast("无法打开无障碍设置") }
    }


    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** 查看 / 清空用户画像。 */
    private fun showUserProfile() {
        val store = com.aibrowser.app.data.UserProfileStore
        val body = store.text(this)
        if (body.isBlank()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("用户画像")
                .setMessage("还没有记录。\n\n开新对话时会自动从上一段对话里提炼：\n" +
                        "· 你的表达偏好（喜欢简短还是详细）\n" +
                        "· 常做的任务类型\n" +
                        "· 明确的长期要求")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("用户画像（" + store.count(this) + " 条）")
            .setMessage(body)
            .setPositiveButton("关闭", null)
            .setNeutralButton("清空") { _, _ ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("清空用户画像？")
                    .setMessage("清空后，AI 将不再记得这些特征。")
                    .setPositiveButton("清空") { _, _ ->
                        store.clear(this)
                        build()
                        android.widget.Toast.makeText(
                            this, "已清空", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .show()
    }


    /** 编辑拟人人格：名字 / 口头禅 / 句式 / 禁用词 / 补充说明 */
    private fun editPersona() {
        val p = com.aibrowser.app.data.PersonaStore.get(this)
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }

        fun field(label: String, value: String, hint: String): android.widget.EditText {
            box.addView(android.widget.TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(androidx.core.content.ContextCompat.getColor(
                    this@SettingsActivity, R.color.on_surface_variant))
                setPadding(0, dp(10), 0, dp(2))
            })
            return android.widget.EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                box.addView(this)
            }
        }

        val nameIn = field("名字", p.name, "例如 小雨")
        val catchIn = field("口头禅", p.catchphrase, "例如 其实（留空则不用）")
        val bannedIn = field("禁用词（逗号分隔）", p.banned, "作为AI,希望对你有帮助")
        val extraIn = field("补充说明", p.extra, "例如 话不多，但会接你的话")
        val styleRow = android.widget.TextView(this).apply {
            text = "句式：" + if (p.style == "short") "短句（更像微信）" else "口语（正常长度）"
            textSize = 14f
            setPadding(0, dp(14), 0, 0)
            isClickable = true
            setTextColor(androidx.core.content.ContextCompat.getColor(
                this@SettingsActivity, R.color.on_surface))
        }
        box.addView(styleRow)
        var style = p.style
        styleRow.setOnClickListener {
            style = if (style == "short") "medium" else "short"
            styleRow.text = "句式：" + if (style == "short") "短句（更像微信）" else "口语（正常长度）"
        }

        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("人格设定")
            .setView(android.widget.FrameLayout(this).apply { addView(box) })
            .setPositiveButton("保存") { _, _ ->
                com.aibrowser.app.data.PersonaStore.save(
                    this,
                    com.aibrowser.app.data.Persona(
                        name = nameIn.text.toString().trim().ifBlank { "小雨" },
                        catchphrase = catchIn.text.toString().trim(),
                        style = style,
                        banned = bannedIn.text.toString().trim(),
                        extra = extraIn.text.toString().trim()
                    )
                )
                build()
                android.widget.Toast.makeText(
                    this, "人格已更新", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 登录：手机号 11 位或邮箱 */
    private fun showLoginDialog() {
        val input = android.widget.EditText(this).apply {
            hint = "手机号或邮箱"
            textSize = 15f
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("登录 Ocean")
            .setMessage("当前不发验证码，输入即登录。")
            .setView(android.widget.FrameLayout(this).apply {
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(input)
            })
            .setPositiveButton("登录") { _, _ ->
                val contact = input.text.toString().trim()
                if (contact.isEmpty()) {
                    toast("请输入手机号或邮箱")
                    return@setPositiveButton
                }
                toast("正在登录…")
                Thread {
                    val r = com.aibrowser.app.data.OceanAccount.login(this, contact)
                    runOnUiThread {
                        toast(r.message)
                        build()
                    }
                }.start()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 名额：查看 + 抢 */
    private fun showSlotDialog() {
        toast("正在查询名额…")
        Thread {
            val slot = com.aibrowser.app.data.OceanAccount.slot(this)
            runOnUiThread {
                if (slot == null) {
                    toast("服务器暂时无法使用")
                    return@runOnUiThread
                }
                val body = buildString {
                    append("状态：").append(if (slot.open) "开放中" else "未开放").append("\n")
                    append("剩余名额：").append(slot.remaining).append(" / ").append(slot.total).append("\n")
                    append("开放窗口：").append(slot.window).append("\n")
                    if (!slot.open) append("下次开放：").append(slot.nextOpen)
                }
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("本周名额")
                    .setMessage(body)
                    .setPositiveButton("抢名额") { _, _ ->
                        if (!com.aibrowser.app.data.OceanAccount.loggedIn(this)) {
                            toast("请先登录 Ocean 账号")
                            return@setPositiveButton
                        }
                        Thread {
                            val r = com.aibrowser.app.data.OceanAccount.reserve(this)
                            runOnUiThread { toast(r.message) }
                        }.start()
                    }
                    .setNegativeButton("关闭", null)
                    .show()
            }
        }.start()
    }

}
