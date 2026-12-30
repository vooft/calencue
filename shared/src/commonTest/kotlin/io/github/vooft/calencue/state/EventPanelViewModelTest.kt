package io.github.vooft.calencue.state

import io.github.vooft.calencue.domain.Note
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NoteRowCodec
import io.github.vooft.calencue.notes.NotesState
import io.github.vooft.calencue.testing.OtherAccount
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.testing.timedEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class EventPanelViewModelTest : FunSpec({
    val standup = timedEvent("m1", "2026-12-29T10:00:00Z", "2026-12-29T10:30:00Z", calendarId = "main", title = "Standup")
    val review = timedEvent("m2", "2026-12-29T13:00:00Z", "2026-12-29T14:00:00Z", calendarId = "main", title = "Review")

    suspend fun StateFixture.signedInWithNote(text: String = "existing") {
        drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER, listOf("", "", text, "", "m1", "main"))
        signIn()
        notes.load(TestAccount.id)
        run()
    }

    fun StateFixture.panelState() = checkNotNull(panel.state.value)

    fun StateFixture.storedNotes() = (notes.state(TestAccount.id).value as NotesState.Loaded).notes.mapValues { it.value.text }

    test("opening an event shows its note; an event without one starts empty") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panelState().event shouldBe standup
            panelState().savedText shouldBe "existing"
            panelState().draft shouldBe "existing"
            panelState().canSave shouldBe false
            panelState().canDelete shouldBe true

            panel.select(review)
            run()
            panelState().draft shouldBe ""
            panelState().canDelete shouldBe false
        }
    }

    test("Save is enabled only while the draft differs from the stored note") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panel.updateDraft("existing!")
            panelState().isDirty shouldBe true
            panelState().canSave shouldBe true
            panel.updateDraft("existing")
            panelState().canSave shouldBe false
        }
    }

    test("saving stores the note and marks the event") {
        stateFixture {
            signedInWithNote()
            panel.select(review)
            run()
            panel.updateDraft("Bring the numbers")
            panel.save()
            panelState().saveState shouldBe SaveState.Saving
            run()

            panelState().saveState shouldBe SaveState.Saved
            panelState().savedText shouldBe "Bring the numbers"
            panelState().isDirty shouldBe false
            storedNotes() shouldBe mapOf("m1" to "existing", "m2" to "Bring the numbers")
            weekViewModel.state.value.notedEventIds shouldBe setOf("m1", "m2")
            sheets.rows("s").last()[1] shouldBe "Review"
        }
    }

    test("a failed save keeps the draft and explains; retrying succeeds") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panel.updateDraft("changed")
            sheets.failure = GoogleApiException.Offline(null)
            panel.save()
            run()

            panelState().saveState shouldBe SaveState.Failed("You appear to be offline. The note was not saved.")
            panelState().draft shouldBe "changed"
            panelState().savedText shouldBe "existing"
            panelState().canSave shouldBe true

            sheets.failure = null
            panel.save()
            run()
            panelState().saveState shouldBe SaveState.Saved
            storedNotes() shouldBe mapOf("m1" to "changed")
        }
    }

    test("deleting clears the stored note and the mark, whatever the draft says") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panel.updateDraft("half-typed replacement")
            panel.delete()
            run()

            panelState().savedText shouldBe ""
            panelState().canDelete shouldBe false
            storedNotes() shouldBe emptyMap()
            weekViewModel.state.value.notedEventIds shouldBe emptySet()
            sheets.rows("s")[1][2] shouldBe ""
        }
    }

    test("saving blank text clears the note") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panel.updateDraft("   ")
            panel.save()
            run()
            panelState().savedText shouldBe ""
            panelState().draft shouldBe ""
            storedNotes() shouldBe emptyMap()
        }
    }

    test("text typed while a save is running is kept as a new draft") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panel.updateDraft("first")
            panel.save()
            panel.updateDraft("first and more")
            run()
            panelState().savedText shouldBe "first"
            panelState().draft shouldBe "first and more"
            panelState().isDirty shouldBe true
        }
    }

    test("closing or selecting another event with changes asks first") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panel.updateDraft("changed")

            panel.select(review)
            panel.confirmDiscard.value shouldBe true
            panelState().event shouldBe standup
            panel.keepEditing()
            panel.confirmDiscard.value shouldBe false
            panelState().draft shouldBe "changed"

            panel.select(review)
            panel.discardChanges()
            run()
            panel.confirmDiscard.value shouldBe false
            panelState().event shouldBe review
            storedNotes() shouldBe mapOf("m1" to "existing")

            panel.updateDraft("another")
            panel.close()
            panel.confirmDiscard.value shouldBe true
            panel.discardChanges()
            panel.state.value shouldBe null
        }
    }

    test("guarded actions run at once without changes and after Discard with them") {
        stateFixture {
            signedInWithNote()
            var ran = 0
            panel.guard { ran++ }
            ran shouldBe 1

            panel.select(standup)
            run()
            panel.guard { ran++ }
            ran shouldBe 2

            panel.updateDraft("changed")
            panel.guard { ran++ }
            ran shouldBe 2
            panel.keepEditing()
            ran shouldBe 2
            panel.guard { ran++ }
            panel.discardChanges()
            ran shouldBe 3
            panelState().draft shouldBe "existing"
        }
    }

    test("a notes refresh updates an untouched editor but never replaces a draft") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()

            sheets.writeRow(TestAccount.id, "s", "Notes!C2:C2", listOf("edited elsewhere"))
            notes.load(TestAccount.id)
            run()
            panelState().draft shouldBe "edited elsewhere"
            panelState().isDirty shouldBe false

            panel.updateDraft("my own words")
            sheets.writeRow(TestAccount.id, "s", "Notes!C2:C2", listOf("edited elsewhere again"))
            notes.load(TestAccount.id)
            run()
            panelState().draft shouldBe "my own words"
            panelState().savedText shouldBe "edited elsewhere again"
        }
    }

    test("opening an event re-reads notes that are older than a minute") {
        stateFixture {
            signedInWithNote()
            sheets.writeRow(TestAccount.id, "s", "Notes!C2:C2", listOf("edited elsewhere"))

            advance(30.seconds)
            panel.select(standup)
            run()
            panelState().draft shouldBe "existing"

            panel.close()
            advance(2.minutes)
            panel.select(standup)
            run()
            panelState().draft shouldBe "edited elsewhere"
        }
    }

    test("the draft cannot grow beyond the cell limit") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            panel.updateDraft("x".repeat(Note.MAX_LENGTH + 10))
            panelState().draft.length shouldBe Note.MAX_LENGTH
        }
    }

    test("an unusable notes sheet makes the editor read-only") {
        stateFixture {
            drive.existing(TestAccount.id, "s", listOf("something else"))
            signIn()
            panel.select(standup)
            run()
            panelState().notesAvailable shouldBe false
            panel.updateDraft("ignored")
            panelState().draft shouldBe ""
            panelState().canSave shouldBe false
        }
    }

    test("a save that had to recreate the sheet raises a notice") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            sheets.deleted += "s"
            panel.updateDraft("rewritten")
            panel.save()
            run()

            panelState().saveState shouldBe SaveState.Saved
            panel.sheetRecreated.value shouldBe true
            panel.dismissSheetRecreated()
            panel.sheetRecreated.value shouldBe false
        }
    }

    test("switching the account closes the panel") {
        stateFixture {
            signedInWithNote()
            panel.select(standup)
            run()
            signIn(OtherAccount)
            panel.state.value shouldBe null
        }
    }

    test("sign-in errors are explained and can be dismissed") {
        stateFixture {
            authenticator.nextSignIn = io.github.vooft.calencue.auth.SignInResult.MissingScopes(
                setOf(io.github.vooft.calencue.auth.GoogleScopes.DRIVE_FILE),
            )
            accountsViewModel.addAccount()
            accountsViewModel.signIn.value.inProgress shouldBe true
            run()
            accountsViewModel.signIn.value.inProgress shouldBe false
            accountsViewModel.signIn.value.error shouldBe
                "CalenCue cannot work without permission to create and edit its own notes spreadsheet in your Google Drive. " +
                "Sign in again and leave every box ticked."
            accountsViewModel.dismissError()
            accountsViewModel.signIn.value.error shouldBe null

            authenticator.nextSignIn = io.github.vooft.calencue.auth.SignInResult.Success(TestAccount)
            accountsViewModel.addAccount()
            run()
            accountsViewModel.accountsState.value.activeAccount shouldBe TestAccount
            accountsViewModel.signIn.value.shouldBeInstanceOf<SignInUiState>().error shouldBe null

            accountsViewModel.signOut(TestAccount.id)
            run()
            accountsViewModel.accountsState.value.accounts shouldBe emptyList()
        }
    }
})
