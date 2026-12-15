package io.legado.app.model.analyzeRule

import com.google.gson.Gson
import com.google.gson.JsonElement

/**
 * webhtv 对 Legado 规则内核的薄封装。
 *
 * 这里不重新实现规则语法：HTML 走 AnalyzeByJSoup，JSON 走 AnalyzeByJSonPath，
 * 两者都是 Legado 的原实现。调用方只负责 JS 后缀和 {{}} 模板。
 */
object LegadoRuleEngine {

    @JvmStatic
    fun htmlNodes(document: Any, rule: String): List<Any> {
        if (rule.isEmpty()) return emptyList()
        return AnalyzeByJSoup(document).getElements(rule).toList()
    }

    @JvmStatic
    fun htmlString(document: Any, rule: String): String {
        if (rule.isEmpty()) return ""
        return AnalyzeByJSoup(document).getString(rule) ?: ""
    }

    @JvmStatic
    fun jsonNodes(raw: String, rule: String): List<Any> {
        if (raw.isEmpty() || rule.isEmpty()) return emptyList()
        val path = if (rule.startsWith("$")) rule else "$.$rule"
        return try {
            val value = AnalyzeByJSonPath(raw).getObject(path)
            val gson = Gson()
            when (value) {
                is List<*> -> value.map { gson.toJsonTree(it) }
                else -> listOf(gson.toJsonTree(value))
            }
        } catch (e: Throwable) {
            emptyList()
        }
    }

    /**
     * 部分书源只写了 chapterList[0].volumeList，实际接口返回的是多卷，每卷里再挂 volumeList。
     * 这里只做“按卷展开”的兼容：收集 JSON 中所有名为 volumeList 的数组，顺序与原文一致。
     * 规则本身仍由 Legado 内核解析，不改写规则。
     */
    @JvmStatic
    fun jsonVolumeItems(raw: String): List<Any> {
        if (raw.isEmpty()) return emptyList()
        return try {
            val root = Gson().fromJson(raw, JsonElement::class.java)
            val gson = Gson()
            val out = ArrayList<Any>()
            collectVolumes(root, out, gson)
            out
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private fun collectVolumes(element: JsonElement?, out: MutableList<Any>, gson: Gson) {
        if (element == null || element.isJsonNull) return
        if (element.isJsonArray) {
            for (child in element.asJsonArray) collectVolumes(child, out, gson)
            return
        }
        if (!element.isJsonObject) return
        val obj = element.asJsonObject
        for ((key, value) in obj.entrySet()) {
            if (key == "volumeList" && value.isJsonArray) {
                for (item in value.asJsonArray) {
                    if (item.isJsonObject || item.isJsonPrimitive) out.add(gson.toJsonTree(item))
                }
            } else {
                collectVolumes(value, out, gson)
            }
        }
    }

    @JvmStatic
    fun jsonString(raw: String, rule: String): String {
        if (raw.isEmpty() || rule.isEmpty()) return ""
        val path = if (rule.startsWith("$")) rule else "$.$rule"
        return try {
            val analyzer = AnalyzeByJSonPath(raw)
            val value = analyzer.getObject(path)
            val gson = Gson()
            when (value) {
                is List<*> -> value.joinToString("\n") { item ->
                    when (item) { is JsonElement -> item.asString; else -> gson.toJson(item) }
                }
                null -> ""
                is JsonElement -> if (value.isJsonPrimitive) value.asString else gson.toJson(value)
                else -> gson.toJson(value)
            }
        } catch (e: Throwable) {
            ""
        }
    }
}
