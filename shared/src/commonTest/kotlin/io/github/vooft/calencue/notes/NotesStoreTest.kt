package io.github.vooft.calencue.notes

import io.github.vooft.calencue.domain.Note
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.testing.FakeDriveApi
import io.github.vooft.calencue.testing.FakeSheetsApi
import io.github.vooft.calencue.testing.MutableClock
import io.github.vooft.calencue.testing.allDayEvent
import io.github.vooft.calencue.testing.timedEvent
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val ACC = "acc-1"

class NotesStoreTest : FunSpec({
    val header = NoteRowCodec.HEADER
    val meeting = timedEvent("ev-1", "2026-12-29T14:00:00Z", "2026-12-29T15:00:00Z", calendarId = "work@example.com", title = "Weekly 1:1")
    val trip = allDayEvent("ev-2", "2026-12-30", "2027-01-02")

    class Fixture {
        val clock = MutableClock(Instant.parse("2026-12-29T10:00:00.750Z"))
        val sheets = FakeSheetsApi()
        val drive = FakeDriveApi(sheets)
        val store = NotesStore(drive, sheets, clock, TimeZone.UTC)

        fun notes(): Map<String, Note> = (store.state(ACC).value as NotesState.Loaded).notes
    }

    test("row codec: timed and all-day events, offsets and lenient decoding") {
        val now = Instant.parse("2026-12-29T10:00:00.750Z")
        NoteRowCodec.encode(meeting, "hello", now, TimeZone.UTC) shouldBe
            listOf("2026-12-29T14:00:00Z", "Weekly 1:1", "hello", "2026-12-29T10:00:00Z", "ev-1", "work@example.com")
        NoteRowCodec.encode(trip, "x", now, TimeZone.UTC)[0] shouldBe "2026-12-30"
        NoteRowCodec.formatEventStart(meeting.time, UtcOffset(hours = 1).asTimeZone()) shouldBe "2026-12-29T15:00:00+01:00"
        NoteRowCodec.formatEventStart(meeting.time, UtcOffset(hours = -5, minutes = -30).asTimeZone()) shouldBe "2026-12-29T08:30:00-05:30"

        NoteRowCodec.decode(listOf("s", "t", "text", "2026-12-29T10:00:00Z", "ev-1", "cal")) shouldBe
            Note("ev-1", "text", Instant.parse("2026-12-29T10:00:00Z"))
        NoteRowCodec.decode(listOf("s", "t", "text", "not a date", " ev-1 ")) shouldBe Note("ev-1", "text", null)
        NoteRowCodec.decode(listOf("s", "t", "text")) shouldBe null
        NoteRowCodec.decode(listOf("s", "t", "  ", "", "ev-1")) shouldBe null
        NoteRowCodec.decode(emptyList()) shouldBe null

        NoteRowCodec.isHeader(header) shouldBe true
        NoteRowCodec.isHeader(header.map { " ${it.uppercase()} " } + "extra") shouldBe true
        NoteRowCodec.isHeader(header.reversed()) shouldBe false
        NoteRowCodec.isHeader(header.dropLast(1)) shouldBe false
    }

    fun Fixture.template(): String = (store.state(ACC).value as NotesState.Loaded).template

    test("a spreadsheet without a settings tab has no template") {
        val f = Fixture()
        f.drive.existing(ACC, "s", header, listOf("", "", "hello", "", "ev-1", ""))
        f.store.load(ACC)
        f.template() shouldBe ""
        f.notes().keys shouldBe setOf("ev-1")
    }

    test("the first template adds the settings tab; later ones overwrite the same row") {
        val f = Fixture()
        f.drive.existing(ACC, "s", header)
        f.store.load(ACC)

        f.store.saveTemplate(ACC, "## Agenda\n\n- ") shouldBe SaveResult(createdNewSheet = false)
        f.template() shouldBe "## Agenda\n\n- "
        f.sheets.tabRows("s", "Settings") shouldBe listOf(listOf("Setting", "Value"), listOf("Note template", "## Agenda\n\n- "))
        f.sheets.batchUpdates.count { (_, requests) -> requests.any { "addSheet" in it } } shouldBe 1

        f.store.saveTemplate(ACC, "Questions:")
        f.sheets.tabRows("s", "Settings") shouldBe listOf(listOf("Setting", "Value"), listOf("Note template", "Questions:"))
        f.sheets.batchUpdates.count { (_, requests) -> requests.any { "addSheet" in it } } shouldBe 1
        f.sheets.rows("s") shouldBe listOf(header)
    }

    test("the template is read by another device, and saving a note keeps it") {
        val f = Fixture()
        f.drive.existing(ACC, "s", header)
        f.sheets.addTab("s", "Settings", listOf("Setting", "Value"), listOf("Something else", "x"), listOf(" note TEMPLATE ", "Questions:"))
        f.store.load(ACC)
        f.template() shouldBe "Questions:"

        f.store.save(ACC, meeting, "hello")
        f.template() shouldBe "Questions:"

        // A setting this version does not know stays where it is.
        f.store.saveTemplate(ACC, "Changed")
        f.sheets.tabRows("s", "Settings") shouldBe
            listOf(listOf("Setting", "Value"), listOf("Something else", "x"), listOf("Note template", "Changed"))
    }

    test("a blank template clears the stored one, and creates nothing where there is none") {
        val f = Fixture()
        f.store.load(ACC)
        f.store.saveTemplate(ACC, "  ")
        f.drive.created shouldBe 0

        f.store.saveTemplate(ACC, "Questions:")
        f.drive.created shouldBe 1
        f.sheets.title("sheet-1") shouldBe "Notes"
        f.store.saveTemplate(ACC, " \n ")
        f.template() shouldBe ""
        f.sheets.tabRows("sheet-1", "Settings") shouldBe listOf(listOf("Setting", "Value"), listOf("Note template", ""))

        f.store.load(ACC)
        f.template() shouldBe ""
    }

    test("a template is refused when the sheet's layout is not recognised, and when it is too long") {
        val f = Fixture()
        f.drive.existing(ACC, "s", listOf("Budget", "2026"), title = "Budget")
        f.store.load(ACC)
        shouldThrow<NotesUnavailableException> { f.store.saveTemplate(ACC, "x") }
        f.sheets.tabRows("s", "Settings") shouldBe null
        shouldThrow<IllegalArgumentException> { f.store.saveTemplate(ACC, "x".repeat(Note.MAX_LENGTH + 1)) }
    }

    test("loading an account without a sheet gives no notes and creates nothing") {
        val f = Fixture()
        f.store.state(ACC).value shouldBe NotesState.NotLoaded
        f.store.load(ACC)
        f.notes() shouldBe emptyMap()
        f.drive.created shouldBe 0
        f.sheets.operations shouldBe emptyList()
        f.store.sheetUrl(ACC) shouldBe null
    }

    test("the first save creates and initialises the sheet, then appends") {
        val f = Fixture()
        f.store.load(ACC)

        f.store.save(ACC, meeting, "Ask about the budget") shouldBe SaveResult(createdNewSheet = false)

        f.drive.created shouldBe 1
        f.sheets.title("sheet-1") shouldBe "Notes"
        f.sheets.rows("sheet-1") shouldBe listOf(
            header,
            listOf("2026-12-29T14:00:00Z", "Weekly 1:1", "Ask about the budget", "2026-12-29T10:00:00Z", "ev-1", "work@example.com"),
        )
        f.notes() shouldBe mapOf("ev-1" to Note("ev-1", "Ask about the budget", Instant.parse("2026-12-29T10:00:00Z")))
        f.store.sheetUrl(ACC) shouldBe "https://docs.google.com/spreadsheets/d/sheet-1"

        // The initialisation batch addresses the tab by the id the API reported, not by a guessed one.
        val (_, requests) = f.sheets.batchUpdates.single()
        requests.first().getValue("updateSheetProperties").jsonObject.getValue("properties").jsonObject
            .getValue("sheetId").jsonPrimitive.content shouldBe FakeSheetsApi.FIRST_SHEET_ID.toString()
        requests.last().getValue("addProtectedRange").jsonObject.getValue("protectedRange").jsonObject
            .getValue("warningOnly").jsonPrimitive.content shouldBe "true"
    }

    test("saving without loading first loads implicitly") {
        val f = Fixture()
        f.drive.existing(ACC, "s", header, listOf("", "", "old", "", "ev-9", ""))
        f.store.save(ACC, meeting, "new")
        f.notes().keys shouldBe setOf("ev-9", "ev-1")
    }

    test("a second save for the same event overwrites its row") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.store.save(ACC, trip, "packing list")
        f.clock.instant += 1.hours
        f.store.save(ACC, meeting.copy(title = "Renamed 1:1"), "second")

        f.sheets.rows("sheet-1") shouldBe listOf(
            header,
            listOf("2026-12-29T14:00:00Z", "Renamed 1:1", "second", "2026-12-29T11:00:00Z", "ev-1", "work@example.com"),
            listOf("2026-12-30", "ev-2", "packing list", "2026-12-29T10:00:00Z", "ev-2", "cal"),
        )
        f.notes().getValue("ev-1").text shouldBe "second"
        f.drive.created shouldBe 1
    }

    test("text that looks like a formula, a number or has several lines is stored unchanged") {
        val f = Fixture()
        val texts = listOf("=SUM(A1:A2)", "0042", "line one\nline two\n\ttabbed", "  padded  ")
        texts.forEachIndexed { index, text -> f.store.save(ACC, meeting.copy(id = "ev-$index"), text) }

        f.store.forget(ACC)
        f.store.load(ACC)
        texts.forEachIndexed { index, text -> f.notes().getValue("ev-$index").text shouldBe text }
    }

    test("clearing a note blanks its text, keeps the row and removes it from the map") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.store.save(ACC, trip, "second")
        f.clock.instant += 5.minutes

        f.store.save(ACC, meeting, "   ")

        f.sheets.rows("sheet-1") shouldBe listOf(
            header,
            listOf("2026-12-29T14:00:00Z", "Weekly 1:1", "", "2026-12-29T10:05:00Z", "ev-1", "work@example.com"),
            listOf("2026-12-30", "ev-2", "second", "2026-12-29T10:00:00Z", "ev-2", "cal"),
        )
        f.notes().keys shouldBe setOf("ev-2")

        // Writing again reuses the same row rather than appending.
        f.store.save(ACC, meeting, "again")
        f.sheets.rows("sheet-1").size shouldBe 3
        f.sheets.rows("sheet-1")[1][2] shouldBe "again"
    }

    test("clearing a note that has no row writes nothing, and without a sheet creates nothing") {
        val f = Fixture()
        f.store.save(ACC, meeting, "")
        f.drive.created shouldBe 0

        f.store.save(ACC, meeting, "x")
        val before = f.sheets.rows("sheet-1")
        f.store.save(ACC, trip, "")
        f.sheets.rows("sheet-1") shouldBe before
    }

    test("with duplicate rows the last one wins on load and is the one updated") {
        val f = Fixture()
        f.drive.existing(
            ACC,
            "s",
            header,
            listOf("", "", "older", "2026-01-01T00:00:00Z", "ev-1", ""),
            listOf("", "", "other", "", "ev-2", ""),
            listOf("", "", "newer", "2026-02-01T00:00:00Z", "ev-1", ""),
        )
        f.store.load(ACC)
        f.notes().getValue("ev-1").text shouldBe "newer"

        f.store.save(ACC, meeting, "updated")
        f.sheets.rows("s")[1][2] shouldBe "older"
        f.sheets.rows("s")[3][2] shouldBe "updated"
    }

    test("a later blank row hides an earlier note for the same event") {
        val f = Fixture()
        f.drive.existing(ACC, "s", header, listOf("", "", "text", "", "ev-1", ""), listOf("", "", "", "", "ev-1", ""))
        f.store.load(ACC)
        f.notes() shouldBe emptyMap()
    }

    test("rows without an event id and short rows are tolerated") {
        val f = Fixture()
        f.drive.existing(ACC, "s", header, listOf("stray text"), emptyList(), listOf("", "", "kept", "", "ev-1"))
        f.store.load(ACC)
        f.notes() shouldBe mapOf("ev-1" to Note("ev-1", "kept", null))
    }

    test("an unexpected header disables notes and refuses saves") {
        val f = Fixture()
        f.drive.existing(ACC, "s", listOf("Note", "Event title"), listOf("x", "y"))
        f.store.load(ACC)

        f.store.state(ACC).value shouldBe
            NotesState.Unavailable(NotesProblem.UNRECOGNISED_LAYOUT, "https://docs.google.com/spreadsheets/d/s")
        shouldThrow<NotesUnavailableException> { f.store.save(ACC, meeting, "x") }
        f.sheets.rows("s") shouldBe listOf(listOf("Note", "Event title"), listOf("x", "y"))
    }

    test("a matching but empty file is initialised on load") {
        val f = Fixture()
        f.drive.existing(ACC, "s", title = "Sheet1")
        f.store.load(ACC)

        f.notes() shouldBe emptyMap()
        f.sheets.title("s") shouldBe "Notes"
        f.sheets.rows("s") shouldBe listOf(header)
        f.drive.created shouldBe 0
    }

    test("a file whose first tab was renamed and filled by hand is left alone") {
        val f = Fixture()
        f.drive.existing(ACC, "s", listOf("my own table"), title = "Budget")
        f.store.load(ACC)

        f.store.state(ACC).value shouldBe
            NotesState.Unavailable(NotesProblem.UNRECOGNISED_LAYOUT, "https://docs.google.com/spreadsheets/d/s")
        f.sheets.title("s") shouldBe "Budget"
        f.sheets.rows("s") shouldBe listOf(listOf("my own table"))
    }

    test("when the sheet disappears, the next save creates a new one and says so") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.sheets.deleted += "sheet-1"

        f.store.save(ACC, trip, "second") shouldBe SaveResult(createdNewSheet = true)

        f.sheets.rows("sheet-2").map { it.getOrNull(4) } shouldBe listOf("Event ID", "ev-2")
        f.notes().keys shouldBe setOf("ev-2")
        f.store.sheetUrl(ACC) shouldBe "https://docs.google.com/spreadsheets/d/sheet-2"
    }

    test("when the sheet disappears, loading finds nothing") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.sheets.deleted += "sheet-1"
        f.store.load(ACC)
        f.notes() shouldBe emptyMap()
        f.store.sheetUrl(ACC) shouldBe null
    }

    test("a sheet moved to the trash is abandoned: loading finds nothing and the next save starts a new one") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.drive.trashed += "sheet-1"

        f.store.load(ACC)
        f.notes() shouldBe emptyMap()
        f.store.sheetUrl(ACC) shouldBe null

        f.store.save(ACC, trip, "second") shouldBe SaveResult(createdNewSheet = true)
        f.sheets.rows("sheet-1").map { it.getOrNull(4) } shouldBe listOf("Event ID", "ev-1")
        f.sheets.rows("sheet-2").map { it.getOrNull(4) } shouldBe listOf("Event ID", "ev-2")
        f.store.save(ACC, meeting, "third") shouldBe SaveResult(createdNewSheet = false)
    }

    test("a save straight after the sheet was moved to the trash does not write into it") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.drive.trashed += "sheet-1"

        f.store.save(ACC, trip, "second") shouldBe SaveResult(createdNewSheet = true)

        f.sheets.rows("sheet-1").map { it.getOrNull(4) } shouldBe listOf("Event ID", "ev-1")
        f.notes().keys shouldBe setOf("ev-2")
    }

    test("when the sheet disappears and another one exists, the save goes there and nothing is created") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.drive.existing(ACC, "other", header, listOf("", "", "kept", "", "ev-9", ""))
        f.sheets.deleted += "sheet-1"

        f.store.save(ACC, trip, "second") shouldBe SaveResult(createdNewSheet = false)

        f.drive.created shouldBe 1
        f.notes().keys shouldBe setOf("ev-9", "ev-2")
        f.store.sheetUrl(ACC) shouldBe "https://docs.google.com/spreadsheets/d/other"
    }

    test("a first save that fails before the sheet is initialised is completed by the retry in the same file") {
        val f = Fixture()
        f.store.load(ACC)
        f.sheets.failure = GoogleApiException.Server(503)
        shouldThrow<GoogleApiException.Server> { f.store.save(ACC, meeting, "first") }
        f.drive.created shouldBe 1
        f.sheets.failure = null

        f.store.save(ACC, meeting, "first") shouldBe SaveResult(createdNewSheet = false)

        f.drive.created shouldBe 1
        f.sheets.title("sheet-1") shouldBe "Notes"
        f.sheets.rows("sheet-1").map { it.getOrNull(4) } shouldBe listOf("Event ID", "ev-1")
        f.notes().keys shouldBe setOf("ev-1")
    }

    test("a save into a found file that was never initialised initialises it first") {
        val f = Fixture()
        f.store.load(ACC)
        f.drive.existing(ACC, "s", title = "Sheet1")

        f.store.save(ACC, meeting, "first")

        f.drive.created shouldBe 0
        f.sheets.rows("s").map { it.getOrNull(4) } shouldBe listOf("Event ID", "ev-1")
    }

    test("with two matching files the oldest is used") {
        val f = Fixture()
        f.drive.existing(ACC, "old", header, listOf("", "", "from old", "", "ev-1", ""))
        f.drive.existing(ACC, "new", header, listOf("", "", "from new", "", "ev-1", ""))
        f.store.load(ACC)
        f.notes().getValue("ev-1").text shouldBe "from old"
    }

    test("the sheet is looked up once per account and again after forget") {
        val f = Fixture()
        f.drive.existing(ACC, "s", header)
        f.store.load(ACC)
        f.store.load(ACC)
        f.store.save(ACC, meeting, "x")
        f.drive.findCalls shouldBe 1

        f.store.forget(ACC)
        f.store.state(ACC).value shouldBe NotesState.NotLoaded
        f.store.load(ACC)
        f.drive.findCalls shouldBe 2
    }

    test("accounts have separate sheets") {
        val f = Fixture()
        f.store.save(ACC, meeting, "personal")
        f.store.save("acc-2", meeting, "work")
        f.drive.created shouldBe 2
        (f.store.state("acc-2").value as NotesState.Loaded).notes.getValue("ev-1").text shouldBe "work"
        f.notes().getValue("ev-1").text shouldBe "personal"
    }

    test("text over the cell limit is rejected before anything is written") {
        val f = Fixture()
        shouldThrow<IllegalArgumentException> { f.store.save(ACC, meeting, "x".repeat(Note.MAX_LENGTH + 1)) }
        f.drive.created shouldBe 0
        f.store.save(ACC, meeting, "x".repeat(Note.MAX_LENGTH))
        f.notes().getValue("ev-1").text.length shouldBe Note.MAX_LENGTH
    }

    test("a failed save leaves the in-memory notes untouched and surfaces the error") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.sheets.failure = GoogleApiException.Offline(null)

        shouldThrow<GoogleApiException.Offline> { f.store.save(ACC, meeting, "second") }
        f.notes().getValue("ev-1").text shouldBe "first"

        f.sheets.failure = null
        f.store.save(ACC, meeting, "second")
        f.notes().getValue("ev-1").text shouldBe "second"
    }

    test("a failed load keeps the previous state") {
        val f = Fixture()
        f.store.save(ACC, meeting, "first")
        f.sheets.failure = GoogleApiException.Offline(null)
        shouldThrow<GoogleApiException.Offline> { f.store.load(ACC) }
        f.store.state(ACC).value.shouldBeInstanceOf<NotesState.Loaded>()
        f.notes().getValue("ev-1").text shouldBe "first"
    }
})
