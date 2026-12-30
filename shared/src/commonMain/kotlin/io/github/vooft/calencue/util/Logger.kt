package io.github.vooft.calencue.util

import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Minimal logging facade. Implementations must never be given tokens or note text. */
interface Logger {
    fun info(message: String)
    fun warn(message: String, cause: Throwable? = null)
}

/** Prints every line with the local time of day, as not every console adds one. */
object PrintLogger : Logger {
    override fun info(message: String) = println("[calencue] ${timeOfDay()} $message")

    override fun warn(message: String, cause: Throwable?) {
        // Only the type: a message can quote a response body, and those may contain tokens or note text.
        val suffix = cause?.let { " (${it::class.simpleName})" }.orEmpty()
        println("[calencue] ${timeOfDay()} WARN $message$suffix")
    }

    private fun timeOfDay(): String {
        val time = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time
        return listOf(time.hour, time.minute, time.second).joinToString(":") { it.toString().padStart(2, '0') }
    }
}

object NoLogger : Logger {
    override fun info(message: String) = Unit
    override fun warn(message: String, cause: Throwable?) = Unit
}
