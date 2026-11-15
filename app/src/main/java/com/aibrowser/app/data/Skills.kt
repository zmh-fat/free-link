package com.aibrowser.app.data

import com.aibrowser.app.R

/**
 * 首页的「功能」卡片。
 *
 * 点一下把预制的问题填进输入框（有的会直接发出），用户接着补两句就能用 ——
 * 比让用户自己措辞快得多，也顺便告诉了他"这个 AI 能干什么"。
 */
data class Skill(
    val id: String,
    val name: String,
    val iconRes: Int,
    /** 图标颜色，豆包式的一格一色。 */
    val tintHex: String,
    /** 填进输入框的模板；「」表示光标该停的位置。 */
    val template: String,
    /** true = 点一下直接发送，不用再编辑。 */
    val submitDirectly: Boolean = false
)

object Skills {

    val all: List<Skill> = listOf(
        Skill(
            id = "write",
            name = "帮我写作",
            iconRes = R.drawable.ic_edit,
            tintHex = "#3D5AFE",
            template = "帮我写一篇关于「」的内容，语气自然一点。\n\n"
        ),
        Skill(
            id = "polish",
            name = "改写润色",
            iconRes = R.drawable.ic_auto_fix,
            tintHex = "#7C4DFF",
            template = "把下面这段文字改写得更通顺、更有说服力，保留原意：\n\n"
        ),
        Skill(
            id = "code_explain",
            name = "解释代码",
            iconRes = R.drawable.ic_code,
            tintHex = "#00BFA5",
            template = "解释一下这段代码在做什么，重点讲关键逻辑：\n\n"
        ),
        Skill(
            id = "code_fix",
            name = "查报错",
            iconRes = R.drawable.ic_bug,
            tintHex = "#FF8F00",
            template = "这段报错是什么意思、怎么修？\n\n"
        ),
        Skill(
            id = "learn",
            name = "讲清概念",
            iconRes = R.drawable.ic_school,
            tintHex = "#536DFE",
            template = "用简单的话把「」讲清楚，最好举个例子。\n\n"
        ),
        Skill(
            id = "outline",
            name = "列个提纲",
            iconRes = R.drawable.ic_list_check,
            tintHex = "#00ACC1",
            template = "帮我列一个关于「」的提纲，分点写。\n\n"
        ),
        Skill(
            id = "phone",
            name = "手机助手",
            iconRes = R.drawable.ic_smartphone,
            tintHex = "#43A047",
            template = "打开手机上的"
        ),
        Skill(
            id = "life",
            name = "生活建议",
            iconRes = R.drawable.ic_restaurant,
            tintHex = "#EC407A",
            template = "给我几个关于「」的实用建议。\n\n"
        )
    )

    fun byId(id: String): Skill? = all.firstOrNull { it.id == id }
}
