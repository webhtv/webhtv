package io.legado.app.utils

object EncoderUtils {
    fun escape(value: String): String = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
