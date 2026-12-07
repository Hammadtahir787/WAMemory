package com.wamemory.app.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.wamemory.app.data.local.dao.ConversationDetailStats
import com.wamemory.app.data.local.dao.ConversationFilterCounts
import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.dao.NotificationStats
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar

class NotificationRepository(
    private val notificationDao: NotificationDao
) {
    private val saveMutex = Mutex()

    val conversationSummaries: Flow<List<ConversationSummary>> =
        notificationDao.getConversationSummaries().flowOn(Dispatchers.IO)

    fun getRecentConversations(limit: Int = 5): Flow<List<ConversationSummary>> =
        notificationDao.getRecentConversationSummaries(limit).flowOn(Dispatchers.IO)

    fun getConversationFilterCounts(): Flow<ConversationFilterCounts> =
        notificationDao.getConversationFilterCounts().flowOn(Dispatchers.IO)

    fun getConversationSummariesPaged(
        filterMode: String,
        query: String,
        pinnedKeys: Set<String>
    ): Flow<PagingData<ConversationSummary>> {
        val dbKeys = pinnedKeys.flatMap { key ->
            val parts = key.split('\u0000')
            if (parts.size == 2) listOf(key, "${parts[0]}|${parts[1]}") else listOf(key)
        }.ifEmpty { listOf("__NONE__") }

        return Pager(
            config = PagingConfig(
                pageSize = 30,
                prefetchDistance = 10,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                notificationDao.getConversationSummariesPaged(
                    filterMode = filterMode,
                    query = query.trim(),
                    pinnedKeys = dbKeys
                )
            }
        ).flow.flowOn(Dispatchers.IO)
    }

    val allNotifications: Flow<List<NotificationMessageEntity>> =
        notificationDao.getAllNotifications().flowOn(Dispatchers.IO)

    fun getMessagesForConversation(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    ): Flow<List<NotificationMessageEntity>> {
        return notificationDao.getMessagesByConversation(conversationTitle, packageName, conversationId)
            .map { list -> list.sortedWith(NotificationMessageEntity.OLDEST_FIRST_COMPARATOR) }
            .flowOn(Dispatchers.IO)
    }

    fun getMessagesForConversationPaged(
        conversationId: String,
        conversationTitle: String,
        packageName: String?,
        filterMode: String,
        query: String
    ): Flow<PagingData<NotificationMessageEntity>> {
        val cleanQuery = query.trim()
        return Pager(
            config = PagingConfig(
                pageSize = 35,
                initialLoadSize = 50,
                prefetchDistance = 12,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                if (conversationId.isNotBlank() && filterMode == "ALL" && cleanQuery.isEmpty()) {
                    notificationDao.getMessagesByConversationIdPaged(conversationId)
                } else {
                    notificationDao.getMessagesByConversationPaged(
                        conversationId = conversationId,
                        conversationTitle = conversationTitle,
                        packageName = packageName,
                        filterMode = filterMode,
                        query = cleanQuery
                    )
                }
            }
        ).flow.flowOn(Dispatchers.IO)
    }

    fun getConversationDetailStats(
        conversationId: String,
        conversationTitle: String,
        packageName: String?
    ): Flow<ConversationDetailStats> =
        if (conversationId.isNotBlank()) {
            notificationDao.getConversationDetailStatsById(conversationId).flowOn(Dispatchers.IO)
        } else {
            notificationDao.getConversationDetailStats(conversationId, conversationTitle, packageName)
                .flowOn(Dispatchers.IO)
        }

    suspend fun getMessagePositionDesc(
        conversationId: String,
        conversationTitle: String,
        packageName: String?,
        targetMessageId: Long
    ): Int = withContext(Dispatchers.IO) {
        notificationDao.getMessagePositionDesc(conversationId, conversationTitle, packageName, targetMessageId)
    }

    fun getStats(): Flow<NotificationStats> {
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return notificationDao.getStats(calendar.timeInMillis).flowOn(Dispatchers.IO)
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
        ).flowOn(Dispatchers.IO)
    }

    fun searchPaged(
        query: String,
        packageName: String? = null,
        senderName: String? = null,
        startTime: Long? = null,
        endTime: Long? = null,
        isDeleted: Boolean? = null,
        isEdited: Boolean? = null
    ): Flow<PagingData<NotificationMessageEntity>> {
        val cleanQuery = query.trim()
        val ftsQuery = buildSafeFtsPrefixQuery(cleanQuery)
        val cleanSender = if (senderName.isNullOrBlank()) null else senderName.trim()

        return Pager(
            config = PagingConfig(
                pageSize = 30,
                prefetchDistance = 10,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                if (ftsQuery != null) {
                    notificationDao.searchNotificationsFtsPaged(
                        ftsQuery = ftsQuery,
                        packageName = packageName,
                        senderName = cleanSender,
                        startTime = startTime,
                        endTime = endTime,
                        isDeleted = isDeleted,
                        isEdited = isEdited
                    )
                } else {
                    notificationDao.searchNotificationsPaged(
                        query = cleanQuery,
                        packageName = packageName,
                        senderName = cleanSender,
                        startTime = startTime,
                        endTime = endTime,
                        isDeleted = isDeleted,
                        isEdited = isEdited
                    )
                }
            }
        ).flow.flowOn(Dispatchers.IO)
    }

    /**
     * Inserts or updates a call log entry under saveMutex on Dispatchers.IO so ongoing call phase
     * transitions (Incoming -> Ongoing) or Missed Call follow-ups upgrade the same call record cleanly.
     */
    suspend fun upsertCallLog(entity: NotificationMessageEntity): Long = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            val resolved = alignWithTaggedThread(resolveGenericConversationTitle(entity)).withCaptureFingerprint()
            val windowMin = (resolved.timestamp - 120_000L).coerceAtLeast(0L)
            val windowMax = resolved.timestamp + 120_000L
            val existingRecent = notificationDao.findRecentCallLogInWindow(
                packageName = resolved.packageName,
                conversationId = resolved.conversationId,
                minTime = windowMin,
                maxTime = windowMax
            )

            if (existingRecent != null) {
                val isIncomingMissed = resolved.messageText.contains("missed", ignoreCase = true)
                val isExistingMissed = existingRecent.messageText.contains("missed", ignoreCase = true)
                val isExistingUnanswered = existingRecent.messageText.contains("unanswered", ignoreCase = true)
                val isExistingEndedDuration = existingRecent.messageText.contains("•") && !isIncomingMissed
                // Same call lifecycle transitioning (Incoming -> Ongoing -> Ended, or Unanswered -> Missed) updates in place
                val canUpgrade = (!isExistingMissed && (!isExistingEndedDuration || isIncomingMissed)) ||
                    (isExistingUnanswered && isIncomingMissed)
                if (canUpgrade && existingRecent.messageText != resolved.messageText) {
                    val updated = existingRecent.copy(
                        messageText = resolved.messageText,
                        timestamp = if (isIncomingMissed) resolved.timestamp else existingRecent.timestamp,
                        postTimeMillis = resolved.postTimeMillis,
                        notificationKey = resolved.notificationKey,
                        notificationId = resolved.notificationId,
                        notificationTag = resolved.notificationTag ?: existingRecent.notificationTag,
                        isRead = if (isIncomingMissed) false else existingRecent.isRead,
                        conversationTitle = resolved.conversationTitle,
                        conversationId = resolved.conversationId
                    )
                    notificationDao.update(updated)
                    return@withContext updated.id
                }
                if (existingRecent.messageText == resolved.messageText) {
                    return@withContext existingRecent.id
                }
            }

            val insertedId = notificationDao.insert(resolved)
            if (insertedId != -1L) return@withContext insertedId
            notificationDao.findByCaptureFingerprint(resolved.captureFingerprint)?.id ?: -1L
        }
    }

    /**
     * Updates an active call entry with final duration / completion state when Android removes the
     * ongoing call notification.
     */
    suspend fun finalizeCallLogDuration(
        packageName: String,
        conversationId: String,
        rowId: Long,
        startedAtMillis: Long,
        endedAtMillis: Long,
        callTypeLabel: String,
        wasAnswered: Boolean,
        isOutgoing: Boolean
    ) = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            val existing = (if (rowId > 0L) notificationDao.getById(rowId) else null)
                ?: notificationDao.findRecentCallLogInWindow(
                    packageName = packageName,
                    conversationId = conversationId,
                    minTime = (startedAtMillis - 120_000L).coerceAtLeast(0L),
                    maxTime = endedAtMillis + 5_000L
                )
                ?: return@withContext

            // If a missed call notification already upgraded this row, keep "Missed ..." intact
            if (NotificationMessageEntity.isMissedCallText(existing.messageText)) {
                return@withContext
            }

            val finalMessage = if (wasAnswered) {
                val durationMs = (endedAtMillis - startedAtMillis).coerceAtLeast(0L)
                val directionPrefix = if (isOutgoing) "Outgoing " else ""
                "$directionPrefix$callTypeLabel • ${formatCallDuration(durationMs)}"
            } else if (isOutgoing) {
                "Outgoing ${callTypeLabel.lowercase()} • Unanswered"
            } else {
                "Unanswered ${callTypeLabel.lowercase()}"
            }

            notificationDao.update(existing.copy(messageText = finalMessage))
        }
    }

    private fun formatCallDuration(durationMillis: Long): String {
        val totalSeconds = (durationMillis / 1000L).coerceAtLeast(1L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    suspend fun getMessageConversationId(id: Long): String? = withContext(Dispatchers.IO) {
        notificationDao.getById(id)?.conversationId
    }

    suspend fun saveNotifications(candidates: List<NotificationMessageEntity>): List<Long> = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            if (candidates.isEmpty()) return@withContext emptyList()
            val results = mutableListOf<Long>()
            val batchInserted = mutableListOf<NotificationMessageEntity>()
            val incomingBatchKeys = candidates.mapTo(HashSet()) { c ->
                batchContentKey(c.packageName, c.senderName, c.timestamp, c.messageText)
            }
            val preExistingMaxByThread = candidates
                .map { it.packageName to it.conversationTitle }
                .distinct()
                .associateWith { (pkg, title) ->
                    notificationDao.findLatestMessageInConversation(pkg, title)?.timestamp ?: 0L
                }

            for ((index, candidate) in candidates.withIndex()) {
                val isHistoryItem = candidates.size > 1 && index < candidates.size - 1
                val preExistingMax = preExistingMaxByThread[candidate.packageName to candidate.conversationTitle] ?: 0L
                val id = saveSingleCandidateLocked(
                    candidate = candidate,
                    isHistoryItem = isHistoryItem,
                    batchInserted = batchInserted,
                    incomingBatchKeys = incomingBatchKeys,
                    preExistingMaxTimestamp = preExistingMax
                )
                results.add(id)
            }
            results
        }
    }

    suspend fun saveNotification(candidate: NotificationMessageEntity): Long = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            val preExistingMax = notificationDao.findLatestMessageInConversation(
                candidate.packageName,
                candidate.conversationTitle
            )?.timestamp ?: 0L
            val incomingBatchKeys = setOf(
                batchContentKey(candidate.packageName, candidate.senderName, candidate.timestamp, candidate.messageText)
            )
            saveSingleCandidateLocked(
                candidate = candidate,
                isHistoryItem = false,
                batchInserted = mutableListOf(),
                incomingBatchKeys = incomingBatchKeys,
                preExistingMaxTimestamp = preExistingMax
            )
        }
    }

    private fun batchContentKey(
        packageName: String,
        senderName: String,
        timestamp: Long,
        messageText: String
    ): String = "${packageName.trim()}|${senderName.trim().lowercase()}|$timestamp|${messageText.trim()}"

    private fun isSummaryLikeKey(entity: NotificationMessageEntity): Boolean {
        if (!entity.notificationTag.isNullOrBlank()) return false
        if (entity.notificationId == 0) return true
        return entity.notificationKey.contains("|0|null|", ignoreCase = true)
    }

    private fun isSafeThreadTag(packageName: String, tag: String?): Boolean {
        if (tag.isNullOrBlank()) return false
        // Instagram notifications can reuse account/channel tags across unrelated threads.
        return packageName != NotificationMessageEntity.PKG_INSTAGRAM
    }

    suspend fun resolveGenericConversationTitle(entity: NotificationMessageEntity): NotificationMessageEntity {
        if (!NotificationMessageEntity.isGenericConversationTitle(entity.conversationTitle)) {
            return entity
        }

        val hasLegitSender = !NotificationMessageEntity.isGenericConversationTitle(entity.senderName) &&
            !com.wamemory.app.service.NotificationParser.isSelfName(entity.senderName) &&
            !NotificationMessageEntity.isReactionSenderCorruption(entity.senderName)

        // 1. Try resolving using notificationTag only when the package uses per-chat tags and the tag is not shared
        val rawTag = entity.notificationTag
        if (!rawTag.isNullOrBlank() && isSafeThreadTag(entity.packageName, rawTag)) {
            val distinctTagTitles = notificationDao.countDistinctNonGenericTitlesForTag(entity.packageName, rawTag)
            if (distinctTagTitles <= 1) {
                val matchedThread = notificationDao.findThreadByNotificationTag(entity.packageName, rawTag)
                val conflictsWithDmSender = hasLegitSender &&
                    !entity.isGroup &&
                    matchedThread != null &&
                    !matchedThread.isGroup &&
                    !matchedThread.conversationTitle.equals(entity.senderName, ignoreCase = true)
                if (matchedThread != null && matchedThread.conversationTitle.isNotBlank() && !conflictsWithDmSender) {
                    AppLog.i(TAG, "DIAGNOSTIC: Resolved generic title '${entity.conversationTitle}' to '${matchedThread.conversationTitle}' via notificationTag")
                    return entity.copy(
                        conversationTitle = matchedThread.conversationTitle,
                        groupTitle = if (matchedThread.isGroup) matchedThread.conversationTitle else null,
                        isGroup = matchedThread.isGroup
                    ).withUpdatedFingerprints()
                }
            }
        }

        // 2. Try resolving using notificationKey (never for untagged summary keys or keys shared across chats)
        val key = entity.notificationKey.trim()
        if (key.isNotBlank() &&
            !isSummaryLikeKey(entity) &&
            entity.packageName != NotificationMessageEntity.PKG_INSTAGRAM &&
            notificationDao.countDistinctNonGenericTitlesForKey(entity.packageName, key) <= 1
        ) {
            val matchedTitle = notificationDao.findNonGenericConversationByKey(entity.packageName, key)
            val conflictsWithDmSender = hasLegitSender &&
                !entity.isGroup &&
                !matchedTitle.isNullOrBlank() &&
                !matchedTitle.equals(entity.senderName, ignoreCase = true)
            if (!matchedTitle.isNullOrBlank() && !conflictsWithDmSender) {
                AppLog.i(TAG, "DIAGNOSTIC: Resolved generic title '${entity.conversationTitle}' to '$matchedTitle' via notificationKey")
                return entity.copy(
                    conversationTitle = matchedTitle,
                    groupTitle = if (entity.isGroup) matchedTitle else null
                ).withUpdatedFingerprints()
            }
        }

        // 3. If senderName is a legitimate contact name (not self or generic)
        if (hasLegitSender) {
            AppLog.i(TAG, "DIAGNOSTIC: Resolved generic title '${entity.conversationTitle}' to sender '${entity.senderName}'")
            return entity.copy(
                conversationTitle = entity.senderName,
                groupTitle = if (entity.isGroup) entity.senderName else null
            ).withUpdatedFingerprints()
        }

        // Never fall back to a time-window guess across unrelated chats for incoming messages,
        // as doing so causes messages to land in the wrong thread when multiple chats are active.
        return entity
    }

    private suspend fun alignWithTaggedThread(entity: NotificationMessageEntity): NotificationMessageEntity {
        val rawTag = entity.notificationTag
        if (rawTag.isNullOrBlank() ||
            !isSafeThreadTag(entity.packageName, rawTag) ||
            NotificationMessageEntity.isGenericConversationTitle(entity.conversationTitle)
        ) {
            return entity
        }
        if (notificationDao.countDistinctNonGenericTitlesForTag(entity.packageName, rawTag) > 1) {
            return entity
        }
        val matched = notificationDao.findThreadByNotificationTag(entity.packageName, rawTag) ?: return entity
        if (matched.conversationTitle.isBlank() || NotificationMessageEntity.isGenericConversationTitle(matched.conversationTitle)) {
            return entity
        }
        if (matched.conversationTitle == entity.conversationTitle && matched.isGroup == entity.isGroup) {
            return entity
        }
        // Only align casing on the same thread or recover a WhatsApp group child whose group header was omitted;
        // never overwrite one distinct chat or group thread with a different conversation.
        val sameTitleCaseDiff = matched.conversationTitle.equals(entity.conversationTitle, ignoreCase = true) &&
            matched.isGroup == entity.isGroup
        val missingGroupHeaderChild = !entity.isGroup &&
            matched.isGroup &&
            entity.conversationTitle.equals(entity.senderName, ignoreCase = true)
        if (!sameTitleCaseDiff && !missingGroupHeaderChild) {
            return entity
        }
        return entity.copy(
            conversationTitle = matched.conversationTitle,
            groupTitle = if (matched.isGroup) matched.conversationTitle else null,
            isGroup = matched.isGroup
        ).withUpdatedFingerprints()
    }

    private fun NotificationMessageEntity.withUpdatedFingerprints(): NotificationMessageEntity {
        val newConvId = NotificationMessageEntity.generateConversationId(
            packageName = packageName,
            isGroup = isGroup,
            conversationTitle = conversationTitle
        )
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
        return copy(
            conversationId = newConvId,
            fingerprint = newFp,
            captureFingerprint = newCaptureFp
        )
    }

    private suspend fun saveSingleCandidateLocked(
        candidate: NotificationMessageEntity,
        isHistoryItem: Boolean,
        batchInserted: MutableList<NotificationMessageEntity>,
        incomingBatchKeys: Set<String> = emptySet(),
        preExistingMaxTimestamp: Long = 0L
    ): Long {
        try {
            val resolvedCandidate = alignWithTaggedThread(resolveGenericConversationTitle(candidate))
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
                    val incomingIsDeletedNotice = isDeletionNoticeCandidate(normalizedCandidate)

                    if (isViewOnceProtected(existingByCapture) && incomingIsDeletedNotice) {
                        AppLog.i(TAG, "DIAGNOSTIC: Protected View Once row ${existingByCapture.id} from deleted notice overwrite")
                    } else if (normalizedCandidate.notificationTag != null && existingByCapture.notificationTag == null) {
                        val mergedVoPath = existingByCapture.viewOnceLocalPath ?: normalizedCandidate.viewOnceLocalPath
                        val upgradedHint = resolveMergedMediaHint(existingByCapture.mediaTypeHint, normalizedCandidate.mediaTypeHint, mergedVoPath)
                        notificationDao.update(
                            existingByCapture.copy(
                                timestamp = normalizedCandidate.timestamp,
                                notificationKey = normalizedCandidate.notificationKey,
                                notificationTag = normalizedCandidate.notificationTag,
                                postTimeMillis = normalizedCandidate.postTimeMillis,
                                fingerprint = normalizedCandidate.fingerprint,
                                thumbnailPath = existingByCapture.thumbnailPath ?: normalizedCandidate.thumbnailPath,
                                viewOnceLocalPath = mergedVoPath,
                                isViewOnce = existingByCapture.isViewOnce || normalizedCandidate.isViewOnce,
                                mediaTypeHint = upgradedHint
                            )
                        )
                    } else if ((!normalizedCandidate.thumbnailPath.isNullOrBlank() && existingByCapture.thumbnailPath.isNullOrBlank()) ||
                        (!normalizedCandidate.viewOnceLocalPath.isNullOrBlank() && existingByCapture.viewOnceLocalPath.isNullOrBlank()) ||
                        (normalizedCandidate.isViewOnce && !existingByCapture.isViewOnce)
                    ) {
                        val mergedVoPath = existingByCapture.viewOnceLocalPath ?: normalizedCandidate.viewOnceLocalPath
                        val upgradedHint = resolveMergedMediaHint(existingByCapture.mediaTypeHint, normalizedCandidate.mediaTypeHint, mergedVoPath)
                        notificationDao.update(
                            existingByCapture.copy(
                                thumbnailPath = existingByCapture.thumbnailPath ?: normalizedCandidate.thumbnailPath,
                                viewOnceLocalPath = mergedVoPath,
                                isViewOnce = existingByCapture.isViewOnce || normalizedCandidate.isViewOnce,
                                mediaTypeHint = upgradedHint
                            )
                        )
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
            val isDeletedNotice = isDeletionNoticeCandidate(candidate)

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
                    if (isViewOnceProtected(targetMessage)) {
                        // Never overwrite or remove View Once records or their locally archived previews on deletion notices.
                        AppLog.i(TAG, "DIAGNOSTIC: Preserved View Once message ${targetMessage.id} untouched after deleted notice")
                    } else {
                        notificationDao.update(
                            targetMessage.copy(
                                status = NotificationMessageEntity.STATUS_DELETED_NOTICE
                            )
                        )
                        AppLog.i(TAG, "DIAGNOSTIC: Preserved original message ${targetMessage.id} and marked as deleted by sender")
                    }
                }
            }

            // Step 1: Check by stable deterministic fingerprint
            if (candidate.fingerprint.isNotBlank()) {
                val existingByFp = notificationDao.findByFingerprint(candidate.fingerprint)
                if (existingByFp != null) {
                    AppLog.i(TAG, "DIAGNOSTIC: DB Deduplicated by fingerprint -> existing id=${existingByFp.id}")
                    if (!(isViewOnceProtected(existingByFp) && isDeletedNotice) &&
                        ((!candidate.thumbnailPath.isNullOrBlank() && existingByFp.thumbnailPath.isNullOrBlank()) ||
                            (!candidate.viewOnceLocalPath.isNullOrBlank() && existingByFp.viewOnceLocalPath.isNullOrBlank()) ||
                            (candidate.isViewOnce && !existingByFp.isViewOnce))
                    ) {
                        val mergedVoPath = existingByFp.viewOnceLocalPath ?: candidate.viewOnceLocalPath
                        val upgradedHint = resolveMergedMediaHint(existingByFp.mediaTypeHint, candidate.mediaTypeHint, mergedVoPath)
                        notificationDao.update(
                            existingByFp.copy(
                                thumbnailPath = existingByFp.thumbnailPath ?: candidate.thumbnailPath,
                                viewOnceLocalPath = mergedVoPath,
                                isViewOnce = existingByFp.isViewOnce || candidate.isViewOnce,
                                mediaTypeHint = upgradedHint
                            )
                        )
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
                if (!(isViewOnceProtected(exactDuplicate) && isDeletedNotice) &&
                    ((!candidate.thumbnailPath.isNullOrBlank() && exactDuplicate.thumbnailPath.isNullOrBlank()) ||
                        (!candidate.viewOnceLocalPath.isNullOrBlank() && exactDuplicate.viewOnceLocalPath.isNullOrBlank()) ||
                        (candidate.isViewOnce && !exactDuplicate.isViewOnce))
                ) {
                    val mergedVoPath = exactDuplicate.viewOnceLocalPath ?: candidate.viewOnceLocalPath
                    val upgradedHint = resolveMergedMediaHint(exactDuplicate.mediaTypeHint, candidate.mediaTypeHint, mergedVoPath)
                    notificationDao.update(
                        exactDuplicate.copy(
                            thumbnailPath = exactDuplicate.thumbnailPath ?: candidate.thumbnailPath,
                            viewOnceLocalPath = mergedVoPath,
                            isViewOnce = exactDuplicate.isViewOnce || candidate.isViewOnce,
                            mediaTypeHint = upgradedHint
                        )
                    )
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
                    if (isViewOnceProtected(existing) && isDeletedNotice) {
                        return existing.id
                    }

                    val isInstaPhotoUpgrade = existing.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                            existing.messageText.equals("Photo", true) && !candidate.messageText.equals("Photo", true)
                    val candidateIsMoreAuthoritative = (!candidate.notificationTag.isNullOrBlank() && existing.notificationTag.isNullOrBlank()) ||
                            (existing.timestamp == existing.postTimeMillis && candidate.timestamp != candidate.postTimeMillis) ||
                            isInstaPhotoUpgrade

                    val upgradedText = if (isInstaPhotoUpgrade && !isViewOnceProtected(existing)) {
                        candidate.messageText
                    } else existing.messageText

                    val mergedVoPath = existing.viewOnceLocalPath ?: candidate.viewOnceLocalPath
                    val upgradedHint = resolveMergedMediaHint(existing.mediaTypeHint, candidate.mediaTypeHint, mergedVoPath)

                    val upgraded = existing.copy(
                        messageText = upgradedText,
                        timestamp = if (candidateIsMoreAuthoritative) candidate.timestamp else existing.timestamp,
                        postTimeMillis = if (candidateIsMoreAuthoritative) candidate.postTimeMillis else existing.postTimeMillis,
                        notificationKey = if (candidateIsMoreAuthoritative) candidate.notificationKey else existing.notificationKey,
                        notificationTag = if (candidateIsMoreAuthoritative) candidate.notificationTag else existing.notificationTag,
                        fingerprint = if (candidateIsMoreAuthoritative) candidate.fingerprint else existing.fingerprint,
                        thumbnailPath = existing.thumbnailPath ?: candidate.thumbnailPath,
                        viewOnceLocalPath = mergedVoPath,
                        mediaTypeHint = upgradedHint,
                        isViewOnce = existing.isViewOnce || candidate.isViewOnce,
                        status = if (isViewOnceProtected(existing)) existing.status else existing.status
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
                    if (!(isViewOnceProtected(rangeMatch) && isDeletedNotice) &&
                        ((!candidate.thumbnailPath.isNullOrBlank() && rangeMatch.thumbnailPath.isNullOrBlank()) ||
                            (!candidate.viewOnceLocalPath.isNullOrBlank() && rangeMatch.viewOnceLocalPath.isNullOrBlank()))
                    ) {
                        val mergedVoPath = rangeMatch.viewOnceLocalPath ?: candidate.viewOnceLocalPath
                        val upgradedHint = resolveMergedMediaHint(rangeMatch.mediaTypeHint, candidate.mediaTypeHint, mergedVoPath)
                        notificationDao.update(
                            rangeMatch.copy(
                                thumbnailPath = rangeMatch.thumbnailPath ?: candidate.thumbnailPath,
                                viewOnceLocalPath = mergedVoPath,
                                isViewOnce = rangeMatch.isViewOnce || candidate.isViewOnce,
                                mediaTypeHint = upgradedHint
                            )
                        )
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
                    val bothDistinctAuthoritative = candidate.timestamp > 0 &&
                        candidate.timestamp != candidate.postTimeMillis &&
                        latestExisting.timestamp > 0 &&
                        latestExisting.timestamp != latestExisting.postTimeMillis &&
                        timeDiff > 1_000L
                    val distinctViewOnce = (isViewOnceProtected(latestExisting) || isViewOnceProtected(candidate)) &&
                        (timeDiff > 1_000L ||
                            (!latestExisting.viewOnceLocalPath.isNullOrBlank() &&
                                !candidate.viewOnceLocalPath.isNullOrBlank() &&
                                latestExisting.viewOnceLocalPath != candidate.viewOnceLocalPath))
                    if (!bothDistinctAuthoritative && !distinctViewOnce &&
                        (timeDiff < 20_000L || (latestExisting.postTimeMillis == candidate.postTimeMillis && latestExisting.messageText == candidate.messageText))
                    ) {
                        AppLog.i(
                            TAG,
                            "DIAGNOSTIC: DB Deduplicated batch history item -> existing id=${latestExisting.id}"
                        )
                        if (!(isViewOnceProtected(latestExisting) && isDeletedNotice) &&
                            ((!candidate.thumbnailPath.isNullOrBlank() && latestExisting.thumbnailPath.isNullOrBlank()) ||
                                (!candidate.viewOnceLocalPath.isNullOrBlank() && latestExisting.viewOnceLocalPath.isNullOrBlank()))
                        ) {
                            val mergedVoPath = latestExisting.viewOnceLocalPath ?: candidate.viewOnceLocalPath
                            val upgradedHint = resolveMergedMediaHint(latestExisting.mediaTypeHint, candidate.mediaTypeHint, mergedVoPath)
                            notificationDao.update(
                                latestExisting.copy(
                                    thumbnailPath = latestExisting.thumbnailPath ?: candidate.thumbnailPath,
                                    viewOnceLocalPath = mergedVoPath,
                                    isViewOnce = latestExisting.isViewOnce || candidate.isViewOnce,
                                    mediaTypeHint = upgradedHint
                                )
                            )
                        }
                        return latestExisting.id
                    }
                }
            }

            // Step 4: Check for edited message
            // Real edits in WhatsApp only occur on non-placeholder text messages in MessagingStyle
            // where an existing stored message's exact sender and millisecond timestamp are preserved,
            // its old text was replaced in-place, and the edit notification arrived meaningfully later (>= 3s)
            // than the original postTime (blocking rapid same-second swipe-to-reply bursts).
            val resolvedPreExistingMax = if (preExistingMaxTimestamp > 0L) {
                preExistingMaxTimestamp
            } else {
                notificationDao.findLatestMessageInConversation(
                    candidate.packageName,
                    candidate.conversationTitle
                )?.timestamp ?: 0L
            }
            val isNewerTimestamp = resolvedPreExistingMax > 0L && candidate.timestamp > resolvedPreExistingMax
            val isEligibleForEdit = !isNewerTimestamp &&
                    !isViewOnceProtected(candidate) &&
                    !isDeletedNotice &&
                    candidate.status != NotificationMessageEntity.STATUS_PREVIEW_HIDDEN &&
                    candidate.status != NotificationMessageEntity.STATUS_CALL_LOG &&
                    !candidate.isHiddenPreview &&
                    (candidate.mediaTypeHint == null || candidate.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE) &&
                    candidate.timestamp > 0L &&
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
                val wasInsertedInSameBatch = originalMessage != null && batchInserted.any { it.id == originalMessage.id }
                val originalStillPresentInBatch = originalMessage != null &&
                    batchContentKey(
                        originalMessage.packageName,
                        originalMessage.senderName,
                        originalMessage.timestamp,
                        originalMessage.messageText
                    ) in incomingBatchKeys
                val postTimeElapsedMs = if (originalMessage != null && candidate.postTimeMillis > 0L && originalMessage.postTimeMillis > 0L) {
                    candidate.postTimeMillis - originalMessage.postTimeMillis
                } else Long.MAX_VALUE
                val tooFastForRealEdit = postTimeElapsedMs in Long.MIN_VALUE until 3_000L
                val originalIsMediaOrPlaceholder = originalMessage == null ||
                        isViewOnceProtected(originalMessage) ||
                        originalMessage.isHiddenPreview ||
                        originalMessage.status == NotificationMessageEntity.STATUS_DELETED_NOTICE ||
                        originalMessage.status == NotificationMessageEntity.STATUS_PREVIEW_HIDDEN ||
                        originalMessage.status == NotificationMessageEntity.STATUS_CALL_LOG ||
                        (originalMessage.mediaTypeHint != null &&
                            originalMessage.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE) ||
                        originalMessage.messageText.startsWith("Sent a ", ignoreCase = true) ||
                        originalMessage.messageText.endsWith(".apk", ignoreCase = true)

                if (originalMessage != null &&
                    !wasInsertedInSameBatch &&
                    !originalStillPresentInBatch &&
                    !tooFastForRealEdit &&
                    !originalIsMediaOrPlaceholder
                ) {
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

    suspend fun markConversationRead(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    ) = withContext(Dispatchers.IO) {
        notificationDao.markConversationAsRead(conversationTitle, packageName, conversationId)
    }

    suspend fun markAllAsRead(): Int = withContext(Dispatchers.IO) {
        val updated = notificationDao.markAllAsRead()
        AppLog.i(TAG, "Marked all chats as read, updated $updated messages")
        updated
    }

    suspend fun getMessagesForConversationList(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    ): List<NotificationMessageEntity> = withContext(Dispatchers.IO) {
        notificationDao.getMessagesListByConversation(conversationTitle, packageName, conversationId)
            .sortedWith(NotificationMessageEntity.OLDEST_FIRST_COMPARATOR)
    }

    suspend fun updateThumbnailPath(id: Long, thumbnailPath: String?) = withContext(Dispatchers.IO) {
        val existing = notificationDao.getById(id) ?: return@withContext
        notificationDao.update(existing.copy(thumbnailPath = thumbnailPath))
    }

    suspend fun deleteMessage(id: Long) = withContext(Dispatchers.IO) {
        notificationDao.deleteById(id)
    }

    suspend fun deleteConversation(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    ) = withContext(Dispatchers.IO) {
        notificationDao.deleteConversation(conversationTitle, packageName, conversationId)
    }

    suspend fun clearHistory(): Int = withContext(Dispatchers.IO) {
        notificationDao.deleteAll()
    }

    suspend fun pruneOldMessages(retentionDays: Int): Int = withContext(Dispatchers.IO) {
        if (retentionDays <= 0) return@withContext 0
        val cutoff = System.currentTimeMillis() - (retentionDays.toLong() * 24 * 60 * 60 * 1000L)
        notificationDao.deleteOlderThan(cutoff)
    }

    suspend fun getAllForBackup(): List<NotificationMessageEntity> = withContext(Dispatchers.IO) {
        notificationDao.getAllForBackup()
    }

    suspend fun restoreMessages(messages: List<NotificationMessageEntity>): List<Long> = withContext(Dispatchers.IO) {
        notificationDao.insertAll(messages.map { it.withCaptureFingerprint() })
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
                    val newConversationId = NotificationMessageEntity.generateConversationId(
                        packageName = msg.packageName,
                        isGroup = resolved.isGroup,
                        conversationTitle = resolved.conversationTitle
                    )
                    notificationDao.updateConversationTitle(
                        id = msg.id,
                        newConversationTitle = resolved.conversationTitle,
                        newGroupTitle = resolved.groupTitle,
                        isGroup = resolved.isGroup,
                        newConversationId = newConversationId
                    )
                    if (context != null) {
                        com.wamemory.app.util.AvatarHelper.cleanupAvatarForTitle(context, msg.conversationTitle, msg.packageName)
                    }
                    migratedCount++
                }
            }
            // 2. Fix Instagram 1-on-1 direct messages wrongly titled after user's handle (e.g. _hammad_tahir)
            //    and repair any rows corrupted by reaction-sender splitting ("Reacted ... to your message")
            val allMessages = notificationDao.getAllNotificationsList()
            for (msg in allMessages) {
                val cleanTitle = NotificationMessageEntity.normalizeTitle(msg.conversationTitle).orEmpty()
                if (NotificationMessageEntity.isReactionSenderCorruption(msg.senderName) &&
                    cleanTitle.isNotBlank() &&
                    !NotificationMessageEntity.isGenericConversationTitle(cleanTitle)
                ) {
                    val fixedConvId = NotificationMessageEntity.generateConversationId(
                        packageName = msg.packageName,
                        isGroup = false,
                        conversationTitle = cleanTitle
                    )
                    notificationDao.update(
                        msg.copy(
                            conversationTitle = cleanTitle,
                            senderName = cleanTitle,
                            groupTitle = null,
                            isGroup = false,
                            conversationId = fixedConvId
                        )
                    )
                    migratedCount++
                }
            }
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
                    val fixedConvId = NotificationMessageEntity.generateConversationId(
                        packageName = msg.packageName,
                        isGroup = false,
                        conversationTitle = newTitle
                    )
                    notificationDao.update(
                        msg.copy(
                            conversationTitle = newTitle,
                            senderName = newSender,
                            messageText = newText,
                            groupTitle = null,
                            isGroup = false,
                            conversationId = fixedConvId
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

    private fun isSafeDmSenderCandidate(sender: String): Boolean {
        val clean = sender.trim()
        if (clean.isEmpty() || clean.length > 40) return false
        if (clean.contains("://") || clean.equals("http", true) || clean.equals("https", true)) return false
        if (NotificationMessageEntity.isGenericConversationTitle(clean)) return false
        if (com.wamemory.app.service.NotificationParser.isSelfName(clean)) return false
        if (NotificationMessageEntity.isReactionSenderCorruption(clean)) return false
        if (com.wamemory.app.service.NotificationParser.isSummaryText(clean)) return false
        return true
    }

    /**
     * Non-destructively repairs existing rows that were routed to the wrong conversation thread:
     * - Restores generic/multi-chat summary titled messages to their real sender when available
     * - Splits `"Sender @ Group"` titles into proper group threads and cleans `@ Group` sender suffixes
     * - Repairs Instagram self-handle duplicate threads (e.g. `_hammad_tahir` duplicating `hania`)
     * - Separates mixed 1-on-1 DM messages whose distinct senderName was overwritten by another chat
     * - Normalizes titles (invisible marks / "(N messages)") and keeps groupTitle + conversationId consistent
     */
    suspend fun repairMisroutedConversationThreads(context: android.content.Context? = null): Int = saveMutex.withLock {
        var repairedCount = 0
        try {
            val allMessages = notificationDao.getAllNotificationsList()
            if (allMessages.isEmpty()) return@withLock 0

            val discoveredIgHandles = HashSet<String>()
            if (context != null) {
                discoveredIgHandles.addAll(SettingsRepository(context).getKnownInstagramHandles())
            }
            val handlePrefixRegex = Regex("^\\((_[a-zA-Z0-9._]{1,29}|[a-zA-Z0-9._]*[._][a-zA-Z0-9._]{2,29})\\)\\s+")
            for (m in allMessages) {
                if (m.packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
                    val sub = m.subText?.trim()?.removePrefix("(")?.removeSuffix(")")?.trim()
                    if (!sub.isNullOrBlank() &&
                        !sub.contains(" ") &&
                        !NotificationMessageEntity.isGenericConversationTitle(sub) &&
                        !com.wamemory.app.service.NotificationParser.isSummaryText(sub)
                    ) {
                        discoveredIgHandles.add(sub)
                    }
                    handlePrefixRegex.find(m.conversationTitle)?.groupValues?.getOrNull(1)?.let { discoveredIgHandles.add(it) }
                    m.groupTitle?.let { g ->
                        handlePrefixRegex.find(g)?.groupValues?.getOrNull(1)?.let { discoveredIgHandles.add(it) }
                    }
                    // If a row's conversationTitle starts with `_` yet holds a distinct valid senderName on a DM,
                    // that `_handle` is the logged-in account handle accidentally placed in title.
                    val normConv = NotificationMessageEntity.normalizeTitle(m.conversationTitle).orEmpty()
                    val normSender = NotificationMessageEntity.normalizeTitle(m.senderName).orEmpty()
                    if (!m.isGroup &&
                        normConv.startsWith("_") &&
                        isSafeDmSenderCandidate(normSender) &&
                        !normSender.equals(normConv, ignoreCase = true)
                    ) {
                        discoveredIgHandles.add(normConv)
                    }
                }
            }
            if (context != null && discoveredIgHandles.isNotEmpty()) {
                SettingsRepository(context).recordInstagramHandles(discoveredIgHandles)
            }
            val lowerIgSelfHandles = discoveredIgHandles.mapTo(HashSet()) { it.lowercase() }
            val nonSelfIgTitles = allMessages
                .filter {
                    it.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                        !NotificationMessageEntity.isGenericConversationTitle(it.conversationTitle) &&
                        !lowerIgSelfHandles.contains((NotificationMessageEntity.normalizeTitle(it.conversationTitle) ?: it.conversationTitle).lowercase())
                }
                .mapNotNull { NotificationMessageEntity.normalizeTitle(it.conversationTitle) }
                .distinctBy { it.lowercase() }

            val existingNonGenericTitlesByPkg = allMessages
                .filter {
                    !NotificationMessageEntity.isGenericConversationTitle(it.conversationTitle) &&
                        !(it.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                            lowerIgSelfHandles.contains(it.conversationTitle.trim().lowercase()))
                }
                .groupBy { it.packageName }
                .mapValues { (_, rows) ->
                    rows.mapNotNullTo(HashSet()) {
                        NotificationMessageEntity.normalizeTitle(it.conversationTitle)?.lowercase()
                    }
                }

            val distinctDmSendersByThread = allMessages
                .filter { !it.isGroup && it.status != NotificationMessageEntity.STATUS_CALL_LOG }
                .groupBy {
                    val cleanTitle = NotificationMessageEntity.normalizeTitle(it.conversationTitle) ?: it.conversationTitle.trim()
                    "${it.packageName}|${cleanTitle.lowercase()}"
                }
                .mapValues { (_, rows) ->
                    rows.mapNotNullTo(HashSet()) { row ->
                        NotificationMessageEntity.normalizeTitle(row.senderName)
                            ?.takeIf { isSafeDmSenderCandidate(it) }
                            ?.lowercase()
                    }
                }

            val genuineDmTitlesByPkg = allMessages
                .filter {
                    !it.isGroup &&
                        it.status != NotificationMessageEntity.STATUS_CALL_LOG &&
                        !NotificationMessageEntity.isGenericConversationTitle(it.conversationTitle)
                }
                .filter { row ->
                    val conv = NotificationMessageEntity.normalizeTitle(row.conversationTitle) ?: row.conversationTitle.trim()
                    val sender = NotificationMessageEntity.normalizeTitle(row.senderName) ?: row.senderName.trim()
                    conv.equals(sender, ignoreCase = true)
                }
                .groupBy { it.packageName }
                .mapValues { (_, rows) ->
                    rows.mapNotNullTo(HashSet()) {
                        NotificationMessageEntity.normalizeTitle(it.conversationTitle)?.lowercase()
                    }
                }

            for (msg in allMessages) {
                var targetTitle = NotificationMessageEntity.normalizeTitle(msg.conversationTitle) ?: msg.conversationTitle.trim()
                var targetSender = NotificationMessageEntity.normalizeTitle(msg.senderName) ?: msg.senderName.trim()
                var targetText = msg.messageText
                var targetIsGroup = msg.isGroup
                var targetGroupTitle = msg.groupTitle?.let { NotificationMessageEntity.normalizeTitle(it) ?: it.trim() }

                // 1. Repair WhatsApp "Sender @ Group Name" rows into the real group thread
                val convAtSplit = com.wamemory.app.service.NotificationParser.splitSenderAtGroup(targetTitle)
                if (convAtSplit != null) {
                    targetTitle = convAtSplit.second
                    targetIsGroup = true
                    targetGroupTitle = convAtSplit.second
                    val senderAtSplit = com.wamemory.app.service.NotificationParser.splitSenderAtGroup(targetSender)
                    if (senderAtSplit != null) {
                        targetSender = senderAtSplit.first
                    } else if (targetSender.equals(msg.conversationTitle.trim(), ignoreCase = true) ||
                        NotificationMessageEntity.isGenericConversationTitle(targetSender)
                    ) {
                        targetSender = convAtSplit.first
                    }
                } else {
                    val senderAtSplit = com.wamemory.app.service.NotificationParser.splitSenderAtGroup(targetSender)
                    if (senderAtSplit != null &&
                        (targetIsGroup || targetTitle.equals(senderAtSplit.second, ignoreCase = true) || targetTitle.startsWith(senderAtSplit.second.take(10), ignoreCase = true))
                    ) {
                        targetSender = senderAtSplit.first
                        targetIsGroup = true
                        targetGroupTitle = targetGroupTitle ?: targetTitle
                    }
                }

                // 2. Repair Instagram self-handle threads (e.g. `_hammad_tahir`)
                if (msg.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                    lowerIgSelfHandles.contains(targetTitle.lowercase())
                ) {
                    val senderNotSelf = isSafeDmSenderCandidate(targetSender) &&
                        !lowerIgSelfHandles.contains(targetSender.lowercase())
                    if (senderNotSelf) {
                        targetTitle = targetSender
                        targetIsGroup = false
                        targetGroupTitle = null
                    } else if (targetText.contains(": ")) {
                        val colonSender = NotificationMessageEntity.normalizeTitle(targetText.substringBefore(": ").trim())
                        val colonRest = targetText.substringAfter(": ").trim()
                        if (!colonSender.isNullOrBlank() &&
                            colonRest.isNotBlank() &&
                            isSafeDmSenderCandidate(colonSender) &&
                            !lowerIgSelfHandles.contains(colonSender.lowercase())
                        ) {
                            targetSender = colonSender
                            targetText = colonRest
                            targetTitle = colonSender
                            targetIsGroup = false
                            targetGroupTitle = null
                        }
                    } else if (context != null) {
                        val matchedPeer = com.wamemory.app.util.AvatarHelper.findMatchingContactByAvatar(
                            context = context,
                            sourceTitle = targetTitle,
                            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
                            candidateTitles = nonSelfIgTitles
                        )
                        if (!matchedPeer.isNullOrBlank()) {
                            targetTitle = matchedPeer
                            targetSender = matchedPeer
                            targetIsGroup = false
                            targetGroupTitle = null
                        }
                    }
                }

                val isGenericOrSummaryConv = NotificationMessageEntity.isGenericConversationTitle(targetTitle) ||
                    com.wamemory.app.service.NotificationParser.isSummaryText(targetTitle)

                if (isGenericOrSummaryConv && isSafeDmSenderCandidate(targetSender) &&
                    !(msg.packageName == NotificationMessageEntity.PKG_INSTAGRAM && lowerIgSelfHandles.contains(targetSender.lowercase()))
                ) {
                    targetTitle = targetSender
                    targetIsGroup = false
                    targetGroupTitle = null
                } else if (!targetIsGroup &&
                    msg.status != NotificationMessageEntity.STATUS_CALL_LOG &&
                    isSafeDmSenderCandidate(targetSender) &&
                    !(msg.packageName == NotificationMessageEntity.PKG_INSTAGRAM && lowerIgSelfHandles.contains(targetSender.lowercase())) &&
                    !targetSender.equals(targetTitle, ignoreCase = true)
                ) {
                    val dmKey = "${msg.packageName}|${targetTitle.lowercase()}"
                    val dmSenders = distinctDmSendersByThread[dmKey].orEmpty()
                    val senderHasOwnThread = existingNonGenericTitlesByPkg[msg.packageName]
                        ?.contains(targetSender.lowercase()) == true
                    if (dmSenders.size > 1 || senderHasOwnThread) {
                        targetTitle = targetSender
                        targetIsGroup = false
                        targetGroupTitle = null
                    }
                } else if (msg.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                    targetIsGroup &&
                    genuineDmTitlesByPkg[msg.packageName]?.contains(targetTitle.lowercase()) == true &&
                    isSafeDmSenderCandidate(targetSender) &&
                    !lowerIgSelfHandles.contains(targetSender.lowercase())
                ) {
                    targetTitle = targetSender
                    targetIsGroup = false
                    targetGroupTitle = null
                } else if (targetIsGroup &&
                    !targetGroupTitle.isNullOrBlank() &&
                    !targetGroupTitle.equals(targetTitle, ignoreCase = true) &&
                    !NotificationMessageEntity.isGenericConversationTitle(targetGroupTitle) &&
                    !com.wamemory.app.service.NotificationParser.isSummaryText(targetGroupTitle)
                ) {
                    targetTitle = targetGroupTitle
                }

                val expectedGroupTitle = if (targetIsGroup) (targetGroupTitle ?: targetTitle) else null
                val expectedConvId = NotificationMessageEntity.generateConversationId(
                    packageName = msg.packageName,
                    isGroup = targetIsGroup,
                    conversationTitle = targetTitle
                )

                if (msg.conversationTitle != targetTitle ||
                    msg.senderName != targetSender ||
                    msg.messageText != targetText ||
                    msg.isGroup != targetIsGroup ||
                    msg.groupTitle != expectedGroupTitle ||
                    msg.conversationId != expectedConvId
                ) {
                    notificationDao.update(
                        msg.copy(
                            conversationTitle = targetTitle,
                            senderName = targetSender,
                            messageText = targetText,
                            isGroup = targetIsGroup,
                            groupTitle = expectedGroupTitle,
                            conversationId = expectedConvId
                        )
                    )
                    repairedCount++
                }
            }

            if (context != null) {
                for (selfHandle in discoveredIgHandles) {
                    com.wamemory.app.util.AvatarHelper.cleanupAvatarForTitle(
                        context = context,
                        conversationTitle = selfHandle,
                        packageName = NotificationMessageEntity.PKG_INSTAGRAM
                    )
                }
            }

            if (repairedCount > 0) {
                AppLog.i(TAG, "DIAGNOSTIC: Repaired $repairedCount misrouted conversation thread records")
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Error repairing misrouted conversation threads", e)
        }
        return repairedCount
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
                        val newConversationId = NotificationMessageEntity.generateConversationId(
                            packageName = msg.packageName,
                            isGroup = resolved.isGroup,
                            conversationTitle = resolved.conversationTitle
                        )
                        notificationDao.updateConversationTitle(
                            id = msg.id,
                            newConversationTitle = resolved.conversationTitle,
                            newGroupTitle = resolved.groupTitle,
                            isGroup = resolved.isGroup,
                            newConversationId = newConversationId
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

            // Step 1: Noise identification (preserve structured STATUS_CALL_LOG and View Once entries)
            for (msg in allMessages) {
                if (msg.status == NotificationMessageEntity.STATUS_CALL_LOG || isViewOnceProtected(msg)) continue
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
                            val (retained, duplicate) = if (!other.viewOnceLocalPath.isNullOrBlank() && current.viewOnceLocalPath.isNullOrBlank()) {
                                Pair(other, current)
                            } else if (!current.viewOnceLocalPath.isNullOrBlank() && other.viewOnceLocalPath.isNullOrBlank()) {
                                Pair(current, other)
                            } else if (!other.notificationTag.isNullOrBlank() && current.notificationTag.isNullOrBlank()) {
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
                                val mergedThumb = retained.thumbnailPath ?: duplicate.thumbnailPath
                                val mergedVoPath = retained.viewOnceLocalPath ?: duplicate.viewOnceLocalPath
                                val mergedIsViewOnce = retained.isViewOnce || duplicate.isViewOnce
                                val mergedHint = resolveMergedMediaHint(retained.mediaTypeHint, duplicate.mediaTypeHint, mergedVoPath)
                                if (mergedThumb != retained.thumbnailPath ||
                                    mergedVoPath != retained.viewOnceLocalPath ||
                                    mergedIsViewOnce != retained.isViewOnce ||
                                    mergedHint != retained.mediaTypeHint
                                ) {
                                    notificationDao.update(
                                        retained.copy(
                                            thumbnailPath = mergedThumb,
                                            viewOnceLocalPath = mergedVoPath,
                                            isViewOnce = mergedIsViewOnce,
                                            mediaTypeHint = mergedHint
                                        )
                                    )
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
        val resolvedConvId = if (conversationId.isNotBlank()) {
            conversationId
        } else {
            NotificationMessageEntity.generateConversationId(packageName, isGroup, conversationTitle)
        }
        val resolvedCaptureFp = if (captureFingerprint.isNotBlank()) {
            captureFingerprint
        } else {
            NotificationMessageEntity.generateCaptureFingerprint(
                packageName = packageName,
                conversationTitle = conversationTitle,
                senderName = senderName,
                messageText = messageText,
                notificationKey = notificationKey,
                notificationId = notificationId,
                notificationTag = notificationTag,
                postTimeMillis = postTimeMillis.takeIf { it > 0 } ?: timestamp
            )
        }
        return if (resolvedConvId == conversationId && resolvedCaptureFp == captureFingerprint) {
            this
        } else {
            copy(conversationId = resolvedConvId, captureFingerprint = resolvedCaptureFp)
        }
    }

    companion object {
        private const val TAG = "NotificationRepository"

        internal fun isViewOnceProtected(entity: NotificationMessageEntity): Boolean {
            return entity.isViewOnce ||
                com.wamemory.app.service.NotificationParser.isExplicitViewOnceMarker(entity.messageText) ||
                !entity.viewOnceLocalPath.isNullOrBlank()
        }

        internal fun isDeletionNoticeCandidate(entity: NotificationMessageEntity): Boolean {
            return NotificationMessageEntity.isDeletedNotice(
                status = entity.status,
                mediaTypeHint = entity.mediaTypeHint,
                text = entity.messageText
            )
        }

        internal fun resolveMergedMediaHint(
            existingHint: String?,
            candidateHint: String?,
            mergedViewOncePath: String?
        ): String? {
            if (!candidateHint.isNullOrBlank() && candidateHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                return candidateHint
            }
            if (!existingHint.isNullOrBlank() && existingHint != NotificationMessageEntity.MEDIA_HINT_NONE) {
                return existingHint
            }
            return if (!mergedViewOncePath.isNullOrBlank()) {
                NotificationMessageEntity.MEDIA_HINT_PHOTO
            } else {
                existingHint ?: candidateHint
            }
        }

        /**
         * Converts raw user search input into an FTS4 prefix query (e.g. "hello wor" -> "hello* wor*")
         * when tokens are safe alphanumeric words >= 2 chars, returning null to fall back to LIKE
         * when query is blank or contains special punctuation/symbols.
         */
        fun buildSafeFtsPrefixQuery(rawQuery: String): String? {
            val trimmed = rawQuery.trim()
            if (trimmed.isEmpty()) return null
            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null
            val allSafe = tokens.all { token ->
                token.length >= 2 && token.all { it.isLetterOrDigit() || it == '_' }
            }
            if (!allSafe) return null
            return tokens.joinToString(" ") { "$it*" }
        }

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
            val isPostReelPlaceholder = existing.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                    ((existing.messageText.trim().equals("Photo", true) && (candidate.messageText.contains("post", true) || candidate.messageText.contains("reel", true))) ||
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

            // Distinct non-null View Once paths represent separate photos
            if (!existing.viewOnceLocalPath.isNullOrBlank() &&
                !candidate.viewOnceLocalPath.isNullOrBlank() &&
                existing.viewOnceLocalPath != candidate.viewOnceLocalPath
            ) {
                return false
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

            // View Once protection: two separate View Once notifications must NEVER be collapsed.
            // Allow progressive update correlation symmetrically ONLY when the same tagged notification
            // updates within 15s and one row lacks viewOnceLocalPath while the other carries it,
            // with a fallback timestamp or <= 1s jitter.
            if (existing.isViewOnce || candidate.isViewOnce) {
                val oneUnlinkedOneCaptured =
                    existing.viewOnceLocalPath.isNullOrBlank() != candidate.viewOnceLocalPath.isNullOrBlank()
                val existingUsesFallback = existing.timestamp == existing.postTimeMillis
                val candidateUsesFallback = candidate.timestamp == candidate.postTimeMillis
                return existing.isViewOnce &&
                    candidate.isViewOnce &&
                    sameNotificationIdentity &&
                    postTimeDiff <= 15_000L &&
                    oneUnlinkedOneCaptured &&
                    (existingUsesFallback || candidateUsesFallback || timeDiff <= 1_000L)
            }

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
