package io.github.vooft.calencue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.auth.AccountStatus
import io.github.vooft.calencue.auth.AccountsState
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.domain.CalendarGroup
import io.github.vooft.calencue.domain.CalendarInfo
import io.github.vooft.calencue.domain.prefersDarkText
import io.github.vooft.calencue.state.SignInUiState
import io.github.vooft.calencue.ui.icons.AppIcons

/** A circle with the account's initial; profile pictures are not downloaded. */
@Composable
fun AccountAvatar(account: Account?, size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val label = (account?.displayName?.takeIf { it.isNotBlank() } ?: account?.email).orEmpty().trim().take(1).uppercase()
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Text(label.ifEmpty { "?" }, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
    }
}

/** Accounts, calendars and the links to the notes spreadsheet and the settings. */
@Composable
fun DrawerContent(
    accounts: AccountsState,
    signIn: SignInUiState,
    calendars: List<CalendarInfo>,
    visibleCalendarIds: Set<String>,
    notesSheetAvailable: Boolean,
    onSwitchAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onCancelSignIn: () -> Unit,
    onReauthorise: (String) -> Unit,
    onSignOut: (String) -> Unit,
    onCalendarToggle: (calendarId: String, visible: Boolean) -> Unit,
    onOpenNotesSheet: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxHeight()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            SectionTitle("Accounts")
            accounts.accounts.forEach { account ->
                AccountRow(
                    account = account,
                    isActive = account.id == accounts.activeAccountId,
                    needsSignIn = accounts.statusOf(account.id) == AccountStatus.NEEDS_SIGN_IN,
                    onClick = { onSwitchAccount(account.id) },
                    onReauthorise = { onReauthorise(account.id) },
                    onSignOut = { onSignOut(account.id) },
                )
            }
            if (signIn.inProgress) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 22.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Waiting for Google…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 18.dp))
                    TextButton(onClick = onCancelSignIn) { Text("Cancel") }
                }
            } else {
                ActionRow(AppIcons.Add, "Add account", onClick = onAddAccount)
            }

            Divider()
            CalendarGroup.entries.forEach { group ->
                val inGroup = calendars.filter { it.group == group }
                if (inGroup.isNotEmpty()) {
                    SectionTitle(if (group == CalendarGroup.MINE) "My calendars" else "Other calendars")
                    inGroup.forEach { calendar ->
                        CalendarRow(calendar, checked = calendar.id in visibleCalendarIds, onToggle = { onCalendarToggle(calendar.id, it) })
                    }
                }
            }

            Divider()
            ActionRow(AppIcons.OpenInNew, "Open notes spreadsheet", onClick = onOpenNotesSheet, enabled = notesSheetAvailable)
            ActionRow(AppIcons.Settings, "Settings", onClick = onOpenSettings)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
    )
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun AccountRow(
    account: Account,
    isActive: Boolean,
    needsSignIn: Boolean,
    onClick: () -> Unit,
    onReauthorise: () -> Unit,
    onSignOut: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (isActive) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f) else Color.Transparent)
            .clickable(enabled = !isActive, onClick = onClick)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = if (isActive) 0.dp else 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AccountAvatar(account)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                account.displayName?.takeIf { it.isNotBlank() }?.let { name ->
                    Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    account.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                needsSignIn -> Icon(
                    AppIcons.Warning,
                    contentDescription = "Needs sign-in",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 8.dp).size(20.dp),
                )
                isActive -> Icon(
                    AppIcons.Check,
                    contentDescription = "Active account",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp).size(20.dp),
                )
            }
        }
        if (isActive) {
            Row(Modifier.padding(start = 36.dp)) {
                if (needsSignIn) TextButton(onClick = onReauthorise) { Text("Sign in again", maxLines = 1, softWrap = false) }
                TextButton(onClick = onSignOut) { Text("Sign out", maxLines = 1, softWrap = false) }
            }
        }
    }
}

@Composable
private fun CalendarRow(calendar: CalendarInfo, checked: Boolean, onToggle: (Boolean) -> Unit) {
    val color = Color(calendar.color)
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp).clickable { onToggle(!checked) }.padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onToggle,
            colors = CheckboxDefaults.colors(
                checkedColor = color,
                uncheckedColor = color,
                checkmarkColor = if (prefersDarkText(calendar.color)) Color.Black else Color.White,
            ),
        )
        Text(calendar.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    val tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = tint)
    }
}
