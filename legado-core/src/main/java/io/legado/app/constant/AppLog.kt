package io.legado.app.constant

import io.legado.app.model.Debug

object AppLog {
    fun put(msg: String, e: Throwable? = null) {
        Debug.log("replace", msg + (e?.let { "\n${it.message}" } ?: ""))
    }
}
