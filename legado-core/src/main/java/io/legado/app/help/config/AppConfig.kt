package io.legado.app.help.config

object AppConfig {
    var userAgent: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    var threadCount: Int = 4
    /** 0 不转换，1 繁转简，2 简转繁；与 Legado 设置一致。 */
    var chineseConverterType: Int = 0
    var replaceEnableDefault: Boolean = true
}
