package io.legado.app.constant

import java.util.regex.Pattern

/** 原样保留 Legado 规则使用的常量。 */
object AppPattern {
    val JS_PATTERN: Pattern =
        Pattern.compile("<js>([\\w\\W]*?)</js>|@js:([\\w\\W]*)", Pattern.CASE_INSENSITIVE)
    val EXP_PATTERN: Pattern = Pattern.compile("\\{\\{([\\w\\W]*?)\\}\\}")
    val dataUriRegex = Regex("data:.*?;base64,(.*)")
    val LFRegex = "\n".toRegex()
    val rnRegex = "\r?\n".toRegex()
    val spaceRegex = "\\s+".toRegex()
}
