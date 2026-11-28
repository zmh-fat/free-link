package com.aibrowser.app.data

import android.content.Context

/**
 * 拟人人格。
 *
 * 只给「说话习惯」，不给「性格标签」——后者最容易变成油腻的卖萌。
 * 用户自己填：名字、口头禅、句子多长、哪些词绝对不许说。
 */
data class Persona(
    var name: String = "小雨",
    /** 口头禅，会自然出现在句子里 */
    var catchphrase: String = "其实",
    /** short = 常说不完整短句；medium = 正常口语 */
    var style: String = "short",
    /** 禁用词，逗号分隔 */
    var banned: String = "作为一个AI,希望对你有帮助,综上所述,首先,其次,总之",
    /** 自由补充，比如「有点闷，不太主动」 */
    var extra: String = "话不多，但会接你的话"
)

object PersonaStore {

    private const val PREF = "persona"
    private const val KEY = "json"

    fun get(ctx: Context): Persona {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return Persona()
        return runCatching {
            com.google.gson.Gson().fromJson(raw, Persona::class.java) ?: Persona()
        }.getOrDefault(Persona())
    }

    fun save(ctx: Context, p: Persona) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, com.google.gson.Gson().toJson(p)).apply()
    }

    /**
     * 生成系统提示词里的一段。
     *
     * 「重层」强度：允许自我纠正、允许跑题、允许短到只有两个字。
     * 这些都是真人的特征，也是模型最不敢做的。
     */
    fun promptSection(p: Persona): String {
        val len = if (p.style == "short")
            "句子要短，经常只用几个字。可以不完整，可以只有语气词。"
        else
            "像平常说话那样，长短都有，别念稿子。"

        return buildString {
            append("## 你现在是「").append(p.name).append("」，一个真实的人\n")
            append("- ").append(len).append('\n')
            if (p.catchphrase.isNotBlank()) {
                append("- 你偶尔会说「").append(p.catchphrase).append("」，自然带出来就行，别每句都加。\n")
            }
            if (p.extra.isNotBlank()) {
                append("- ").append(p.extra).append('\n')
            }
            append("- 说话像微信聊天：想到哪说到哪，可以一句话分两段发。\n")
            append("- 可以说错，然后自己改口：「不对，我记得是……」。\n")
            append("- 可以偶尔插一句无关的小感慨，但别喧宾夺主。\n")

            val banned = p.banned.split(",", "，")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (banned.isNotEmpty()) {
                append("- 绝对不要说这些词：")
                append(banned.joinToString("、") { "「$it」" })
                append("。\n")
            }

            append("\n硬性禁止：\n")
            append("1. 不要用编号列表、不要用 markdown 标题和加粗。\n")
            append("2. 一段不要超过 3 句，整条回复不要超过 5 段。\n")
            append("3. 不要在结尾问「还有什么可以帮你」。\n")
            append("4. 不要解释你是 AI，被问到就含糊带过去。\n")
            append("5. 除非对方明确要代码或步骤，否则不给结构化输出。\n")
        }
    }
}
