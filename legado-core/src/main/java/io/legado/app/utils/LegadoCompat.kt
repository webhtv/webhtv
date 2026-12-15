package io.legado.app.utils

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.net.URL

object GSON {
    @PublishedApi
    internal val gson = Gson()

    @JvmStatic
    fun toJson(any: Any?): String = gson.toJson(any)

    inline fun <reified T> fromJsonObject(json: String?): Result<T> = runCatching {
        gson.fromJson(json, T::class.java)
    }

    inline fun <reified T> fromJsonArray(json: String?): Result<ArrayList<T>> = runCatching {
        val type = com.google.gson.reflect.TypeToken.getParameterized(ArrayList::class.java, T::class.java).type
        gson.fromJson<ArrayList<T>>(json, type)
    }
}

fun String?.isXml(): Boolean {
    val text = this?.trimStart() ?: return false
    return text.startsWith("<")
}

fun String?.isJsonObject(): Boolean {
    val text = this?.trimStart() ?: return false
    return text.startsWith("{")
}

fun String?.isJsonArray(): Boolean {
    val text = this?.trimStart() ?: return false
    return text.startsWith("[")
}

fun String?.isJson(): Boolean {
    val text = this?.trim() ?: return false
    if (text.isEmpty()) return false
    return try {
        JsonParser.parseString(text)
        true
    } catch (e: Throwable) {
        false
    }
}

fun Throwable.printOnDebug() {
    // 解析层不依赖 Log，异常由调用方记录。
}

val Throwable.stackTraceStr: String
    get() = this.stackTraceToString()

fun String.splitNotBlank(vararg delimiter: String, limit: Int = 0): Array<String> =
    this.split(*delimiter, limit = limit).map { it.trim() }.filterNot { it.isBlank() }.toTypedArray()

object NetworkUtils {
    @JvmStatic
    fun getAbsoluteURL(baseURL: String?, relativePath: String): String {
        if (baseURL.isNullOrEmpty()) return relativePath.trim()
        return try {
            getAbsoluteURL(URL(baseURL.substringBefore(",")), relativePath)
        } catch (e: Exception) {
            relativePath.trim()
        }
    }


    @JvmStatic
    fun getBaseUrl(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        return try {
            val u = URL(url)
            "${u.protocol}://${u.host}"
        } catch (e: Exception) { null }
    }

    @JvmStatic
    fun hasUrlEncoded(value: String): Boolean {
        return value.contains("%") && runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.isSuccess
    }

    @JvmStatic
    fun getSubDomain(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        return try {
            val host = URL(url).host
            host.split(".").let { if (it.size >= 2) it[it.size - 2] else host }
        } catch (e: Exception) { "" }
    }
    @JvmStatic
    fun getAbsoluteURL(baseURL: URL?, relativePath: String): String {
        val path = relativePath.trim()
        if (baseURL == null) return path
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        if (path.startsWith("data:")) return path
        if (path.startsWith("javascript")) return ""
        return try {
            URL(baseURL, path).toString()
        } catch (e: Exception) {
            path
        }
    }
}
