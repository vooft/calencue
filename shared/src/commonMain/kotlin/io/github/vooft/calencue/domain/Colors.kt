package io.github.vooft.calencue.domain

import kotlin.math.pow

/** Fallback colour for calendars and events whose colour cannot be parsed. */
const val DEFAULT_EVENT_COLOR: Long = 0xFF039BE5

/** Parses `#rrggbb` (as returned by the Calendar API) into an opaque ARGB value. */
fun parseHexColor(hex: String?): Long? {
    val digits = hex?.trim()?.removePrefix("#") ?: return null
    if (digits.length != 6) return null
    val rgb = digits.toLongOrNull(16) ?: return null
    return 0xFF000000 or rgb
}

/** Relative luminance (0 = black, 1 = white) of an ARGB colour, per WCAG. */
fun relativeLuminance(argb: Long): Double {
    fun channel(shift: Int): Double {
        val value = ((argb shr shift) and 0xFF).toDouble() / 255.0
        return if (value <= 0.03928) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}

/**
 * Whether text on a block filled with [argb] should be dark.
 * The threshold is deliberately high so that saturated mid-tones keep white text, as in Google Calendar.
 */
fun prefersDarkText(argb: Long): Boolean = relativeLuminance(argb) > 0.45
