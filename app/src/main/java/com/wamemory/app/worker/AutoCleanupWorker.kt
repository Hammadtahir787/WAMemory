package com.wamemory.app.worker

import android.content.Context
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.repository.VaultManager
import com.wamemory.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Daily background cleanup worker enforcing user retention policy (`7`, `30`, `90` days, or `Never`).
 * Strictly preserves all items marked `isProtected = true` and skips files inside `filesDir/vault/`.
 */
class AutoCleanupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? WAMemoryApplication ?: return@withContext Result.failure()
        val settings = app.settingsRepository.settings.value
        val retentionDays = settings.retentionDays

        if (retentionDays <= 0) {
            return@withContext Result.success(
                workDataOf(
                    OUT_DELETED_MESSAGES to 0,
                    OUT_DELETED_MEDIA to 0
                )
            )
        }

        val cutoffTimestamp = System.currentTimeMillis() - (retentionDays.toLong() * 86_400_000L)

        return@withContext try {
            val db = app.database
            val mediaDao = db.mediaDao()
            val notifDao = db.notificationDao()

            val expiredMedia = mediaDao.getExpiredUnprotectedMedia(cutoffTimestamp)
            var deletedMediaRows = 0
            var deletedMessageRows = 0

            db.withTransaction {
                deletedMediaRows = mediaDao.deleteExpiredUnprotectedMedia(cutoffTimestamp)
                deletedMessageRows = notifDao.deleteExpiredUnprotectedMessages(cutoffTimestamp)
            }

            // Delete physical files for expired, unprotected media after DB commit, skipping filesDir/vault/
            for (media in expiredMedia) {
                val path = media.privateStoragePath ?: continue
                if (VaultManager.isInsideVaultPath(app, path)) continue
                val file = File(path)
                if (file.exists() && file.isFile && !VaultManager.isInsideVault(app, file)) {
                    try {
                        file.delete()
                    } catch (_: Throwable) {}
                }
            }

            app.settingsRepository.recordAutoCleanupResult(
                timestamp = System.currentTimeMillis(),
                deletedMessages = deletedMessageRows,
                deletedMedia = deletedMediaRows
            )

            AppLog.i(
                TAG,
                "Auto-cleanup complete (retention=${retentionDays}d): deletedMessages=$deletedMessageRows, deletedMedia=$deletedMediaRows"
            )

            Result.success(
                workDataOf(
                    OUT_DELETED_MESSAGES to deletedMessageRows,
                    OUT_DELETED_MEDIA to deletedMediaRows
                )
            )
        } catch (t: Throwable) {
            AppLog.e(TAG, "AutoCleanupWorker failed", t)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "AutoCleanupWorker"
        const val WORK_NAME_PERIODIC = "wamemory_auto_cleanup_daily"
        const val WORK_NAME_IMMEDIATE = "wamemory_auto_cleanup_now"
        const val OUT_DELETED_MESSAGES = "out_deleted_messages"
        const val OUT_DELETED_MEDIA = "out_deleted_media"

        fun enqueuePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<AutoCleanupWorker>(
                1, TimeUnit.DAYS
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<AutoCleanupWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_IMMEDIATE,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
