package com.wamemory.app.service

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.wamemory.app.util.AppLog

class WhatsAppNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AppLog.d(TAG, "WhatsAppNotificationListenerService created")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        android.util.Log.i("WAM_DIAG", "onListenerConnected: NotificationListenerService is BOUND and CONNECTED by Android system")
        AppLog.i(TAG, "DIAGNOSTIC: Notification listener connected successfully")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isConnected.value = false
        android.util.Log.w("WAM_DIAG", "onListenerDisconnected: NotificationListenerService was UNBOUND/DISCONNECTED by Android system")
        AppLog.i(TAG, "DIAGNOSTIC: Notification listener disconnected by system")
        serviceScope.launch {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                try {
                    requestRebind(ComponentName(this@WhatsAppNotificationListenerService, WhatsAppNotificationListenerService::class.java))
                    AppLog.i(TAG, "DIAGNOSTIC: Automatically requested rebind following disconnection")
                } catch (e: Exception) {
                    AppLog.w(TAG, "requestRebind failed: ${e.message}")
                }
            }
            kotlinx.coroutines.delay(3_000)
            if (!_isConnected.value && isPermissionGranted(this@WhatsAppNotificationListenerService)) {
                android.util.Log.w("WAM_DIAG", "Listener still disconnected 3s after unbind -> forcing component toggle rebind")
                forceRebind(this@WhatsAppNotificationListenerService)
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) {
            android.util.Log.w("WAM_DIAG", "onNotificationPosted ARRIVED with NULL sbn")
            return
        }

        val pkg = sbn.packageName ?: "unknown"
        val key = sbn.key ?: "null"
        val id = sbn.id
        val tag = sbn.tag ?: "null"

        // Unmistakable diagnostic log at the VERY FIRST LINE before any filtering or parsing
        android.util.Log.i("WAM_DIAG", "onNotificationPosted ARRIVED -> pkg=$pkg, id=$id, tag=$tag, key=$key")

        val app = application as? WAMemoryApplication ?: return
        val settings = app.settingsRepository.settings.value

        // Check if package is enabled in user settings with diagnostic logging
        val isAccepted = when (pkg) {
            NotificationMessageEntity.PKG_WHATSAPP -> {
                if (settings.isWaNotificationCaptureEnabled) true else {
                    AppLog.i(TAG, "DIAGNOSTIC: Notification pkg=$pkg IGNORED (WhatsApp capture disabled in settings)")
                    false
                }
            }
            NotificationMessageEntity.PKG_WHATSAPP_BUSINESS -> {
                if (settings.isWaBusinessCaptureEnabled) true else {
                    AppLog.i(TAG, "DIAGNOSTIC: Notification pkg=$pkg IGNORED (WhatsApp Business capture disabled in settings)")
                    false
                }
            }
            NotificationMessageEntity.PKG_INSTAGRAM -> {
                if (settings.isInstagramCaptureEnabled) true else {
                    AppLog.i(TAG, "DIAGNOSTIC: Notification pkg=$pkg IGNORED (Instagram capture disabled in settings)")
                    false
                }
            }
            else -> {
                // Not a supported app package
                false
            }
        }

        if (!isAccepted) {
            return
        }

        val notif = sbn.notification
        val category = notif?.category
        val isGroupSummary = notif != null && (notif.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0

        AppLog.i(
            TAG,
            "DIAGNOSTIC: Notification pkg=$pkg ACCEPTED (id=${sbn.id}, tag=${sbn.tag}, key=${sbn.key}, category=$category, isGroupSummary=$isGroupSummary)"
        )

        serviceScope.launch {
            try {
                val parsedEntities = NotificationParser.parseStatusBarNotification(sbn)
                AppLog.i(TAG, "DIAGNOSTIC: Parser extracted ${parsedEntities.size} entities for pkg=$pkg")

                // Resolve any generic titles ("WhatsApp Chat", "WhatsApp", etc.) before avatar extraction and saving
                val resolvedEntities = parsedEntities.map { entity ->
                    app.notificationRepository.resolveGenericConversationTitle(entity)
                }

                // Extract and save contact profile picture (DP / PFP) for the resolved conversation and sender
                val convForAvatar = resolvedEntities.firstOrNull()?.conversationTitle
                val senderForAvatar = resolvedEntities.firstOrNull()?.senderName
                if (!convForAvatar.isNullOrBlank() && !NotificationMessageEntity.isGenericConversationTitle(convForAvatar)) {
                    com.wamemory.app.util.AvatarHelper.extractAndSaveAvatar(
                        context = applicationContext,
                        sbn = sbn,
                        conversationTitle = convForAvatar,
                        packageName = pkg,
                        targetSender = senderForAvatar
                    )
                }

                var hasMedia = false

                val eligibleMediaHints = setOf(
                    NotificationMessageEntity.MEDIA_HINT_PHOTO,
                    NotificationMessageEntity.MEDIA_HINT_VIDEO,
                    NotificationMessageEntity.MEDIA_HINT_STICKER,
                    NotificationMessageEntity.MEDIA_HINT_VOICE,
                    NotificationMessageEntity.MEDIA_HINT_AUDIO,
                    NotificationMessageEntity.MEDIA_HINT_DOCUMENT
                )

                // First find an entity that explicitly detected a media keyword
                var targetMediaIndex = resolvedEntities.indexOfLast { it.mediaTypeHint in eligibleMediaHints }

                // If no entity had a keyword, the photo may have arrived with a custom caption or as a picture notification
                val hasPictureExtra = sbn.notification?.extras?.let { extras ->
                    extras.containsKey(android.app.Notification.EXTRA_PICTURE) ||
                    extras.containsKey("android.pictureIcon")
                } == true

                if (targetMediaIndex == -1 && hasPictureExtra && resolvedEntities.isNotEmpty()) {
                    val lastNonDeleted = resolvedEntities.indexOfLast {
                        it.status != NotificationMessageEntity.STATUS_DELETED_NOTICE &&
                        !it.messageText.contains("deleted", ignoreCase = true) &&
                        !it.messageText.contains("unsent", ignoreCase = true)
                    }
                    targetMediaIndex = if (lastNonDeleted != -1) lastNonDeleted else resolvedEntities.lastIndex
                }

                val targetEntity = if (targetMediaIndex != -1) resolvedEntities.getOrNull(targetMediaIndex) else resolvedEntities.lastOrNull()
                val targetFingerprint = targetEntity?.fingerprint ?: sbn.key ?: ""
                val targetTimestamp = targetEntity?.timestamp ?: sbn.postTime

                // Extract media thumbnail/preview from notification payload once per SBN using target entity's identity
                val extracted = com.wamemory.app.util.NotificationMediaExtractor
                    .extractAndSaveThumbnail(
                        context = applicationContext,
                        sbn = sbn,
                        entityFingerprint = targetFingerprint,
                        messageTimestamp = targetTimestamp,
                        postTimeMillis = sbn.postTime
                    )

                val validThumb = extracted.thumbnailPath?.takeIf {
                    !com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath(it)
                }

                // If a thumbnail was successfully extracted, ensure targetMediaIndex points to the latest incoming message
                if (validThumb != null && targetMediaIndex == -1 && resolvedEntities.isNotEmpty()) {
                    targetMediaIndex = resolvedEntities.lastIndex
                }

                val entitiesWithThumbs = resolvedEntities.mapIndexed { index, entity ->
                    val safeFp = entity.fingerprint.take(12)
                    // Privacy-safe entity logging: never log sender name, conversation title, or message text
                    AppLog.i(
                        TAG,
                        "DIAGNOSTIC: Parsed entity pkg=${entity.packageName}, isGroup=${entity.isGroup}, status=${entity.status}, mediaHint=${entity.mediaTypeHint}, fp=$safeFp, textLen=${entity.messageText.length}, hasSender=${entity.senderName.isNotBlank()}, hasConv=${entity.conversationTitle.isNotBlank()}"
                    )

                    // Attach extracted thumbnail path only to the target media entity (never repeat on history or attach avatars)
                    var entityWithThumb = if (index == targetMediaIndex && validThumb != null) {
                        entity.copy(thumbnailPath = validThumb)
                    } else {
                        entity
                    }

                    // Upgrade mediaTypeHint if a picture thumbnail was captured for a custom caption / unhinted message
                    if (index == targetMediaIndex && validThumb != null &&
                        (entityWithThumb.mediaTypeHint == null || entityWithThumb.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE)) {
                        val defaultHint = if (entityWithThumb.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                            (entityWithThumb.messageText.contains("post", ignoreCase = true) || entityWithThumb.messageText.contains("reel", ignoreCase = true))) {
                            NotificationMessageEntity.MEDIA_HINT_VIDEO
                        } else {
                            NotificationMessageEntity.MEDIA_HINT_PHOTO
                        }
                        entityWithThumb = entityWithThumb.copy(mediaTypeHint = defaultHint)
                    }

                    if (entityWithThumb.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                        hasMedia = true
                    }
                    entityWithThumb
                }

                val insertResults = app.notificationRepository.saveNotifications(entitiesWithThumbs)
                AppLog.i(
                    TAG,
                    "DIAGNOSTIC: Notification save completed sourceKeyHash=${key.hashCode()}, " +
                        "parsed=${entitiesWithThumbs.size}, resultIds=${insertResults.joinToString(",")}" 
                )

                if (validThumb != null) {
                    val targetConv = convForAvatar ?: parsedEntities.firstOrNull()?.conversationTitle
                    val mediaHint = parsedEntities.firstOrNull { it.mediaTypeHint in eligibleMediaHints }?.mediaTypeHint
                    val time = parsedEntities.firstOrNull()?.timestamp ?: sbn.postTime
                    app.mediaRepository.registerLocalMediaFile(
                        filePath = validThumb,
                        conversationTitle = targetConv,
                        mediaTypeHint = mediaHint,
                        timestamp = time
                    )
                }

                val shouldAutoScan = app.settingsRepository.settings.value.isAutoMediaScanEnabled ||
                        app.mediaRepository.hasAccessibleMediaSources()

                if (hasMedia && shouldAutoScan) {
                    AppLog.d(TAG, "Media notification detected; launching ultra-fast instant & multi-pass archive to secure file before sender can delete it")
                    // Immediate multi-pass scan:
                    // Pass 0: 0ms (INSTANT - captures files written prior to or immediately with the notification)
                    // Pass 1: +100ms (100ms)
                    // Pass 2: +200ms (300ms)
                    // Pass 3: +300ms (600ms)
                    // Pass 4: +400ms (1000ms = 1.0s)
                    // Pass 5: +500ms (1500ms = 1.5s)
                    // Pass 6: +500ms (2000ms = 2.0s) -> Captured within 2 seconds!
                    // Pass 7: +700ms (2700ms)
                    // Pass 8: +1000ms (3700ms)
                    // Pass 9: +1500ms (5200ms)
                    serviceScope.launch {
                        try {
                            val instantArchived = app.mediaRepository.scanAndArchiveFolders()
                            if (instantArchived > 0) {
                                AppLog.i(TAG, "Instant pass (0ms) successfully archived $instantArchived incoming media files!")
                            }
                        } catch (_: Exception) {}

                        val rapidIntervals = listOf(100L, 200L, 300L, 400L, 500L, 500L, 700L, 1000L, 1500L)
                        for (waitMs in rapidIntervals) {
                            kotlinx.coroutines.delay(waitMs)
                            try {
                                val archived = app.mediaRepository.scanAndArchiveFolders()
                                if (archived > 0) {
                                    AppLog.i(TAG, "Rapid pass (wait=${waitMs}ms) successfully archived $archived incoming media files before possible deletion!")
                                }
                            } catch (_: Exception) {}
                        }
                    }
                    com.wamemory.app.worker.MediaArchiveWorker.enqueueMediaNotificationScan(app, delaySeconds = 2L)
                } else if (hasMedia) {
                    AppLog.d(TAG, "Media notification detected, but no folders connected and auto-scan disabled; skipping auto-scan")
                }

                // If a deletion notice arrives, trigger an immediate emergency micro-burst in case WhatsApp is about to purge the file
                val isDeletedNotice = parsedEntities.any {
                    it.status == NotificationMessageEntity.STATUS_DELETED_NOTICE ||
                    it.messageText.contains("deleted", ignoreCase = true) ||
                    it.messageText.contains("unsent", ignoreCase = true)
                }
                if (isDeletedNotice && shouldAutoScan) {
                    AppLog.i(TAG, "Deletion notice received; triggering emergency instant media pass to secure file")
                    serviceScope.launch {
                        try {
                            app.mediaRepository.scanAndArchiveFolders()
                            val emergencyIntervals = listOf(100L, 200L, 300L, 500L, 800L)
                            for (waitMs in emergencyIntervals) {
                                kotlinx.coroutines.delay(waitMs)
                                app.mediaRepository.scanAndArchiveFolders()
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                AppLog.e(TAG, "DIAGNOSTIC: Error handling notification for pkg=$pkg", e)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn == null) return
        if (sbn.packageName == NotificationMessageEntity.PKG_WHATSAPP ||
            sbn.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS ||
            sbn.packageName == NotificationMessageEntity.PKG_INSTAGRAM
        ) {
            AppLog.d(TAG, "Notification removed by system/user: pkg=${sbn.packageName}, key=${sbn.key}, id=${sbn.id}")
            // Truthful archive design: never delete already-captured archived records on notification dismissal
        }
    }

    companion object {
        private const val TAG = "WhatsAppNotificationListenerService"

        private val _isConnected = MutableStateFlow(false)
        val isConnected = _isConnected.asStateFlow()

        /**
         * Checks whether notification listener permission is granted by the system.
         */
        fun isPermissionGranted(context: Context): Boolean {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false

            val expectedComponent = ComponentName(context, WhatsAppNotificationListenerService::class.java).flattenToString()
            return enabledListeners.contains(expectedComponent)
        }

        fun rebindService(context: Context) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N && isPermissionGranted(context)) {
                try {
                    val component = ComponentName(context, WhatsAppNotificationListenerService::class.java)
                    requestRebind(component)
                    AppLog.i(TAG, "DIAGNOSTIC: Explicitly requested service rebind from system")
                } catch (e: Exception) {
                    AppLog.w(TAG, "requestRebind failed: ${e.message}")
                }
            }
        }

        /**
         * Forces Android to drop and re-create its binding to the listener.
         * Toggling the component enabled state makes NotificationManagerService
         * re-scan listeners, which recovers cases where the system silently stopped
         * binding (common after app updates and on aggressive OEM ROMs).
         * The user's notification access grant is NOT affected.
         */
        fun forceRebind(context: Context) {
            if (!isPermissionGranted(context)) return
            val component = ComponentName(context, WhatsAppNotificationListenerService::class.java)
            try {
                val pm = context.packageManager
                pm.setComponentEnabledSetting(
                    component,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP
                )
                pm.setComponentEnabledSetting(
                    component,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP
                )
                Log.i("WAM_DIAG", "forceRebind: toggled listener component to force system rebind")
            } catch (e: Exception) {
                AppLog.w(TAG, "forceRebind toggle failed: ${e.message}")
            }
            rebindService(context)
        }

        /**
         * Ensures the listener service is bound if notification access is granted.
         * Safe to call repeatedly on app resume, boot, or background maintenance.
         */
        fun ensureListenerBound(context: Context, scope: CoroutineScope? = null) {
            val appContext = context.applicationContext
            if (!isPermissionGranted(appContext)) return

            val targetScope = scope ?: CoroutineScope(Dispatchers.Default)
            targetScope.launch {
                if (!_isConnected.value) {
                    Log.w("WAM_DIAG", "ensureListenerBound: Access granted but listener NOT connected -> attempting rebind")
                    rebindService(appContext)
                    kotlinx.coroutines.delay(2_500)
                    if (!_isConnected.value && isPermissionGranted(appContext)) {
                        Log.w("WAM_DIAG", "ensureListenerBound: Still not connected -> forcing component toggle rebind")
                        forceRebind(appContext)
                    }
                }
            }
        }
    }
}
