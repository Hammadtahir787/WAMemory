package com.wamemory.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.wamemory.app.data.backup.BackupManager
import com.wamemory.app.data.local.WAMemoryDatabase
import com.wamemory.app.data.repository.MediaRepository
import com.wamemory.app.data.repository.BookmarkRepository
import com.wamemory.app.data.repository.NotificationRepository
import com.wamemory.app.data.repository.SettingsRepository
import com.wamemory.app.worker.MediaArchiveWorker
import com.wamemory.app.worker.ServiceHealthWorker

import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WAMemoryApplication : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }

    lateinit var database: WAMemoryDatabase
        private set

    lateinit var notificationRepository: NotificationRepository
        private set

    lateinit var mediaRepository: MediaRepository
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var bookmarkRepository: BookmarkRepository
        private set

    lateinit var backupManager: BackupManager
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        // 1. Initialize Room DB
        database = WAMemoryDatabase.getInstance(this)

        // 2. Initialize Repositories
        notificationRepository = NotificationRepository(database.notificationDao())
        mediaRepository = MediaRepository(this, database.mediaDao(), database.folderSubscriptionDao(), database.notificationDao())
        settingsRepository = SettingsRepository(this)
        bookmarkRepository = BookmarkRepository(database.bookmarkDao())
        backupManager = BackupManager(this, notificationRepository, mediaRepository)

        // 3. Create Notification Channel
        createNotificationChannels()

        // 4. Schedule periodic media indexing worker
        scheduleMediaArchiveWorker()

        // 5. Schedule periodic listener health worker to safeguard background execution
        ServiceHealthWorker.schedule(this)

        // 5b. Recover if Android silently dropped the notification listener binding (e.g. after app update)
        com.wamemory.app.service.WhatsAppNotificationListenerService.ensureListenerBound(
            this,
            CoroutineScope(Dispatchers.Default)
        )

        // 6. Migrate orphaned generic conversation titles non-destructively on startup (never destructive on startup)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                notificationRepository.migrateOrphanedGenericConversations(this@WAMemoryApplication)
            } catch (_: Exception) {}
            try {
                if (mediaRepository.hasActiveFolderSubscriptions() && !settingsRepository.settings.value.isAutoMediaScanEnabled) {
                    settingsRepository.setAutoMediaScanEnabled(true)
                }
            } catch (_: Exception) {}
            try {
                com.wamemory.app.util.AvatarHelper.enhanceExistingAvatars(this@WAMemoryApplication)
            } catch (_: Exception) {}
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID_ALERTS,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun scheduleMediaArchiveWorker() {
        val isAutoScanEnabled = settingsRepository.settings.value.isAutoMediaScanEnabled
        MediaArchiveWorker.updateSchedule(this, isAutoScanEnabled)
    }

    companion object {
        const val CHANNEL_ID_ALERTS = "wamemory_alerts_channel"

        lateinit var instance: WAMemoryApplication
            private set
    }
}
