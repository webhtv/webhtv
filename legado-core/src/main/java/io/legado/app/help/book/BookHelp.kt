package io.legado.app.help.book

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource

object BookHelp {
    fun formatBookName(name: String?): String = name?.trim().orEmpty()
    fun formatBookAuthor(author: String?): String = author?.trim().orEmpty()
    fun getBookType(name: String?): Int = 1
    fun saveContent(bookSource: BookSource?, book: Book?, chapter: BookChapter?, content: String?) {}

    fun getChapterFiles(book: Book): List<String> = emptyList()
}

val Book.isWebFile: Boolean
    get() = false

fun Book.simulatedTotalChapterNum(): Int = totalChapterNum

fun Book.getBookType(): Int = type

fun BookSource.getBookType(): Int = 0

fun BookChapter.getDisplayTitle(rules: Any?, useReplaceRule: Boolean): String = title

fun BookChapter.getFileName(suffix: String): String =
    (titleMD5 ?: (bookUrl + url).hashCode().toString()) + suffix

