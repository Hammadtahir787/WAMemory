package com.wamemory.app.data.local.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.flow.Flow

data class ConversationSummary(
    val conversationTitle: String,
    val packageName: String,
    val isGroup: Boolean,
    val groupTitle: String?,
    val latestMessageText: String,
    val latestTimestamp: Long,
    val latestSenderName: String,
    val messageCount: Int,
    val unreadCount: Int,
    val latestMediaTypeHint: String?,
    val hasDeletedMessages: Boolean = false,
    val hasEditedMessages: Boolean = false,
    val deletedCount: Int = 0,
    val editedCount: Int = 0,
    val conversationId: String = ""
)

data class ConversationFilterCounts(
    val totalChats: Int,
    val totalMessages: Int,
    val totalUnread: Int,
    val waCount: Int,
    val bizCount: Int,
    val igCount: Int,
    val deletedChatsCount: Int,
    val editedChatsCount: Int,
    val callChatsCount: Int = 0,
    val viewOnceChatsCount: Int = 0
)

data class ConversationDetailStats(
    val totalCount: Int,
    val deletedCount: Int,
    val editedCount: Int,
    val callsCount: Int = 0,
    val viewOnceCount: Int = 0
)

data class ThreadIdentityProjection(
    val conversationTitle: String,
    val isGroup: Boolean,
    val conversationId: String
)

data class NotificationStats(
    val totalMessages: Int,
    val todayMessages: Int,
    val totalConversations: Int,
    val editedMessages: Int
)

@Dao
interface NotificationDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: NotificationMessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<NotificationMessageEntity>): List<Long>

    @Update
    suspend fun update(entity: NotificationMessageEntity)

    @Query("SELECT * FROM notification_messages WHERE id = :id")
    suspend fun getById(id: Long): NotificationMessageEntity?

    @Query("SELECT * FROM notification_messages WHERE id IN (:ids)")
    suspend fun getMessagesByIds(ids: List<Long>): List<NotificationMessageEntity>

    @Query("""
        SELECT m.* FROM notification_messages m
        INNER JOIN notification_messages_fts fts ON m.rowid = fts.docid
        WHERE notification_messages_fts MATCH :ftsQuery
          AND m.senderName != 'You' COLLATE NOCASE
          AND m.senderName != 'Me' COLLATE NOCASE
        ORDER BY m.timestamp DESC, m.id DESC
        LIMIT :limit
    """)
    suspend fun searchFtsMessages(ftsQuery: String, limit: Int = 40): List<NotificationMessageEntity>

    @Query("SELECT * FROM notification_messages WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun findByFingerprint(fingerprint: String): NotificationMessageEntity?

    @Query("SELECT * FROM notification_messages WHERE captureFingerprint = :captureFingerprint LIMIT 1")
    suspend fun findByCaptureFingerprint(captureFingerprint: String): NotificationMessageEntity?

    @Query("SELECT * FROM notification_messages WHERE notificationKey = :key ORDER BY timestamp DESC LIMIT 1")
    suspend fun findByKey(key: String): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND senderName = :senderName 
          AND messageText = :messageText 
          AND timestamp = :timestamp 
        LIMIT 1
    """)
    suspend fun findExactMatch(
        packageName: String,
        conversationTitle: String,
        senderName: String,
        messageText: String,
        timestamp: Long
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND senderName = :senderName 
          AND timestamp = :timestamp 
          AND messageText != :messageText 
          AND status NOT IN ('DELETED_NOTICE', 'PREVIEW_HIDDEN', 'CALL_LOG')
          AND isHiddenPreview = 0
          AND (mediaTypeHint IS NULL OR mediaTypeHint = 'NONE')
        ORDER BY id DESC LIMIT 1
    """)
    suspend fun findEditedOriginal(
        packageName: String,
        conversationTitle: String,
        senderName: String,
        timestamp: Long,
        messageText: String
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND senderName = :senderName 
          AND messageText = :messageText 
          AND timestamp BETWEEN :minTime AND :maxTime 
        ORDER BY timestamp DESC LIMIT 1
    """)
    suspend fun findRecentSameContent(
        packageName: String,
        conversationTitle: String,
        senderName: String,
        messageText: String,
        minTime: Long,
        maxTime: Long
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND senderName = :senderName 
          AND messageText = :messageText 
          AND timestamp BETWEEN :minTime AND :maxTime 
        ORDER BY ABS(timestamp - :targetTime) ASC 
        LIMIT 1
    """)
    suspend fun findExistingMessageInRange(
        packageName: String,
        conversationTitle: String,
        senderName: String,
        messageText: String,
        minTime: Long,
        maxTime: Long,
        targetTime: Long
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND senderName = :senderName 
          AND messageText = :messageText 
        ORDER BY timestamp DESC 
        LIMIT 1
    """)
    suspend fun findLatestMatchingMessage(
        packageName: String,
        conversationTitle: String,
        senderName: String,
        messageText: String
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND messageText = :messageText 
          AND timestamp BETWEEN :minTime AND :maxTime 
        ORDER BY timestamp DESC LIMIT 1
    """)
    suspend fun findPotentialDuplicate(
        packageName: String,
        conversationTitle: String,
        messageText: String,
        minTime: Long,
        maxTime: Long
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
        ORDER BY timestamp DESC, id DESC
    """)
    fun getAllNotifications(): Flow<List<NotificationMessageEntity>>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
        ORDER BY timestamp DESC, id DESC
    """)
    suspend fun getAllNotificationsList(): List<NotificationMessageEntity>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE (
            (:conversationId != '' AND conversationId = :conversationId)
            OR (:conversationId = '' AND conversationTitle = :conversationTitle COLLATE NOCASE AND (:packageName IS NULL OR packageName = :packageName))
        )
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
        ORDER BY CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END ASC, id ASC
    """)
    fun getMessagesByConversation(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    ): Flow<List<NotificationMessageEntity>>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE (
            (:conversationId != '' AND conversationId = :conversationId)
            OR (:conversationId = '' AND conversationTitle = :conversationTitle COLLATE NOCASE AND (:packageName IS NULL OR packageName = :packageName))
        )
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
        ORDER BY CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END ASC, id ASC
    """)
    suspend fun getMessagesListByConversation(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    ): List<NotificationMessageEntity>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE conversationId = :conversationId
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
        ORDER BY timestamp DESC, id DESC
    """)
    fun getMessagesByConversationIdPaged(conversationId: String): PagingSource<Int, NotificationMessageEntity>

    @Query("""
        SELECT 
            COUNT(*) AS totalCount,
            SUM(CASE WHEN status = 'DELETED_NOTICE' 
                          OR mediaTypeHint = 'DELETED_NOTICE' 
                          OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                     THEN 1 ELSE 0 END) AS deletedCount,
            SUM(CASE WHEN isEdited = 1 OR status = 'EDITED' OR (originalText IS NOT NULL AND originalText != '') THEN 1 ELSE 0 END) AS editedCount,
            SUM(CASE WHEN status = 'CALL_LOG' THEN 1 ELSE 0 END) AS callsCount,
            SUM(CASE WHEN isViewOnce = 1 OR messageText LIKE '%①%' OR LOWER(messageText) LIKE '%view once%' THEN 1 ELSE 0 END) AS viewOnceCount
        FROM notification_messages
        WHERE conversationId = :conversationId
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
    """)
    fun getConversationDetailStatsById(conversationId: String): Flow<ConversationDetailStats>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE (
            (:conversationId != '' AND conversationId = :conversationId)
            OR (:conversationId = '' AND conversationTitle = :conversationTitle COLLATE NOCASE AND (:packageName IS NULL OR packageName = :packageName))
        )
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND (:filterMode = 'ALL'
               OR (:filterMode = 'DELETED' AND (status = 'DELETED_NOTICE' OR mediaTypeHint = 'DELETED_NOTICE' OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment')))
               OR (:filterMode = 'EDITED' AND (isEdited = 1 OR status = 'EDITED' OR (originalText IS NOT NULL AND originalText != '')))
               OR (:filterMode = 'CALLS' AND status = 'CALL_LOG')
               OR (:filterMode = 'VIEW_ONCE' AND (isViewOnce = 1 OR messageText LIKE '%①%' OR LOWER(messageText) LIKE '%view once%')))
          AND (:query = '' OR messageText LIKE '%' || :query || '%' OR senderName LIKE '%' || :query || '%')
        ORDER BY CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END DESC, id DESC
    """)
    fun getMessagesByConversationPaged(
        conversationId: String,
        conversationTitle: String,
        packageName: String?,
        filterMode: String,
        query: String
    ): PagingSource<Int, NotificationMessageEntity>

    @Query("""
        SELECT 
            COUNT(*) AS totalCount,
            SUM(CASE WHEN status = 'DELETED_NOTICE' 
                          OR mediaTypeHint = 'DELETED_NOTICE' 
                          OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                     THEN 1 ELSE 0 END) AS deletedCount,
            SUM(CASE WHEN isEdited = 1 OR status = 'EDITED' OR (originalText IS NOT NULL AND originalText != '') THEN 1 ELSE 0 END) AS editedCount,
            SUM(CASE WHEN status = 'CALL_LOG' THEN 1 ELSE 0 END) AS callsCount,
            SUM(CASE WHEN isViewOnce = 1 OR messageText LIKE '%①%' OR LOWER(messageText) LIKE '%view once%' THEN 1 ELSE 0 END) AS viewOnceCount
        FROM notification_messages
        WHERE (
            (:conversationId != '' AND conversationId = :conversationId)
            OR (:conversationId = '' AND conversationTitle = :conversationTitle COLLATE NOCASE AND (:packageName IS NULL OR packageName = :packageName))
        )
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
    """)
    fun getConversationDetailStats(
        conversationId: String,
        conversationTitle: String,
        packageName: String?
    ): Flow<ConversationDetailStats>

    @Query("""
        SELECT COUNT(*) FROM notification_messages
        WHERE (
            (:conversationId != '' AND conversationId = :conversationId)
            OR (:conversationId = '' AND conversationTitle = :conversationTitle COLLATE NOCASE AND (:packageName IS NULL OR packageName = :packageName))
        )
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND (
              (CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END) > (SELECT CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END FROM notification_messages WHERE id = :targetMessageId)
              OR ((CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END) = (SELECT CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END FROM notification_messages WHERE id = :targetMessageId) AND id > :targetMessageId)
          )
    """)
    suspend fun getMessagePositionDesc(
        conversationId: String,
        conversationTitle: String,
        packageName: String?,
        targetMessageId: Long
    ): Int

    @Query("""
        SELECT * FROM notification_messages 
        WHERE (
            (mediaTypeHint = 'PHOTO' AND :mediaType = 'IMAGE')
            OR (mediaTypeHint = 'VIDEO' AND :mediaType = 'VIDEO')
            OR (mediaTypeHint IN ('VOICE', 'AUDIO') AND :mediaType = 'AUDIO')
            OR (status = 'DELETED_NOTICE' AND (
                mediaTypeHint IN ('PHOTO', 'VIDEO', 'VOICE', 'AUDIO')
                OR messageText LIKE '%photo%' OR messageText LIKE '%video%' OR messageText LIKE '%audio%' OR messageText LIKE '%voice%'
            ))
        )
          AND isViewOnce = 0
          AND (thumbnailPath IS NULL OR thumbnailPath LIKE '%_icon.webp' OR thumbnailPath LIKE '%_large_icon_big.webp')
          AND (:conversationTitle IS NULL OR conversationTitle = :conversationTitle COLLATE NOCASE)
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND timestamp BETWEEN :minTime AND :maxTime 
        ORDER BY ABS(timestamp - :mediaTime) ASC 
        LIMIT 1
    """)
    suspend fun findMatchingMediaNotification(
        mediaType: String,
        mediaTime: Long,
        minTime: Long,
        maxTime: Long,
        conversationTitle: String? = null
    ): NotificationMessageEntity?

    @Query("""
        SELECT COUNT(DISTINCT conversationId) FROM notification_messages
        WHERE (
            (
                mediaTypeHint = 'PHOTO'
                AND :mediaType = 'IMAGE'
                AND (thumbnailPath IS NULL OR thumbnailPath = '' OR thumbnailPath LIKE '%_icon.webp' OR thumbnailPath LIKE '%_large_icon_big.webp')
            )
            OR (
                :mediaType = 'IMAGE'
                AND isViewOnce = 1
                AND (viewOnceLocalPath IS NULL OR viewOnceLocalPath = '')
                AND (mediaTypeHint = 'PHOTO' OR mediaTypeHint IS NULL OR mediaTypeHint = 'NONE')
            )
            OR (
                mediaTypeHint = 'VIDEO'
                AND :mediaType = 'VIDEO'
                AND (thumbnailPath IS NULL OR thumbnailPath = '' OR thumbnailPath LIKE '%_icon.webp' OR thumbnailPath LIKE '%_large_icon_big.webp')
            )
            OR (
                mediaTypeHint IN ('VOICE', 'AUDIO')
                AND :mediaType = 'AUDIO'
                AND (thumbnailPath IS NULL OR thumbnailPath = '' OR thumbnailPath LIKE '%_icon.webp' OR thumbnailPath LIKE '%_large_icon_big.webp')
            )
        )
          AND NOT (isViewOnce = 1 AND viewOnceLocalPath IS NOT NULL AND viewOnceLocalPath != '')
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND timestamp BETWEEN :minTime AND :maxTime
    """)
    suspend fun countDistinctUnlinkedConversations(
        mediaType: String,
        minTime: Long,
        maxTime: Long
    ): Int

    @Query("SELECT * FROM notification_messages WHERE thumbnailPath IS NOT NULL AND thumbnailPath != ''")
    suspend fun getMessagesWithThumbnails(): List<NotificationMessageEntity>

    @Query("UPDATE notification_messages SET thumbnailPath = NULL WHERE id IN (:ids)")
    suspend fun clearThumbnailByIds(ids: List<Long>): Int

    @Query("SELECT * FROM notification_messages WHERE isViewOnce = 1 AND viewOnceLocalPath IS NOT NULL AND viewOnceLocalPath != ''")
    suspend fun getViewOnceMessagesWithLocalPath(): List<NotificationMessageEntity>

    @Query("UPDATE notification_messages SET viewOnceLocalPath = NULL WHERE id IN (:ids)")
    suspend fun clearViewOnceLocalPathByIds(ids: List<Long>): Int

    @Query("SELECT COUNT(*) FROM notification_messages WHERE thumbnailPath = :filePath")
    suspend fun countMessagesWithThumbnail(filePath: String): Int

    @Query("SELECT thumbnailPath FROM notification_messages WHERE thumbnailPath IS NOT NULL")
    suspend fun getAllLinkedThumbnailPaths(): List<String>

    @Query("SELECT viewOnceLocalPath FROM notification_messages WHERE viewOnceLocalPath IS NOT NULL AND viewOnceLocalPath != ''")
    suspend fun getAllLinkedViewOncePaths(): List<String>

    @Query("SELECT * FROM notification_messages WHERE (mediaTypeHint IN ('PHOTO', 'VIDEO', 'VOICE', 'AUDIO') OR status = 'DELETED_NOTICE') AND (thumbnailPath IS NULL OR thumbnailPath = '') ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getUnlinkedMediaNotifications(limit: Int = 200): List<NotificationMessageEntity>

    @Query("""
        SELECT 
            m.conversationTitle AS conversationTitle,
            m.packageName AS packageName,
            m.isGroup AS isGroup,
            m.groupTitle AS groupTitle,
            m.messageText AS latestMessageText,
            m.timestamp AS latestTimestamp,
            m.senderName AS latestSenderName,
            c.totalCount AS messageCount,
            c.unreadCount AS unreadCount,
            m.mediaTypeHint AS latestMediaTypeHint,
            c.hasDeletedMessages AS hasDeletedMessages,
            c.hasEditedMessages AS hasEditedMessages,
            c.deletedCount AS deletedCount,
            c.editedCount AS editedCount,
            m.conversationId AS conversationId
        FROM notification_messages m
        INNER JOIN (
            SELECT 
                conversationId,
                MAX(id) AS maxId,
                COUNT(*) AS totalCount,
                SUM(CASE WHEN isRead = 0 THEN 1 ELSE 0 END) AS unreadCount,
                MAX(CASE WHEN status = 'DELETED_NOTICE' 
                              OR mediaTypeHint = 'DELETED_NOTICE' 
                              OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                         THEN 1 ELSE 0 END) AS hasDeletedMessages,
                MAX(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS hasEditedMessages,
                SUM(CASE WHEN status = 'DELETED_NOTICE' 
                              OR mediaTypeHint = 'DELETED_NOTICE' 
                              OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                         THEN 1 ELSE 0 END) AS deletedCount,
                SUM(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS editedCount
            FROM notification_messages
            WHERE senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
              AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
            GROUP BY conversationId
        ) c ON m.id = c.maxId
        ORDER BY m.timestamp DESC, m.id DESC
    """)
    fun getConversationSummaries(): Flow<List<ConversationSummary>>

    @Query("""
        SELECT 
            m.conversationTitle AS conversationTitle,
            m.packageName AS packageName,
            m.isGroup AS isGroup,
            m.groupTitle AS groupTitle,
            m.messageText AS latestMessageText,
            m.timestamp AS latestTimestamp,
            m.senderName AS latestSenderName,
            c.totalCount AS messageCount,
            c.unreadCount AS unreadCount,
            m.mediaTypeHint AS latestMediaTypeHint,
            c.hasDeletedMessages AS hasDeletedMessages,
            c.hasEditedMessages AS hasEditedMessages,
            c.deletedCount AS deletedCount,
            c.editedCount AS editedCount,
            m.conversationId AS conversationId
        FROM notification_messages m
        INNER JOIN (
            SELECT 
                conversationId,
                MAX(id) AS maxId,
                COUNT(*) AS totalCount,
                SUM(CASE WHEN isRead = 0 THEN 1 ELSE 0 END) AS unreadCount,
                MAX(CASE WHEN status = 'DELETED_NOTICE' 
                              OR mediaTypeHint = 'DELETED_NOTICE' 
                              OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                         THEN 1 ELSE 0 END) AS hasDeletedMessages,
                MAX(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS hasEditedMessages,
                SUM(CASE WHEN status = 'DELETED_NOTICE' 
                              OR mediaTypeHint = 'DELETED_NOTICE' 
                              OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                         THEN 1 ELSE 0 END) AS deletedCount,
                SUM(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS editedCount
            FROM notification_messages
            WHERE senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
              AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
            GROUP BY conversationId
        ) c ON m.id = c.maxId
        ORDER BY c.totalCount DESC, m.timestamp DESC, m.id DESC
        LIMIT :limit
    """)
    fun getRecentConversationSummaries(limit: Int = 5): Flow<List<ConversationSummary>>

    @Query("""
        SELECT 
            m.conversationTitle AS conversationTitle,
            m.packageName AS packageName,
            m.isGroup AS isGroup,
            m.groupTitle AS groupTitle,
            m.messageText AS latestMessageText,
            m.timestamp AS latestTimestamp,
            m.senderName AS latestSenderName,
            c.totalCount AS messageCount,
            c.unreadCount AS unreadCount,
            m.mediaTypeHint AS latestMediaTypeHint,
            c.hasDeletedMessages AS hasDeletedMessages,
            c.hasEditedMessages AS hasEditedMessages,
            c.deletedCount AS deletedCount,
            c.editedCount AS editedCount,
            m.conversationId AS conversationId
        FROM notification_messages m
        INNER JOIN (
            SELECT 
                conversationId,
                MAX(id) AS maxId,
                COUNT(*) AS totalCount,
                SUM(CASE WHEN isRead = 0 THEN 1 ELSE 0 END) AS unreadCount,
                MAX(CASE WHEN status = 'DELETED_NOTICE' 
                              OR mediaTypeHint = 'DELETED_NOTICE' 
                              OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                         THEN 1 ELSE 0 END) AS hasDeletedMessages,
                MAX(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS hasEditedMessages,
                SUM(CASE WHEN status = 'DELETED_NOTICE' 
                              OR mediaTypeHint = 'DELETED_NOTICE' 
                              OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                         THEN 1 ELSE 0 END) AS deletedCount,
                SUM(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS editedCount,
                MAX(CASE WHEN status = 'CALL_LOG' THEN 1 ELSE 0 END) AS hasCallLogs,
                MAX(CASE WHEN isViewOnce = 1 OR messageText LIKE '%①%' OR LOWER(messageText) LIKE '%view once%' THEN 1 ELSE 0 END) AS hasViewOnce
            FROM notification_messages
            WHERE senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
              AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
            GROUP BY conversationId
        ) c ON m.id = c.maxId
        WHERE (:filterMode = 'ALL'
               OR (:filterMode = 'WHATSAPP' AND m.packageName = 'com.whatsapp')
               OR (:filterMode = 'WA_BUSINESS' AND m.packageName = 'com.whatsapp.w4b')
               OR (:filterMode = 'INSTAGRAM' AND m.packageName = 'com.instagram.android')
               OR (:filterMode = 'DELETED' AND c.hasDeletedMessages = 1)
               OR (:filterMode = 'EDITED' AND c.hasEditedMessages = 1)
               OR (:filterMode = 'CALLS' AND c.hasCallLogs = 1)
               OR (:filterMode = 'VIEW_ONCE' AND c.hasViewOnce = 1))
          AND (:query = '' OR m.conversationTitle LIKE '%' || :query || '%' OR m.messageText LIKE '%' || :query || '%')
        ORDER BY
            CASE WHEN (m.conversationId IN (:pinnedKeys) OR (m.packageName || '|' || m.conversationTitle) IN (:pinnedKeys)) THEN 0 ELSE 1 END ASC,
            c.totalCount DESC,
            m.timestamp DESC,
            m.id DESC
    """)
    fun getConversationSummariesPaged(
        filterMode: String,
        query: String,
        pinnedKeys: List<String>
    ): PagingSource<Int, ConversationSummary>

    @Query("""
        SELECT
            COUNT(*) AS totalChats,
            COALESCE(SUM(totalCount), 0) AS totalMessages,
            COALESCE(SUM(unreadCount), 0) AS totalUnread,
            SUM(CASE WHEN packageName = 'com.whatsapp' THEN 1 ELSE 0 END) AS waCount,
            SUM(CASE WHEN packageName = 'com.whatsapp.w4b' THEN 1 ELSE 0 END) AS bizCount,
            SUM(CASE WHEN packageName = 'com.instagram.android' THEN 1 ELSE 0 END) AS igCount,
            SUM(CASE WHEN hasDeletedMessages = 1 THEN 1 ELSE 0 END) AS deletedChatsCount,
            SUM(CASE WHEN hasEditedMessages = 1 THEN 1 ELSE 0 END) AS editedChatsCount,
            SUM(CASE WHEN hasCallLogs = 1 THEN 1 ELSE 0 END) AS callChatsCount,
            SUM(CASE WHEN hasViewOnce = 1 THEN 1 ELSE 0 END) AS viewOnceChatsCount
        FROM (
            SELECT
                packageName,
                COUNT(*) AS totalCount,
                SUM(CASE WHEN isRead = 0 THEN 1 ELSE 0 END) AS unreadCount,
                MAX(CASE WHEN status = 'DELETED_NOTICE' 
                              OR mediaTypeHint = 'DELETED_NOTICE' 
                              OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment') 
                         THEN 1 ELSE 0 END) AS hasDeletedMessages,
                MAX(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS hasEditedMessages,
                MAX(CASE WHEN status = 'CALL_LOG' THEN 1 ELSE 0 END) AS hasCallLogs,
                MAX(CASE WHEN isViewOnce = 1 OR messageText LIKE '%①%' OR LOWER(messageText) LIKE '%view once%' THEN 1 ELSE 0 END) AS hasViewOnce
            FROM notification_messages
            WHERE senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
              AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
            GROUP BY conversationId
        )
    """)
    fun getConversationFilterCounts(): Flow<ConversationFilterCounts>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND senderName = :senderName 
          AND messageText = :messageText 
          AND (timestamp = :timestamp 
               OR (timestamp = postTimeMillis AND postTimeMillis = :postTime AND postTimeMillis > 0 AND notificationKey = :notificationKey AND notificationId = :notificationId))
        ORDER BY timestamp DESC LIMIT 1
    """)
    suspend fun findRecentSimilarMessage(
        packageName: String,
        conversationTitle: String,
        senderName: String,
        messageText: String,
        timestamp: Long,
        postTime: Long,
        notificationKey: String,
        notificationId: Int
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND senderName = :senderName 
          AND (
            messageText = :messageText
            OR (
                (messageText = 'Photo' AND (:messageText LIKE '%post%' OR :messageText LIKE '%reel%'))
                OR (:messageText = 'Photo' AND (messageText LIKE '%post%' OR messageText LIKE '%reel%'))
                OR (messageText LIKE '%post%' AND :messageText LIKE '%reel%')
                OR (messageText LIKE '%reel%' AND :messageText LIKE '%post%')
            )
          )
          AND (
            timestamp = :timestamp
            OR timestamp BETWEEN :minTime AND :maxTime
            OR postTimeMillis BETWEEN :minPostTime AND :maxPostTime
          )
        ORDER BY 
          CASE WHEN notificationTag IS NOT NULL AND notificationTag != '' THEN 0 ELSE 1 END ASC,
          ABS(timestamp - :timestamp) ASC,
          id DESC 
        LIMIT 5
    """)
    suspend fun findRecentMatchingCandidates(
        packageName: String,
        conversationTitle: String,
        senderName: String,
        messageText: String,
        timestamp: Long,
        minTime: Long,
        maxTime: Long,
        minPostTime: Long,
        maxPostTime: Long
    ): List<NotificationMessageEntity>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND status != 'DELETED_NOTICE'
          AND timestamp <= :maxTime
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findRecentMessageForDeletionNotice(
        packageName: String,
        conversationTitle: String,
        maxTime: Long
    ): NotificationMessageEntity?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle = :conversationTitle 
          AND status != 'DELETED_NOTICE'
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findLatestMessageInConversation(
        packageName: String,
        conversationTitle: String
    ): NotificationMessageEntity?

    @Query("SELECT * FROM notification_messages ORDER BY conversationTitle ASC, timestamp ASC, id ASC")
    suspend fun getAllMessagesForDeduplication(): List<NotificationMessageEntity>

    @Query("""
        SELECT * FROM notification_messages
        WHERE (:query = '' OR messageText LIKE '%' || :query || '%' OR senderName LIKE '%' || :query || '%' OR conversationTitle LIKE '%' || :query || '%')
          AND (:packageName IS NULL OR packageName = :packageName)
          AND (:senderName IS NULL OR senderName LIKE '%' || :senderName || '%')
          AND (:startTime IS NULL OR timestamp >= :startTime)
          AND (:endTime IS NULL OR timestamp <= :endTime)
          AND (:isDeleted IS NULL 
               OR (:isDeleted = 1 AND (status = 'DELETED_NOTICE' OR mediaTypeHint = 'DELETED_NOTICE' OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment')))
               OR (:isDeleted = 0 AND status != 'DELETED_NOTICE' AND (mediaTypeHint IS NULL OR mediaTypeHint != 'DELETED_NOTICE') AND messageText NOT IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment')))
          AND (:isEdited IS NULL OR isEdited = :isEdited)
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
        ORDER BY timestamp DESC, id DESC
    """)
    fun searchNotifications(
        query: String,
        packageName: String?,
        senderName: String?,
        startTime: Long?,
        endTime: Long?,
        isDeleted: Boolean? = null,
        isEdited: Boolean? = null
    ): Flow<List<NotificationMessageEntity>>

    @Query("""
        SELECT * FROM notification_messages
        WHERE (:query = '' OR messageText LIKE '%' || :query || '%' OR senderName LIKE '%' || :query || '%' OR conversationTitle LIKE '%' || :query || '%')
          AND (:packageName IS NULL OR packageName = :packageName)
          AND (:senderName IS NULL OR senderName LIKE '%' || :senderName || '%')
          AND (:startTime IS NULL OR timestamp >= :startTime)
          AND (:endTime IS NULL OR timestamp <= :endTime)
          AND (:isDeleted IS NULL 
               OR (:isDeleted = 1 AND (status = 'DELETED_NOTICE' OR mediaTypeHint = 'DELETED_NOTICE' OR messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment')))
               OR (:isDeleted = 0 AND status != 'DELETED_NOTICE' AND (mediaTypeHint IS NULL OR mediaTypeHint != 'DELETED_NOTICE') AND messageText NOT IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment')))
          AND (:isEdited IS NULL OR isEdited = :isEdited)
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
        ORDER BY timestamp DESC, id DESC
    """)
    fun searchNotificationsPaged(
        query: String,
        packageName: String?,
        senderName: String?,
        startTime: Long?,
        endTime: Long?,
        isDeleted: Boolean? = null,
        isEdited: Boolean? = null
    ): PagingSource<Int, NotificationMessageEntity>

    @Query("""
        SELECT m.* FROM notification_messages m
        INNER JOIN notification_messages_fts fts ON m.id = fts.rowid
        WHERE notification_messages_fts MATCH :ftsQuery
          AND (:packageName IS NULL OR m.packageName = :packageName)
          AND (:senderName IS NULL OR m.senderName LIKE '%' || :senderName || '%')
          AND (:startTime IS NULL OR m.timestamp >= :startTime)
          AND (:endTime IS NULL OR m.timestamp <= :endTime)
          AND (:isDeleted IS NULL 
               OR (:isDeleted = 1 AND (m.status = 'DELETED_NOTICE' OR m.mediaTypeHint = 'DELETED_NOTICE' OR m.messageText IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment')))
               OR (:isDeleted = 0 AND m.status != 'DELETED_NOTICE' AND (m.mediaTypeHint IS NULL OR m.mediaTypeHint != 'DELETED_NOTICE') AND m.messageText NOT IN ('This message was deleted', 'You deleted this message', 'Message deleted', 'Unsent a message', 'This message was unsent', 'Unsent an attachment')))
          AND (:isEdited IS NULL OR m.isEdited = :isEdited)
          AND m.senderName != 'You' COLLATE NOCASE AND m.senderName != 'Me' COLLATE NOCASE
          AND m.conversationTitle != 'You' COLLATE NOCASE AND m.conversationTitle != 'Me' COLLATE NOCASE
        ORDER BY m.timestamp DESC, m.id DESC
    """)
    fun searchNotificationsFtsPaged(
        ftsQuery: String,
        packageName: String?,
        senderName: String?,
        startTime: Long?,
        endTime: Long?,
        isDeleted: Boolean? = null,
        isEdited: Boolean? = null
    ): PagingSource<Int, NotificationMessageEntity>

    @Query("""
        SELECT 
            COUNT(*) AS totalMessages,
            SUM(CASE WHEN timestamp >= :startOfTodayMillis THEN 1 ELSE 0 END) AS todayMessages,
            COUNT(DISTINCT conversationTitle) AS totalConversations,
            SUM(CASE WHEN isEdited = 1 THEN 1 ELSE 0 END) AS editedMessages
        FROM notification_messages
        WHERE senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
          AND conversationTitle != 'You' COLLATE NOCASE AND conversationTitle != 'Me' COLLATE NOCASE
    """)
    fun getStats(startOfTodayMillis: Long): Flow<NotificationStats>

    @Query("DELETE FROM notification_messages WHERE senderName = 'You' COLLATE NOCASE OR senderName = 'Me' COLLATE NOCASE OR conversationTitle = 'You' COLLATE NOCASE OR conversationTitle = 'Me' COLLATE NOCASE")
    suspend fun deleteSelfMessages(): Int

    @Query("""
        UPDATE notification_messages 
        SET isRead = 1 
        WHERE (
            (:conversationId != '' AND conversationId = :conversationId)
            OR (:conversationId = '' AND conversationTitle = :conversationTitle COLLATE NOCASE AND (:packageName IS NULL OR packageName = :packageName))
        )
    """)
    suspend fun markConversationAsRead(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    )

    @Query("UPDATE notification_messages SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllAsRead(): Int

    @Query("DELETE FROM notification_messages WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("""
        DELETE FROM notification_messages 
        WHERE (
            (:conversationId != '' AND conversationId = :conversationId)
            OR (:conversationId = '' AND conversationTitle = :conversationTitle COLLATE NOCASE AND (:packageName IS NULL OR packageName = :packageName))
        )
    """)
    suspend fun deleteConversation(
        conversationTitle: String,
        packageName: String? = null,
        conversationId: String = ""
    ): Int

    @Query("UPDATE notification_messages SET isProtected = :isProtected, protectedAt = :protectedAt WHERE id = :id")
    suspend fun toggleProtection(id: Long, isProtected: Boolean, protectedAt: Long?): Int

    @Query("SELECT * FROM notification_messages WHERE isProtected = 1 ORDER BY protectedAt DESC, id DESC")
    fun getProtectedMessages(): Flow<List<NotificationMessageEntity>>

    @Query("SELECT * FROM notification_messages WHERE isProtected = 1 ORDER BY protectedAt DESC, id DESC")
    suspend fun getProtectedMessagesList(): List<NotificationMessageEntity>

    @Query("DELETE FROM notification_messages WHERE isProtected = 0 AND timestamp < :cutoffTimestamp")
    suspend fun deleteExpiredUnprotectedMessages(cutoffTimestamp: Long): Int

    @Query("DELETE FROM notification_messages WHERE isProtected = 0 AND timestamp < :cutoffMillis")
    suspend fun deleteOlderThan(cutoffMillis: Long): Int

    @Query("DELETE FROM notification_messages WHERE isProtected = 0")
    suspend fun deleteAllUnprotected(): Int

    @Query("DELETE FROM notification_messages")
    suspend fun deleteAll(): Int

    @Query("UPDATE notification_messages SET thumbnailPath = NULL WHERE thumbnailPath IS NOT NULL")
    suspend fun clearAllMediaThumbnailLinks(): Int

    @Query("SELECT * FROM notification_messages")
    suspend fun getAllForBackup(): List<NotificationMessageEntity>

    @Query("""
        SELECT conversationTitle, isGroup, conversationId FROM notification_messages 
        WHERE packageName = :packageName 
          AND notificationTag = :notificationTag 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'WhatsApp Business', 'Instagram', 'Instagram Direct', 'You', 'Me', 'Unknown')
          AND conversationTitle != ''
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findThreadByNotificationTag(packageName: String, notificationTag: String): ThreadIdentityProjection?

    @Query("""
        SELECT COUNT(DISTINCT LOWER(conversationTitle)) FROM notification_messages 
        WHERE packageName = :packageName 
          AND notificationTag = :notificationTag 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'WhatsApp Business', 'Instagram', 'Instagram Direct', 'You', 'Me', 'Unknown')
          AND conversationTitle != ''
    """)
    suspend fun countDistinctNonGenericTitlesForTag(packageName: String, notificationTag: String): Int

    @Query("""
        SELECT conversationTitle FROM notification_messages 
        WHERE packageName = :packageName 
          AND notificationTag = :notificationTag 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'WhatsApp Business', 'Instagram', 'Instagram Direct', 'You', 'Me', 'Unknown')
          AND conversationTitle != ''
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findNonGenericConversationByTag(packageName: String, notificationTag: String): String?

    @Query("""
        SELECT conversationTitle FROM notification_messages 
        WHERE packageName = :packageName 
          AND notificationKey = :notificationKey 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'WhatsApp Business', 'Instagram', 'Instagram Direct', 'You', 'Me', 'Unknown')
          AND conversationTitle != ''
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findNonGenericConversationByKey(packageName: String, notificationKey: String): String?

    @Query("""
        SELECT COUNT(DISTINCT LOWER(conversationTitle)) FROM notification_messages 
        WHERE packageName = :packageName 
          AND notificationKey = :notificationKey 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'WhatsApp Business', 'Instagram', 'Instagram Direct', 'You', 'Me', 'Unknown')
          AND conversationTitle != ''
    """)
    suspend fun countDistinctNonGenericTitlesForKey(packageName: String, notificationKey: String): Int

    @Query("""
        SELECT conversationTitle FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'WhatsApp Business', 'Instagram', 'Instagram Direct', 'You', 'Me', 'Unknown')
          AND conversationTitle != ''
          AND timestamp BETWEEN :minTime AND :maxTime
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findRecentActiveConversation(packageName: String, minTime: Long, maxTime: Long): String?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE conversationTitle IN ('WhatsApp', 'WhatsApp Chat', 'WhatsApp Business', 'Instagram', 'Instagram Direct', 'You', 'Me', 'Unknown')
        ORDER BY timestamp ASC, id ASC
    """)
    suspend fun getMessagesWithGenericTitle(): List<NotificationMessageEntity>

    @Query("""
        UPDATE notification_messages 
        SET conversationTitle = :newConversationTitle,
            groupTitle = :newGroupTitle,
            isGroup = :isGroup,
            conversationId = :newConversationId
        WHERE id = :id
    """)
    suspend fun updateConversationTitle(
        id: Long,
        newConversationTitle: String,
        newGroupTitle: String?,
        isGroup: Boolean,
        newConversationId: String
    )

    @Query("""
        SELECT * FROM notification_messages
        WHERE packageName = :packageName
          AND conversationId = :conversationId
          AND status = 'CALL_LOG'
          AND timestamp BETWEEN :minTime AND :maxTime
        ORDER BY timestamp DESC, id DESC
        LIMIT 1
    """)
    suspend fun findRecentCallLogInWindow(
        packageName: String,
        conversationId: String,
        minTime: Long,
        maxTime: Long
    ): NotificationMessageEntity?
}
