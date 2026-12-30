package io.github.vooft.calencue.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.vooft.calencue.AndroidApp
import io.github.vooft.calencue.di.initKoin
import kotlinx.coroutines.CancellationException
import org.koin.mp.KoinPlatform

/**
 * Wakes up about every fifteen minutes while reminders are on, also when the app is not open, and brings the
 * scheduled reminders up to date with Google Calendar and the notes sheet.
 */
class ReminderRefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        // The process may have been started for this work alone, without an activity.
        AndroidApp.initContext(applicationContext)
        initKoin()
        try {
            KoinPlatform.getKoin().get<ReminderScheduler>().refreshNow()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The next run tries again; what is already scheduled stays.
        }
        return Result.success()
    }
}
