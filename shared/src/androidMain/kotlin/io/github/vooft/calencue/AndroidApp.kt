package io.github.vooft.calencue

import android.content.Context
import androidx.activity.ComponentActivity
import io.github.vooft.calencue.auth.ResolutionLauncher
import io.github.vooft.calencue.reminders.NotificationPermissionLauncher

/** Process-wide Android state that the platform bindings need. */
object AndroidApp {
    lateinit var context: Context
        private set

    /** Shows Google's consent screens on top of the current activity. */
    val resolutionLauncher = ResolutionLauncher()

    /** Shows the notification permission prompt on top of the current activity. */
    val notificationPermissionLauncher = NotificationPermissionLauncher()

    /** Call from the activity's `onCreate`, before Koin starts and before the activity is started. */
    fun init(activity: ComponentActivity) {
        initContext(activity)
        resolutionLauncher.attach(activity)
        notificationPermissionLauncher.attach(activity)
    }

    /** For code that runs without an activity, such as background work. Must precede Koin as well. */
    fun initContext(context: Context) {
        this.context = context.applicationContext
    }
}
