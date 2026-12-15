package io.legado.app.model.analyzeRule

import io.legado.app.data.entities.BaseSource
import io.legado.app.help.http.StrResponse

/** AnalyzeUrl 的网络边界；URL/参数/JS 解析仍由原版 AnalyzeUrl 完成。 */
object LegadoUrlNet {
    interface Host {
        fun fetch(
            url: String,
            method: String,
            body: String?,
            headers: Map<String, String>,
            charset: String?,
        ): StrResponse
    }

    @Volatile
    var host: Host? = null

    @JvmStatic
    fun install(h: Host) {
        host = h
    }

    fun fetch(source: BaseSource?, url: String, method: String, body: String?, headers: Map<String, String>, charset: String?): StrResponse {
        return host?.fetch(url, method, body, headers, charset)
            ?: throw IllegalStateException("LegadoUrlNet host not installed")
    }
}
