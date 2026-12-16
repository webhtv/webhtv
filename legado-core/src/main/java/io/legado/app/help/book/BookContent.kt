package io.legado.app.help.book

import io.legado.app.data.entities.ReplaceRule

data class BookContent(
    val sameTitleRemoved: Boolean = false,
    val contents: List<String> = emptyList(),
    val effectiveReplaceRules: List<ReplaceRule>? = null,
)
