package io.github.vooft.calencue.domain

import kotlin.math.pow

/** Fallback colour for calendars and events whose colour cannot be parsed. */
const val DEFAULT_EVENT_COLOR: Long = 0xFF039BE5

private const val HEX_COLOR_DIGITS = 6
private const val HEX_RADIX = 16
private const val OPAQUE: Long = 0xFF000000

private const val CHANNEL_MASK = 0xFFL
private const val CHANNEL_MAX = 255.0
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val BLUE_SHIFT = 0

// The constants of the WCAG 2 definition of relative luminance.
private const val LINEAR_LIMIT = 0.03928
private const val LINEAR_DIVISOR = 12.92
private const val GAMMA_OFFSET = 0.055
private const val GAMMA_DIVISOR = 1.055
private const val GAMMA = 2.4
private const val RED_WEIGHT = 0.2126
private const val GREEN_WEIGHT = 0.7152
private const val BLUE_WEIGHT = 0.0722

private const val DARK_TEXT_LUMINANCE = 0.45

/** Parses `#rrggbb` (as returned by the Calendar API) into an opaque ARGB value. */
fun parseHexColor(hex: String?): Long? {
    val digits = hex?.trim()?.removePrefix("#") ?: return null
    if (digits.length != HEX_COLOR_DIGITS) return null
    val rgb = digits.toLongOrNull(HEX_RADIX) ?: return null
    return OPAQUE or rgb
}

/** Relative luminance (0 = black, 1 = white) of an ARGB colour, per WCAG. */
fun relativeLuminance(argb: Long): Double {
    fun channel(shift: Int): Double {
        val value = ((argb shr shift) and CHANNEL_MASK).toDouble() / CHANNEL_MAX
        return if (value <= LINEAR_LIMIT) value / LINEAR_DIVISOR else ((value + GAMMA_OFFSET) / GAMMA_DIVISOR).pow(GAMMA)
    }
    return RED_WEIGHT * channel(RED_SHIFT) + GREEN_WEIGHT * channel(GREEN_SHIFT) + BLUE_WEIGHT * channel(BLUE_SHIFT)
}

/**
 * Whether text on a block filled with [argb] should be dark.
 * The threshold is deliberately high so that saturated mid-tones keep white text, as in Google Calendar.
 */
fun prefersDarkText(argb: Long): Boolean = relativeLuminance(argb) > DARK_TEXT_LUMINANCE
