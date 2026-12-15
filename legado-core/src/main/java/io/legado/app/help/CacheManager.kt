package io.legado.app.help

object CacheManager {
    private val memory = HashMap<String, Any>()
    fun get(key: String): String? = memory[key]?.toString()
    fun put(key: String, value: String) { memory[key] = value }
    fun getFromMemory(key: String): Any? = memory[key]
    fun deleteMemory(key: String) { memory.remove(key) }
}
