package io.legado.app.data.entities

import io.legado.app.model.analyzeRule.RuleDataInterface
import io.legado.app.utils.GSON
import io.legado.app.utils.splitNotBlank

interface BaseBook : RuleDataInterface {
    var name: String
    var author: String
    var bookUrl: String
    var kind: String?
    var wordCount: String?
    var variable: String?
    var infoHtml: String?
    var tocHtml: String?

    override fun putVariable(key: String, value: String?): Boolean {
        if (super.putVariable(key, value)) variable = GSON.toJson(variableMap)
        return true
    }

    fun putCustomVariable(value: String?) = putVariable("custom", value)
    fun getCustomVariable(): String = getVariable("custom")
    override fun putBigVariable(key: String, value: String?) {
        if (value == null) variableMap.remove(key) else variableMap[key] = value
    }
    override fun getBigVariable(key: String): String? = null

    fun getKindList(): List<String> {
        val out = arrayListOf<String>()
        wordCount?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        kind?.let { out.addAll(it.splitNotBlank(",", "\n")) }
        return out
    }
}
