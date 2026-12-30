package io.github.vooft.calencue.reminders

import android.Manifest
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shows the system's notification permission prompt on the current activity and waits for the answer.
 *
 * The object outlives activities, like `ResolutionLauncher`.
 */
class NotificationPermissionLauncher {
    private var launcher: ActivityResultLauncher<String>? = null
    private var pending: CompletableDeferred<Boolean>? = null

    /** Must be called in the activity's `onCreate`; registration is not allowed once the activity has started. */
    fun attach(activity: ComponentActivity) {
        val registered = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pending?.complete(granted)
            pending = null
        }
        launcher = registered
        activity.lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_DESTROY && launcher === registered) launcher = null
            },
        )
    }

    /** `false` if the user refuses, or if there is no activity to show the prompt on. */
    suspend fun request(): Boolean = withContext(Dispatchers.Main) {
        // The permission only exists from Android 13.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@withContext true
        val current = launcher ?: return@withContext false
        val result = CompletableDeferred<Boolean>()
        pending?.cancel()
        pending = result
        current.launch(Manifest.permission.POST_NOTIFICATIONS)
        result.await()
    }
}
