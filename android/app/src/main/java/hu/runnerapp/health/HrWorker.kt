package hu.runnerapp.health

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import hu.runnerapp.App
import java.time.Duration

/** Az óra adatainak átvétele a háttérben: óránként, és mivel késve érkeznek, futás után egy órán át sűrűbben. */
class HrWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val r = app.health.refresh(3)
        if (r.matched + r.imported + r.days > 0) runCatching { app.sync.sync() }
        return Result.success()
    }

    companion object {
        fun hourly(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("hr", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<HrWorker>(Duration.ofHours(1)).build())

        fun schedule(ctx: Context) = listOf(1L, 5L, 15L, 30L, 60L).forEach { m ->
            runCatching { WorkManager.getInstance(ctx).enqueueUniqueWork("hr$m", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<HrWorker>().setInitialDelay(Duration.ofMinutes(m)).build()) }
        }
    }
}
