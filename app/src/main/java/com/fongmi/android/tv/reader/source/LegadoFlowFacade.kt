package com.fongmi.android.tv.reader.source

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.BookSource
import io.legado.app.model.webBook.BookChapterList
import io.legado.app.model.webBook.BookContent
import io.legado.app.help.book.ContentProcessor
import io.legado.app.data.appDb
import io.legado.app.help.config.AppConfig
import io.legado.app.model.webBook.BookInfo
import io.legado.app.utils.replace
import kotlinx.coroutines.runBlocking

/** 同步 UI/服务工作线程调用原版 suspend 流程，不复制任何解析代码。 */
object LegadoFlowFacade {
    @JvmStatic
    fun chapters(source: BookSource, book: Book, baseUrl: String, redirectUrl: String, body: String?): List<BookChapter> =
        runBlocking { BookChapterList.analyzeChapterList(source, book, baseUrl, redirectUrl, body) }

    @JvmStatic
    fun content(source: BookSource, book: Book, chapter: BookChapter, baseUrl: String, redirectUrl: String,
                body: String?, nextChapterUrl: String?): String =
        runBlocking { BookContent.analyzeContent(source, book, chapter, baseUrl, redirectUrl, body, nextChapterUrl, false) }

    @JvmStatic
    fun detail(source: BookSource, book: Book, baseUrl: String, redirectUrl: String, body: String?, canReName: Boolean): Book =
        runBlocking {
            BookInfo.analyzeBookInfo(source, book, baseUrl, redirectUrl, body, canReName)
            book
        }

    /** 原版 AppConfig 的简繁转换开关，供 Java 侧判断是否需要转换。 */
    @JvmStatic
    fun chineseConverterType(): Int = AppConfig.chineseConverterType

    /**
     * 加载时套替换净化：正文缓存里存的是未净化的正文，这里按当前规则集洗一遍。
     * 规则选择语义与原版 ContentProcessor 完全一致（enabled + 作用正文 + scope/excludeScope 匹配 + order 排序）。
     */
    @JvmStatic
    fun applyContentReplaceRules(content: String, bookName: String, bookOrigin: String?): String {
        val rules = appDb.replaceRuleDao.findEnabledByContentScope(bookName, bookOrigin)
        if (rules.isEmpty()) {
            android.util.Log.d("TV-legado", "replace-applied installed=" +
                    appDb.replaceRuleDao.allRules.size + " effective=0")
            return content
        }
        var text = content
        var effective = 0
        var timeout = 0
        rules.forEach { item ->
            if (item.pattern.isEmpty()) return@forEach
            val tmp = try {
                if (item.isRegex) text.replace(item.regex, item.replacement, item.getValidTimeoutMillisecond())
                else text.replace(item.pattern, item.replacement)
            } catch (e: io.legado.app.exception.RegexTimeoutException) {
                // 与原版一致：正则超时就停用这条规则并写库，下次不再进来，不会每章卡一遍。
                item.isEnabled = false
                appDb.replaceRuleDao.update(item)
                timeout++
                android.util.Log.w("TV-legado", "replace-timeout disabled rule=" + item.name)
                text
            } catch (e: Exception) {
                // 原版这里只记日志 + 提示，不动正文；注意原版超时分支会把“规则名+堆栈”拼进正文，那是缺陷，这里不照抄。
                android.util.Log.e("TV-legado", "replace-error rule=" + item.name + " " + e)
                text
            }
            if (tmp != text) {
                text = tmp
                effective++
            }
        }
        android.util.Log.d("TV-legado", "replace-applied installed=" + appDb.replaceRuleDao.allRules.size +
                " effective=" + effective + " timeout=" + timeout)
        return text
    }

    /** 把规则集装进原版 DAO；原版改规则后必须刷新 ContentProcessor 缓存，否则旧规则继续生效。 */
    @JvmStatic
    fun installReplaceRules(rules: List<ReplaceRule>) {
        appDb.replaceRuleDao.installRules(rules)
        // core 侧改规则状态（例如正则超时置停用）时由这里落盘并重装；原版是 DAO 直接写数据库。
        // 注意不能再走 store.setEnabled，那条路会绕回 DAO.update 形成循环。
        appDb.replaceRuleDao.onUpdate = { rule: ReplaceRule ->
            LegadoReplaceRuleStore.get().run {
                update(rule)
                installReplaceRules(all())
            }
        }
        ContentProcessor.upReplaceRules()
    }
}
