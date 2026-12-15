package com.fongmi.android.tv.reader.source

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.BookListRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.TocRule

/** UI/存储层书源 -> 原版 Legado BookSource，只做字段映射，不改规则。 */
fun LegadoSource.toBookSource(): BookSource {
    val search = ruleSearch
    val info = ruleBookInfo
    val toc = ruleToc
    val content = ruleContent
    return BookSource(
        header = header,
        jsLib = jsLib,
        concurrentRate = search.concurrentRate.ifEmpty { null },
        bookSourceUrl = url,
        bookSourceName = name,
        bookSourceGroup = group,
        bookUrlPattern = bookUrlPattern,
        searchUrl = searchUrl,
        exploreUrl = exploreUrl,
        ruleSearch = BookListRule(
            bookList = search.bookList,
            name = search.name,
            author = search.author,
            kind = search.kind,
            lastChapter = search.lastChapter,
            updateTime = search.updateTime,
            intro = search.intro,
            coverUrl = search.coverUrl,
            bookUrl = search.bookUrl,
            wordCount = search.wordCount,
            checkUrl = search.checkUrl,
        ),
        ruleExplore = BookListRule(
            bookList = ruleExplore.bookList,
            name = ruleExplore.name,
            author = ruleExplore.author,
            kind = ruleExplore.kind,
            lastChapter = ruleExplore.lastChapter,
            updateTime = ruleExplore.updateTime,
            intro = ruleExplore.intro,
            coverUrl = ruleExplore.coverUrl,
            bookUrl = ruleExplore.bookUrl,
            wordCount = ruleExplore.wordCount,
            checkUrl = ruleExplore.checkUrl,
        ),
        ruleBookInfo = BookInfoRule(
            init = info.init,
            name = info.name,
            author = info.author,
            kind = info.kind,
            lastChapter = info.lastChapter,
            updateTime = info.updateTime,
            intro = info.intro,
            coverUrl = info.coverUrl,
            tocUrl = info.tocUrl,
            wordCount = info.wordCount,
            canReName = info.canReName,
            downloadUrls = info.downloadUrls,
        ),
        ruleToc = TocRule(
            chapterList = toc.chapterList,
            chapterName = toc.chapterName,
            chapterUrl = toc.chapterUrl,
            nextTocUrl = toc.nextTocUrl,
            isVip = toc.isVip,
            isPay = toc.isPay,
            updateTime = toc.updateTime,
            isVolume = toc.isVolume,
            formatJs = toc.formatJs,
            preUpdateJs = toc.preUpdateJs,
        ),
        ruleContent = ContentRule(
            content = content.content,
            nextContentUrl = content.nextContentUrl,
            replaceRegex = content.replaceRegex,
            title = content.title,
            webJs = content.webJs,
            sourceRegex = content.sourceRegex,
        ),
    )
}

fun LegadoSource.toBook(name: String = "", author: String = "", bookUrl: String = ""): Book = Book(
    name = name,
    author = author,
    bookUrl = bookUrl,
    origin = id(),
    originName = displayName(),
)
