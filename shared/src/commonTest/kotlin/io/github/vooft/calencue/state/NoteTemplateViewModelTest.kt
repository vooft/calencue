package io.github.vooft.calencue.state

import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NoteRowCodec
import io.github.vooft.calencue.testing.OtherAccount
import io.github.vooft.calencue.testing.TestAccount
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class NoteTemplateViewModelTest : FunSpec({
    fun StateFixture.template() = templateViewModel.state.value

    test("nothing can be edited before someone is signed in and the notes are read") {
        stateFixture {
            run()
            template() shouldBe NoteTemplateState()
            templateViewModel.save("ignored")
            run()
            drive.created shouldBe 0
        }
    }

    test("the template of the active account is shown, stored and shared with the event panel") {
        stateFixture {
            drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER)
            signIn()
            notes.load(TestAccount.id)
            run()
            template() shouldBe NoteTemplateState(accountEmail = TestAccount.email, template = "", canEdit = true)

            templateViewModel.save("Questions:")
            template().saveState shouldBe SaveState.Saving
            run()
            template() shouldBe NoteTemplateState(TestAccount.email, "Questions:", canEdit = true, saveState = SaveState.Saved)
            sheets.tabRows("s", "Settings")?.last() shouldBe listOf("Note template", "Questions:")

            templateViewModel.acknowledge()
            template().saveState shouldBe SaveState.Idle
        }
    }

    test("a failed save says why and keeps the stored template") {
        stateFixture {
            drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER)
            signIn()
            notes.load(TestAccount.id)
            run()
            sheets.failure = GoogleApiException.Offline(null)
            templateViewModel.save("Questions:")
            run()
            template().saveState shouldBe SaveState.Failed("You appear to be offline. The template was not saved.")
            template().template shouldBe ""
        }
    }

    test("each account has its own template") {
        stateFixture {
            drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER)
            sheets.addTab("s", "Settings", listOf("Setting", "Value"), listOf("Note template", "Mine"))
            signIn(OtherAccount)
            signIn(TestAccount)
            notes.load(TestAccount.id)
            notes.load(OtherAccount.id)
            run()
            template().template shouldBe "Mine"

            accounts.switchTo(OtherAccount.id)
            run()
            template().accountEmail shouldBe OtherAccount.email
            template().template shouldBe ""
        }
    }
})
