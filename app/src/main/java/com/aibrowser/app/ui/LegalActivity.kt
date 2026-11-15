package com.aibrowser.app.ui

import android.os.Bundle
import com.aibrowser.app.data.LegalText
import com.aibrowser.app.databinding.ActivityLegalBinding

/**
 * 合规文本展示页：隐私政策 / 用户协议 / 权限说明 / 开源许可。
 *
 * 做成独立的 Activity 而不是网页，是为了审核和用户都能离线翻到。
 */
class LegalActivity : BaseActivity() {

    private lateinit var b: ActivityLegalBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityLegalBinding.inflate(layoutInflater)
        setContentView(b.root)

        val kind = intent.getStringExtra(EXTRA_KIND) ?: "privacy"
        val (title, body) = LegalText.byKind(kind)

        b.btnBack.setOnClickListener { finish() }
        b.txtTitle.text = title
        b.txtBody.text = body.trim()
        b.txtUpdated.text = "更新日期：" + LegalText.UPDATED
    }

    companion object {
        private const val EXTRA_KIND = "kind"

        const val PRIVACY = "privacy"
        const val TERMS = "terms"
        const val PERMISSIONS = "permissions"
        const val LICENSES = "licenses"
    }
}
