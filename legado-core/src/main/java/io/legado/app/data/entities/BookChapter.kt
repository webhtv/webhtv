package io.legado.app.data.entities

import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.exception.RegexTimeoutException
import io.legado.app.help.config.AppConfig
import io.legado.app.model.analyzeRule.RuleDataInterface
import io.legado.app.utils.GSON
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.replace
import io.legado.app.utils.toastOnUi

data class BookChapter(
    var url: String = "",
    var title: String = "",
    var isVolume: Boolean = false,
    var baseUrl: String = "",
    var bookUrl: String = "",
    var index: Int = 0,
    var isVip: Boolean = false,
    var isPay: Boolean = false,
    var resourceUrl: String? = null,
    var tag: String? = null,
    var titleMD5: String? = null,
    var variable: String? = null
) : RuleDataInterface {
    override val variableMap: HashMap<String, String> by lazy {
        runCatching { GSON.fromJsonObject<HashMap<String, String>>(variable).getOrNull() }
            .getOrNull() ?: hashMapOf()
    }

    override fun putVariable(key: String, value: String?): Boolean {
        if (super.putVariable(key, value)) variable = GSON.toJson(variableMap)
        return true
    }

    override fun putBigVariable(key: String, value: String?) {
        if (value == null) variableMap.remove(key) else variableMap[key] = value
    }

    override fun getBigVariable(key: String): String? = null

    /** 原版章节标题净化：简繁转换 -> 标题替换规则 -> VIP/付费标记。 */
    fun getDisplayTitle(
        replaceRules: List<ReplaceRule>? = null,
        useReplace: Boolean = true,
        chineseConvert: Boolean = true,
    ): String {
        var displayTitle = title.replace(AppPattern.rnRegex, "")
        if (chineseConvert) {
            when (AppConfig.chineseConverterType) {
                1 -> displayTitle = ChineseUtils.t2s(displayTitle)
                2 -> displayTitle = ChineseUtils.s2t(displayTitle)
            }
        }
        if (useReplace && replaceRules != null) {
            replaceRules.forEach { item ->
                if (item.pattern.isNotEmpty()) {
                    try {
                        val changed = if (item.isRegex) {
                            displayTitle.replace(item.regex, item.replacement, item.getValidTimeoutMillisecond())
                        } else {
                            displayTitle.replace(item.pattern, item.replacement)
                        }
                        if (changed.isNotBlank()) displayTitle = changed
                    } catch (e: RegexTimeoutException) {
                        item.isEnabled = false
                        appDb.replaceRuleDao.update(item)
                    } catch (e: Exception) {
                        AppLog.put("${item.name}替换出错", e)
                    }
                }
            }
        }
        return when {
            !isVip -> displayTitle
            isPay -> "【付费】$displayTitle"
            else -> "【VIP】$displayTitle"
        }
    }

    override fun hashCode() = url.hashCode()
    override fun equals(other: Any?): Boolean = other is BookChapter && other.url == url
}
