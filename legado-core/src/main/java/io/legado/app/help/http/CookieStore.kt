package io.legado.app.help.http

object CookieStore {
    private val cookies = HashMap<String, String>()
    fun getCookie(url: String): String = cookies[url].orEmpty()
    fun replaceCookie(url: String, cookie: String) { cookies[url] = cookie }
    fun removeCookie(url: String) { cookies.remove(url) }
}
