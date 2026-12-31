package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.ui.icons.AppIcons

/**
 * Menu, today, previous/next, the week title, refresh and the account avatar, with a thin progress bar underneath.
 */
@Composable
fun TopBar(
    title: String,
    isLoading: Boolean,
    onMenu: () -> Unit,
    onToday: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    account: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 600.dp
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onMenu) { Icon(AppIcons.Menu, contentDescription = "Calendars and accounts") }
                if (compact) {
                    TextButton(onClick = onToday, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Today") }
                } else {
                    OutlinedButton(onClick = onToday, modifier = Modifier.padding(horizontal = 4.dp)) { Text("Today") }
                }
                IconButton(onClick = onPrevious) { Icon(AppIcons.ChevronLeft, contentDescription = "Previous week") }
                IconButton(onClick = onNext) { Icon(AppIcons.ChevronRight, contentDescription = "Next week") }
                Text(
                    text = title,
                    style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = if (compact) 2.dp else 8.dp),
                )
                IconButton(onClick = onRefresh) { Icon(AppIcons.Refresh, contentDescription = "Refresh") }
                account()
                Spacer(Modifier.width(4.dp))
            }
            Box(Modifier.fillMaxWidth().height(2.dp)) {
                if (isLoading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            }
        }
    }
}
