package io.github.vooft.calencue.config

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class BuildConfigTest : FunSpec({
    test("generated build config is readable from common code") {
        // Values depend on the local configuration; only their presence is asserted.
        listOf(
            BuildConfig.DESKTOP_CLIENT_ID,
            BuildConfig.DESKTOP_CLIENT_SECRET,
            BuildConfig.IOS_CLIENT_ID,
            BuildConfig.WEB_CLIENT_ID,
        ).size shouldBe 4
    }

    test("required config reports blank values as missing") {
        val config = RequiredConfig.of("a" to "value", "b" to "", "c" to "  ")
        config.missingKeys shouldBe listOf("b", "c")
        config.isComplete shouldBe false
        RequiredConfig.of("a" to "value").isComplete shouldBe true
    }
})
