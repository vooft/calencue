package io.github.vooft.calencue.ui.week

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.WeekdayNames
import io.github.vooft.calencue.domain.formatHourLabel
import io.github.vooft.calencue.domain.formatTime
import io.github.vooft.calencue.domain.formatTimeRange
import io.github.vooft.calencue.ui.icons.AppIcons
import io.github.vooft.calencue.ui.theme.NowIndicatorColor
import kotlin.math.roundToInt
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

private const val HOURS_PER_DAY = 24
private const val DEFAULT_FIRST_VISIBLE_HOUR = 7

/** Identifies an event block on screen; the same event id can appear in several calendars. */
private fun CalendarEvent.sameOccurrenceAs(other: CalendarEvent?): Boolean =
    other != null && id == other.id && calendarId == other.calendarId

/**
 * The Google-Calendar-like week view: day header, all-day area and a scrollable 24-hour time grid.
 *
 * The view is stateless apart from scroll positions and the all-day expansion toggle.
 *
 * @param notedEventIds ids of events that have a non-blank note.
 */
@Composable
fun WeekView(
    layout: WeekLayout,
    now: Instant,
    zone: TimeZone,
    timeFormat: TimeFormat,
    notedEventIds: Set<String>,
    selectedEvent: CalendarEvent?,
    onEventClick: (CalendarEvent) -> Unit,
    onBackgroundClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nowLocal = now.toLocalDateTime(zone)
    val today = nowLocal.date
    val firstDay = layout.days.first()
    val todayIndex = layout.days.indexOf(today)
    var allDayExpanded by remember(firstDay) { mutableStateOf(false) }

    BoxWithConstraints(modifier) {
        val compact = maxWidth < WeekMetrics.CompactBreakpoint
        val gutterWidth = if (compact) WeekMetrics.GutterWidthCompact else WeekMetrics.GutterWidth
        val available = maxWidth - gutterWidth
        // A narrow view scrolls sideways through full-width days; a wider one always shows the whole week.
        val fittedDayWidth = available / layout.days.size
        val dayWidth = if (compact) maxOf(WeekMetrics.MinDayWidth, fittedDayWidth) else fittedDayWidth
        val gridWidth = dayWidth * layout.days.size
        val scrollsHorizontally = gridWidth > available + 0.5.dp
        val horizontalScroll = rememberScrollState()
        val verticalScroll = rememberScrollState()
        val density = LocalDensity.current
        val dayWidthPx = with(density) { dayWidth.toPx() }

        LaunchedEffect(Unit) {
            val hour = if (todayIndex >= 0) (nowLocal.hour - 1).coerceAtLeast(0) else DEFAULT_FIRST_VISIBLE_HOUR
            verticalScroll.scrollTo(with(density) { (WeekMetrics.HourHeight * hour).roundToPx() })
        }
        LaunchedEffect(firstDay, scrollsHorizontally) {
            horizontalScroll.scrollTo(if (scrollsHorizontally && todayIndex > 0) (dayWidthPx * todayIndex).roundToInt() else 0)
        }
        SnapToDayEffect(horizontalScroll, dayWidthPx, enabled = scrollsHorizontally)

        val collapsible = layout.allDayRowCount > WeekMetrics.MAX_COLLAPSED_ALL_DAY_ROWS

        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.Bottom) {
                Box(Modifier.width(gutterWidth), contentAlignment = Alignment.BottomCenter) {
                    if (collapsible) {
                        Icon(
                            imageVector = if (allDayExpanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                            contentDescription = if (allDayExpanded) "Show fewer all-day events" else "Show all all-day events",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(bottom = 2.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .clickable { allDayExpanded = !allDayExpanded },
                        )
                    }
                }
                Box(Modifier.weight(1f).horizontalScroll(horizontalScroll, enabled = scrollsHorizontally)) {
                    Column(Modifier.width(gridWidth)) {
                        DayHeaderRow(layout.days, today, dayWidth)
                        AllDayArea(
                            layout = layout,
                            dayWidth = dayWidth,
                            today = today,
                            expanded = allDayExpanded,
                            notedEventIds = notedEventIds,
                            selectedEvent = selectedEvent,
                            onEventClick = onEventClick,
                            onToggleExpanded = { allDayExpanded = !allDayExpanded },
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(Modifier.weight(1f).verticalScroll(verticalScroll)) {
                TimeGutter(gutterWidth, timeFormat)
                Box(Modifier.weight(1f).horizontalScroll(horizontalScroll, enabled = scrollsHorizontally)) {
                    TimeGrid(
                        layout = layout,
                        dayWidth = dayWidth,
                        now = now,
                        zone = zone,
                        timeFormat = timeFormat,
                        notedEventIds = notedEventIds,
                        selectedEvent = selectedEvent,
                        onEventClick = onEventClick,
                        onBackgroundClick = onBackgroundClick,
                    )
                }
            }
        }
    }
}

/** After a horizontal scroll ends, settles on the nearest day boundary. */
@Composable
private fun SnapToDayEffect(scroll: ScrollState, dayWidthPx: Float, enabled: Boolean) {
    LaunchedEffect(scroll.isScrollInProgress, enabled, dayWidthPx) {
        if (!enabled || scroll.isScrollInProgress || dayWidthPx <= 0f) return@LaunchedEffect
        val target = ((scroll.value / dayWidthPx).roundToInt() * dayWidthPx).roundToInt().coerceIn(0, scroll.maxValue)
        if (target != scroll.value) scroll.animateScrollTo(target)
    }
}

@Composable
private fun DayHeaderRow(days: List<LocalDate>, today: LocalDate, dayWidth: Dp) {
    Row(Modifier.height(WeekMetrics.DayHeaderHeight)) {
        days.forEach { day ->
            val isToday = day == today
            Column(
                modifier = Modifier.width(dayWidth).padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = WeekdayNames.short(day.dayOfWeek),
                    fontSize = 11.sp,
                    color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(38.dp)
                        .background(if (isToday) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = day.day.toString(),
                        fontSize = 20.sp,
                        color = if (isToday) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun AllDayArea(
    layout: WeekLayout,
    dayWidth: Dp,
    today: LocalDate,
    expanded: Boolean,
    notedEventIds: Set<String>,
    selectedEvent: CalendarEvent?,
    onEventClick: (CalendarEvent) -> Unit,
    onToggleExpanded: () -> Unit,
) {
    val maxRows = WeekMetrics.MAX_COLLAPSED_ALL_DAY_ROWS
    val collapsed = layout.allDayRowCount > maxRows && !expanded
    val visibleRows = if (collapsed) maxRows else layout.allDayRowCount
    // When collapsed, the last visible row is reserved for the "+N more" labels.
    val visibleBars = if (collapsed) layout.allDay.filter { it.row < maxRows - 1 } else layout.allDay
    val rowHeight = WeekMetrics.AllDayRowHeight

    Box(Modifier.fillMaxWidth().height(rowHeight * visibleRows + 4.dp)) {
        visibleBars.forEach { bar ->
            key(bar.event.calendarId, bar.event.id) {
                val time = bar.event.time
                AllDayEventBar(
                    bar = bar,
                    hasNote = bar.event.id in notedEventIds,
                    isPast = time is EventTime.AllDay && time.endExclusive <= today,
                    isSelected = bar.event.sameOccurrenceAs(selectedEvent),
                    onClick = { onEventClick(bar.event) },
                    modifier = Modifier
                        .offset(x = dayWidth * bar.firstColumn + 1.dp, y = rowHeight * bar.row)
                        .size(
                            width = dayWidth * (bar.lastColumn - bar.firstColumn + 1) - WeekMetrics.EventGap - 1.dp,
                            height = rowHeight - WeekMetrics.EventGap,
                        ),
                )
            }
        }
        if (collapsed) {
            layout.days.indices.forEach { column ->
                val hidden = layout.allDay.count { it.row >= maxRows - 1 && column in it.firstColumn..it.lastColumn }
                if (hidden > 0) {
                    Text(
                        text = "+$hidden more",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier
                            .offset(x = dayWidth * column, y = rowHeight * (maxRows - 1))
                            .size(width = dayWidth, height = rowHeight)
                            .clickable(onClick = onToggleExpanded)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TimeGutter(width: Dp, timeFormat: TimeFormat) {
    Box(Modifier.width(width).height(WeekMetrics.HourHeight * HOURS_PER_DAY)) {
        for (hour in 1 until HOURS_PER_DAY) {
            Text(
                text = formatHourLabel(hour, timeFormat),
                fontSize = 10.sp,
                lineHeight = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier
                    .offset(y = WeekMetrics.HourHeight * hour - 6.dp)
                    .fillMaxWidth()
                    .padding(end = 8.dp),
            )
        }
    }
}

@Composable
private fun TimeGrid(
    layout: WeekLayout,
    dayWidth: Dp,
    now: Instant,
    zone: TimeZone,
    timeFormat: TimeFormat,
    notedEventIds: Set<String>,
    selectedEvent: CalendarEvent?,
    onEventClick: (CalendarEvent) -> Unit,
    onBackgroundClick: () -> Unit,
) {
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val hourHeight = WeekMetrics.HourHeight
    val nowLocal = now.toLocalDateTime(zone)
    val todayIndex = layout.days.indexOf(nowLocal.date)
    val dayCount = layout.days.size

    Box(
        Modifier
            .width(dayWidth * dayCount)
            .height(hourHeight * HOURS_PER_DAY)
            .drawBehind {
                val hourPx = hourHeight.toPx()
                val dayPx = dayWidth.toPx()
                for (hour in 1 until HOURS_PER_DAY) {
                    drawLine(lineColor, Offset(0f, hourPx * hour), Offset(size.width, hourPx * hour), strokeWidth = 1f)
                }
                for (day in 0 until dayCount) {
                    drawLine(lineColor, Offset(dayPx * day, 0f), Offset(dayPx * day, size.height), strokeWidth = 1f)
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onBackgroundClick,
            ),
    ) {
        layout.days.forEachIndexed { dayIndex, day ->
            layout.timed[day].orEmpty().forEach { positioned ->
                val segment = positioned.segment
                val event = segment.event
                key(day, event.calendarId, event.id) {
                    val laneWidth = (dayWidth - WeekMetrics.DayRightMargin) / positioned.laneCount
                    val width = laneWidth * positioned.laneSpan - WeekMetrics.EventGap
                    val durationMinutes = segment.endMinute - segment.startMinute
                    val height = hourHeight * (durationMinutes / 60f) - 1.dp
                    val time = event.time as EventTime.Timed
                    val start = time.start.toLocalDateTime(zone).time
                    val singleLine = durationMinutes < WeekMetrics.SINGLE_LINE_BELOW_MINUTES
                    TimedEventBlock(
                        event = event,
                        timeLabel = if (singleLine) {
                            formatTime(start, timeFormat)
                        } else {
                            formatTimeRange(start, time.end.toLocalDateTime(zone).time, timeFormat)
                        },
                        singleLine = singleLine,
                        hasNote = event.id in notedEventIds,
                        showNoteIcon = height >= 18.dp && width >= 44.dp,
                        isPast = time.end <= now,
                        isSelected = event.sameOccurrenceAs(selectedEvent),
                        onClick = { onEventClick(event) },
                        modifier = Modifier
                            .offset(
                                x = dayWidth * dayIndex + laneWidth * positioned.lane + 1.dp,
                                y = hourHeight * (segment.startMinute / 60f),
                            )
                            .size(width = width, height = height),
                    )
                }
            }
        }
        if (todayIndex >= 0) {
            val y = hourHeight * ((nowLocal.hour * 60 + nowLocal.minute) / 60f)
            Box(
                Modifier
                    .offset(x = dayWidth * todayIndex, y = y - 1.dp)
                    .size(width = dayWidth, height = 2.dp)
                    .background(NowIndicatorColor),
            )
            Box(
                Modifier
                    .offset(x = dayWidth * todayIndex - 5.dp, y = y - 5.dp)
                    .size(10.dp)
                    .background(NowIndicatorColor, CircleShape),
            )
        }
    }
}
