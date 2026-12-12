package com.aibrowser.app.ai

/**
 * 乱码自愈。
 *
 * 服务端曾经把中文双重编码（UTF-8 → Latin-1 → UTF-8），
 * 收到的字符串长这样：「ä¸­æ–‡」而不是「中文」。
 * JSON 解析不会报错，但显示出来是乱码甚至被当不可见字符丢掉。
 *
 * 这里做一次保守修复：只有同时满足
 *   1. 含有典型的 Latin-1 乱码特征字符
 *   2. 按 ISO-8859-1 还原成字节后，再用 UTF-8 解出来确实含中日韩字符
 * 才替换，避免误伤本来正常的文案。
 */
object TextRepair {

    private val MOJIBAKE_HINTS = charArrayOf(
        'Ã', 'Â', 'â', 'ä', 'å', 'æ', 'ç', 'è', 'é', 'é'
    )

    fun fix(s: String): String {
        if (s.isEmpty()) return s
        // 已经是正常中文就不用管
        if (s.any { it.code in 0x4E00..0x9FFF }) return s
        if (s.none { it in MOJIBAKE_HINTS }) return s
        return try {
            val bytes = s.toByteArray(Charsets.ISO_8859_1)
            val decoded = String(bytes, Charsets.UTF_8)
            if (decoded.any { it.code in 0x4E00..0x9FFF }) decoded else s
        } catch (e: Exception) {
            s
        }
    }
}
