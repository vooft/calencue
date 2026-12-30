package io.github.vooft.calencue.util

import platform.Foundation.NSLog

/**
 * Into the system log, which keeps lines for a while also when no computer is attached: they can be read in the
 * Console app, or collected from the device afterwards. Xcode's console shows them as well.
 */
internal actual fun writeLogLine(line: String) {
    // The line is the format string; a percent sign in it must not be read as a placeholder.
    NSLog(line.replace("%", "%%"))
}
