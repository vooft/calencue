package io.github.vooft.calencue.ui.week

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.ResponseStatus
import io.github.vooft.calencue.domain.prefersDarkText
import io.github.vooft.calencue.ui.icons.AppIcons

private val EventTextStyle = TextStyle(fontSize = 12.sp, lineHeight = 14.sp)
private const val PAST_EVENT_ALPHA = 0.6f
private val DarkEventText = Color(0xFF202124)

/** Colours of an event block, derived from the event colour and the user's response. */
internal data class EventPalette(val fill: Color, val border: Color?, val content: Color)

@Composable
internal fun eventPalette(event: CalendarEvent): EventPalette {
    val base = Color(event.color)
    return if (event.response == ResponseStatus.ACCEPTED) {
        EventPalette(fill = base, border = null, content = if (prefersDarkText(event.color)) DarkEventText else Color.White)
    } else {
        // Tentative and unanswered invitations are outlined with a light fill.
        EventPalette(fill = base.copy(alpha = 0.14f), border = base, content = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * The shared frame of timed blocks and all-day bars: fill, outline, selection ring, past dimming and click handling.
 */
@Composable
internal fun EventFrame(
    event: CalendarEvent,
    isPast: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (EventPalette) -> Unit,
) {
    val palette = eventPalette(event)
    val shape = RoundedCornerShape(WeekMetrics.EventCornerRadius)
    val surface = MaterialTheme.colorScheme.surface
    var frame = modifier
        .alpha(if (isPast && !isSelected) PAST_EVENT_ALPHA else 1f)
        .clip(shape)
        // An opaque base keeps grid lines from showing through translucent fills.
        .background(surface)
        .background(palette.fill)
    if (palette.border != null) frame = frame.border(1.dp, palette.border, shape)
    if (isSelected) frame = frame.border(2.dp, MaterialTheme.colorScheme.onSurface, shape)
    Box(frame.clickable(onClick = onClick)) {
        content(palette)
    }
}

/** A timed event in a day column. */
@Composable
internal fun TimedEventBlock(
    event: CalendarEvent,
    timeLabel: String,
    singleLine: Boolean,
    hasNote: Boolean,
    showNoteIcon: Boolean,
    isPast: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EventFrame(event, isPast, isSelected, onClick, modifier) { palette ->
        val cornerMark = hasNote && !showNoteIcon
        Box(
            Modifier.fillMaxSize().then(if (cornerMark) Modifier.noteCorner(palette.content) else Modifier),
        ) {
            if (singleLine) {
                Text(
                    text = "${event.title}, $timeLabel",
                    style = EventTextStyle,
                    fontWeight = FontWeight.Medium,
                    color = palette.content,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    softWrap = false,
                    modifier = Modifier.padding(start = 5.dp, end = if (hasNote) 16.dp else 3.dp),
                )
            } else {
                Column(Modifier.padding(start = 5.dp, top = 2.dp, end = if (hasNote) 16.dp else 3.dp)) {
                    Text(
                        text = event.title,
                        style = EventTextStyle,
                        fontWeight = FontWeight.Medium,
                        color = palette.content,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = timeLabel,
                        style = EventTextStyle,
                        color = palette.content,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        softWrap = false,
                    )
                }
            }
            if (hasNote && showNoteIcon) {
                NoteIcon(palette.content, Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp))
            }
        }
    }
}

/** A bar in the all-day area. */
@Composable
internal fun AllDayEventBar(
    bar: AllDayBar,
    hasNote: Boolean,
    isPast: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EventFrame(bar.event, isPast, isSelected, onClick, modifier) { palette ->
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = (if (bar.continuesBefore) "‹ " else "") + bar.event.title,
                style = EventTextStyle,
                fontWeight = FontWeight.Medium,
                color = palette.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (hasNote) NoteIcon(palette.content)
            if (bar.continuesAfter) Text(" ›", style = EventTextStyle, color = palette.content)
        }
    }
}

@Composable
private fun NoteIcon(tint: Color, modifier: Modifier = Modifier) {
    Icon(AppIcons.Note, contentDescription = "Has a note", tint = tint, modifier = modifier.size(NOTE_ICON_SIZE))
}

internal val NOTE_ICON_SIZE: Dp = 12.dp

/** Marks the top-right corner of blocks that are too small for the note icon. */
private fun Modifier.noteCorner(color: Color): Modifier = drawWithContent {
    drawContent()
    val side = 7.dp.toPx()
    val path = Path().apply {
        moveTo(size.width - side, 0f)
        lineTo(size.width, 0f)
        lineTo(size.width, side)
        close()
    }
    drawPath(path, color)
}
