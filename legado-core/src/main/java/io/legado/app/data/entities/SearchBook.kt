package io.legado.app.data.entities

import io.legado.app.model.analyzeRule.RuleDataInterface
import io.legado.app.utils.GSON

data class SearchBook(
    var name: String = "",
    var author: String = "",
    var bookUrl: String = "",
    var origin: String = "",
    var originName: String = "",
    var coverUrl: String? = null,
    var intro: String? = null,
    var kind: String? = null,
    var latestChapterTitle: String? = null,
    var wordCount: String? = null,
    var type: Int = 0,
    var variable: String? = null,
    var infoHtml: String? = null,
    var tocHtml: String? = null,
    var originOrder: Int = 0,
) : RuleDataInterface {
    override val variableMap: HashMap<String, String> by lazy {
        runCatching { GSON.fromJsonObject<HashMap<String, String>>(variable).getOrNull() }
            .getOrNull() ?: hashMapOf()
    }

    override fun putVariable(key: String, value: String?): Boolean {
        if (super.putVariable(key, value)) variable = GSON.toJson(variableMap)
        return true
    }

    override fun putBigVariable(key: String, value: String?) {
        if (value == null) variableMap.remove(key) else variableMap[key] = value
    }

    override fun getBigVariable(key: String): String? = null

    fun toBook(): Book = Book(
        name = name,
        author = author,
        bookUrl = bookUrl,
        origin = origin,
        originName = originName,
        coverUrl = coverUrl,
        intro = intro,
        kind = kind,
        latestChapterTitle = latestChapterTitle,
        wordCount = wordCount,
        type = type,
        variable = variable,
    )
}
