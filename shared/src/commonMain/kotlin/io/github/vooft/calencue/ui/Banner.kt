package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.auth.AccountStatus
import io.github.vooft.calencue.auth.AccountsState
import io.github.vooft.calencue.notes.NotesProblem
import io.github.vooft.calencue.refresh.LoadState
import io.github.vooft.calencue.state.WeekUiState
import io.github.vooft.calencue.ui.icons.AppIcons

/** What a banner's button does. */
enum class BannerAction(val label: String) {
    SIGN_IN_AGAIN("Sign in again"),
    RETRY("Retry"),
    OPEN_NOTES_SHEET("Open spreadsheet"),
    DISMISS_SHEET_RECREATED("Dismiss"),
    DISMISS_SIGN_IN_ERROR("Dismiss"),
}

data class BannerModel(val message: String, val action: BannerAction?, val isError: Boolean = false)

/**
 * The single most important thing to tell the user above the week view, or `null`.
 * Earlier branches win: a problem that blocks everything hides the ones it causes.
 * While the week has no data at all, a load failure is explained in the middle of the grid instead.
 */
fun chooseBanner(
    week: WeekUiState,
    accounts: AccountsState,
    notesLoadFailed: Boolean,
    sheetRecreated: Boolean,
    signInError: String?,
): BannerModel? {
    val loadState = week.loadState
    return when {
        signInError != null -> BannerModel(signInError, BannerAction.DISMISS_SIGN_IN_ERROR, isError = true)
        !week.hasData && loadState.isFailure -> null
        signInExpired(week, accounts) -> BannerModel("Your Google sign-in has expired.", BannerAction.SIGN_IN_AGAIN, isError = true)
        loadState == LoadState.Offline ->
            BannerModel("You are offline. Showing what was loaded earlier.", BannerAction.RETRY, isError = true)
        loadState is LoadState.Error -> BannerModel(loadState.message, BannerAction.RETRY, isError = true)
        week.notesProblem == NotesProblem.UNRECOGNISED_LAYOUT -> BannerModel(
            "The notes spreadsheet has an unexpected layout, so notes are turned off.",
            BannerAction.OPEN_NOTES_SHEET.takeIf { week.notesSheetUrl != null },
        )
        week.failedCalendarNames.isNotEmpty() ->
            BannerModel("Could not refresh: ${week.failedCalendarNames.joinToString(", ")}.", BannerAction.RETRY)
        notesLoadFailed -> BannerModel("Notes could not be loaded, so note marks may be missing.", BannerAction.RETRY)
        sheetRecreated -> BannerModel(
            "The notes spreadsheet was missing, so a new one was created. Notes from the old one are not shown.",
            BannerAction.DISMISS_SHEET_RECREATED,
        )
        else -> null
    }
}

private val LoadState.isFailure: Boolean
    get() = this == LoadState.Offline || this is LoadState.Error || this == LoadState.NeedsSignIn

private fun signInExpired(week: WeekUiState, accounts: AccountsState): Boolean =
    week.loadState == LoadState.NeedsSignIn || accounts.activeAccountId?.let(accounts::statusOf) == AccountStatus.NEEDS_SIGN_IN

@Composable
fun Banner(model: BannerModel, onAction: (BannerAction) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (model.isError) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (model.isError) colors.onErrorContainer else colors.onSecondaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (model.isError) {
                Icon(AppIcons.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(model.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            model.action?.let { action ->
                TextButton(onClick = { onAction(action) }) { Text(action.label) }
            }
        }
    }
}
