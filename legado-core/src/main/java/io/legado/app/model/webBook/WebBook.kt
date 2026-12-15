package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource

/** JS 里 reGetBook/refreshBook 的宿主入口；webhtv 不在这里重复实现书籍流程。 */
object WebBook {
    suspend fun preciseSearchAwait(
        rule: kotlinx.coroutines.CoroutineScope,
        bookSource: BookSource,
        name: String,
        author: String,
    ): Result<Book> = Result.failure(UnsupportedOperationException("reGetBook not supported"))

    suspend fun getBookInfoAwait(bookSource: BookSource, book: Book, canReName: Boolean = true) {
        throw UnsupportedOperationException("refreshBook not supported")
    }
}
