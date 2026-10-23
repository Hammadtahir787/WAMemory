package com.wamemory.app.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wamemory.app.service.WhatsAppNotificationListenerService
import java.util.concurrent.TimeUnit

/**
 * Lightweight background worker that ensures the notification listener service
 * remains bound by the Android system on aggressive OEM devices (Infinix, Xiaomi, Samsung).
 */
class ServiceHealthWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        try {
            if (WhatsAppNotificationListenerService.isPermissionGranted(applicationContext)) {
                if (!WhatsAppNotificationListenerService.isConnected.value) {
                    Log.w(TAG, "Background health check: Listener disconnected -> re-establishing binding")
                    WhatsAppNotificationListenerService.forceRebind(applicationContext)
                } else {
                    Log.d(TAG, "Background health check: Listener is connected and healthy")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Health check error: ${e.message}")
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "ServiceHealthWorker"
        const val WORK_NAME = "wamemory_service_health_check"

        fun schedule(context: Context) {
            try {
                val request = PeriodicWorkRequestBuilder<ServiceHealthWorker>(
                    15, TimeUnit.MINUTES,
                    5, TimeUnit.MINUTES
                ).build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed scheduling health worker: ${e.message}")
            }
        }

        fun cancel(context: Context) {
            try {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            } catch (_: Exception) {}
        }
    }
}
