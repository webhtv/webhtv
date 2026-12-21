package splitties.init

object appCtx {
    fun getString(id: Int, vararg args: Any?): String =
        if (args.isEmpty()) "" else args.joinToString(" ")
}
