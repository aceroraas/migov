package dev.raas.migov

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Periodic best-effort sync while the app is in the background (min 15 min). */
class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? MigovApp ?: return Result.success()
        return try {
            app.repo.syncOnce()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
