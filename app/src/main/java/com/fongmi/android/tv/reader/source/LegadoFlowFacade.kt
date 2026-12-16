package com.fongmi.android.tv.reader.source

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.BookSource
import io.legado.app.model.webBook.BookChapterList
import io.legado.app.model.webBook.BookContent
import io.legado.app.help.book.ContentProcessor
import io.legado.app.data.appDb
import io.legado.app.help.config.AppConfig
import io.legado.app.model.webBook.BookInfo
import kotlinx.coroutines.runBlocking

/** 同步 UI/服务工作线程调用原版 suspend 流程，不复制任何解析代码。 */
object LegadoFlowFacade {
    @JvmStatic
    fun chapters(source: BookSource, book: Book, baseUrl: String, redirectUrl: String, body: String?): List<BookChapter> =
        runBlocking { BookChapterList.analyzeChapterList(source, book, baseUrl, redirectUrl, body) }

    @JvmStatic
    fun content(source: BookSource, book: Book, chapter: BookChapter, baseUrl: String, redirectUrl: String,
                body: String?, nextChapterUrl: String?): String =
        runBlocking { BookContent.analyzeContent(source, book, chapter, baseUrl, redirectUrl, body, nextChapterUrl, false) }

    @JvmStatic
    fun detail(source: BookSource, book: Book, baseUrl: String, redirectUrl: String, body: String?, canReName: Boolean): Book =
        runBlocking {
            BookInfo.analyzeBookInfo(source, book, baseUrl, redirectUrl, body, canReName)
            book
        }

    /** 原版 AppConfig 的简繁转换开关，供 Java 侧判断是否需要转换。 */
    @JvmStatic
    fun chineseConverterType(): Int = AppConfig.chineseConverterType

    /** 把规则集装进原版 DAO；原版改规则后必须刷新 ContentProcessor 缓存，否则旧规则继续生效。 */
    @JvmStatic
    fun installReplaceRules(rules: List<ReplaceRule>) {
        appDb.replaceRuleDao.installRules(rules)
        ContentProcessor.upReplaceRules()
    }
}
