package com.wamemory.app.data.repository

import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.dao.NotificationStats
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.util.AppLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar

class NotificationRepository(
    private val notificationDao: NotificationDao
) {
    private val saveMutex = Mutex()

    val conversationSummaries: Flow<List<ConversationSummary>> =
        notificationDao.getConversationSummaries().map { list ->
            AppLog.i(
                TAG,
                "DIAGNOSTIC: Conversation-list query emitted ${list.size} conversations: " +
                        list.joinToString("; ") { "convLen=${it.conversationTitle.length}, pkg=${it.packageName}, count=${it.messageCount}, unread=${it.unreadCount}, ts=${it.latestTimestamp}" }
            )
            list
        }

    val allNotifications: Flow<List<NotificationMessageEntity>> =
        notificationDao.getAllNotifications().map { list ->
            AppLog.i(TAG, "DIAGNOSTIC: All-notifications query emitted ${list.size} messages")
            list
        }

    fun getMessagesForConversation(conversationTitle: String, packageName: String? = null): Flow<List<NotificationMessageEntity>> {
        return notificationDao.getMessagesByConversation(conversationTitle, packageName).map { list ->
            val sorted = list.sortedWith(NotificationMessageEntity.OLDEST_FIRST_COMPARATOR)
            AppLog.i(
                TAG,
                "DIAGNOSTIC: Messages query emitted ${sorted.size} messages for convLen=${conversationTitle.length}, pkg=$packageName: " +
                        sorted.joinToString("; ") { "id=${it.id}, status=${it.status}, ts=${it.timestamp}, hasTag=${it.notificationTag != null}" }
            )
            sorted
        }
    }

    fun getStats(): Flow<NotificationStats> {
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return notificationDao.getStats(calendar.timeInMillis)
    }

    fun search(
        query: String,
        packageName: String? = null,
        senderName: String? = null,
        startTime: Long? = null,
        endTime: Long? = null,
        isDeleted: Boolean? = null,
        isEdited: Boolean? = null
    ): Flow<List<NotificationMessageEntity>> {
        return notificationDao.searchNotifications(
            query = query.trim(),
            packageName = packageName,
            senderName = if (senderName.isNullOrBlank()) null else senderName.trim(),
            startTime = startTime,
            endTime = endTime,
            isDeleted = isDeleted,
            isEdited = isEdited
        )
    }

    suspend fun saveNotifications(candidates: List<NotificationMessageEntity>): List<Long> = saveMutex.withLock {
        if (candidates.isEmpty()) return emptyList()
        val results = mutableListOf<Long>()
        val batchInserted = mutableListOf<NotificationMessageEntity>()

        for ((index, candidate) in candidates.withIndex()) {
            val isHistoryItem = candidates.size > 1 && index < candidates.size - 1
            val id = saveSingleCandidateLocked(candidate, isHistoryItem, batchInserted)
            results.add(id)
        }
        return results
    }

    suspend fun saveNotification(candidate: NotificationMessageEntity): Long = saveMutex.withLock {
        saveSingleCandidateLocked(candidate, isHistoryItem = false, batchInserted = mutableListOf())
    }

    suspend fun resolveGenericConversationTitle(entity: NotificationMessageEntity): NotificationMessageEntity {
        if (!NotificationMessageEntity.isGenericConversationTitle(entity.conversationTitle)) {
            return entity
        }

        // 1. Try resolving using notificationTag (WhatsApp uniquely tags each conversation with a chat hash)
        val tag = entity.notificationTag?.trim()
        if (!tag.isNullOrBlank()) {
            val matchedTitle = notificationDao.findNonGenericConversationByTag(entity.packageName, tag)
            if (!matchedTitle.isNullOrBlank()) {
                AppLog.i(TAG, "DIAGNOSTIC: Resolved generic title '${entity.conversationTitle}' to '$matchedTitle' via notificationTag")
                return entity.copy(
                    conversationTitle = matchedTitle,
                    groupTitle = if (entity.isGroup) matchedTitle else null
                ).withUpdatedFingerprints()
            }
        }

        // 2. Try resolving using notificationKey
        val key = entity.notificationKey.trim()
        if (key.isNotBlank()) {
            val matchedTitle = notificationDao.findNonGenericConversationByKey(entity.packageName, key)
            if (!matchedTitle.isNullOrBlank()) {
                AppLog.i(TAG, "DIAGNOSTIC: Resolved generic title '${entity.conversationTitle}' to '$matchedTitle' via notificationKey")
                return entity.copy(
                    conversationTitle = matchedTitle,
                    groupTitle = if (entity.isGroup) matchedTitle else null
                ).withUpdatedFingerprints()
            }
        }

        // 3. If senderName is a legitimate contact name (not self or generic)
        if (!NotificationMessageEntity.isGenericConversationTitle(entity.senderName) &&
            !com.wamemory.app.service.NotificationParser.isSelfName(entity.senderName)
        ) {
            AppLog.i(TAG, "DIAGNOSTIC: Resolved generic title '${entity.conversationTitle}' to sender '${entity.senderName}'")
            return entity.copy(
                conversationTitle = entity.senderName,
                groupTitle = if (entity.isGroup) entity.senderName else null
            ).withUpdatedFingerprints()
        }

        // 4. For outgoing replies (sender is "You" or conversation is "You"), find the recent active conversation around this time
        if (com.wamemory.app.service.NotificationParser.isSelfName(entity.senderName) ||
            com.wamemory.app.service.NotificationParser.isSelfName(entity.conversationTitle)
        ) {
            val timeWindow = 10 * 60 * 1000L // 10 minutes
            val minTime = entity.timestamp - timeWindow
            val maxTime = entity.timestamp + 60 * 1000L
            val recentConv = notificationDao.findRecentActiveConversation(entity.packageName, minTime, maxTime)
            if (!recentConv.isNullOrBlank()) {
                AppLog.i(TAG, "DIAGNOSTIC: Resolved generic title '${entity.conversationTitle}' for outgoing reply to recent conversation '$recentConv'")
                return entity.copy(
                    conversationTitle = recentConv,
                    groupTitle = if (entity.isGroup) recentConv else null
                ).withUpdatedFingerprints()
            }
        }

        return entity
    }

    private fun NotificationMessageEntity.withUpdatedFingerprints(): NotificationMessageEntity {
        val newFp = NotificationMessageEntity.generateFingerprint(
            packageName = packageName,
            conversationTitle = conversationTitle,
            senderName = senderName,
            messageText = messageText,
            timestamp = timestamp,
            notificationKey = notificationKey,
            postTimeMillis = postTimeMillis,
            isMessagingStyle = status != NotificationMessageEntity.STATUS_PREVIEW_HIDDEN
        )
        val newCaptureFp = NotificationMessageEntity.generateCaptureFingerprint(
            packageName = packageName,
            conversationTitle = conversationTitle,
            senderName = senderName,
            messageText = messageText,
            notificationKey = notificationKey,
            notificationId = notificationId,
            notificationTag = notificationTag,
            postTimeMillis = postTimeMillis.takeIf { it > 0 } ?: timestamp
        )
        return copy(fingerprint = newFp, captureFingerprint = newCaptureFp)
    }

    private suspend fun saveSingleCandidateLocked(
        candidate: NotificationMessageEntity,
        isHistoryItem: Boolean,
        batchInserted: MutableList<NotificationMessageEntity>
    ): Long {
        try {
            val resolvedCandidate = resolveGenericConversationTitle(candidate)
            val normalizedCandidate = resolvedCandidate.withCaptureFingerprint()
            AppLog.i(
                TAG,
                "DIAGNOSTIC: Insert candidate sourcePkg=${normalizedCandidate.packageName}, " +
                    "sourceKeyHash=${normalizedCandidate.notificationKey.hashCode()}, " +
                    "convLen=${normalizedCandidate.conversationTitle.length}, " +
                    "messageFp=${normalizedCandidate.fingerprint.take(12)}, " +
                    "captureFp=${normalizedCandidate.captureFingerprint.take(12)}, " +
                    "history=$isHistoryItem"
            )
            // Step 0: Check against entities just inserted earlier in the same batch
            val matchInBatch = batchInserted.find {
                it.captureFingerprint == normalizedCandidate.captureFingerprint ||
                (it.fingerprint.isNotBlank() && it.fingerprint == normalizedCandidate.fingerprint) ||
                isCorrelatedDuplicate(it, normalizedCandidate)
            }
            if (matchInBatch != null) {
                AppLog.i(TAG, "DIAGNOSTIC: Insert skipped reason=batch_duplicate existingId=${matchInBatch.id}")
                return matchInBatch.id
            }

            // This lookup is useful for diagnostics and avoids a needless failed insert.
            // The unique index below remains the authoritative race-safe guard.
            val existingByCapture = notificationDao.findByCaptureFingerprint(normalizedCandidate.captureFingerprint)
            if (existingByCapture != null) {
                val existingHasAuthTimestamp = existingByCapture.timestamp > 0 && existingByCapture.timestamp != existingByCapture.postTimeMillis
                val candidateHasAuthTimestamp = normalizedCandidate.timestamp > 0 && normalizedCandidate.timestamp != normalizedCandidate.postTimeMillis
                val isDistinctAuthoritative = existingHasAuthTimestamp && candidateHasAuthTimestamp && existingByCapture.timestamp != normalizedCandidate.timestamp

                if (!isDistinctAuthoritative) {
                    // A tagged MessagingStyle child has better source metadata than the
                    // untagged summary representation of the same captured event.
                    if (normalizedCandidate.notificationTag != null && existingByCapture.notificationTag == null) {
                        notificationDao.update(
                            existingByCapture.copy(
                                timestamp = normalizedCandidate.timestamp,
                                notificationKey = normalizedCandidate.notificationKey,
                                notificationTag = normalizedCandidate.notificationTag,
                                postTimeMillis = normalizedCandidate.postTimeMillis,
                                fingerprint = normalizedCandidate.fingerprint,
                                thumbnailPath = normalizedCandidate.thumbnailPath ?: existingByCapture.thumbnailPath,
                                mediaTypeHint = normalizedCandidate.mediaTypeHint ?: existingByCapture.mediaTypeHint
                            )
                        )
                    } else if (!normalizedCandidate.thumbnailPath.isNullOrBlank() && existingByCapture.thumbnailPath.isNullOrBlank()) {
                        val upgradedHint = if (normalizedCandidate.mediaTypeHint != null && normalizedCandidate.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                            normalizedCandidate.mediaTypeHint
                        } else existingByCapture.mediaTypeHint
                        notificationDao.update(existingByCapture.copy(thumbnailPath = normalizedCandidate.thumbnailPath, mediaTypeHint = upgradedHint))
                    }
                    AppLog.i(TAG, "DIAGNOSTIC: Insert skipped reason=capture_event existingId=${existingByCapture.id}")
                    return existingByCapture.id
                }
            }

            val candidate = normalizedCandidate

            // Filter out non-message noise notifications (upload progress, story uploads, calling, ringing, linking)
            if (com.wamemory.app.service.NotificationParser.isNonMessageContent(candidate.conversationTitle, candidate.messageText)) {
                AppLog.i(TAG, "DIAGNOSTIC: Discarding noise notification at capture: conv='${candidate.conversationTitle}', text='${candidate.messageText}'")
                return -1L
            }

            // Handle deleted message notice: preserve original message text and media, mark it as deleted by sender
            val isDeletedNotice = candidate.status == NotificationMessageEntity.STATUS_DELETED_NOTICE ||
                    candidate.messageText.contains("This message was deleted", ignoreCase = true) ||
                    candidate.messageText.contains("You deleted this message", ignoreCase = true)

            if (isDeletedNotice) {
                val targetMessage = notificationDao.findRecentMessageForDeletionNotice(
                    packageName = candidate.packageName,
                    conversationTitle = candidate.conversationTitle,
                    maxTime = candidate.timestamp + 5000L
                ) ?: notificationDao.findLatestMessageInConversation(
                    packageName = candidate.packageName,
                    conversationTitle = candidate.conversationTitle
                )

                if (targetMessage != null) {
                    notificationDao.update(
                        targetMessage.copy(
                            status = NotificationMessageEntity.STATUS_DELETED_NOTICE
                        )
                    )
                    AppLog.i(TAG, "DIAGNOSTIC: Preserved original message ${targetMessage.id} and marked as deleted by sender")
                }
            }

            // Step 1: Check by stable deterministic fingerprint
            if (candidate.fingerprint.isNotBlank()) {
                val existingByFp = notificationDao.findByFingerprint(candidate.fingerprint)
                if (existingByFp != null) {
                    AppLog.i(TAG, "DIAGNOSTIC: DB Deduplicated by fingerprint -> existing id=${existingByFp.id}")
                    if (!candidate.thumbnailPath.isNullOrBlank() && existingByFp.thumbnailPath.isNullOrBlank()) {
                        val upgradedHint = if (candidate.mediaTypeHint != null && candidate.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                            candidate.mediaTypeHint
                        } else existingByFp.mediaTypeHint
                        notificationDao.update(existingByFp.copy(thumbnailPath = candidate.thumbnailPath, mediaTypeHint = upgradedHint))
                    }
                    return existingByFp.id
                }
            }

            // Step 2: Exact content match check (authoritative timestamp & sender)
            val exactDuplicate = notificationDao.findExactMatch(
                packageName = candidate.packageName,
                conversationTitle = candidate.conversationTitle,
                senderName = candidate.senderName,
                messageText = candidate.messageText,
                timestamp = candidate.timestamp
            )
            if (exactDuplicate != null) {
                AppLog.i(TAG, "DIAGNOSTIC: DB Deduplicated by exact content match -> existing id=${exactDuplicate.id}")
                if (!candidate.thumbnailPath.isNullOrBlank() && exactDuplicate.thumbnailPath.isNullOrBlank()) {
                    val upgradedHint = if (candidate.mediaTypeHint != null && candidate.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                        candidate.mediaTypeHint
                    } else exactDuplicate.mediaTypeHint
                    notificationDao.update(exactDuplicate.copy(thumbnailPath = candidate.thumbnailPath, mediaTypeHint = upgradedHint))
                }
                return exactDuplicate.id
            }

            // Step 2b: Deduplicate notification updates/reposts/group-summaries with matching content
            val searchMinTime = candidate.timestamp - 30_000L
            val searchMaxTime = candidate.timestamp + 30_000L
            val searchMinPostTime = candidate.postTimeMillis - 30_000L
            val searchMaxPostTime = candidate.postTimeMillis + 30_000L

            val matchingCandidates = notificationDao.findRecentMatchingCandidates(
                packageName = candidate.packageName,
                conversationTitle = candidate.conversationTitle,
                senderName = candidate.senderName,
                messageText = candidate.messageText,
                timestamp = candidate.timestamp,
                minTime = searchMinTime,
                maxTime = searchMaxTime,
                minPostTime = searchMinPostTime,
                maxPostTime = searchMaxPostTime
            )

            for (existing in matchingCandidates) {
                if (isCorrelatedDuplicate(existing, candidate)) {
                    AppLog.i(TAG, "DIAGNOSTIC: DB Deduplicated correlated notification -> existing id=${existing.id}")

                    val candidateIsMoreAuthoritative = (!candidate.notificationTag.isNullOrBlank() && existing.notificationTag.isNullOrBlank()) ||
                            (existing.timestamp == existing.postTimeMillis && candidate.timestamp != candidate.postTimeMillis) ||
                            (existing.messageText.equals("Photo", true) && !candidate.messageText.equals("Photo", true))

                    val upgradedText = if (existing.messageText.equals("Photo", true) && !candidate.messageText.equals("Photo", true)) {
                        candidate.messageText
                    } else existing.messageText

                    val upgradedHint = if (candidate.mediaTypeHint != null && candidate.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                        candidate.mediaTypeHint
                    } else existing.mediaTypeHint

                    val upgraded = existing.copy(
                        messageText = upgradedText,
                        timestamp = if (candidateIsMoreAuthoritative) candidate.timestamp else existing.timestamp,
                        postTimeMillis = if (candidateIsMoreAuthoritative) candidate.postTimeMillis else existing.postTimeMillis,
                        notificationKey = if (candidateIsMoreAuthoritative) candidate.notificationKey else existing.notificationKey,
                        notificationTag = if (candidateIsMoreAuthoritative) candidate.notificationTag else existing.notificationTag,
                        fingerprint = if (candidateIsMoreAuthoritative) candidate.fingerprint else existing.fingerprint,
                        thumbnailPath = candidate.thumbnailPath ?: existing.thumbnailPath,
                        mediaTypeHint = upgradedHint
                    )
                    notificationDao.update(upgraded)
                    AppLog.i(TAG, "DIAGNOSTIC: Upgraded record ${existing.id} with authoritative metadata")
                    return existing.id
                }
            }

            // Step 3: Replayed historical message check (from updated notification extras / MessagingStyle history)
            // When WhatsApp sends an updated notification for a conversation with multiple unread messages,
            // it includes previous messages alongside the new one.
            val isDelayedOrReplayed = isHistoryItem

            if (isDelayedOrReplayed) {
                val rangeMin = (candidate.timestamp - 5000L).coerceAtLeast(0L)
                val rangeMax = candidate.timestamp + 5000L
                val rangeMatch = notificationDao.findExistingMessageInRange(
                    packageName = candidate.packageName,
                    conversationTitle = candidate.conversationTitle,
                    senderName = candidate.senderName,
                    messageText = candidate.messageText,
                    minTime = rangeMin,
                    maxTime = rangeMax,
                    targetTime = candidate.timestamp
                )
                if (rangeMatch != null) {
                    AppLog.i(
                        TAG,
                        "DIAGNOSTIC: DB Deduplicated replayed historical message -> existing id=${rangeMatch.id}, diff=${kotlin.math.abs(rangeMatch.timestamp - candidate.timestamp)}ms"
                    )
                    if (!candidate.thumbnailPath.isNullOrBlank() && rangeMatch.thumbnailPath.isNullOrBlank()) {
                        notificationDao.update(rangeMatch.copy(thumbnailPath = candidate.thumbnailPath))
                    }
                    return rangeMatch.id
                }

                // If candidate is an earlier historical item in a multi-message notification update,
                // check if it was already saved in this conversation previously (only if within close replay window)
                val latestExisting = notificationDao.findLatestMatchingMessage(
                    packageName = candidate.packageName,
                    conversationTitle = candidate.conversationTitle,
                    senderName = candidate.senderName,
                    messageText = candidate.messageText
                )
                if (latestExisting != null) {
                    val timeDiff = kotlin.math.abs(candidate.timestamp - latestExisting.timestamp)
                    if (timeDiff < 20_000L || (latestExisting.postTimeMillis == candidate.postTimeMillis && latestExisting.messageText == candidate.messageText)) {
                        AppLog.i(
                            TAG,
                            "DIAGNOSTIC: DB Deduplicated batch history item -> existing id=${latestExisting.id}"
                        )
                        if (!candidate.thumbnailPath.isNullOrBlank() && latestExisting.thumbnailPath.isNullOrBlank()) {
                            notificationDao.update(latestExisting.copy(thumbnailPath = candidate.thumbnailPath))
                        }
                        return latestExisting.id
                    }
                }
            }

            // Step 4: Check for edited message
            // Real edits in WhatsApp only occur on text messages in MessagingStyle where the original
            // message's specific millisecond timestamp is preserved.
            // Never treat media placeholders (photos, videos, APKs, documents) or notifications
            // sharing a fallback arrival postTime as message edits.
            val isEligibleForEdit = (candidate.mediaTypeHint == null || candidate.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE) &&
                    candidate.timestamp > 0 &&
                    candidate.timestamp != candidate.postTimeMillis &&
                    !candidate.messageText.startsWith("Sent a ", ignoreCase = true) &&
                    !candidate.messageText.endsWith(".apk", ignoreCase = true)

            if (isEligibleForEdit) {
                val originalMessage = notificationDao.findEditedOriginal(
                    packageName = candidate.packageName,
                    conversationTitle = candidate.conversationTitle,
                    senderName = candidate.senderName,
                    timestamp = candidate.timestamp,
                    messageText = candidate.messageText
                )
                val originalIsMedia = originalMessage?.mediaTypeHint != null &&
                        originalMessage.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE ||
                        originalMessage?.messageText?.startsWith("Sent a ", ignoreCase = true) == true ||
                        originalMessage?.messageText?.endsWith(".apk", ignoreCase = true) == true

                if (originalMessage != null && !originalIsMedia) {
                    val editFp = if (candidate.fingerprint.isNotBlank()) candidate.fingerprint + "_edit" else ""
                    val updatedEntity = candidate.copy(
                        id = 0, // insert new entry so user sees edit history
                        isEdited = true,
                        originalText = originalMessage.messageText,
                        status = NotificationMessageEntity.STATUS_EDITED,
                        fingerprint = editFp
                    )
                    val editInsertId = notificationDao.insert(updatedEntity)
                    val finalId = if (editInsertId != -1L) editInsertId else {
                        notificationDao.findByFingerprint(editFp)?.id ?: editInsertId
                    }
                    AppLog.i(TAG, "DIAGNOSTIC: DB Inserted edited message -> new id=$finalId")
                    val saved = updatedEntity.copy(id = finalId)
                    batchInserted.add(saved)
                    return finalId
                }
            }

            // Step 5: Insert new legitimate message
            val insertResult = notificationDao.insert(candidate)
            val finalId = if (insertResult == -1L) {
                // One of the database unique indexes caught a concurrent race condition.
                notificationDao.findByCaptureFingerprint(candidate.captureFingerprint)?.id
                    ?: notificationDao.findByFingerprint(candidate.fingerprint)?.id
                    ?: -1L
            } else {
                insertResult
            }
            AppLog.i(
                TAG,
                "DIAGNOSTIC: Insert result id=$finalId reason=${if (insertResult == -1L) "unique_conflict" else "inserted"}, pkg=${candidate.packageName}, convLen=${candidate.conversationTitle.length}, isGroup=${candidate.isGroup}, isEdited=${candidate.isEdited}, ts=${candidate.timestamp}, postTime=${candidate.postTimeMillis}, hasTag=${candidate.notificationTag != null}, messageFp=${candidate.fingerprint.take(12)}, captureFp=${candidate.captureFingerprint.take(12)}"
            )
            val saved = candidate.copy(id = finalId)
            batchInserted.add(saved)
            return finalId
        } catch (e: Exception) {
            AppLog.e(TAG, "DIAGNOSTIC: DB saveNotification error", e)
            throw e
        }
    }

    suspend fun markConversationRead(conversationTitle: String, packageName: String? = null) {
        notificationDao.markConversationAsRead(conversationTitle, packageName)
    }

    suspend fun markAllAsRead(): Int {
        val updated = notificationDao.markAllAsRead()
        AppLog.i(TAG, "Marked all chats as read, updated $updated messages")
        return updated
    }

    suspend fun getMessagesForConversationList(conversationTitle: String, packageName: String? = null): List<NotificationMessageEntity> {
        return notificationDao.getMessagesListByConversation(conversationTitle, packageName)
            .sortedWith(NotificationMessageEntity.OLDEST_FIRST_COMPARATOR)
    }

    suspend fun updateThumbnailPath(id: Long, thumbnailPath: String?) {
        val existing = notificationDao.getById(id) ?: return
        notificationDao.update(existing.copy(thumbnailPath = thumbnailPath))
    }

    suspend fun deleteMessage(id: Long) {
        notificationDao.deleteById(id)
    }

    suspend fun deleteConversation(conversationTitle: String, packageName: String? = null) {
        notificationDao.deleteConversation(conversationTitle, packageName)
    }

    suspend fun clearHistory(): Int {
        return notificationDao.deleteAll()
    }

    suspend fun pruneOldMessages(retentionDays: Int): Int {
        if (retentionDays <= 0) return 0
        val cutoff = System.currentTimeMillis() - (retentionDays.toLong() * 24 * 60 * 60 * 1000L)
        return notificationDao.deleteOlderThan(cutoff)
    }

    suspend fun getAllForBackup(): List<NotificationMessageEntity> {
        return notificationDao.getAllForBackup()
    }

    suspend fun restoreMessages(messages: List<NotificationMessageEntity>): List<Long> {
        return notificationDao.insertAll(messages.map { it.withCaptureFingerprint() })
    }

    /**
     * Non-destructive migration that resolves orphaned conversations with generic titles
     * (e.g. 'WhatsApp Chat' or 'WhatsApp') to their real contact names.
     * This never deletes any messages.
     */
    suspend fun migrateOrphanedGenericConversations(context: android.content.Context? = null): Int = saveMutex.withLock {
        var migratedCount = 0
        try {
            val genericMessages = notificationDao.getMessagesWithGenericTitle()
            for (msg in genericMessages) {
                val resolved = resolveGenericConversationTitle(msg)
                if (resolved.conversationTitle != msg.conversationTitle &&
                    !NotificationMessageEntity.isGenericConversationTitle(resolved.conversationTitle)
                ) {
                    notificationDao.updateConversationTitle(
                        id = msg.id,
                        newConversationTitle = resolved.conversationTitle,
                        newGroupTitle = resolved.groupTitle,
                        isGroup = resolved.isGroup
                    )
                    if (context != null) {
                        com.wamemory.app.util.AvatarHelper.cleanupAvatarForTitle(context, msg.conversationTitle, msg.packageName)
                    }
                    migratedCount++
                }
            }
            // 2. Fix Instagram 1-on-1 direct messages wrongly titled after user's handle (e.g. _hammad_tahir)
            val allMessages = notificationDao.getAllNotificationsList()
            val instaHandleMessages = allMessages.filter {
                it.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                        (it.conversationTitle.startsWith("_") || (it.groupTitle != null && it.groupTitle!!.startsWith("_")))
            }
            for (msg in instaHandleMessages) {
                var newSender = msg.senderName
                var newText = msg.messageText
                if (msg.messageText.contains(": ")) {
                    val colonSender = msg.messageText.substringBefore(": ").trim()
                    val colonRest = msg.messageText.substringAfter(": ").trim()
                    if (colonSender.isNotBlank() && colonRest.isNotBlank() && !colonSender.startsWith("_")) {
                        newSender = colonSender
                        newText = colonRest
                    }
                }
                val newTitle = if (!newSender.startsWith("_") && newSender.isNotBlank() && !NotificationMessageEntity.isGenericConversationTitle(newSender)) newSender else null
                if (newTitle != null) {
                    notificationDao.update(
                        msg.copy(
                            conversationTitle = newTitle,
                            senderName = newSender,
                            messageText = newText,
                            groupTitle = null,
                            isGroup = false
                        )
                    )
                    if (context != null) {
                        com.wamemory.app.util.AvatarHelper.cleanupAvatarForTitle(context, msg.conversationTitle, msg.packageName)
                    }
                    migratedCount++
                }
            }

            // 3. Deduplicate and merge any existing Photo + "Sent you a post/reel" duplicate pairs within the same conversation
            val updatedMessages = notificationDao.getAllNotificationsList()
            val grouped = updatedMessages.groupBy { "${it.packageName}|${it.conversationTitle.lowercase()}|${it.senderName.lowercase()}" }
            for ((_, group) in grouped) {
                val sorted = group.sortedBy { it.timestamp }
                for (i in 0 until sorted.size - 1) {
                    val m1 = sorted[i]
                    val m2 = sorted[i + 1]
                    if (kotlin.math.abs(m1.timestamp - m2.timestamp) <= 15_000L || kotlin.math.abs(m1.postTimeMillis - m2.postTimeMillis) <= 15_000L) {
                        val isPhotoAndPost = (m1.messageText.equals("Photo", true) && (m2.messageText.contains("post", true) || m2.messageText.contains("reel", true))) ||
                                (m2.messageText.equals("Photo", true) && (m1.messageText.contains("post", true) || m1.messageText.contains("reel", true)))
                        if (isPhotoAndPost) {
                            val keeper = if (!m1.messageText.equals("Photo", true)) m1 else m2
                            val toDelete = if (keeper.id == m1.id) m2 else m1
                            val mergedThumb = keeper.thumbnailPath ?: toDelete.thumbnailPath
                            val mergedHint = NotificationMessageEntity.MEDIA_HINT_VIDEO
                            notificationDao.update(keeper.copy(thumbnailPath = mergedThumb, mediaTypeHint = mergedHint))
                            notificationDao.deleteById(toDelete.id)
                            migratedCount++
                        }
                    }
                }
            }

            // 4. Remove any existing outgoing/self messages ("You", "Me", etc.)
            val deletedSelfCount = notificationDao.deleteSelfMessages()
            migratedCount += deletedSelfCount

            if (migratedCount > 0) {
                AppLog.i(TAG, "DIAGNOSTIC: Migrated $migratedCount orphaned/handle/self conversation records")
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Error migrating generic conversations", e)
        }
        return migratedCount
    }

    /**
     * Performs an audit and safe deduplication of existing database records.
     * Supports a dry-run mode that reports proposed duplicate pairs without deleting them.
     */
    suspend fun cleanupExistingDuplicatesAndNoise(
        context: android.content.Context? = null,
        dryRun: Boolean = false
    ): CleanupReport = saveMutex.withLock {
        val proposals = mutableListOf<DuplicateProposal>()
        var noiseCount = 0
        var migratedCount = 0

        try {
            // Step 0: Non-destructive title migration
            val genericMessages = notificationDao.getMessagesWithGenericTitle()
            for (msg in genericMessages) {
                val resolved = resolveGenericConversationTitle(msg)
                if (resolved.conversationTitle != msg.conversationTitle &&
                    !NotificationMessageEntity.isGenericConversationTitle(resolved.conversationTitle)
                ) {
                    if (!dryRun) {
                        notificationDao.updateConversationTitle(
                            id = msg.id,
                            newConversationTitle = resolved.conversationTitle,
                            newGroupTitle = resolved.groupTitle,
                            isGroup = resolved.isGroup
                        )
                        if (context != null) {
                            com.wamemory.app.util.AvatarHelper.cleanupAvatarForTitle(context, msg.conversationTitle, msg.packageName)
                        }
                    }
                    migratedCount++
                }
            }

            val allMessages = notificationDao.getAllMessagesForDeduplication()
            val toDelete = mutableSetOf<Long>()

            // Step 1: Noise identification
            for (msg in allMessages) {
                if (com.wamemory.app.service.NotificationParser.isNonMessageContent(msg.conversationTitle, msg.messageText) ||
                    msg.messageText.startsWith("Sending message", ignoreCase = true) ||
                    msg.messageText.startsWith("Sending file", ignoreCase = true)
                ) {
                    toDelete.add(msg.id)
                    noiseCount++
                }
            }

            // Step 2: Clean up duplicates within same conversation and sender
            val grouped = allMessages.filter { it.id !in toDelete }.groupBy {
                "${it.packageName}|${it.conversationTitle}|${it.senderName}".lowercase()
            }

            for ((_, group) in grouped) {
                val sorted = group.sortedWith(compareBy({ it.timestamp }, { it.id }))
                for (i in 0 until sorted.size) {
                    val current = sorted[i]
                    if (current.id in toDelete) continue

                    for (j in (i + 1) until sorted.size) {
                        val other = sorted[j]
                        if (other.id in toDelete) continue

                        if (kotlin.math.abs(other.timestamp - current.timestamp) > 60000L) {
                            break
                        }

                        val isDuplicate = isCorrelatedDuplicate(current, other)
                        if (isDuplicate) {
                            val (retained, duplicate) = if (!other.notificationTag.isNullOrBlank() && current.notificationTag.isNullOrBlank()) {
                                Pair(other, current)
                            } else if (current.timestamp == current.postTimeMillis && other.timestamp != other.postTimeMillis) {
                                Pair(other, current)
                            } else if (other.thumbnailPath != null && current.thumbnailPath == null) {
                                Pair(other, current)
                            } else {
                                Pair(current, other)
                            }

                            val reason = when {
                                current.fingerprint.isNotBlank() && current.fingerprint == other.fingerprint ->
                                    "Exact unique message fingerprint match"
                                current.captureFingerprint.isNotBlank() && current.captureFingerprint == other.captureFingerprint ->
                                    "Exact capture callback event match"
                                current.timestamp == other.timestamp ->
                                    "Exact authoritative timestamp match"
                                !retained.notificationTag.isNullOrBlank() && duplicate.notificationTag.isNullOrBlank() ->
                                    "Dual WhatsApp child (tagged) vs summary (untagged) notification for same event"
                                retained.timestamp != retained.postTimeMillis && duplicate.timestamp == duplicate.postTimeMillis ->
                                    "Authoritative server timestamp upgraded over fallback postTime timestamp"
                                else ->
                                    "Correlated duplicate event within delivery window"
                            }

                            proposals.add(
                                DuplicateProposal(
                                    duplicateId = duplicate.id,
                                    duplicateTimestamp = duplicate.timestamp,
                                    duplicatePostTime = duplicate.postTimeMillis,
                                    duplicateTag = duplicate.notificationTag,
                                    retainedId = retained.id,
                                    retainedTimestamp = retained.timestamp,
                                    retainedPostTime = retained.postTimeMillis,
                                    retainedTag = retained.notificationTag,
                                    conversationTitle = retained.conversationTitle,
                                    senderName = retained.senderName,
                                    messageText = retained.messageText,
                                    reason = reason
                                )
                            )

                            if (!dryRun) {
                                if (!duplicate.thumbnailPath.isNullOrBlank() && retained.thumbnailPath.isNullOrBlank()) {
                                    notificationDao.update(retained.copy(thumbnailPath = duplicate.thumbnailPath))
                                }
                            }

                            toDelete.add(duplicate.id)
                        }
                    }
                }
            }

            if (!dryRun) {
                for (id in toDelete) {
                    notificationDao.deleteById(id)
                }
                AppLog.i(TAG, "DIAGNOSTIC: Cleaned up ${toDelete.size} existing duplicate and noise records from database")
            } else {
                AppLog.i(TAG, "DIAGNOSTIC: Dry-run cleanup identified ${toDelete.size} candidates for deletion (${proposals.size} duplicates, $noiseCount noise)")
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Error cleaning up duplicates and noise", e)
        }

        return CleanupReport(
            noiseDeletionsCount = noiseCount,
            duplicatePairs = proposals,
            migratedGenericCount = migratedCount,
            isDryRun = dryRun
        )
    }

    private fun NotificationMessageEntity.withCaptureFingerprint(): NotificationMessageEntity {
        if (captureFingerprint.isNotBlank()) return this
        return copy(
            captureFingerprint = NotificationMessageEntity.generateCaptureFingerprint(
                packageName = packageName,
                conversationTitle = conversationTitle,
                senderName = senderName,
                messageText = messageText,
                notificationKey = notificationKey,
                notificationId = notificationId,
                notificationTag = notificationTag,
                postTimeMillis = postTimeMillis.takeIf { it > 0 } ?: timestamp
            )
        )
    }

    companion object {
        private const val TAG = "NotificationRepository"

        /**
         * Determines if an incoming candidate represents the exact same message event
         * as an existing record (e.g. from a group-summary, notification update, or replayed callback),
         * while strictly preserving distinct legitimate messages (even with identical text) sent separately.
         */
        fun isCorrelatedDuplicate(
            existing: NotificationMessageEntity,
            candidate: NotificationMessageEntity
        ): Boolean {
            // Must have non-blank package, conversation, sender, and message text
            if (existing.packageName.isBlank() || candidate.packageName.isBlank()) return false
            if (existing.conversationTitle.isBlank() || candidate.conversationTitle.isBlank()) return false
            if (existing.senderName.isBlank() || candidate.senderName.isBlank()) return false
            if (existing.messageText.isBlank() || candidate.messageText.isBlank()) return false

            // Must belong to the exact same package, conversation, and sender
            if (existing.packageName != candidate.packageName) return false
            if (!existing.conversationTitle.equals(candidate.conversationTitle, ignoreCase = true)) return false
            if (!existing.senderName.equals(candidate.senderName, ignoreCase = true)) return false

            val textMatches = existing.messageText.trim().equals(candidate.messageText.trim(), ignoreCase = true)
            val isPostReelPlaceholder = ((existing.messageText.trim().equals("Photo", true) && (candidate.messageText.contains("post", true) || candidate.messageText.contains("reel", true))) ||
                    (candidate.messageText.trim().equals("Photo", true) && (existing.messageText.contains("post", true) || existing.messageText.contains("reel", true))) ||
                    (existing.messageText.contains("post", true) && candidate.messageText.contains("reel", true)) ||
                    (existing.messageText.contains("reel", true) && candidate.messageText.contains("post", true)))

            if (!textMatches && !isPostReelPlaceholder) return false

            if (isPostReelPlaceholder) {
                val postDiff = kotlin.math.abs(existing.postTimeMillis - candidate.postTimeMillis)
                val timeDiff = kotlin.math.abs(existing.timestamp - candidate.timestamp)
                if (postDiff <= 15_000L || timeDiff <= 15_000L) {
                    return true
                }
            }

            // 1. Exact unique identity or exact timestamp match
            if (existing.fingerprint.isNotBlank() && existing.fingerprint == candidate.fingerprint) return true
            if (existing.captureFingerprint.isNotBlank() && existing.captureFingerprint == candidate.captureFingerprint) return true
            if (existing.timestamp > 0 && candidate.timestamp > 0 && existing.timestamp == candidate.timestamp) return true

            // 2. Intra-notification payload check:
            // If both candidates share the exact same notification postTime and notificationKey,
            // they originate from the exact same notification payload.
            // In that case, if they have different timestamps or distinct occurrences, they are separate messages.
            if (existing.postTimeMillis > 0 && existing.postTimeMillis == candidate.postTimeMillis &&
                existing.notificationKey.isNotBlank() && existing.notificationKey == candidate.notificationKey
            ) {
                // Different message within the same MessagingStyle payload
                return false
            }

            // Distinct non-null thumbnails protection:
            // If BOTH records have DIFFERENT, non-null thumbnails, they represent separate photo messages sent in succession
            val hasDistinctThumbnails = !existing.thumbnailPath.isNullOrBlank() &&
                    !candidate.thumbnailPath.isNullOrBlank() &&
                    existing.thumbnailPath != candidate.thumbnailPath

            if (hasDistinctThumbnails) {
                return false
            }

            val postTimeDiff = kotlin.math.abs(existing.postTimeMillis - candidate.postTimeMillis)
            val timeDiff = kotlin.math.abs(existing.timestamp - candidate.timestamp)

            val sameNotificationIdentity = existing.notificationId == candidate.notificationId &&
                    !existing.notificationTag.isNullOrBlank() &&
                    existing.notificationTag == candidate.notificationTag

            // 3. AUTHORITATIVE TIMESTAMP PROTECTION:
            // If BOTH records have distinct authoritative server timestamps (not fallback timestamps),
            // they represent distinct legitimate messages sent by the sender, EXCEPT when WhatsApp/Android
            // updates the notification and rounds the timestamp to the next second (exact 1000ms jitter with identical slot).
            val existingHasAuthTimestamp = existing.timestamp > 0 && existing.timestamp != existing.postTimeMillis
            val candidateHasAuthTimestamp = candidate.timestamp > 0 && candidate.timestamp != candidate.postTimeMillis
            if (existingHasAuthTimestamp && candidateHasAuthTimestamp && existing.timestamp != candidate.timestamp) {
                val isSecondRoundingJitter = sameNotificationIdentity &&
                        postTimeDiff <= 3500L &&
                        (timeDiff == 1000L || timeDiff == 0L) &&
                        existing.timestamp % 1000L == 0L && candidate.timestamp % 1000L == 0L

                if (!isSecondRoundingJitter) {
                    return false
                }
            }

            // 4. Dual notification detection (tagged child vs untagged group summary):
            // In WhatsApp, child notifications have a conversation tag ('3p50...'), while
            // summary notifications have tag == null.
            // Child and summary callbacks can cross a one-second boundary, but originate from the same delivery event (postTimeDiff <= 3500L).
            val existingIsTagged = !existing.notificationTag.isNullOrBlank()
            val candidateIsTagged = !candidate.notificationTag.isNullOrBlank()
            val isTagMismatch = existingIsTagged != candidateIsTagged

            if (isTagMismatch && postTimeDiff <= 3500L) {
                return true
            }

            // 5. Fallback timestamp vs server timestamp correlation:
            // One record was captured with a fallback timestamp (timestamp == postTimeMillis)
            // and the other has an authoritative server timestamp (timestamp != postTimeMillis),
            // arriving within the correlation window (<= 3500L postTime diff, <= 5000L time diff) for the same event.
            val existingIsFallback = existing.timestamp == existing.postTimeMillis
            val candidateIsFallback = candidate.timestamp == candidate.postTimeMillis
            if ((existingIsFallback != candidateIsFallback) && postTimeDiff <= 3500L && timeDiff <= 5000L) {
                return true
            }

            // 6. Media notification update correlation:
            // When a photo/video notification arrives, WhatsApp initially posts "Sent a photo"
            // while the media thumbnail is still downloading (thumbnailPath == null).
            // Once download finishes, WhatsApp updates the notification with the exact same tag,
            // id, and message text, now attaching the thumbnail.
            if (sameNotificationIdentity && postTimeDiff <= 15_000L) {
                if (existing.thumbnailPath.isNullOrBlank() && !candidate.thumbnailPath.isNullOrBlank()) {
                    return true
                }
                if (!existing.thumbnailPath.isNullOrBlank() && candidate.thumbnailPath.isNullOrBlank()) {
                    return true
                }
                if (existing.thumbnailPath == candidate.thumbnailPath && postTimeDiff <= 3500L) {
                    return true
                }
            }

            // 7. Rapid re-dispatch / system notification duplicate callback window (< 1000ms)
            // ONLY if at least one record does NOT have an authoritative distinct server timestamp
            if (postTimeDiff < 1000L && (!existingHasAuthTimestamp || !candidateHasAuthTimestamp)) {
                return true
            }

            return false
        }
    }
}

data class DuplicateProposal(
    val duplicateId: Long,
    val duplicateTimestamp: Long,
    val duplicatePostTime: Long,
    val duplicateTag: String?,
    val retainedId: Long,
    val retainedTimestamp: Long,
    val retainedPostTime: Long,
    val retainedTag: String?,
    val conversationTitle: String,
    val senderName: String,
    val messageText: String,
    val reason: String
)

data class CleanupReport(
    val noiseDeletionsCount: Int,
    val duplicatePairs: List<DuplicateProposal>,
    val migratedGenericCount: Int,
    val isDryRun: Boolean
) {
    val totalProposedDeletions: Int get() = noiseDeletionsCount + duplicatePairs.size
}
