package com.wamemory.app.data.local.dao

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
    val editedCount: Int = 0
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
        WHERE conversationTitle = :conversationTitle COLLATE NOCASE 
          AND (
            :packageName IS NULL 
            OR packageName = :packageName 
            OR (:packageName = 'com.whatsapp' AND packageName = 'com.whatsapp.w4b') 
            OR (:packageName = 'com.whatsapp.w4b' AND packageName = 'com.whatsapp')
          )
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
        ORDER BY CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END ASC, id ASC
    """)
    fun getMessagesByConversation(
        conversationTitle: String,
        packageName: String? = null
    ): Flow<List<NotificationMessageEntity>>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE conversationTitle = :conversationTitle COLLATE NOCASE 
          AND (
            :packageName IS NULL 
            OR packageName = :packageName 
            OR (:packageName = 'com.whatsapp' AND packageName = 'com.whatsapp.w4b') 
            OR (:packageName = 'com.whatsapp.w4b' AND packageName = 'com.whatsapp')
          )
          AND senderName != 'You' COLLATE NOCASE AND senderName != 'Me' COLLATE NOCASE
        ORDER BY CASE WHEN timestamp > 0 THEN timestamp ELSE postTimeMillis END ASC, id ASC
    """)
    suspend fun getMessagesListByConversation(
        conversationTitle: String,
        packageName: String? = null
    ): List<NotificationMessageEntity>

    @Query("""
        SELECT * FROM notification_messages 
        WHERE (
            (mediaTypeHint = 'PHOTO' AND :mediaType = 'IMAGE')
            OR (mediaTypeHint = 'VIDEO' AND :mediaType = 'VIDEO')
            OR (mediaTypeHint IN ('VOICE', 'AUDIO') AND :mediaType = 'AUDIO')
            OR (status = 'DELETED_NOTICE' AND (:mediaType = 'IMAGE' OR :mediaType = 'VIDEO'))
        )
          AND (thumbnailPath IS NULL OR thumbnailPath LIKE '%_icon.webp' OR thumbnailPath LIKE '%_large_icon_big.webp')
          AND timestamp BETWEEN :minTime AND :maxTime 
        ORDER BY ABS(timestamp - :mediaTime) ASC 
        LIMIT 1
    """)
    suspend fun findMatchingMediaNotification(
        mediaType: String,
        mediaTime: Long,
        minTime: Long,
        maxTime: Long
    ): NotificationMessageEntity?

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
            c.editedCount AS editedCount
        FROM notification_messages m
        INNER JOIN (
            SELECT 
                conversationTitle,
                packageName,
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
            GROUP BY conversationTitle, packageName
        ) c ON m.id = c.maxId
        ORDER BY c.totalCount DESC, m.timestamp DESC, m.id DESC
    """)
    fun getConversationSummaries(): Flow<List<ConversationSummary>>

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
        WHERE conversationTitle = :conversationTitle
          AND (
            :packageName IS NULL 
            OR packageName = :packageName 
            OR (:packageName = 'com.whatsapp' AND packageName = 'com.whatsapp.w4b') 
            OR (:packageName = 'com.whatsapp.w4b' AND packageName = 'com.whatsapp')
          )
    """)
    suspend fun markConversationAsRead(
        conversationTitle: String,
        packageName: String? = null
    )

    @Query("UPDATE notification_messages SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllAsRead(): Int

    @Query("DELETE FROM notification_messages WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("""
        DELETE FROM notification_messages 
        WHERE conversationTitle = :conversationTitle
          AND (
            :packageName IS NULL 
            OR packageName = :packageName 
            OR (:packageName = 'com.whatsapp' AND packageName = 'com.whatsapp.w4b') 
            OR (:packageName = 'com.whatsapp.w4b' AND packageName = 'com.whatsapp')
          )
    """)
    suspend fun deleteConversation(
        conversationTitle: String,
        packageName: String? = null
    ): Int

    @Query("DELETE FROM notification_messages WHERE timestamp < :cutoffMillis")
    suspend fun deleteOlderThan(cutoffMillis: Long): Int

    @Query("DELETE FROM notification_messages")
    suspend fun deleteAll(): Int

    @Query("SELECT * FROM notification_messages")
    suspend fun getAllForBackup(): List<NotificationMessageEntity>

    @Query("""
        SELECT conversationTitle FROM notification_messages 
        WHERE packageName = :packageName 
          AND notificationTag = :notificationTag 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'Instagram', 'Instagram Direct', 'You', 'Me')
          AND conversationTitle != ''
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findNonGenericConversationByTag(packageName: String, notificationTag: String): String?

    @Query("""
        SELECT conversationTitle FROM notification_messages 
        WHERE packageName = :packageName 
          AND notificationKey = :notificationKey 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'Instagram', 'Instagram Direct', 'You', 'Me')
          AND conversationTitle != ''
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findNonGenericConversationByKey(packageName: String, notificationKey: String): String?

    @Query("""
        SELECT conversationTitle FROM notification_messages 
        WHERE packageName = :packageName 
          AND conversationTitle NOT IN ('WhatsApp', 'WhatsApp Chat', 'Instagram', 'Instagram Direct', 'You', 'Me')
          AND conversationTitle != ''
          AND timestamp BETWEEN :minTime AND :maxTime
        ORDER BY timestamp DESC, id DESC 
        LIMIT 1
    """)
    suspend fun findRecentActiveConversation(packageName: String, minTime: Long, maxTime: Long): String?

    @Query("""
        SELECT * FROM notification_messages 
        WHERE conversationTitle IN ('WhatsApp', 'WhatsApp Chat', 'Instagram', 'Instagram Direct', 'You', 'Me')
        ORDER BY timestamp ASC, id ASC
    """)
    suspend fun getMessagesWithGenericTitle(): List<NotificationMessageEntity>

    @Query("""
        UPDATE notification_messages 
        SET conversationTitle = :newConversationTitle,
            groupTitle = :newGroupTitle,
            isGroup = :isGroup
        WHERE id = :id
    """)
    suspend fun updateConversationTitle(id: Long, newConversationTitle: String, newGroupTitle: String?, isGroup: Boolean)
}
