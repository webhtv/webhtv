package io.legado.app.utils

import com.script.rhino.RhinoScriptEngine
import io.legado.app.exception.RegexTimeoutException
import java.util.regex.Matcher

/**
 * 原版带超时的替换入口。
 *
 * 原版语义：匹配耗时超过 `timeoutMillisecond` 就抛 [RegexTimeoutException]，
 * 调用方（ContentProcessor、BookChapter.getDisplayTitle）捕获后把这条规则置停用并写库。
 * 之前这里的实现完全忽略 timeout，规则写错就会把阅读线程卡死且永不自动停用。
 * 现在替换放到独立线程执行，超时即中断并抛异常，主线程/阅读线程最多等一个 timeout。
 *
 * 注意：单次 Matcher.find() 内部回溯无法被中断，超时后那个 daemon 线程可能跑完自己退出；
 * 但规则同时被置停用，下一章不会再进来，所以只会烧一次，不会“每次都卡一遍”。
 */
fun CharSequence.replace(regex: Regex, replacement: String, timeout: Long): String {
    val effective = if (timeout > 0) timeout else 3000L
    val result = arrayOfNulls<String>(1)
    val failure = arrayOfNulls<Throwable>(1)
    val worker = Thread({
        try {
            result[0] = replaceInternal(regex, replacement)
        } catch (t: Throwable) {
            failure[0] = t
        }
    }, "legado-regex-replace")
    worker.isDaemon = true
    worker.start()
    worker.join(effective)
    if (worker.isAlive) {
        worker.interrupt()
        throw RegexTimeoutException("正则替换超时(${effective}ms)")
    }
    failure[0]?.let { throw it }
    return result[0] ?: this.toString()
}

/** 真正替换：支持 `@js:` 替换串，用 appendReplacement 保证 `$`/`\` 语义不乱。 */
private fun CharSequence.replaceInternal(regex: Regex, replacement: String): String {
    val isJs = replacement.startsWith("@js:")
    val replacement1 = if (isJs) replacement.substring(4) else replacement
    val matcher = regex.toPattern().matcher(this)
    val stringBuffer = StringBuffer()
    while (matcher.find()) {
        if (Thread.currentThread().isInterrupted) throw RegexTimeoutException("正则替换已中断")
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
