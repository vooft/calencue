package io.github.vooft.calencue.auth

import android.app.PendingIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Starts a pending intent from Play services on the current activity and waits for its result.
 *
 * The object outlives activities: a result delivered to a recreated activity, for example after a rotation
 * while the consent screen was open, still reaches the caller that is waiting for it.
 */
class ResolutionLauncher {
    private var launcher: ActivityResultLauncher<IntentSenderRequest>? = null
    private var pending: CompletableDeferred<ActivityResult>? = null

    /** Must be called in the activity's `onCreate`; registration is not allowed once the activity has started. */
    fun attach(activity: ComponentActivity) {
        val registered = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            pending?.complete(result)
            pending = null
        }
        launcher = registered
        activity.lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_DESTROY && launcher === registered) launcher = null
            },
        )
    }

    /** Returns `null` if there is no activity to show the screen on. */
    suspend fun launch(intent: PendingIntent): ActivityResult? = withContext(Dispatchers.Main) {
        val current = launcher ?: return@withContext null
        val result = CompletableDeferred<ActivityResult>()
        pending?.cancel()
        pending = result
        current.launch(IntentSenderRequest.Builder(intent.intentSender).build())
        result.await()
    }
}
