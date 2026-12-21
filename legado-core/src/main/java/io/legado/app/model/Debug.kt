package io.legado.app.model

object Debug {
    fun log(tag: String?, msg: String?, state: Int = 0) {}
    fun log(tag: String?, msg: String?, vararg args: Any?) {}
    fun log(tag: String?, msg: String?, log: Boolean) {}
}
