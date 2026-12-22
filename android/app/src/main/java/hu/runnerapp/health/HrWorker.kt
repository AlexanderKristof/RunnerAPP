package hu.runnerapp.health

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import hu.runnerapp.App
import java.time.Duration

/** A Samsung Health késve ad adatot, ezért a futás után egy órán át többször újrapróbáljuk a párosítást. */
class HrWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        runCatching { (applicationContext as App).health.matchRecent() }
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) = listOf(1L, 5L, 15L, 30L, 60L).forEach { m ->
            WorkManager.getInstance(ctx).enqueueUniqueWork("hr$m", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<HrWorker>().setInitialDelay(Duration.ofMinutes(m)).build())
        }
    }
}
