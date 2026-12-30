package io.github.vooft.calencue.ui

import io.github.vooft.calencue.auth.AccountStatus
import io.github.vooft.calencue.auth.AccountsState
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.notes.NotesProblem
import io.github.vooft.calencue.refresh.LoadState
import io.github.vooft.calencue.state.WeekUiState
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.ui.week.layoutWeek
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

class BannerTest : FunSpec({
    val week = Week(LocalDate(2026, 12, 28))
    val loaded = WeekUiState(week, layoutWeek(week, emptyList(), TimeZone.UTC), hasData = true)
    val accounts = AccountsState(listOf(TestAccount), TestAccount.id)

    fun banner(
        state: WeekUiState = loaded,
        accountsState: AccountsState = accounts,
        notesLoadFailed: Boolean = false,
        sheetRecreated: Boolean = false,
        signInError: String? = null,
    ) = chooseBanner(state, accountsState, notesLoadFailed, sheetRecreated, signInError)

    test("nothing to report") {
        banner() shouldBe null
        banner(loaded.copy(loadState = LoadState.Refreshing)) shouldBe null
    }

    test("each problem has its message and action") {
        banner(loaded.copy(loadState = LoadState.Offline))?.action shouldBe BannerAction.RETRY
        banner(loaded.copy(loadState = LoadState.Error("Boom"))) shouldBe BannerModel("Boom", BannerAction.RETRY, isError = true)
        banner(loaded.copy(loadState = LoadState.NeedsSignIn))?.action shouldBe BannerAction.SIGN_IN_AGAIN
        banner(accountsState = accounts.copy(status = mapOf(TestAccount.id to AccountStatus.NEEDS_SIGN_IN)))?.action shouldBe
            BannerAction.SIGN_IN_AGAIN
        banner(loaded.copy(failedCalendarNames = listOf("Team", "Holidays"))) shouldBe
            BannerModel("Could not refresh: Team, Holidays.", BannerAction.RETRY)
        banner(notesLoadFailed = true)?.action shouldBe BannerAction.RETRY
        banner(sheetRecreated = true)?.action shouldBe BannerAction.DISMISS_SHEET_RECREATED
        banner(signInError = "No permission") shouldBe BannerModel("No permission", BannerAction.DISMISS_SIGN_IN_ERROR, isError = true)
    }

    test("the notes sheet can be opened from the banner only when its address is known") {
        val broken = loaded.copy(notesProblem = NotesProblem.UNRECOGNISED_LAYOUT)
        banner(broken)?.action shouldBe null
        banner(broken.copy(notesSheetUrl = "https://docs.google.com/spreadsheets/d/s"))?.action shouldBe BannerAction.OPEN_NOTES_SHEET
    }

    test("the most blocking problem wins") {
        val everything = loaded.copy(
            loadState = LoadState.Offline,
            failedCalendarNames = listOf("Team"),
            notesProblem = NotesProblem.UNRECOGNISED_LAYOUT,
        )
        banner(everything, notesLoadFailed = true, sheetRecreated = true)?.message shouldBe "You are offline. Showing what was loaded earlier."
        banner(everything.copy(loadState = LoadState.Idle), notesLoadFailed = true)?.message shouldBe
            "The notes spreadsheet has an unexpected layout, so notes are turned off."
        banner(everything, signInError = "No permission")?.message shouldBe "No permission"
    }

    test("a week without any data explains load failures in the grid, not in a banner") {
        val empty = loaded.copy(hasData = false)
        banner(empty.copy(loadState = LoadState.Offline)) shouldBe null
        banner(empty.copy(loadState = LoadState.Error("Boom"))) shouldBe null
        banner(empty.copy(loadState = LoadState.NeedsSignIn)) shouldBe null
        banner(empty.copy(loadState = LoadState.Loading), notesLoadFailed = true)?.action shouldBe BannerAction.RETRY
    }
})
