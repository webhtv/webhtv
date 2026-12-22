package io.legado.app.data

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule

object appDb {
    object bookChapterDao {
        fun getChapter(bookUrl: String, index: Int): BookChapter? = null
        fun update(chapter: BookChapter) {}
    }

    object bookDao {
        fun getBookByOrigin(name: String, origin: String): Book? = null
    }

    /** 规则由 app 层 ReplaceRuleStore 安装，core 只负责按原版查询语义筛选。 */
    object replaceRuleDao {
        @Volatile var allRules: List<ReplaceRule> = emptyList()

        fun installRules(rules: List<ReplaceRule>) {
            allRules = rules.toList()
        }

        fun findEnabledByTitleScope(bookName: String, bookOrigin: String?): List<ReplaceRule> =
            allRules.filter { it.isEnabled && it.scopeTitle && matchesScope(it, bookName, bookOrigin) }
                .sortedBy { it.order }

        fun findEnabledByContentScope(bookName: String, bookOrigin: String?): List<ReplaceRule> =
            allRules.filter { it.isEnabled && it.scopeContent && matchesScope(it, bookName, bookOrigin) }
                .sortedBy { it.order }

        /** 规则状态被 core 改动（例如正则超时置停用）时通知 app 层落盘，原版这里是 DAO 直接写库。 */
        @Volatile var onUpdate: ((ReplaceRule) -> Unit)? = null

        fun update(item: ReplaceRule) {
            allRules = allRules.map { if (it.id == item.id) item else it }
            runCatching { onUpdate?.invoke(item) }
        }

        /**
         * 原版 ReplaceRuleDao 是 SQL LIKE，不是正则：
         *   scope LIKE '%' || name || '%'            -> 规则 scope 里包含书名/源地址才命中
         *   scope 为 null 或空串时无条件命中
         *   excludeScope not LIKE '%name%' and not LIKE '%origin%' -> 两个都不包含才放行
         * SQLite LIKE 只对 ASCII 大小写不敏感，这里按同样规则比较。
         */
        private fun matchesScope(rule: ReplaceRule, bookName: String, bookOrigin: String?): Boolean {
            val scope = rule.scope
            if (!scope.isNullOrEmpty()) {
                if (!likeContains(scope, bookName) && !likeContains(scope, bookOrigin)) return false
            }
            val exclude = rule.excludeScope
            if (exclude != null) {
                if (likeContains(exclude, bookName) || likeContains(exclude, bookOrigin)) return false
            }
            return true
        }

        /**
         * null 表示"这本书没有书源地址"（本地导入的书）：不参与 scope 比对，
         * 否则空串按 SQL LIKE '%%' 恒真会把写了别的书源地址的规则全部命中、
         * 带 excludeScope 的规则又全部被排除，本地书的净化结果就完全不对。
         */
        private fun likeContains(subject: String, value: String?): Boolean {
            if (value == null) return false
            if (value.isEmpty()) return true
            return subject.lowercaseAscii().contains(value.lowercaseAscii())
        }

        private fun String.lowercaseAscii(): String {
            val out = StringBuilder(length)
            for (ch in this) out.append(if (ch in 'A'..'Z') ch + 32 else ch)
            return out.toString()
        }
    }
}
