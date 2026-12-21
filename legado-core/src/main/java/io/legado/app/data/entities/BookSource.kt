package io.legado.app.data.entities

import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.BookListRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.TocRule

data class BookSource(
    override var concurrentRate: String? = null,
    override var loginUrl: String? = null,
    override var loginUi: String? = null,
    override var header: String? = null,
    override var enabledCookieJar: Boolean? = null,
    override var jsLib: String? = null,
    var bookSourceUrl: String = "",
    var bookSourceName: String = "",
    var bookSourceGroup: String? = null,
    var customOrder: Int = 0,
    var bookUrlPattern: String? = null,
    var searchUrl: String? = null,
    var exploreUrl: String? = null,
    var ruleSearch: BookListRule = BookListRule(),
    var ruleExplore: BookListRule = BookListRule(),
    var ruleBookInfo: BookInfoRule = BookInfoRule(),
    var ruleToc: TocRule = TocRule(),
    var ruleContent: ContentRule = ContentRule(),
) : BaseSource {
    override fun getTag(): String = bookSourceName
    override fun getKey(): String = bookSourceUrl
    fun getSearchRule(): BookListRule = ruleSearch
    fun getExploreRule(): BookListRule = ruleExplore
    fun getBookInfoRule(): BookInfoRule = ruleBookInfo
    fun getTocRule(): TocRule = ruleToc
    fun getContentRule(): ContentRule = ruleContent
    override fun getShareScope(): Any? = null
}
