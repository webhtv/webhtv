package io.legado.app.exception

open class NoStackTraceException(message: String) : Exception(message)
class TocEmptyException(message: String) : Exception(message)
class ContentEmptyException(message: String) : Exception(message)
class ConcurrentException(message: String, val waitTime: Int = 0) : Exception(message)
