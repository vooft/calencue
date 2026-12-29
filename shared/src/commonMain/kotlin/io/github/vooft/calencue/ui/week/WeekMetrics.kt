package io.github.vooft.calencue.ui.week

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Sizes of the week view, modelled on Google Calendar. */
object WeekMetrics {
    val HourHeight: Dp = 48.dp
    val GutterWidth: Dp = 56.dp
    val GutterWidthCompact: Dp = 48.dp
    val CompactBreakpoint: Dp = 600.dp
    val MinDayWidth: Dp = 110.dp
    val EventGap: Dp = 2.dp
    val EventCornerRadius: Dp = 4.dp
    val DayRightMargin: Dp = 8.dp
    val AllDayRowHeight: Dp = 22.dp
    val DayHeaderHeight: Dp = 68.dp
    const val MAX_COLLAPSED_ALL_DAY_ROWS = 3

    /** Events drawn shorter than this many minutes show title and start time on one line. */
    const val SINGLE_LINE_BELOW_MINUTES = 45
}
