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
import java.util.concurrent.ConcurrentHashMap

class WhatsAppNotificationListenerService : NotificationListenerService() {

    private data class ActiveCallSession(
        val packageName: String,
        val conversationId: String,
        val callTypeLabel: String,
        val isOutgoing: Boolean,
        val wasAnswered: Boolean,
        val answeredAtMillis: Long,
        val startedAtMillis: Long,
        val rowId: Long
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val activeCallSessions = ConcurrentHashMap<String, ActiveCallSession>()

    override fun onCreate() {
        super.onCreate()
        AppLog.d(TAG, "WhatsAppNotificationListenerService created")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        android.util.Log.i("WAM_DIAG", "onListenerConnected: NotificationListenerService is BOUND and CONNECTED by Android system")
        AppLog.i(TAG, "DIAGNOSTIC: Notification listener connected successfully")
        // Recover any notifications already sitting in the tray across OEM listener restarts
        try {
            val existing = activeNotifications
            if (!existing.isNullOrEmpty()) {
                for (sbn in existing) {
                    if (sbn != null && NotificationParser.isSupportedPackage(sbn.packageName)) {
                        handlePostedNotification(sbn)
                    }
                }
            }
        } catch (t: Throwable) {
            AppLog.w(TAG, "Could not sync active notifications on connect: ${t.message}")
        }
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
        handlePostedNotification(sbn)
    }

    private fun handlePostedNotification(sbn: StatusBarNotification) {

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
                if (app.settingsRepository.settings.value.isCallLogCaptureEnabled) {
                    val callResults = NotificationParser.parseCallStatusBarNotification(sbn)
                    if (callResults.isNotEmpty()) {
                        handleParsedCallNotifications(sbn, callResults)
                        return@launch
                    }
                }

                val knownIgSelfHandles = if (pkg == NotificationMessageEntity.PKG_INSTAGRAM) {
                    val extras = sbn.notification?.extras
                    val sub = extras?.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT)?.toString()
                    val selfDisp = extras?.getCharSequence("android.selfDisplayName")?.toString()
                    val rawTitle = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
                    val prefixHandle = rawTitle?.let {
                        Regex("^\\((_[a-zA-Z0-9._]{1,29}|[a-zA-Z0-9._]*[._][a-zA-Z0-9._]{2,29})\\)\\s+")
                            .find(it)?.groupValues?.getOrNull(1)
                    }
                    val messagingUser = try {
                        sbn.notification?.let {
                            androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it)?.user?.name?.toString()
                        }
                    } catch (_: Exception) { null }
                    val discovered = listOfNotNull(sub, selfDisp, prefixHandle, messagingUser)
                    if (discovered.isNotEmpty()) {
                        app.settingsRepository.recordInstagramHandles(discovered)
                    }
                    app.settingsRepository.getKnownInstagramHandles()
                } else emptySet()

                val parsedEntities = NotificationParser.parseStatusBarNotification(sbn, extraSelfNames = knownIgSelfHandles)
                AppLog.i(TAG, "DIAGNOSTIC: Parser extracted ${parsedEntities.size} entities for pkg=$pkg")

                // Resolve any generic titles ("WhatsApp Chat", "WhatsApp", etc.) before avatar extraction and saving
                val resolvedEntities = parsedEntities.map { entity ->
                    app.notificationRepository.resolveGenericConversationTitle(entity)
                }

                // Extract and save contact profile picture (DP / PFP) for the resolved conversation and sender
                val primaryEntity = resolvedEntities.firstOrNull()
                val convForAvatar = primaryEntity?.conversationTitle
                val senderForAvatar = primaryEntity?.senderName
                val isGroupForAvatar = primaryEntity?.isGroup == true
                if (!convForAvatar.isNullOrBlank() &&
                    !NotificationMessageEntity.isGenericConversationTitle(convForAvatar) &&
                    !NotificationParser.isSelfName(convForAvatar, extraSelfNames = knownIgSelfHandles)
                ) {
                    com.wamemory.app.util.AvatarHelper.extractAndSaveAvatar(
                        context = applicationContext,
                        sbn = sbn,
                        conversationTitle = convForAvatar,
                        packageName = pkg,
                        targetSender = senderForAvatar,
                        isGroup = isGroupForAvatar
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
                val isMediaOrViewOnce = targetMediaIndex != -1 || targetEntity?.isViewOnce == true

                val perIndexThumb = HashMap<Int, String>(resolvedEntities.size)
                val perIndexViewOncePath = HashMap<Int, String>(resolvedEntities.size)
                var latestMediaEntityIndex = targetMediaIndex

                resolvedEntities.forEachIndexed { idx, entity ->
                    val isWaFamily = entity.packageName == NotificationMessageEntity.PKG_WHATSAPP ||
                        entity.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
                    val isViewOnceEntity = entity.isViewOnce ||
                        (entity.status != NotificationMessageEntity.STATUS_DELETED_NOTICE &&
                            NotificationParser.isExplicitViewOnceMarker(entity.messageText))

                    if (isWaFamily && isViewOnceEntity) {
                        val voPath = com.wamemory.app.util.NotificationMediaExtractor
                            .extractViewOncePreview(
                                context = applicationContext,
                                sbn = sbn,
                                entityFingerprint = entity.fingerprint,
                                messageTimestamp = entity.timestamp.takeIf { it > 0L } ?: sbn.postTime,
                                postTimeMillis = sbn.postTime,
                                conversationTitle = entity.conversationTitle.ifBlank { convForAvatar },
                                senderName = entity.senderName
                            )
                        if (!voPath.isNullOrBlank()) {
                            perIndexViewOncePath[idx] = voPath
                            if (latestMediaEntityIndex == -1) latestMediaEntityIndex = idx
                        }
                    } else if (entity.mediaTypeHint in eligibleMediaHints || idx == targetMediaIndex) {
                        val isLatest = idx == targetMediaIndex || idx == resolvedEntities.lastIndex
                        val perMsgExtracted = com.wamemory.app.util.NotificationMediaExtractor
                            .extractAndSaveThumbnail(
                                context = applicationContext,
                                sbn = sbn,
                                entityFingerprint = entity.fingerprint,
                                messageTimestamp = entity.timestamp.takeIf { it > 0L } ?: sbn.postTime,
                                postTimeMillis = sbn.postTime,
                                conversationTitle = entity.conversationTitle.ifBlank { convForAvatar },
                                isMediaOrViewOnce = isLatest && isMediaOrViewOnce
                            )
                        val validPerThumb = perMsgExtracted.thumbnailPath?.takeIf {
                            !com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath(it)
                        }
                        if (validPerThumb != null) {
                            perIndexThumb[idx] = validPerThumb
                            if (latestMediaEntityIndex == -1) latestMediaEntityIndex = idx
                        }
                    }
                }

                val entitiesWithThumbs = resolvedEntities.mapIndexed { index, entity ->
                    val safeFp = entity.fingerprint.take(12)
                    // Privacy-safe entity logging: never log sender name, conversation title, or message text
                    AppLog.i(
                        TAG,
                        "DIAGNOSTIC: Parsed entity pkg=${entity.packageName}, isGroup=${entity.isGroup}, status=${entity.status}, mediaHint=${entity.mediaTypeHint}, isViewOnce=${entity.isViewOnce}, fp=$safeFp, textLen=${entity.messageText.length}, hasSender=${entity.senderName.isNotBlank()}, hasConv=${entity.conversationTitle.isNotBlank()}"
                    )

                    val matchedThumb = perIndexThumb[index]
                    val matchedViewOncePath = perIndexViewOncePath[index]
                    val resolvedIsViewOnce = entity.isViewOnce ||
                        (entity.status != NotificationMessageEntity.STATUS_DELETED_NOTICE &&
                            NotificationParser.isExplicitViewOnceMarker(entity.messageText))
                    var entityWithThumb = entity.copy(
                        isViewOnce = resolvedIsViewOnce,
                        thumbnailPath = matchedThumb ?: entity.thumbnailPath,
                        viewOnceLocalPath = matchedViewOncePath ?: entity.viewOnceLocalPath
                    )

                    // Upgrade mediaTypeHint if a picture thumbnail or View Once photo was captured for an unhinted message
                    if ((matchedThumb != null || !matchedViewOncePath.isNullOrBlank()) &&
                        (entityWithThumb.mediaTypeHint == null || entityWithThumb.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE)
                    ) {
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
                if (app.settingsRepository.settings.value.isAiSemanticSearchEnabled && insertResults.any { it > 0L }) {
                    com.wamemory.app.worker.AiIndexingWorker.enqueueIncremental(app, delaySeconds = 5L)
                }
                AppLog.i(
                    TAG,
                    "DIAGNOSTIC: Notification save completed sourceKeyHash=${key.hashCode()}, " +
                        "parsed=${entitiesWithThumbs.size}, resultIds=${insertResults.joinToString(",")}" 
                )

                perIndexThumb.forEach { (idx, thumbPath) ->
                    val ent = entitiesWithThumbs.getOrNull(idx)
                    app.mediaRepository.registerLocalMediaFile(
                        filePath = thumbPath,
                        conversationTitle = ent?.conversationTitle ?: convForAvatar,
                        mediaTypeHint = ent?.mediaTypeHint,
                        timestamp = ent?.timestamp ?: sbn.postTime
                    )
                }

                val shouldAutoScan = app.settingsRepository.settings.value.isAutoMediaScanEnabled ||
                        app.mediaRepository.hasAccessibleMediaSources()

                // Bounded arrival capture for View Once photos when WhatsApp exposes no notification preview
                entitiesWithThumbs.forEachIndexed { idx, ent ->
                    val isWaFamily = ent.packageName == NotificationMessageEntity.PKG_WHATSAPP ||
                        ent.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
                    val needsViewOnceArrivalCapture = isWaFamily &&
                        ent.isViewOnce &&
                        ent.viewOnceLocalPath.isNullOrBlank() &&
                        ent.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_VIDEO
                    if (needsViewOnceArrivalCapture) {
                        val savedId = insertResults.getOrNull(idx)?.takeIf { it > 0L }
                        if (savedId != null) {
                            val targetTs = if (ent.timestamp > 0L) ent.timestamp else sbn.postTime
                            serviceScope.launch {
                                if (!app.mediaRepository.hasAccessibleImageSources()) {
                                    return@launch
                                }
                                val delays = listOf(500L, 1500L, 3000L)
                                for ((attempt, waitMs) in delays.withIndex()) {
                                    kotlinx.coroutines.delay(waitMs)
                                    try {
                                        val capturedVoPath = app.mediaRepository.captureViewOnceImageInWindow(
                                            timestampMillis = targetTs,
                                            conversationTitle = ent.conversationTitle,
                                            packageName = ent.packageName,
                                            messageId = savedId
                                        )
                                        if (!capturedVoPath.isNullOrBlank()) {
                                            AppLog.i(TAG, "Captured View Once image on attempt ${attempt + 1}/${delays.size} -> $capturedVoPath (msgId=$savedId)")
                                            return@launch
                                        }
                                    } catch (e: Exception) {
                                        AppLog.w(TAG, "View Once image arrival attempt ${attempt + 1} failed: ${e.message}")
                                    }
                                }
                            }
                        }
                    }
                }

                // Dedicated voice note capture loop: wait 2s per attempt (up to 5x = 10s),
                // match newest .opus within ±30s, copy to filesDir/voice_notes/, and attach to DB message.
                entitiesWithThumbs.forEachIndexed { idx, ent ->
                    val isVoiceOrAudio = ent.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VOICE ||
                        ent.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_AUDIO
                    if (isVoiceOrAudio && ent.packageName != NotificationMessageEntity.PKG_INSTAGRAM) {
                        val savedId = insertResults.getOrNull(idx)?.takeIf { it > 0L }
                        val targetTs = if (ent.timestamp > 0L) ent.timestamp else sbn.postTime
                        serviceScope.launch {
                            val accessStatus = app.mediaRepository.getVoiceNoteAccessStatus()
                            if (!accessStatus.hasAnyAccess) {
                                AppLog.d(TAG, "Voice note arrival capture skipped: no All Files, SAF folder, or READ_MEDIA_AUDIO permission")
                                return@launch
                            }
                            repeat(5) { attempt ->
                                kotlinx.coroutines.delay(2_000L)
                                try {
                                    val capturedPath = app.mediaRepository.captureVoiceNoteInWindow(
                                        timestampMillis = targetTs,
                                        conversationTitle = ent.conversationTitle,
                                        packageName = ent.packageName,
                                        messageId = savedId,
                                        windowMillis = com.wamemory.app.data.repository.MediaRepository.VOICE_NOTE_ARRIVAL_WINDOW_MS
                                    )
                                    if (!capturedPath.isNullOrBlank()) {
                                        AppLog.i(TAG, "Captured voice note on attempt ${attempt + 1}/5 -> $capturedPath (msgId=$savedId)")
                                        return@launch
                                    }
                                } catch (e: Exception) {
                                    AppLog.w(TAG, "Voice note capture attempt ${attempt + 1} failed: ${e.message}")
                                }
                            }
                        }
                    }
                }

                if (hasMedia && shouldAutoScan) {
                    val scanTargetType = when (targetEntity?.mediaTypeHint) {
                        NotificationMessageEntity.MEDIA_HINT_VOICE,
                        NotificationMessageEntity.MEDIA_HINT_AUDIO -> com.wamemory.app.data.local.entity.MediaFileEntity.TYPE_AUDIO
                        NotificationMessageEntity.MEDIA_HINT_VIDEO -> com.wamemory.app.data.local.entity.MediaFileEntity.TYPE_VIDEO
                        NotificationMessageEntity.MEDIA_HINT_PHOTO -> com.wamemory.app.data.local.entity.MediaFileEntity.TYPE_IMAGE
                        else -> null
                    }
                    if (scanTargetType != com.wamemory.app.data.local.entity.MediaFileEntity.TYPE_AUDIO) {
                        AppLog.d(TAG, "Media notification detected (type=$scanTargetType); launching urgent newest-first archive passes")
                        serviceScope.launch {
                            val recentCutoff = System.currentTimeMillis() - 10 * 60_000L
                            val scanIntervals = listOf(0L, 300L, 900L, 2000L, 4500L)
                            for (waitMs in scanIntervals) {
                                if (waitMs > 0L) kotlinx.coroutines.delay(waitMs)
                                try {
                                    val archived = app.mediaRepository.scanAndArchiveFolders(
                                        targetMediaType = scanTargetType,
                                        urgentRecentOnlyMillis = recentCutoff
                                    )
                                    if (archived > 0) {
                                        AppLog.i(TAG, "Urgent pass (wait=${waitMs}ms, type=$scanTargetType) archived $archived incoming media files")
                                        break
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                        com.wamemory.app.worker.MediaArchiveWorker.enqueueMediaNotificationScan(app, delaySeconds = 1L)
                    }
                } else if (hasMedia) {
                    AppLog.d(TAG, "Media notification detected, but no folders connected and auto-scan disabled; skipping auto-scan")
                }

                // If a deletion notice arrives, trigger an immediate emergency micro-burst in case WhatsApp is about to purge the file
                val isDeletedNotice = parsedEntities.any {
                    NotificationMessageEntity.isDeletedNotice(it.status, it.mediaTypeHint, it.messageText)
                }
                if (isDeletedNotice && shouldAutoScan) {
                    AppLog.i(TAG, "Deletion notice received; triggering emergency instant media pass to secure file")
                    serviceScope.launch {
                        try {
                            val urgentCutoff = System.currentTimeMillis() - 15 * 60_000L
                            app.mediaRepository.scanAndArchiveFolders(urgentRecentOnlyMillis = urgentCutoff)
                            val emergencyIntervals = listOf(350L, 1000L)
                            for (waitMs in emergencyIntervals) {
                                kotlinx.coroutines.delay(waitMs)
                                app.mediaRepository.scanAndArchiveFolders(urgentRecentOnlyMillis = urgentCutoff)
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
            val sessionKey = sbn.key ?: "${sbn.packageName}|${sbn.id}|${sbn.tag}"
            val endedCall = activeCallSessions.remove(sessionKey)
            if (endedCall != null) {
                val endedAtMillis = System.currentTimeMillis()
                val startForDuration = if (endedCall.wasAnswered && endedCall.answeredAtMillis > 0L) {
                    endedCall.answeredAtMillis
                } else {
                    endedCall.startedAtMillis
                }
                val app = applicationContext as WAMemoryApplication
                serviceScope.launch {
                    try {
                        app.notificationRepository.finalizeCallLogDuration(
                            packageName = endedCall.packageName,
                            conversationId = endedCall.conversationId,
                            rowId = endedCall.rowId,
                            startedAtMillis = startForDuration,
                            endedAtMillis = endedAtMillis,
                            callTypeLabel = endedCall.callTypeLabel,
                            wasAnswered = endedCall.wasAnswered,
                            isOutgoing = endedCall.isOutgoing
                        )
                    } catch (e: Exception) {
                        AppLog.e(TAG, "Failed finalizing call log duration", e)
                    }
                }
            }
            // Truthful archive design: never delete already-captured archived records on notification dismissal
        }
    }

    private suspend fun handleParsedCallNotifications(
        sbn: StatusBarNotification,
        callResults: List<CallParseResult>
    ) {
        val app = applicationContext as WAMemoryApplication
        val sessionKey = sbn.key ?: "${sbn.packageName}|${sbn.id}|${sbn.tag}"
        val now = System.currentTimeMillis()

        for (result in callResults) {
            if (!result.isLiveCall) {
                val resolvedEntity = app.notificationRepository.resolveGenericConversationTitle(result.entity)
                if (!NotificationMessageEntity.isGenericConversationTitle(resolvedEntity.conversationTitle)) {
                    com.wamemory.app.util.AvatarHelper.extractAndSaveAvatar(
                        context = applicationContext,
                        sbn = sbn,
                        conversationTitle = resolvedEntity.conversationTitle,
                        packageName = resolvedEntity.packageName,
                        targetSender = resolvedEntity.senderName,
                        isGroup = resolvedEntity.isGroup
                    )
                }
                app.notificationRepository.upsertCallLog(resolvedEntity)
                continue
            }

            val existing = activeCallSessions[sessionKey]
            val resolvedEntity = app.notificationRepository.resolveGenericConversationTitle(result.entity)
            if (existing != null &&
                existing.conversationId == resolvedEntity.conversationId &&
                existing.callTypeLabel == result.callTypeLabel &&
                existing.wasAnswered == result.isAnsweredOngoing
            ) {
                // Skip redundant 1-second timer redraws during an active call
                continue
            }

            if (existing == null && !NotificationMessageEntity.isGenericConversationTitle(resolvedEntity.conversationTitle)) {
                com.wamemory.app.util.AvatarHelper.extractAndSaveAvatar(
                    context = applicationContext,
                    sbn = sbn,
                    conversationTitle = resolvedEntity.conversationTitle,
                    packageName = resolvedEntity.packageName,
                    targetSender = resolvedEntity.senderName,
                    isGroup = resolvedEntity.isGroup
                )
            }

            val savedId = app.notificationRepository.upsertCallLog(resolvedEntity)
            val savedConvId = if (savedId > 0L) {
                app.notificationRepository.getMessageConversationId(savedId) ?: resolvedEntity.conversationId
            } else {
                resolvedEntity.conversationId
            }

            val wasAnsweredNow = existing?.wasAnswered == true || result.isAnsweredOngoing
            val answeredAt = when {
                existing?.wasAnswered == true && existing.answeredAtMillis > 0L -> existing.answeredAtMillis
                result.isAnsweredOngoing -> now
                else -> 0L
            }

            activeCallSessions[sessionKey] = ActiveCallSession(
                packageName = resolvedEntity.packageName,
                conversationId = savedConvId,
                callTypeLabel = result.callTypeLabel,
                isOutgoing = existing?.isOutgoing ?: result.isOutgoing,
                wasAnswered = wasAnsweredNow,
                answeredAtMillis = answeredAt,
                startedAtMillis = existing?.startedAtMillis ?: resolvedEntity.timestamp,
                rowId = savedId.takeIf { it > 0L } ?: (existing?.rowId ?: -1L)
            )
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
