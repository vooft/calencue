package io.github.vooft.calencue.ui

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** The formatted editor's reading and writing of notes, without a screen. */
class NoteRichTextTest : FunSpec({
    fun shown(markdown: String) = noteRichTextState(markdown).annotatedString.text
    fun rewritten(markdown: String) = noteRichTextState(markdown).toNoteMarkdown()

    test("Markdown that the editor writes itself comes back unchanged") {
        val notes = listOf(
            "",
            "Ask about the budget",
            "line one\nline two\n\nnext paragraph",
            "# Title\n\nSome **bold**, *italic*, ~~gone~~ and `code`.",
            "- a\n- b\n\n1. one\n2. two",
            "- [ ] todo\n- [x] done",
            "> quoted\n> more",
            "```\ncode <b> &amp;\n  indented\n```",
            "[site](https://example.com) and <https://example.org/a_b?x=1>",
            "x < y and y > z, 2 * 3, a_b_c, #tag, 100% & more",
            "\\# not a heading\n\\- not a list",
        )
        for (note in notes) rewritten(note) shouldBe note
    }

    test("a note written as plain text keeps its angle brackets, references and prices") {
        shown("List<String> and Map<K, V>") shouldBe "List<String> and Map<K, V>"
        rewritten("List<String> and Map<K, V>") shouldBe "List\\<String> and Map\\<K, V>"
        shown("<b>not bold</b> &amp; &lt;") shouldBe "<b>not bold</b> &amp; &lt;"
        shown("costs \$5 or \$10") shouldBe "costs \$5 or \$10"
        rewritten("costs \$5 or \$10") shouldBe "costs \$5 or \$10"
        shown("John <john@example.com> said") shouldBe "John john@example.com said"
        rewritten("John <john@example.com> said") shouldBe "John <john@example.com> said"
    }

    test("what the editor rewrites is read back as the same text") {
        val notes = listOf("List<String>", "<b>x</b> &amp; y", "* star\n* list", "1) one\n2) two", "Title\n=====\ntext", "a\n\n\n\nb", "  indented")
        for (note in notes) {
            val once = rewritten(note)
            rewritten(once) shouldBe once
            shown(once) shouldBe shown(note)
        }
    }

    test("formatting applied in the editor is written as Markdown") {
        val state = noteRichTextState("hello world")
        state.selection = TextRange(0, 5)
        state.toggleSpanStyle(SpanStyle(fontWeight = FontWeight.Bold))
        state.toNoteMarkdown() shouldBe "**hello** world"
        state.toggleUnorderedList()
        state.toNoteMarkdown() shouldBe "- **hello** world"
    }

    test("a link is put on the chosen text, added at the cursor, changed and removed") {
        val state = noteRichTextState("see docs today")
        state.applyLink(TextRange(4, 8), text = "", address = "https://example.com/docs", replacesLink = false)
        state.toNoteMarkdown() shouldBe "see [docs](https://example.com/docs) today"

        state.applyLink(TextRange(6), text = "", address = "https://example.org", replacesLink = true)
        state.toNoteMarkdown() shouldBe "see [docs](https://example.org) today"

        state.removeLinkAt(TextRange(6))
        state.toNoteMarkdown() shouldBe "see docs today"

        val empty = noteRichTextState("")
        empty.applyLink(TextRange(0), text = "the plan", address = "https://example.com/plan", replacesLink = false)
        empty.toNoteMarkdown() shouldBe "[the plan](https://example.com/plan)"

        val bare = noteRichTextState("")
        bare.applyLink(TextRange(0), text = " ", address = "https://example.com/plan", replacesLink = false)
        bare.toNoteMarkdown() shouldBe "<https://example.com/plan>"
    }

    test("an image address is kept") {
        rewritten("![plan](https://example.com/plan.png)") shouldBe "![plan](https://example.com/plan.png)"
    }
})
