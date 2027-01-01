package com.aibrowser.app.data

import android.content.Context
import com.aibrowser.app.ai.AiProfile
import com.aibrowser.app.ai.AiProfileStore
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 模型目录（/api/models 是唯一权威来源）
 *
 * 文档第十四节承诺：新增模型只会加字段，id 与路径不再变。
 * 所以 App 启动时拉一次，把**本地还没有的模型自动建成接口配置**，
 * 这样以后他加模型，用户不用更新 App 就能看到。
 */
object OceanModels {

    private const val API = "http://189.24.78.12/api/models"
    private const val PREF = "ocean_models"
    private const val KEY_LAST = "last_sync"
    private const val INTERVAL_MS = 6 * 60 * 60 * 1000L   // 6 小时同步一次

    data class Model(
        val id: String,
        val name: String,
        val endpoint: String,
        val backend: String,
        val desc: String,
        val needSlot: Boolean,
        val stream: Boolean
    )

    /** 拉取模型目录；失败返回 null（不打扰用户） */
    fun fetch(ctx: Context): List<Model>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(text).optJSONArray("models") ?: return null
            val out = ArrayList<Model>()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                out.add(
                    Model(
                        id = m.optString("id"),
                        name = m.optString("name"),
                        endpoint = m.optString("endpoint", "/v1/chat/completions"),
                        backend = m.optString("backend", "cloud"),
                        desc = m.optString("desc"),
                        needSlot = m.optBoolean("need_slot", true),
                        stream = m.optBoolean("stream", true)
                    )
                )
            }
            out
        } catch (e: Exception) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * 同步到本地接口列表。
     *
     * 规则：
     *  - 手机端模型（backend=phone）单独一份配置，路径用 endpoint
     *  - 云端模型挂在 "Ocean AI" 那份配置的 models 列表里
     *  - 已有的不动，只补缺
     */
    fun sync(ctx: Context) {
        val last = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getLong(KEY_LAST, 0L)
        if (System.currentTimeMillis() - last < INTERVAL_MS) return

        Thread {
            val list = fetch(ctx) ?: return@Thread
            runCatching {
                val cloudIds = list.filter { it.backend != "phone" }.map { it.id }
                    .filterNot { it.startsWith("ocean-cadence-2.6") || it.startsWith("ocean-cadence-2.7") }
                val ocean = AiProfileStore.all().firstOrNull { it.name == OceanPresets.NAME }
                if (ocean != null && cloudIds.isNotEmpty()) {
                    val merged = (listOf(OceanPresets.MODEL_CADENCE) + ocean.models.orEmpty() + cloudIds).distinct()
                    if (merged != ocean.models) {
                        AiProfileStore.upsert(ocean.copy(models = merged))
                    }
                }
                // 手机端模型：每个建一份独立配置
                list.filter { it.backend == "phone" }.forEach { m ->
                    val name = OceanPresets.NAME_HOMER
                    val p = AiProfileStore.all().firstOrNull { it.name == name || it.name == "Cadence Homer（手机端）" }
                        ?: AiProfile().apply { this.name = name }
                    p.name = name
                    p.baseUrl = "http://189.24.78.12"
                    p.customPath = m.endpoint
                    p.model = ""
                    p.apiKey = ""
                    p.stream = m.stream
                    p.supportsTools = false
                    p.omitTemperature = true
                    p.maxTokens = 200
                    p.timeoutSec = 300
                    AiProfileStore.upsert(p)
                }
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
            }
        }.start()
    }
}
