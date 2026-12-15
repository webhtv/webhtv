package com.fongmi.android.tv.reader.source

import io.legado.app.data.entities.BaseSource

/** 把 webhtv 的 LegadoSource 暴露成 Legado 规则层的 BaseSource。 */
class LegadoSourceAdapter(private val realSource: LegadoSource?) : BaseSource {
    private val variables = HashMap<String, String>()

    fun real(): LegadoSource? = realSource

    override var concurrentRate: String? = null
    override var loginUrl: String? = null
    override var loginUi: String? = null
    override var header: String?
        get() = realSource?.header
        set(value) { realSource?.header = value ?: "" }
    override var enabledCookieJar: Boolean? = true
    override var jsLib: String?
        get() = realSource?.jsLib
        set(value) { realSource?.jsLib = value ?: "" }

    override fun getTag(): String = realSource?.displayName().orEmpty()
    override fun getKey(): String = realSource?.id().orEmpty()
    override fun get(key: String): String? = variables[key]
    override fun put(key: String, value: String) { variables[key] = value }
    override fun getShareScope(): Any? = null
}
