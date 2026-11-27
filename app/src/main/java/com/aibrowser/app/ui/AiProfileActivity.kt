package com.aibrowser.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aibrowser.app.R
import com.aibrowser.app.ai.AiProfile
import com.aibrowser.app.ai.AiProfileStore
import com.aibrowser.app.ai.OpenAiClient
import com.aibrowser.app.data.Settings
import com.aibrowser.app.databinding.ActivityAiProfileBinding
import com.aibrowser.app.databinding.DialogAiProfileEditBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * AI 接口配置管理：增删改、切换、测试连通性、拉取模型列表。
 */
class AiProfileActivity : BaseActivity() {

    private lateinit var binding: ActivityAiProfileBinding
    private val list = ArrayList<AiProfile>()

    private val adapter = object : RecyclerView.Adapter<ProfileHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProfileHolder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_ai_profile, parent, false)
            return ProfileHolder(v)
        }

        override fun getItemCount(): Int = list.size

        override fun onBindViewHolder(holder: ProfileHolder, position: Int) {
            val p = list.getOrNull(position) ?: return
            holder.name.text = p.name
            holder.base.text = p.baseUrl.ifBlank { "（未填写地址）" }
            holder.model.text =
            if (p.name.startsWith("Candy AI")) "内置额度　·　Key：${p.maskedKey()}"
            else "模型：${p.model.ifBlank { "未填写" }}　·　Key：${p.maskedKey()}"
            holder.active.visibility = if (Settings.activeProfileId == p.id) View.VISIBLE else View.GONE

            holder.itemView.setOnClickListener {
                AiProfileStore.setActive(p.id)
                refresh()
                toast("已切换到「${p.name}」")
            }
            holder.copy.setOnClickListener { duplicate(p) }
            holder.test.setOnClickListener { test(p) }
            holder.edit.setOnClickListener { showEditor(p) }
            holder.delete.setOnClickListener { confirmDelete(p) }
            holder.itemView.setOnLongClickListener {
                showIconPicker(p)
                true
            }
        }
    }

    class ProfileHolder(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.txtName)
        val base: TextView = v.findViewById(R.id.txtBase)
        val model: TextView = v.findViewById(R.id.txtModel)
        val active: TextView = v.findViewById(R.id.txtActive)
        val copy: MaterialButton = v.findViewById(R.id.btnCopy)
        val test: MaterialButton = v.findViewById(R.id.btnTest)
        val edit: MaterialButton = v.findViewById(R.id.btnEdit)
        val delete: MaterialButton = v.findViewById(R.id.btnDelete)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter
        binding.btnBack.setOnClickListener { finish() }
        binding.fabAdd.setOnClickListener { showAddChooser() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        list.clear()
        list.addAll(AiProfileStore.all().filterNot { it.name.startsWith("Candy AI") })
            // Candy AI 是内置服务，参数不可改，所以不出现在这里
        adapter.notifyDataSetChanged()
        val empty = list.isEmpty()
        binding.txtEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.recycler.visibility = if (empty) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------------------ 编辑器

    private fun showEditor(existing: AiProfile?) {
        val b = DialogAiProfileEditBinding.inflate(layoutInflater)
        val draft = existing?.copy() ?: AiProfile()

        b.editName.setText(draft.name)
        b.editBaseUrl.setText(draft.baseUrl)
        b.editApiKey.setText(draft.apiKey)
        b.editModel.setText(draft.model)
        b.switchStream.isChecked = draft.stream
        b.switchTools.isChecked = draft.supportsTools
        b.switchFullUrl.isChecked = draft.urlIsComplete
        b.switchOmitTemperature.isChecked = draft.omitTemperature
        // 关掉 temperature 时，滑块置灰，避免误解成"还能调"
        b.sliderTemperature.isEnabled = !draft.omitTemperature
        b.switchOmitTemperature.setOnCheckedChangeListener { _, checked ->
            b.sliderTemperature.isEnabled = !checked
        }
        b.editSystemPrompt.setText(draft.systemPrompt)
        b.editHeaders.setText(draft.extraHeadersText)
        b.sliderTemperature.value = draft.temperature.toFloat().coerceIn(0f, 2f)
        b.sliderMaxTokens.value = draft.maxTokens.toFloat().coerceIn(256f, 32768f)
        b.txtTemperature.text = String.format("%.1f", draft.temperature)
        b.txtMaxTokens.text = draft.maxTokens.toString()

        // 图标选择：只影响界面，不影响调用
        fun iconLabel(): String = "图标：" + (
            draft.iconKey?.let { k ->
                com.aibrowser.app.data.AiBrands.all.firstOrNull { it.key == k }?.name
            } ?: "自动识别"
        )
        b.rowIcon.text = iconLabel()
        b.rowIcon.setOnClickListener {
            val brands = com.aibrowser.app.data.AiBrands.all
            val labels = (listOf("自动识别") + brands.map { it.name }).toTypedArray()
            val checked = brands.indexOfFirst { it.key == draft.iconKey } + 1
            MaterialAlertDialogBuilder(this)
                .setTitle("选择图标")
                .setSingleChoiceItems(labels, checked) { d, which ->
                    draft.iconKey = if (which == 0) null else brands[which - 1].key
                    b.rowIcon.text = iconLabel()
                    d.dismiss()
                }
                .show()
        }

        b.sliderTemperature.addOnChangeListener { _, value, _ ->
            b.txtTemperature.text = String.format("%.1f", value)
        }
        b.sliderMaxTokens.addOnChangeListener { _, value, _ ->
            b.txtMaxTokens.text = value.toInt().toString()
        }

        fun collect(): AiProfile {
            draft.name = b.editName.text?.toString().orEmpty().trim().ifBlank { "未命名配置" }
            draft.baseUrl = b.editBaseUrl.text?.toString().orEmpty().trim()
            draft.apiKey = b.editApiKey.text?.toString().orEmpty().trim()
            draft.model = b.editModel.text?.toString().orEmpty().trim()
            draft.stream = b.switchStream.isChecked
            draft.supportsTools = b.switchTools.isChecked
            draft.urlIsComplete = b.switchFullUrl.isChecked
            draft.omitTemperature = b.switchOmitTemperature.isChecked
            draft.systemPrompt = b.editSystemPrompt.text?.toString().orEmpty().trim()
            draft.extraHeadersText = b.editHeaders.text?.toString().orEmpty().trim()
            draft.temperature = b.sliderTemperature.value.toDouble()
            draft.maxTokens = b.sliderMaxTokens.value.toInt()
            return draft
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "添加 AI 接口" else "编辑接口配置")
            .setView(b.root)
            .setPositiveButton("保存", null)
            .setNeutralButton("测试", null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        b.btnFetchModels.setOnClickListener {
            val probe = collect()
            if (probe.baseUrl.isBlank()) {
                toast("请先填写接口地址")
                return@setOnClickListener
            }
            b.btnFetchModels.isEnabled = false
            b.btnFetchModels.text = "获取中…"
            lifecycleScope.launch {
                try {
                    val models = OpenAiClient(probe).listModels()
                    b.btnFetchModels.isEnabled = true
                    b.btnFetchModels.text = "获取列表"
                    if (models.isEmpty()) {
                        toast("接口没有返回模型列表，请手动填写模型名")
                    } else {
                        MaterialAlertDialogBuilder(this@AiProfileActivity)
                            .setTitle("选择模型（${models.size} 个）")
                            .setItems(models.toTypedArray()) { _, which ->
                                b.editModel.setText(models[which])
                            }
                            .show()
                    }
                } catch (e: Exception) {
                    b.btnFetchModels.isEnabled = true
                    b.btnFetchModels.text = "获取列表"
                    b.editModel.hint = "获取失败"
                    showResult("获取模型失败", e.message ?: "未知错误")
                }
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p = collect()
                if (p.baseUrl.isBlank()) {
                    toast("接口地址不能为空")
                    return@setOnClickListener
                }
                if (p.model.isBlank()) {
                    toast("模型名不能为空")
                    return@setOnClickListener
                }
                AiProfileStore.upsert(p)
                if (Settings.activeProfileId.isBlank()) Settings.activeProfileId = p.id
                dialog.dismiss()
                refresh()
                toast("已保存")
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val p = collect()
                if (p.baseUrl.isBlank() || p.model.isBlank()) {
                    toast("先填好地址和模型名再测试")
                    return@setOnClickListener
                }
                showResult("测试中…", "正在向 ${p.chatEndpoint()} 发送一条测试消息")
                lifecycleScope.launch {
                    val msg = try {
                        OpenAiClient(p).testConnection()
                    } catch (e: Exception) {
                        "❌ 失败：${e.message ?: e.javaClass.simpleName}"
                    }
                    b.txtTestResult.visibility = View.VISIBLE
                    b.txtTestResult.text = msg
                }
            }
        }

        dialog.show()
    }

    private fun test(p: AiProfile) {
        if (p.baseUrl.isBlank() || p.model.isBlank()) {
            toast("这套配置还没填完整")
            return
        }
        showResult("测试中…", "正在连接 ${p.chatEndpoint()}")
        lifecycleScope.launch {
            val msg = try {
                OpenAiClient(p).testConnection()
            } catch (e: Exception) {
                "❌ 失败：${e.message ?: e.javaClass.simpleName}"
            }
            showResult("连接测试", msg)
        }
    }

    private fun showResult(title: String, message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun confirmDelete(p: AiProfile) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除「${p.name}」？")
            .setPositiveButton("删除") { _, _ ->
                AiProfileStore.delete(p.id)
                refresh()
                toast("已删除")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 新增：先从常用接口里挑，地址和模型自动填好。 */
    private fun showAddChooser() {
        val presets = com.aibrowser.app.data.ApiPresets.all
        val labels = (presets.map { it.label + "　" + it.note } + "完全自定义…").toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("添加 AI 接口")
            .setItems(labels) { _, which ->
                if (which == presets.size) {
                    showEditor(null)
                } else {
                    val ps = presets[which]
                    showEditor(
                        AiProfile(
                            name = ps.label,
                            baseUrl = ps.baseUrl,
                            model = ps.model,
                            apiKey = "",
                            supportsTools = true
                        )
                    )
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 换一个显示图标（只影响界面，不影响调用）。 */
    private fun showIconPicker(p: AiProfile) {
        val brands = com.aibrowser.app.data.AiBrands.all
        val labels = brands.map { it.name + if (it.key == p.iconKey) "　✓" else "" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("选择图标")
            .setItems(labels) { _, which ->
                p.iconKey = brands[which].key
                AiProfileStore.upsert(p)
                refresh()
                toast("图标已换成「" + brands[which].name + "」")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }


    /** 复制一份配置：接口地址、Key、模型、图标全部照搬，名字自动加「副本」。 */
    private fun duplicate(p: AiProfile) {
        val copy = AiProfileStore.duplicate(p.id)
        if (copy == null) {
            toast("复制失败")
            return
        }
        refresh()
        toast("已复制为「${copy.name}」，改完记得保存")
    }

}
