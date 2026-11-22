package com.aibrowser.app.ui

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aibrowser.app.R
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.data.AiBrands
import com.aibrowser.app.data.CollabRoles
import com.aibrowser.app.data.CollabStore
import com.aibrowser.app.data.Participant
import com.aibrowser.app.databinding.ActivityCollabBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * 多 AI 协作：组一个「群」，每个人一个职位、一套接口。
 *
 * 说话顺序 = 列表顺序。经理最上面，先把方向定了；开发、测试依次跟上。
 */
class CollabActivity : BaseActivity() {

    private lateinit var b: ActivityCollabBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCollabBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // ------------------------------------------------------------------ 渲染

    private fun render() {
        b.container.removeAllViews()

        val on = CollabStore.isEnabled(this)
        val sw = MaterialSwitch(this).apply {
            text = "启用协作模式"
            textSize = 15f
            isChecked = on
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnCheckedChangeListener { _, checked ->
                CollabStore.setEnabled(this@CollabActivity, checked)
                render()
            }
        }
        b.container.addView(sw)

        b.container.addView(TextView(this).apply {
            text = if (on)
                "发一条消息，下面的成员会依次开口，每个人都能看到前面说过的话。"
            else
                "关着的时候就是普通的单 AI 对话。打开后按下面的顺序发言。"
            textSize = 12.5f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(ContextCompat.getColor(this@CollabActivity, R.color.on_surface_variant))
            setPadding(dp(22), dp(2), dp(22), dp(10))
        })

        val members = CollabStore.list(this)
        if (members.isEmpty()) {
            b.container.addView(TextView(this).apply {
                text = "还没有成员，加一个吧。"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@CollabActivity, R.color.on_surface_variant))
                setPadding(dp(22), dp(8), dp(22), dp(8))
            })
        }
        members.forEachIndexed { index, p ->
            card(index + 1, p) { edit(p, index) } .also { }
            // 长按删除
            b.container.getChildAt(b.container.childCount - 1).setOnLongClickListener {
                confirmDelete(p)
                true
            }
        }

        addButton("+ 添加成员") { edit(null, members.size) }
    }

    private fun card(order: Int, p: Participant, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(this@CollabActivity, R.drawable.bg_section_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(14); marginEnd = dp(14); topMargin = dp(6) }
        }

        // 品牌徽章
        val profile = AiProfileStore.all().firstOrNull { it.id == p.profileId }
            ?: AiProfileStore.active()
        val brand = AiBrands.of(profile?.model, profile?.baseUrl)
        val box = android.widget.FrameLayout(this).apply {
            background = AiBrands.badge(brand, dp(36), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        }
        if (brand.image != 0) {
            box.background = null
            box.clipToOutline = false
            box.addView(android.widget.ImageView(this).apply {
                setImageResource(brand.image)
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
        } else if (brand.icon != 0) {
            box.addView(android.widget.ImageView(this).apply {
                setImageResource(brand.icon)
                setColorFilter(android.graphics.Color.WHITE)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
        } else {
            box.addView(TextView(this).apply {
                text = brand.mark
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(AiBrands.argbOn(brand))
                gravity = android.view.Gravity.CENTER
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
        }
        row.addView(box)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(12) }
        }
        col.addView(TextView(this).apply {
            text = "$order. " + p.displayName() + "　" + p.roleLabel()
            textSize = 14.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@CollabActivity, R.color.on_surface))
        })
        col.addView(TextView(this).apply {
            val apiName = profile?.name ?: "未配置"
            text = "$apiName · ${brand.name}" + if (p.enabled) "" else " · 已停用"
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@CollabActivity, R.color.on_surface_variant))
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(col)
        row.setOnClickListener { onClick() }
        b.container.addView(row)
    }

    private fun addButton(text: String, onClick: () -> Unit) {
        b.container.addView(TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(this@CollabActivity.brandColor())
            setPadding(dp(22), dp(14), dp(22), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        })
    }

    // ------------------------------------------------------------------ 编辑

    private fun edit(p: Participant?, order: Int) {
        val members = CollabStore.list(this)
        val editing = p ?: Participant(role = "exec")
        val profiles = AiProfileStore.all()

        val roleNames = CollabRoles.all.map { it.second }.toTypedArray()
        val roleKeys = CollabRoles.all.map { it.first }
        val curRole = roleKeys.indexOf(editing.role).coerceAtLeast(0)

        val nameEd = EditText(this).apply {
            hint = "称呼（可留空，默认用职位名）"
            setText(editing.name)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        box.addView(TextView(this).apply {
            text = "称呼"
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@CollabActivity, R.color.on_surface_variant))
        })
        box.addView(nameEd)

        val roleRow = TextView(this).apply {
            text = "职位：" + CollabRoles.label(editing.role)
            textSize = 14f
            setPadding(dp(20), dp(16), dp(20), dp(8))
            isClickable = true
            setOnClickListener { }
        }
        box.addView(roleRow)

        val apiRow = TextView(this).apply {
            val cur = profiles.firstOrNull { it.id == editing.profileId }
            text = "接口：" + (cur?.name ?: "跟随当前接口")
            textSize = 14f
            setPadding(dp(20), dp(8), dp(20), dp(8))
            isClickable = true
        }
        box.addView(apiRow)

        val enRow = TextView(this).apply {
            text = if (editing.enabled) "状态：参与" else "状态：停用"
            textSize = 14f
            setPadding(dp(20), dp(8), dp(20), dp(8))
            isClickable = true
            setOnClickListener {
                editing.enabled = !editing.enabled
                text = if (editing.enabled) "状态：参与" else "状态：停用"
            }
        }
        box.addView(enRow)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (p == null) "添加成员" else "编辑成员")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                editing.name = nameEd.text?.toString().orEmpty().trim()
                if (p == null) members.add(editing) else members[members.indexOfFirst { it.id == editing.id }] = editing
                CollabStore.save(this, members)
                if (!CollabStore.isEnabled(this)) CollabStore.setEnabled(this, true)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        roleRow.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("选职位")
                .setSingleChoiceItems(roleNames, curRole) { d, which ->
                    editing.role = roleKeys[which]
                    roleRow.text = "职位：" + CollabRoles.label(editing.role)
                    d.dismiss()
                }
                .show()
        }

        apiRow.setOnClickListener {
            val names = profiles.map { it.name }
            val labels: Array<String> =
                (listOf("跟随当前接口") + names + "＋ 新建接口…").toTypedArray()
            val checked = if (editing.profileId.isBlank()) 0
            else profiles.indexOfFirst { it.id == editing.profileId } + 1
            MaterialAlertDialogBuilder(this)
                .setTitle("用哪套接口")
                .setSingleChoiceItems(labels, checked.coerceAtLeast(0)) { d, which ->
                    if (which == labels.size - 1) {
                        // 去新建一套接口，回来再选
                        d.dismiss()
                        startActivity(
                            android.content.Intent(this@CollabActivity, AiProfileActivity::class.java)
                        )
                        return@setSingleChoiceItems
                    }
                    editing.profileId = if (which == 0) "" else profiles[which - 1].id
                    val cur = profiles.firstOrNull { it.id == editing.profileId }
                    apiRow.text = "接口：" + (cur?.name ?: "跟随当前接口")
                    d.dismiss()
                }
                .show()
        }

        // 模型覆盖：同一个接口也能用不同模型
        val modelRow = TextView(this).apply {
            text = "模型：" + editing.model.ifBlank { "跟随接口" }
            textSize = 14f
            setPadding(dp(20), dp(8), dp(20), dp(8))
            isClickable = true
        }
        box.addView(modelRow)

        // 图标：中转接口识别不出品牌时，手动指定
        val iconRow = TextView(this).apply {
            text = "图标：" + editing.iconKey.ifBlank { "自动识别" }
            textSize = 14f
            setPadding(dp(20), dp(8), dp(20), dp(8))
            isClickable = true
        }
        box.addView(iconRow)
        iconRow.setOnClickListener {
            val brands = AiBrands.all
            val labels: Array<String> =
                (listOf("自动识别") + brands.map { it.name }).toTypedArray()
            val checked = brands.indexOfFirst { it.key == editing.iconKey } + 1
            MaterialAlertDialogBuilder(this)
                .setTitle("选择图标")
                .setSingleChoiceItems(labels, checked.coerceAtLeast(0)) { d, which ->
                    editing.iconKey = if (which == 0) "" else brands[which - 1].key
                    iconRow.text = "图标：" + editing.iconKey.ifBlank { "自动识别" }
                    d.dismiss()
                }
                .show()
        }
        modelRow.setOnClickListener {
            val input = EditText(this).apply {
                setText(editing.model)
                hint = "例如 deepseek-reasoner；留空 = 跟随接口"
                textSize = 14f
            }
            val wrap = android.widget.FrameLayout(this).apply {
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(input)
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("指定模型")
                .setView(wrap)
                .setPositiveButton("确定") { _, _ ->
                    editing.model = input.text?.toString().orEmpty().trim()
                    modelRow.text = "模型：" + editing.model.ifBlank { "跟随接口" }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        dialog.show()
    }

    private fun confirmDelete(p: Participant) {
        MaterialAlertDialogBuilder(this)
            .setTitle("移除「${p.displayName()}」？")
            .setPositiveButton("移除") { _, _ ->
                val members = CollabStore.list(this)
                members.removeAll { it.id == p.id }
                CollabStore.save(this, members)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
