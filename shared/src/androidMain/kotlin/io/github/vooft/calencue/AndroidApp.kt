package io.github.vooft.calencue

import android.content.Context
import androidx.activity.ComponentActivity
import io.github.vooft.calencue.auth.ResolutionLauncher

/** Process-wide Android state that the platform bindings need. */
object AndroidApp {
    lateinit var context: Context
        private set

    /** Shows Google's consent screens on top of the current activity. */
    val resolutionLauncher = ResolutionLauncher()

    /** Call from the activity's `onCreate`, before Koin starts and before the activity is started. */
    fun init(activity: ComponentActivity) {
        context = activity.applicationContext
        resolutionLauncher.attach(activity)
    }
}
