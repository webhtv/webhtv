package io.legado.app.utils

object StringUtils {
    fun wordCountFormat(wordCount: String?): String = wordCount?.trim().orEmpty()
}
