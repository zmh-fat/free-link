package com.aibrowser.app.ai

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// ------------------------------------------------------------------ 工具定义

/**
 * 一个可供模型调用的工具。
 *
 * requiresConfirmation = true 的工具在真正执行前会弹出确认框
 * （浏览器内的操作不需要确认，涉及手机的操作用户说了算）。
 */
class AiTool(
    val name: String,
    val description: String,
    val parameters: JSONObject,
    val requiresConfirmation: Boolean = false,
    val readOnly: Boolean = true,
    /** 给对话界面显示的简短参数摘要。 */
    val summarize: ((JSONObject) -> String)? = null,
    val executor: suspend (JSONObject) -> String
) {
    fun toSchema(): JSONObject {
        val fn = JSONObject()
        fn.put("name", name)
        fn.put("description", description)
        fn.put("parameters", parameters)
        return JSONObject().put("type", "function").put("function", fn)
    }

    fun describe(args: JSONObject): String {
        return try {
            summarize?.invoke(args) ?: args.toString()
        } catch (e: Exception) {
            args.toString()
        }
    }
}

object ToolRegistry {
    fun build(tools: List<AiTool>): LinkedHashMap<String, AiTool> {
        val map = LinkedHashMap<String, AiTool>()
        tools.forEach { map[it.name] = it }
        return map
    }
}

/** 工具集合：注册 + 生成 schema。 */
class Tools(private val tools: List<AiTool>) {

    private val map: LinkedHashMap<String, AiTool> = ToolRegistry.build(tools)

    fun get(name: String): AiTool? = map[name]

    fun all(): List<AiTool> = map.values.toList()

    fun schemas(): JSONArray {
        val arr = JSONArray()
        map.values.forEach { arr.put(it.toSchema()) }
        return arr
    }

    fun isEmpty(): Boolean = map.isEmpty()
}

// ------------------------------------------------------------------ Schema 助手

/** 构造 JSON Schema 的小工具，避免到处手写嵌套 JSONObject。 */
object P {

    fun str(desc: String, enum: List<String>? = null): JSONObject {
        val o = JSONObject().put("type", "string").put("description", desc)
        if (!enum.isNullOrEmpty()) o.put("enum", JSONArray(enum))
        return o
    }

    fun int(desc: String, default: Int? = null, min: Int? = null, max: Int? = null): JSONObject {
        val o = JSONObject().put("type", "integer").put("description", desc)
        if (default != null) o.put("default", default)
        if (min != null) o.put("minimum", min)
        if (max != null) o.put("maximum", max)
        return o
    }

    fun num(desc: String, default: Double? = null): JSONObject {
        val o = JSONObject().put("type", "number").put("description", desc)
        if (default != null) o.put("default", default)
        return o
    }

    fun bool(desc: String, default: Boolean? = null): JSONObject {
        val o = JSONObject().put("type", "boolean").put("description", desc)
        if (default != null) o.put("default", default)
        return o
    }

    fun obj(props: Map<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
        val p = JSONObject()
        props.forEach { (k, v) -> p.put(k, v) }
        return JSONObject()
            .put("type", "object")
            .put("properties", p)
            .put("required", JSONArray(required))
    }
}

// ------------------------------------------------------------------ JS 结果解码

object Js {

    /** evaluateJavascript 的返回值：字符串会被 JSON 转义一层，数组/对象本身即 JSON。 */
    fun decode(raw: String?): Any? {
        if (raw == null) return null
        val t = raw.trim()
        if (t.isEmpty() || t == "null") return null
        return runCatching { JSONTokener(t).nextValue() }.getOrNull() ?: t
    }

    fun text(raw: String?): String {
        return when (val v = decode(raw)) {
            null -> ""
            is String -> v
            else -> raw ?: ""
        }
    }

    fun json(raw: String?): JSONObject? = decode(raw) as? JSONObject

    fun array(raw: String?): JSONArray? = decode(raw) as? JSONArray
}

// ------------------------------------------------------------------ 参数解析

object Args {

    fun parse(raw: String?): JSONObject {
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    fun str(o: JSONObject, key: String): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val s = o.optString(key, "")
        return s.ifEmpty { null }
    }

    fun int(o: JSONObject, key: String, def: Int): Int {
        if (!o.has(key) || o.isNull(key)) return def
        return o.optInt(key, def)
    }

    fun bool(o: JSONObject, key: String, def: Boolean): Boolean {
        if (!o.has(key) || o.isNull(key)) return def
        return o.optBoolean(key, def)
    }

    fun double(o: JSONObject, key: String, def: Double): Double {
        if (!o.has(key) || o.isNull(key)) return def
        return o.optDouble(key, def)
    }
}
