package com.wamemory.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.wamemory.app.ai.LocalRagEngine
import com.wamemory.app.ai.MediaIntelligenceAnalyzer
import com.wamemory.app.ai.MediaPipeTextEmbeddingEngine
import com.wamemory.app.ai.SmartVaultExtractor
import com.wamemory.app.ai.TextEmbeddingEngine
import com.wamemory.app.ai.ThreadSummarizer
import com.wamemory.app.data.backup.BackupManager
import com.wamemory.app.data.local.WAMemoryDatabase
import com.wamemory.app.data.repository.MediaRepository
import com.wamemory.app.data.repository.BookmarkRepository
import com.wamemory.app.data.repository.NotificationRepository
import com.wamemory.app.data.repository.SettingsRepository
import com.wamemory.app.data.repository.VaultManager
import com.wamemory.app.service.WhatsAppMediaObserver
import com.wamemory.app.worker.AiIndexingWorker
import com.wamemory.app.worker.AutoCleanupWorker
import com.wamemory.app.worker.MediaArchiveWorker
import com.wamemory.app.worker.ServiceHealthWorker

import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WAMemoryApplication : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_disk_cache"))
                    .maxSizeBytes(32L * 1024L * 1024L)
                    .build()
            }
            .crossfade(false)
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

    lateinit var vaultManager: VaultManager
        private set

    lateinit var bookmarkRepository: BookmarkRepository
        private set

    lateinit var backupManager: BackupManager
        private set

    lateinit var whatsappMediaObserver: WhatsAppMediaObserver
        private set

    lateinit var textEmbeddingEngine: TextEmbeddingEngine
        private set

    lateinit var mediaIntelligenceAnalyzer: MediaIntelligenceAnalyzer
        private set

    lateinit var localRagEngine: LocalRagEngine
        private set

    lateinit var threadSummarizer: ThreadSummarizer
        private set

    lateinit var smartVaultExtractor: SmartVaultExtractor
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        // 1. Initialize Room DB
        database = WAMemoryDatabase.getInstance(this)

        // 2. Initialize Repositories & Offline On-Device AI Engines
        notificationRepository = NotificationRepository(database.notificationDao())
        mediaRepository = MediaRepository(this, database.mediaDao(), database.folderSubscriptionDao(), database.notificationDao())
        settingsRepository = SettingsRepository(this)
        vaultManager = VaultManager(this, database.notificationDao(), database.mediaDao())
        bookmarkRepository = BookmarkRepository(database.bookmarkDao())
        backupManager = BackupManager(this, notificationRepository, mediaRepository)
        whatsappMediaObserver = WhatsAppMediaObserver(mediaRepository, this)

        textEmbeddingEngine = MediaPipeTextEmbeddingEngine(this)
        mediaIntelligenceAnalyzer = MediaIntelligenceAnalyzer()
        localRagEngine = LocalRagEngine(
            notificationDao = database.notificationDao(),
            mediaDao = database.mediaDao(),
            embeddingDao = database.embeddingDao(),
            embeddingEngine = textEmbeddingEngine
        )
        threadSummarizer = ThreadSummarizer(database.embeddingDao())
        smartVaultExtractor = SmartVaultExtractor(this)

        // 3. Create Notification Channel
        createNotificationChannels()

        // 4. Schedule periodic media indexing worker
        scheduleMediaArchiveWorker()
        AiIndexingWorker.enqueuePeriodic(
            context = this,
            requiresCharging = settingsRepository.settings.value.isAiBackfillWhileChargingOnly
        )
        AutoCleanupWorker.enqueuePeriodic(this)

        // 5. Schedule periodic listener health worker to safeguard background execution
        ServiceHealthWorker.schedule(this)

        // 5b. Recover if Android silently dropped the notification listener binding (e.g. after app update)
        com.wamemory.app.service.WhatsAppNotificationListenerService.ensureListenerBound(
            this,
            CoroutineScope(Dispatchers.Default)
        )

        // 6. Defer heavy startup maintenance & file observer so initial UI & SQLite reads stay responsive
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            kotlinx.coroutines.delay(2_500L)
            try {
                if (mediaRepository.hasActiveFolderSubscriptions() && !settingsRepository.settings.value.isAutoMediaScanEnabled) {
                    settingsRepository.setAutoMediaScanEnabled(true)
                }
                if (settingsRepository.settings.value.isAutoMediaScanEnabled || mediaRepository.hasActiveFolderSubscriptions()) {
                    whatsappMediaObserver.start()
                }
            } catch (_: Exception) {}

            if (settingsRepository.getStartupMaintenanceVersion() < STARTUP_MAINTENANCE_VERSION) {
                try {
                    notificationRepository.migrateOrphanedGenericConversations(this@WAMemoryApplication)
                } catch (_: Exception) {}
                try {
                    notificationRepository.repairMisroutedConversationThreads(this@WAMemoryApplication)
                } catch (_: Exception) {}
                try {
                    com.wamemory.app.util.AvatarHelper.enhanceExistingAvatars(this@WAMemoryApplication)
                } catch (_: Exception) {}
                try {
                    mediaRepository.repairCrossChatMediaLinks()
                } catch (_: Exception) {}
                try {
                    mediaRepository.cleanupInvalidViewOnceAvatars()
                } catch (_: Exception) {}
                settingsRepository.setStartupMaintenanceVersion(STARTUP_MAINTENANCE_VERSION)
            }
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
        private const val STARTUP_MAINTENANCE_VERSION = 11

        lateinit var instance: WAMemoryApplication
            private set
    }
}
