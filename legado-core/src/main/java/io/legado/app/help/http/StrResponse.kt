package io.legado.app.help.http

class StrResponse(
    var url: String = "",
    var body: String? = null,
    var headers: Map<String, String> = emptyMap(),
) {
    constructor(url: String, body: String) : this(url, body, emptyMap())
}
