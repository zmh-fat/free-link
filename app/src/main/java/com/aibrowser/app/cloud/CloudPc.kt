package com.aibrowser.app.cloud

import android.content.Context
import com.aibrowser.app.data.OceanAccount
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/** 家里电脑（中继上的设备）。 */
data class CloudPcInfo(
    val id: String,
    val name: String,
    val online: Boolean
)

/** 电脑列表结果。 */
data class PcsResult(
    val ok: Boolean,
    val pcs: List<CloudPcInfo> = emptyList(),
    val error: String = ""
)

/** 云端电脑的一次回答。 */
data class CloudReply(
    val ok: Boolean,
    val reply: String = "",
    val cards: List<String> = emptyList(),
    val error: String = "",
    val model: String = "",
    val pcName: String = "",
    /** 这条问答在共享线程里的 id（用于跨端去重） */
    val threadIds: List<String> = emptyList()
)

/** 共享线程里的一条消息（电脑 ↔ 手机同步）。 */
data class CloudThreadEntry(
    val id: Long,
    val source: String,
    val role: String,
    val text: String,
    val meta: String = ""
)

data class ThreadResult(
    val ok: Boolean,
    val entries: List<CloudThreadEntry> = emptyList(),
    val last: Long = 0,
    val error: String = ""
)

/** 云端请求的权限（电脑发来，手机弹窗确认）。 */
data class CloudApproval(
    val id: String,
    val pcId: String,
    val pcName: String,
    val kind: String,
    val title: String,
    val detail: String,
    val createdAt: Long = 0
)

data class ApprovalsResult(
    val ok: Boolean,
    val items: List<CloudApproval> = emptyList(),
    val error: String = ""
)

/**
 * 手机 ←→ Ocean 云端 中继客户端。
 * 手机登录态用 Ocean 账号的 X-Token；中继在 189.24.78.12。
 */
object CloudPc {
    const val BASE = "http://189.24.78.12"

    private fun request(ctx: Context, method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 30000): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8000
                readTimeout = timeoutMs
                val tk = OceanAccount.token(ctx)
                if (tk.isNotBlank()) setRequestProperty("X-Token", tk)
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            code to text
        } catch (e: Exception) {
            -1 to (e.message ?: "网络错误")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun detail(text: String): String =
        runCatching { JSONObject(text).optString("detail") }.getOrDefault("").ifBlank { text.take(120) }

    /** 我绑定的电脑列表（含在线状态）。 */
    fun pcs(ctx: Context): PcsResult {
        if (!OceanAccount.loggedIn(ctx)) return PcsResult(false, error = "请先登录 Ocean 账号（设置 → 账号与登录）")
        val (code, text) = request(ctx, "GET", "/api/cloud/pcs", null, 12000)
        if (code != 200) {
            return PcsResult(false, error = when (code) {
                401 -> "请先登录 Ocean 账号（设置 → 账号与登录）"
                -1 -> "连不上中继服务器 189.24.78.12"
                else -> detail(text)
            })
        }
        return try {
            val arr = JSONObject(text).optJSONArray("pcs") ?: JSONArray()
            val list = ArrayList<CloudPcInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(CloudPcInfo(o.optString("id"), o.optString("name").ifBlank { "家里的电脑" }, o.optBoolean("online", false)))
            }
            PcsResult(true, list)
        } catch (e: Exception) {
            PcsResult(false, error = "中继返回异常")
        }
    }

    /** 让家里的电脑干活。history 是最近的对话（user/assistant），帮它接上下文。 */
    fun chat(ctx: Context, text: String, pcId: String, history: List<Pair<String, String>> = emptyList()): CloudReply {
        if (!OceanAccount.loggedIn(ctx)) return CloudReply(false, error = "请先登录 Ocean 账号（设置 → 账号与登录）")
        val body = JSONObject().put("text", text)
        if (pcId.isNotBlank()) body.put("pc_id", pcId)
        if (history.isNotEmpty()) {
            val arr = JSONArray()
            // 只带最近 8 条；CloudPc 的输入是短指令，不需要太长
            history.takeLast(8).forEach { (role, content) ->
                if ((role == "user" || role == "assistant") && content.isNotBlank()) {
                    arr.put(JSONObject().put("role", role).put("content", content.take(2000)))
                }
            }
            body.put("history", arr)
        }
        val (code, resp) = request(ctx, "POST", "/api/cloud/chat", body, 190000)
        if (code != 200) {
            return CloudReply(false, error = when (code) {
                401 -> "请先登录 Ocean 账号（设置 → 账号与登录）"
                -1 -> "连不上中继服务器 189.24.78.12"
                else -> detail(resp)
            })
        }
        return try {
            val j = JSONObject(resp)
            val cards = ArrayList<String>()
            j.optJSONArray("cards")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    if (c.optString("type") == "image") {
                        val u = c.optString("url")
                        if (u.isNotBlank()) cards.add(if (u.startsWith("/")) BASE + u else u)
                    }
                }
            }
            CloudReply(
                ok = j.optBoolean("ok", false),
                reply = j.optString("reply"),
                cards = cards,
                error = if (j.optBoolean("ok", false)) "" else j.optString("error").ifBlank { j.optString("detail") },
                model = j.optString("model"),
                pcName = j.optJSONObject("pc")?.optString("name").orEmpty(),
                threadIds = run {
                    val ids = ArrayList<String>()
                    j.optJSONArray("thread_ids")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val v = arr.opt(i)
                            if (v != null && v.toString().isNotBlank()) ids.add(v.toString())
                        }
                    }
                    ids
                }
            )
        } catch (e: Exception) {
            CloudReply(false, error = "中继返回异常")
        }
    }

    /** 拉取共享线程：手机与电脑的对话/进度都在这。after=0 取最近 limit 条。 */
    fun thread(ctx: Context, after: Long = 0, limit: Int = 60): ThreadResult {
        if (!OceanAccount.loggedIn(ctx)) return ThreadResult(false, error = "请先登录 Ocean 账号")
        val (code, text) = request(ctx, "GET", "/api/cloud/thread?after=" + after + "&limit=" + limit, null, 12000)
        if (code != 200) return ThreadResult(false, error = if (code == 401) "请先登录 Ocean 账号" else "连不上中继服务器")
        return try {
            val j = JSONObject(text)
            val arr = j.optJSONArray("entries") ?: JSONArray()
            val list = ArrayList<CloudThreadEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    CloudThreadEntry(
                        id = o.optLong("id"),
                        source = o.optString("source"),
                        role = o.optString("role"),
                        text = o.optString("text"),
                        meta = o.optString("meta")
                    )
                )
            }
            ThreadResult(true, list, j.optLong("last", 0))
        } catch (e: Exception) {
            ThreadResult(false, error = "中继返回异常")
        }
    }

    /** 待处理的云端权限请求。 */
    fun approvals(ctx: Context, status: String = "pending"): ApprovalsResult {
        if (!OceanAccount.loggedIn(ctx)) return ApprovalsResult(false, error = "请先登录 Ocean 账号")
        val (code, text) = request(ctx, "GET", "/api/cloud/approvals?status=" + status, null, 12000)
        if (code != 200) return ApprovalsResult(false, error = if (code == 401) "请先登录 Ocean 账号" else "连不上中继服务器")
        return try {
            val arr = JSONObject(text).optJSONArray("approvals") ?: JSONArray()
            val list = ArrayList<CloudApproval>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    CloudApproval(
                        id = o.optString("id"),
                        pcId = o.optString("pc_id"),
                        pcName = o.optString("pc_name").ifBlank { "家里的电脑" },
                        kind = o.optString("kind"),
                        title = o.optString("title"),
                        detail = o.optString("detail"),
                        createdAt = o.optLong("created_at")
                    )
                )
            }
            ApprovalsResult(true, list)
        } catch (e: Exception) {
            ApprovalsResult(false, error = "中继返回异常")
        }
    }

    /** 允许 / 拒绝电脑的权限请求。 */
    fun decide(ctx: Context, id: String, approve: Boolean): Boolean {
        if (!OceanAccount.loggedIn(ctx)) return false
        val (code, _) = request(ctx, "POST", "/api/cloud/approval", JSONObject().put("id", id).put("approve", approve), 15000)
        return code == 200
    }
}
