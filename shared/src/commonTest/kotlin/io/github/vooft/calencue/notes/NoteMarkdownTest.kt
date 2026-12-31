package io.github.vooft.calencue.notes

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class NoteMarkdownTest : FunSpec({
    test("text without tags or character references is left as it is") {
        val text = "Ask about the budget\n\n- x < y and y > z\n- 2*3=6 & more, a_b_c #tag\n\n**bold** [link](https://example.com)"
        protectLiteralMarkup(text) shouldBe text
        protectLiteralMarkup("") shouldBe ""
    }

    test("tags and character references are escaped") {
        protectLiteralMarkup("List<String> and <b>bold</b>") shouldBe "List\\<String> and \\<b>bold\\</b>"
        protectLiteralMarkup("<!-- hidden --> <?php") shouldBe "\\<!-- hidden --> \\<?php"
        protectLiteralMarkup("&amp; &#35; &#x1F600; &copy;") shouldBe "\\&amp; \\&#35; \\&#x1F600; \\&copy;"
        protectLiteralMarkup("R&D; and AT&T, Q&A") shouldBe "R&D; and AT&T, Q&A"
    }

    test("what is already escaped is not escaped again") {
        val text = "a \\<tag> and \\&amp; b"
        protectLiteralMarkup(text) shouldBe text
        protectLiteralMarkup("a \\\\<tag>") shouldBe "a \\\\\\<tag>"
    }

    test("addresses in angle brackets and the editor's empty line stay") {
        val text = "<https://example.com/a?b=1> <mailto:me@example.com> <me@example.com>\n\n<br>\nend<BR/>"
        protectLiteralMarkup(text) shouldBe text
    }

    test("code is left alone") {
        val text = "`List<String>` and ``a ` <b>`` then <i>\n```kotlin\nval x: List<String> = y &amp; z\n```\n~~~\n<p>\n~~~\nafter <p>"
        protectLiteralMarkup(text) shouldBe
            "`List<String>` and ``a ` <b>`` then \\<i>\n```kotlin\nval x: List<String> = y &amp; z\n```\n~~~\n<p>\n~~~\nafter \\<p>"
    }

    test("a backtick without its pair does not start code") {
        protectLiteralMarkup("it`s <b>") shouldBe "it`s \\<b>"
        protectLiteralMarkup("\\`<i>`") shouldBe "\\`\\<i>`"
    }

    test("a link that only repeats its address is shortened") {
        tidyEditorMarkdown("see [https://example.org/a](https://example.org/a).") shouldBe "see <https://example.org/a>."
        tidyEditorMarkdown("[me@example.com](mailto:me@example.com)") shouldBe "<me@example.com>"
    }

    test("other links stay as they are written") {
        val text = "[site](https://example.org) [www.example.com](www.example.com) [https://a.example](https://b.example)\n" +
            "`[https://x.example](https://x.example)`\n```\n[https://x.example](https://x.example)\n```"
        tidyEditorMarkdown(text) shouldBe text
    }

    test("a typed link address is completed, and what cannot be one is refused") {
        normalizeLinkAddress(" https://example.com/a?b=1 ") shouldBe "https://example.com/a?b=1"
        normalizeLinkAddress("HTTP://example.com") shouldBe "HTTP://example.com"
        normalizeLinkAddress("example.com/plan") shouldBe "https://example.com/plan"
        normalizeLinkAddress("localhost:8080/x") shouldBe "https://localhost:8080/x"
        normalizeLinkAddress("me@example.com") shouldBe "mailto:me@example.com"
        normalizeLinkAddress("mailto:me@example.com") shouldBe "mailto:me@example.com"
        normalizeLinkAddress("example.com/user@host") shouldBe "https://example.com/user@host"
        for (refused in listOf("", "   ", "two words", "https://", "mailto:nobody", "ftp://example.com", "a(b)", "x<y", "say \"hi\"")) {
            normalizeLinkAddress(refused) shouldBe null
        }
    }

    test("empty lines and spaces at the end are dropped") {
        tidyEditorMarkdown("text\n\n<br>\n<br>\n ") shouldBe "text"
        tidyEditorMarkdown("one\n\n<br>\ntwo  \n") shouldBe "one\n\n<br>\ntwo"
        tidyEditorMarkdown("<br>") shouldBe ""
        tidyEditorMarkdown("a<br>") shouldBe "a<br>"
    }
})
