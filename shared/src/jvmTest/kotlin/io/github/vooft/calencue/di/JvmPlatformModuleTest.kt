package io.github.vooft.calencue.di

import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.PkceAuthenticator
import io.github.vooft.calencue.config.RequiredConfig
import io.github.vooft.calencue.reminders.DesktopReminderNotifier
import io.github.vooft.calencue.reminders.ReminderNotifier
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.types.shouldBeInstanceOf
import org.koin.dsl.koinApplication

class JvmPlatformModuleTest : FunSpec({
    // Stored accounts and preferences are deliberately not requested: they would be read from the real user profile.
    test("the desktop bindings resolve") {
        val app = koinApplication { modules(commonModule, platformModule) }
        try {
            app.koin.get<RequiredConfig>()
            app.koin.get<GoogleAuthenticator>().shouldBeInstanceOf<PkceAuthenticator>()
            app.koin.get<ReminderNotifier>().shouldBeInstanceOf<DesktopReminderNotifier>()
        } finally {
            app.close()
        }
    }
})
