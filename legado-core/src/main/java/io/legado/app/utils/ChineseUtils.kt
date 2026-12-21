package io.legado.app.utils

/** 简繁转换依赖表较大，未启用时原样返回；启用值由 AppConfig.chineseConverterType 控制。 */
object ChineseUtils {
    fun s2t(content: String): String = content
    fun t2s(content: String): String = content
}
