package io.legado.app.utils

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.exception.RegexTimeoutException
import java.util.regex.Matcher

/** 原版带超时入口的可移植实现；替换语义保持一致，超时保护交给调用线程。 */
fun CharSequence.replace(regex: Regex, replacement: String, timeout: Long): String {
    val isJs = replacement.startsWith("@js:")
    val replacement1 = if (isJs) replacement.substring(4) else replacement
    val pattern = regex.toPattern()
    val matcher = pattern.matcher(this)
    val stringBuffer = StringBuffer()
    while (matcher.find()) {
        if (isJs) {
            val group = matcher.group()
            val jsResult = RhinoScriptEngine.eval(replacement1) { this["result"] = group }.toString()
            matcher.appendReplacement(stringBuffer, Matcher.quoteReplacement(jsResult))
        } else {
            matcher.appendReplacement(stringBuffer, replacement1)
        }
    }
    matcher.appendTail(stringBuffer)
    return stringBuffer.toString()
}

fun String.escapeRegex(): String = Regex.escape(this)

fun Throwable.stackTraceStr(): String = stackTraceToString()

fun appCtxToastOnUi(message: String) {}
