package com.aibrowser.app.tools

import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import com.aibrowser.app.data.BotChannel
import com.aibrowser.app.data.BotStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 把消息发到企业微信 / 飞书的群机器人。
 */
class BotTools(private val host: ToolHost) {

    fun create(): List<AiTool> = listOf(sendTool(), listTool())

    private fun sendTool() = AiTool(
        name = "bot_send",
        description = "把一段文字发到用户配置的微信群机器人或飞书群机器人。" +
                "用户说「发到群里」「通知一下团队」时用它。发送前先确认内容。",
        parameters = P.obj(
            mapOf(
                "text" to P.str("要发送的文字，支持换行"),
                "channel" to P.str("发到哪个通道（名称或 id），留空则用第一个启用的")
            ),
            listOf("text")
        ),
        requiresConfirmation = true,
        readOnly = false,
        summarize = { "发送到机器人：" + (Args.str(it, "text") ?: "").take(30) },
        executor = { args ->
            val text = Args.str(args, "text") ?: return@AiTool "缺少要发送的内容"
            val key = Args.str(args, "channel")
            val channels = BotStore.list(host.activity).filter { it.enabled }
            if (channels.isEmpty()) {
                return@AiTool "还没有配置任何机器人通道。让用户去「自动化 → 机器人通道」里加一个 Webhook。"
            }
            val target = if (key.isNullOrBlank()) channels.first()
            else channels.firstOrNull { it.id == key || it.name == key } ?: channels.first()
            withContext(Dispatchers.IO) {
                runCatching { send(target, text) }
                    .getOrElse { "发送失败：${it.message}" }
            }
        }
    )

    private fun listTool() = AiTool(
        name = "bot_list",
        description = "列出已配置的机器人通道（名称、类型、是否启用）",
        parameters = P.obj(emptyMap()),
        summarize = { "列出机器人通道" },
        executor = {
            val list = BotStore.list(host.activity)
            if (list.isEmpty()) "还没有配置机器人通道。"
            else list.joinToString("\n") { c ->
                "· ${c.name}（${c.label()}）${if (c.enabled) "" else "［已停用］"}"
            }
        }
    )

    // ------------------------------------------------------------------ 发送

    private fun send(c: BotChannel, text: String): String {
        val body = when (c.type) {
            "feishu" -> JSONObject()
                .put("msg_type", "text")
                .put("content", JSONObject().put("text", text))
            else -> JSONObject()
                .put("msgtype", "text")
                .put("text", JSONObject().put("content", text))
        }
        val conn = (URL(c.webhook).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.readBytes()?.toString(Charsets.UTF_8).orEmpty()
            if (code !in 200..299) {
                "发送失败（HTTP $code）：${resp.take(200)}"
            } else {
                val errcode = runCatching { JSONObject(resp).optInt("errcode", 0) }.getOrDefault(0)
                val code2 = runCatching { JSONObject(resp).optInt("code", 0) }.getOrDefault(0)
                if (errcode != 0 || code2 != 0) "机器人返回错误：${resp.take(200)}"
                else "已发送到「${c.name}」（${c.label()}）"
            }
        } finally {
            conn.disconnect()
        }
    }
}
