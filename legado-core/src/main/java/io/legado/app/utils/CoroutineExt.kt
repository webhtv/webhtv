package io.legado.app.utils

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

fun String?.isTrue(nullIsTrue: Boolean = false): Boolean {
    if (this.isNullOrBlank() || this == "null") return nullIsTrue
    return !this.trim().matches("(?i)^(false|no|not|0)$".toRegex())
}

suspend fun <T, R> Flow<T>.mapAsync(concurrency: Int, transform: suspend (T) -> R): Flow<R> =
    map { transform(it) }
