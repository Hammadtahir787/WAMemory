package com.wamemory.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wamemory.app.service.WhatsAppNotificationListenerService
import com.wamemory.app.worker.ServiceHealthWorker

/**
 * Boot receiver to handle system boot completion safely.
 * Does not launch activities, restart loops, or prompt for permissions after boot.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                Log.i(TAG, "Device boot completed")
                // Ensure any legacy periodic health alert worker is cancelled
                ServiceHealthWorker.cancel(context)
                WhatsAppNotificationListenerService.rebindService(context)
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // App was updated: Android often drops the listener binding and may not restore it
                Log.i(TAG, "App updated, forcing notification listener rebind")
                WhatsAppNotificationListenerService.forceRebind(context)
            }
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
