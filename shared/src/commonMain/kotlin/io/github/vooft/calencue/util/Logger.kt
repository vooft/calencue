package io.github.vooft.calencue.util

/** Minimal logging facade. Implementations must never be given tokens or note text. */
interface Logger {
    fun info(message: String)
    fun warn(message: String, cause: Throwable? = null)
}

object PrintLogger : Logger {
    override fun info(message: String) = println("[calencue] $message")

    override fun warn(message: String, cause: Throwable?) {
        // Only the type: a message can quote a response body, and those may contain tokens or note text.
        val suffix = cause?.let { " (${it::class.simpleName})" }.orEmpty()
        println("[calencue] WARN $message$suffix")
    }
}

object NoLogger : Logger {
    override fun info(message: String) = Unit
    override fun warn(message: String, cause: Throwable?) = Unit
}
