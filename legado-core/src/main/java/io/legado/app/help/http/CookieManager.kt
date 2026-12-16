package io.legado.app.help.http

object CookieManager {
    const val cookieJarHeader = "CookieJar"
    fun mergeCookies(old: String?, new: String?): String? = listOfNotNull(old, new).filter { it.isNotBlank() }.joinToString("; ")
}
