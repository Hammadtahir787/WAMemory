package com.wamemory.app.worker

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.wamemory.app.WAMemoryApplication
import java.util.concurrent.TimeUnit

class MediaArchiveWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? WAMemoryApplication ?: return Result.failure()
        return try {
            // Keep NotificationListenerService bound & alive against aggressive OEM killers
            com.wamemory.app.service.WhatsAppNotificationListenerService.ensureListenerBound(app)

            val isNotificationScan = inputData.getBoolean(KEY_IS_NOTIFICATION_SCAN, false)
            val settings = app.settingsRepository.settings.value

            var archivedCount = 0
            val hasFolders = app.mediaRepository.hasActiveFolderSubscriptions()
            if (settings.isAutoMediaScanEnabled || hasFolders) {
                app.whatsappMediaObserver.start()
                app.whatsappMediaObserver.refreshWatchedFolders()
                archivedCount = app.mediaRepository.scanAndArchiveFolders()
                app.mediaRepository.relinkUnlinkedMediaNotifications()
                Log.d(TAG, "Media scan finished: archived $archivedCount files (runAttempt=$runAttemptCount, isNotificationScan=$isNotificationScan)")

                // Bounded retry for notification scans:
                // If a notification arrives while WhatsApp is still downloading or decrypting the media file,
                // the file may not appear in the folder yet on attempt 0.
                // Retry once after backoff delay (10s) to give WhatsApp time to finish writing the file.
                if (isNotificationScan && archivedCount == 0 && runAttemptCount < 1) {
                    Log.d(TAG, "Notification scan found 0 files on attempt 1. Scheduling bounded retry...")
                    return Result.retry()
                }
            } else {
                Log.d(TAG, "MediaArchiveWorker executed, but isAutoMediaScanEnabled is false. Skipping media scan.")
            }

            if (settings.isAiMediaOcrEnabled || settings.isAiSemanticSearchEnabled || settings.isAiSmartVaultEnabled) {
                AiIndexingWorker.enqueueIncremental(
                    context = app,
                    delaySeconds = 2L,
                    requiresCharging = settings.isAiBackfillWhileChargingOnly
                )
            }

            // Prune old notifications according to retention policy
            if (settings.retentionDays > 0) {
                val deletedCount = app.notificationRepository.pruneOldMessages(settings.retentionDays)
                if (deletedCount > 0) {
                    Log.d(TAG, "Pruned $deletedCount old messages per retention policy (${settings.retentionDays} days)")
                }
            }

            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "MediaArchiveWorker failed", e)
            if (runAttemptCount < 2) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    companion object {
        const val WORK_NAME_PERIODIC = "wamemory_media_archive_worker"
        const val WORK_NAME_NOTIFICATION = "wamemory_media_notification_scan"
        const val KEY_IS_NOTIFICATION_SCAN = "key_is_notification_scan"
        private const val TAG = "MediaArchiveWorker"

        /**
         * Updates or cancels the periodic background worker based on whether
         * the user has confirmed and enabled automatic media archiving.
         */
        fun updateSchedule(context: Context, isAutoScanEnabled: Boolean) {
            val workManager = WorkManager.getInstance(context)
            if (isAutoScanEnabled) {
                val constraints = Constraints.Builder()
                    .setRequiresBatteryNotLow(false)
                    .build()

                val periodicWork = PeriodicWorkRequestBuilder<MediaArchiveWorker>(
                    15, TimeUnit.MINUTES,
                    5, TimeUnit.MINUTES
                )
                    .setConstraints(constraints)
                    .build()

                workManager.enqueueUniquePeriodicWork(
                    WORK_NAME_PERIODIC,
                    ExistingPeriodicWorkPolicy.KEEP,
                    periodicWork
                )
                Log.d(TAG, "Periodic media archive worker scheduled (auto-scan confirmed & enabled)")
            } else {
                workManager.cancelUniqueWork(WORK_NAME_PERIODIC)
                workManager.cancelUniqueWork(WORK_NAME_NOTIFICATION)
                Log.d(TAG, "Periodic and notification media archive workers cancelled (auto-scan disabled)")
            }
        }

        /**
         * Enqueues an immediate or slightly delayed background scan when a WhatsApp media notification is detected.
         * Default delay allows WhatsApp to start writing the file to disk.
         */
        fun enqueueMediaNotificationScan(context: Context, delaySeconds: Long = 1L) {
            val inputData = workDataOf(KEY_IS_NOTIFICATION_SCAN to true)
            val request = OneTimeWorkRequestBuilder<MediaArchiveWorker>()
                .setInputData(inputData)
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_NOTIFICATION,
                ExistingWorkPolicy.REPLACE,
                request
            )
            Log.d(TAG, "Enqueued notification media scan with initial delay of ${delaySeconds}s")
        }
    }
}
