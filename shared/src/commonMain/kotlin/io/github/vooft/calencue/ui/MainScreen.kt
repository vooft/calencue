package io.github.vooft.calencue.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.vooft.calencue.refresh.LoadState
import io.github.vooft.calencue.reminders.ReminderScheduler
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.state.AccountsViewModel
import io.github.vooft.calencue.state.EventPanelViewModel
import io.github.vooft.calencue.state.NoteTemplateViewModel
import io.github.vooft.calencue.state.WeekUiState
import io.github.vooft.calencue.state.WeekViewModel
import io.github.vooft.calencue.ui.week.WeekView
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.TimeZone

private val MediumBreakpoint = 600.dp
private val ExpandedBreakpoint = 840.dp
private val DrawerWidth = 288.dp
private val PanelWidth = 380.dp

/** The most the event panel takes once it is made wider, and the share of the window it then may take. */
private val WidePanelWidth = 760.dp
private const val WIDE_PANEL_SHARE = 0.6f
private const val DRAWER_MAX_SHARE = 0.85f

/** Roughly what the event panel shows around the note field, which gets the rest of the window's height. */
private val PanelHeightAroundEditor = 440.dp

/** The drawer sits beside the week view only while the week view keeps at least this width. */
private val MinWeekWidthBesideDrawer = 600.dp
private val NowTick = 30.seconds
private const val SCRIM_ALPHA = 0.32f

/**
 * The signed-in app: top bar, banner, drawer, week view and event panel, arranged for the available width.
 *
 * From 840 dp the panel sits beside the week view, and so does the drawer while the week keeps enough room;
 * from 600 dp the drawer overlays the week and the panel rises from the bottom; below that the panel takes the
 * whole screen.
 */
@Composable
fun MainScreen(
    weekViewModel: WeekViewModel,
    panelViewModel: EventPanelViewModel,
    accountsViewModel: AccountsViewModel,
    templateViewModel: NoteTemplateViewModel,
    settings: AppSettings,
    reminders: ReminderScheduler,
    notesLoadFailed: StateFlow<Boolean>,
    clock: Clock,
    zone: TimeZone,
    modifier: Modifier = Modifier,
    initialDrawerOpen: Boolean? = null,
    initialPanelWide: Boolean = false,
) {
    val week by weekViewModel.state.collectAsState()
    val panel by panelViewModel.state.collectAsState()
    val confirmDiscard by panelViewModel.confirmDiscard.collectAsState()
    val sheetRecreated by panelViewModel.sheetRecreated.collectAsState()
    val accounts by accountsViewModel.accountsState.collectAsState()
    val signIn by accountsViewModel.signIn.collectAsState()
    val notesFailed by notesLoadFailed.collectAsState()
    val noteEditorMode by settings.noteEditorMode.collectAsState()
    var panelWide by rememberSaveable { mutableStateOf(initialPanelWide) }
    val now by produceState(clock.now(), clock) {
        while (true) {
            delay(NowTick)
            value = clock.now()
        }
    }

    val uriHandler = LocalUriHandler.current
    val openUrl: (String) -> Unit = { url ->
        try {
            uriHandler.openUri(url)
        } catch (_: IllegalArgumentException) {
            // No application can open the link; there is nothing useful to do about it here.
        }
    }
    val openNotesSheet: () -> Unit = { week.notesSheetUrl?.let(openUrl) }

    // null: follow the width class (open beside the week view when there is room, closed otherwise).
    var drawerChoice by rememberSaveable { mutableStateOf(initialDrawerOpen) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var editorFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    var overlayDrawerOpen by remember { mutableStateOf(false) }

    val onBannerAction: (BannerAction) -> Unit = { action ->
        when (action) {
            BannerAction.SIGN_IN_AGAIN -> accounts.activeAccountId?.let(accountsViewModel::reauthorise)
            BannerAction.RETRY -> weekViewModel.refresh()
            BannerAction.OPEN_NOTES_SHEET -> openNotesSheet()
            BannerAction.DISMISS_SHEET_RECREATED -> panelViewModel.dismissSheetRecreated()
            BannerAction.DISMISS_SIGN_IN_ERROR -> accountsViewModel.dismissError()
        }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                val plainKeyDown = event.type == KeyEventType.KeyDown && !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed
                val typing = editorFocused && panel != null
                val shortcutsOff = typing || settingsOpen || confirmDiscard
                if (!plainKeyDown || shortcutsOff) return@onKeyEvent false
                when (event.key) {
                    Key.T -> panelViewModel.guard(weekViewModel::showToday)
                    Key.DirectionLeft -> panelViewModel.guard(weekViewModel::showPrevious)
                    Key.DirectionRight -> panelViewModel.guard(weekViewModel::showNext)
                    Key.R -> weekViewModel.refresh()
                    Key.Escape -> panelViewModel.close()
                    else -> return@onKeyEvent false
                }
                true
            },
    ) {
        val expanded = maxWidth >= ExpandedBreakpoint
        val compact = maxWidth < MediumBreakpoint
        val panelWidth = if (panelWide) maxOf(PanelWidth, minOf(WidePanelWidth, maxWidth * WIDE_PANEL_SHARE)) else PanelWidth
        val panelWidthBeside = if (expanded && panel != null) panelWidth else 0.dp
        val drawerDocked = expanded && maxWidth - panelWidthBeside - DrawerWidth >= MinWeekWidthBesideDrawer
        val drawerOpen = drawerChoice ?: drawerDocked
        val closeDrawerIfOverlay = { if (!drawerDocked) drawerChoice = false }
        SideEffect { overlayDrawerOpen = drawerOpen && !drawerDocked }

        // A drawer opened beside the week must not turn into an overlay when the panel takes its room.
        var wasDocked by remember { mutableStateOf(drawerDocked) }
        LaunchedEffect(drawerDocked) {
            if (wasDocked && !drawerDocked && drawerChoice == true) drawerChoice = null
            wasDocked = drawerDocked
        }

        val drawer: @Composable (Modifier) -> Unit = { drawerModifier ->
            DrawerContent(
                accounts = accounts,
                signIn = signIn,
                calendars = week.calendars,
                visibleCalendarIds = week.visibleCalendarIds,
                notesSheetAvailable = week.notesSheetUrl != null,
                onSwitchAccount = { id ->
                    panelViewModel.guard {
                        accountsViewModel.switchTo(id)
                        closeDrawerIfOverlay()
                    }
                },
                onAddAccount = { panelViewModel.guard(accountsViewModel::addAccount) },
                onCancelSignIn = accountsViewModel::cancelSignIn,
                onReauthorise = accountsViewModel::reauthorise,
                onSignOut = { id -> panelViewModel.guard { accountsViewModel.signOut(id) } },
                onCalendarToggle = weekViewModel::setCalendarVisible,
                onOpenNotesSheet = openNotesSheet,
                onOpenSettings = {
                    settingsOpen = true
                    closeDrawerIfOverlay()
                },
                modifier = drawerModifier,
            )
        }

        val eventPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            panel?.let { panelState ->
                EventPanel(
                    state = panelState,
                    calendarName = week.calendars.firstOrNull { it.id == panelState.event.calendarId }?.name,
                    zone = zone,
                    timeFormat = week.timeFormat,
                    editorMode = noteEditorMode,
                    onEditorModeChange = settings::setNoteEditorMode,
                    onDraftChange = panelViewModel::updateDraft,
                    onSave = panelViewModel::save,
                    onDelete = panelViewModel::delete,
                    onClose = panelViewModel::close,
                    onOpenUrl = openUrl,
                    onEditorFocusChange = { editorFocused = it },
                    modifier = panelModifier,
                    editorMaxHeight = if (expanded) maxOf(DefaultEditorMaxHeight, maxHeight - PanelHeightAroundEditor) else DefaultEditorMaxHeight,
                    isWide = panelWide,
                    onToggleWide = if (expanded) ({ panelWide = !panelWide }) else null,
                )
            }
        }

        Column(Modifier.fillMaxSize()) {
            TopBar(
                title = week.title,
                isLoading = week.isLoading,
                onMenu = { drawerChoice = !drawerOpen },
                onToday = { panelViewModel.guard(weekViewModel::showToday) },
                onPrevious = { panelViewModel.guard(weekViewModel::showPrevious) },
                onNext = { panelViewModel.guard(weekViewModel::showNext) },
                onRefresh = weekViewModel::refresh,
                account = {
                    IconButton(onClick = { drawerChoice = true }) { AccountAvatar(accounts.activeAccount, size = 30.dp) }
                },
            )
            chooseBanner(week, accounts, notesFailed, sheetRecreated, signIn.error)?.let { Banner(it, onBannerAction) }

            Row(Modifier.fillMaxWidth().weight(1f)) {
                if (drawerDocked && drawerOpen) {
                    drawer(Modifier.width(DrawerWidth))
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    WeekView(
                        layout = week.layout,
                        now = now,
                        zone = zone,
                        timeFormat = week.timeFormat,
                        notedEventIds = week.notedEventIds,
                        selectedEvent = panel?.event,
                        onEventClick = panelViewModel::select,
                        onBackgroundClick = panelViewModel::close,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!week.hasData) {
                        EmptyWeekMessage(week, onRetry = weekViewModel::refresh, onSignIn = { onBannerAction(BannerAction.SIGN_IN_AGAIN) })
                    }
                }
                if (expanded && panel != null) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    eventPanel(Modifier.width(panelWidth).fillMaxHeight())
                }
            }
        }

        if (!expanded && panel != null) {
            if (compact) {
                eventPanel(Modifier.fillMaxSize())
            } else {
                Scrim(onClick = panelViewModel::close)
                eventPanel(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.75f)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)),
                )
            }
        }

        if (!drawerDocked && drawerOpen) {
            Scrim(onClick = { drawerChoice = false })
            drawer(Modifier.width(minOf(DrawerWidth, maxWidth * DRAWER_MAX_SHARE)).align(Alignment.TopStart))
        }
    }

    // Key shortcuts need focus on the screen itself, also after the note editor that held it has gone.
    LaunchedEffect(panel == null) {
        if (panel == null) {
            editorFocused = false
            focusRequester.requestFocus()
        }
    }

    // Dialogs handle back themselves; behind them an overlay drawer closes first, then the event panel.
    BackAction(enabled = panel != null && !overlayDrawerOpen, onBack = panelViewModel::close)
    BackAction(enabled = overlayDrawerOpen) { drawerChoice = false }

    if (settingsOpen) SettingsDialog(settings, reminders, templateViewModel, onDismiss = { settingsOpen = false })

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = panelViewModel::keepEditing,
            title = { Text("Discard changes?") },
            text = { Text("The note has changes that are not saved.") },
            confirmButton = { TextButton(onClick = panelViewModel::discardChanges) { Text("Discard") } },
            dismissButton = { TextButton(onClick = panelViewModel::keepEditing) { Text("Keep editing") } },
        )
    }
}

/** Runs [onBack] on the system back gesture or button while [enabled]. */
@Composable
private fun BackAction(enabled: Boolean, onBack: () -> Unit) {
    // There is no dispatcher when the screen is rendered off-screen, as the screenshot tests do.
    if (LocalNavigationEventDispatcherOwner.current == null) return
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = enabled,
        onBackCompleted = onBack,
    )
}

/** Dims the content under an overlay; a click anywhere on it dismisses the overlay. */
@Composable
private fun Scrim(onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = SCRIM_ALPHA))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
    )
}

/** Explains an empty grid when the week could not be loaded at all. */
@Composable
private fun EmptyWeekMessage(week: WeekUiState, onRetry: () -> Unit, onSignIn: () -> Unit) {
    val (message, action, onAction) = when (val loadState = week.loadState) {
        LoadState.Offline -> Triple("You are offline, and this week has not been loaded yet.", "Retry", onRetry)
        is LoadState.Error -> Triple(loadState.message, "Retry", onRetry)
        LoadState.NeedsSignIn -> Triple("Sign in again to see your calendar.", "Sign in again", onSignIn)
        else -> return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.widthIn(max = 360.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Button(onClick = onAction) { Text(action) }
            }
        }
    }
}
