package io.legado.app.data.entities

import io.legado.app.utils.GSON

data class Book(
    override var name: String = "",
    override var author: String = "",
    override var bookUrl: String = "",
    override var kind: String? = null,
    override var wordCount: String? = null,
    override var variable: String? = null,
    override var infoHtml: String? = null,
    override var tocHtml: String? = null,
    var origin: String = "",
    var originName: String = "",
    var coverUrl: String? = null,
    var intro: String? = null,
    var tocUrl: String = "",
    var latestChapterTitle: String? = null,
    var totalChapterNum: Int = 0,
    var durChapterIndex: Int = 0,
    var durChapterTitle: String? = null,
    var reverseToc: Boolean = false,
    var type: Int = 0,
    var useReplaceRule: Boolean = true,
    var reSegment: Boolean = false,
    var lastCheckCount: Int = 0,
    var lastCheckTime: Long = 0,
    var latestChapterTime: Long = 0,
    var originOrder: Int = 0,
    var downloadUrls: List<String>? = null,
) : BaseBook {
    fun toSearchBook(): SearchBook = SearchBook(
        name = name, author = author, bookUrl = bookUrl, origin = origin,
        originName = originName, coverUrl = coverUrl, intro = intro, kind = kind,
        latestChapterTitle = latestChapterTitle, wordCount = wordCount, type = type,
        variable = variable,
    )

    override val variableMap: HashMap<String, String> by lazy {
        runCatching { GSON.fromJsonObject<HashMap<String, String>>(variable).getOrNull() }
            .getOrNull() ?: hashMapOf()
    }
}
