package io.legado.app.help

import android.util.Base64
import io.legado.app.data.entities.BaseSource
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * JS 运行时边界方法。规则内核仍由 AnalyzeRule 原样执行，这里只提供 Legado 脚本会调用的
 * java.* 基础能力；网络请求由 LegadoJsRuntime.ajax 负责。
 */
interface JsExtensions {
    fun getSource(): BaseSource?
    fun ajax(url: Any): String? = null

    fun base64Decode(str: String?): String {
        if (str == null) return ""
        return try {
            String(Base64.decode(str, Base64.NO_WRAP), Charsets.UTF_8)
        } catch (e: Throwable) {
            ""
        }
    }

    fun base64Encode(str: String?): String {
        if (str == null) return ""
        return Base64.encodeToString(str.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    fun md5Encode(str: String?): String {
        return try {
            val digest = MessageDigest.getInstance("MD5").digest((str ?: "").toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }
        } catch (e: Throwable) {
            ""
        }
    }

    fun urlEncode(str: String?): String = try {
        URLEncoder.encode(str ?: "", "UTF-8")
    } catch (e: Throwable) {
        ""
    }

    fun urlDecode(str: String?): String = try {
        URLDecoder.decode(str ?: "", "UTF-8")
    } catch (e: Throwable) {
        ""
    }

    fun timeFormat(pattern: String?): String = try {
        SimpleDateFormat(pattern ?: "yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
    } catch (e: Throwable) {
        ""
    }

    fun htmlFormat(str: String?): String {
        if (str == null) return ""
        return str.replace("&nbsp;", " ")
            .replace("<br>", "\n")
            .replace("<br/>", "\n")
            .replace("<br />", "\n")
    }

    fun log(msg: Any?) {
        // 解析层不直接写 Android Log，调用方按需记录。
    }
}
