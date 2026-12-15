package io.legado.app.data.entities

import io.legado.app.exception.NoStackTraceException
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** 原版 ReplaceRule 的可移植子集，字段与 Legado 备份中的 replaceRules 对齐。 */
data class ReplaceRule(
    var id: Long = System.currentTimeMillis(),
    var name: String = "",
    var group: String? = null,
    var pattern: String = "",
    var replacement: String = "",
    var scope: String? = null,
    var scopeTitle: Boolean = false,
    var scopeContent: Boolean = true,
    var excludeScope: String? = null,
    var isEnabled: Boolean = true,
    var isRegex: Boolean = true,
    var timeoutMillisecond: Long = 3000L,
    var order: Int = Int.MIN_VALUE,
) {
    val regex: Regex by lazy { pattern.toRegex() }

    fun getDisplayNameGroup(): String =
        if (group.isNullOrBlank()) name else String.format("%s (%s)", name, group)

    fun isValid(): Boolean {
        if (pattern.isEmpty()) return false
        if (isRegex) {
            try {
                Pattern.compile(pattern)
            } catch (ex: PatternSyntaxException) {
                return false
            }
            if (pattern.endsWith('|') && !pattern.endsWith("\\|")) return false
        }
        return true
    }

    fun checkValid() {
        if (!isValid()) throw NoStackTraceException("替换规则无效")
    }

    fun getValidTimeoutMillisecond(): Long = if (timeoutMillisecond <= 0) 3000L else timeoutMillisecond
}
