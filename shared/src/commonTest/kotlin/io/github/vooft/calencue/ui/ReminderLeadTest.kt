package io.github.vooft.calencue.ui

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ReminderLeadTest : FunSpec({
    test("a custom lead time is a whole number of minutes from one minute to one day") {
        parseLeadMinutes("1") shouldBe 1
        parseLeadMinutes(" 45 ") shouldBe 45
        parseLeadMinutes("1440") shouldBe 1440
        parseLeadMinutes("0") shouldBe null
        parseLeadMinutes("1441") shouldBe null
        parseLeadMinutes("") shouldBe null
        parseLeadMinutes("-5") shouldBe null
        parseLeadMinutes("2.5") shouldBe null
        parseLeadMinutes("ten") shouldBe null
    }

    test("lead times are named in the singular where it applies") {
        leadLabel(1) shouldBe "1 minute before"
        leadLabel(5) shouldBe "5 minutes before"
        leadLabel(30) shouldBe "30 minutes before"
        leadLabel(60) shouldBe "1 hour before"
    }
})
