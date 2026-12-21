package io.legado.app.data.entities

import io.legado.app.help.JsExtensions
import io.legado.app.utils.GSON

interface BaseSource : JsExtensions {
    var concurrentRate: String?
    var loginUrl: String?
    var loginUi: String?
    var header: String?
    var enabledCookieJar: Boolean?
    var jsLib: String?

    fun getTag(): String
    fun getKey(): String
    fun get(key: String): String? = null
    fun put(key: String, value: String) {}
    fun getShareScope(): Any? = null
    fun getHeaderMap(hasLoginHeader: Boolean = false): HashMap<String, String> {
        val out = HashMap<String, String>()
        header?.let { raw ->
            runCatching {
                GSON.fromJsonObject<Map<String, String>>(raw).getOrNull()?.let { out.putAll(it) }
            }
        }
        return out
    }
    override fun getSource(): BaseSource = this
}
