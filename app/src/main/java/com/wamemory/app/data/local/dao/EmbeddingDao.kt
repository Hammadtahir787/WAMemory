package com.wamemory.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.wamemory.app.data.local.entity.MessageEmbeddingEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.flow.Flow

data class MessageEmbeddingProjection(
    val messageId: Long,
    val conversationId: String,
    val embeddingInt8: ByteArray,
    val quantScale: Float
)

data class ConversationEmbeddingTuple(
    val messageId: Long,
    val conversationId: String,
    val senderName: String,
    val messageText: String,
    val timestamp: Long,
    val embeddingInt8: ByteArray,
    val quantScale: Float
)

data class AiIndexingStats(
    val totalEmbeddableMessages: Int = 0,
    val embeddedMessagesCount: Int = 0
)

@Dao
interface EmbeddingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(embeddings: List<MessageEmbeddingEntity>)

    @Query("""
        SELECT m.* FROM notification_messages m
        LEFT JOIN message_embeddings e
          ON m.id = e.messageId AND e.modelVersion = :modelVersion
        WHERE e.messageId IS NULL
          AND m.status NOT IN ('DELETED_NOTICE', 'PREVIEW_HIDDEN')
          AND LENGTH(TRIM(m.messageText)) >= 4
          AND m.senderName != 'You' COLLATE NOCASE
          AND m.senderName != 'Me' COLLATE NOCASE
        ORDER BY m.timestamp DESC, m.id DESC
        LIMIT :limit
    """)
    suspend fun getUnembeddedMessages(
        modelVersion: Int = MessageEmbeddingEntity.CURRENT_MODEL_VERSION,
        limit: Int = 100
    ): List<NotificationMessageEntity>

    @Query("""
        SELECT messageId, conversationId, embeddingInt8, quantScale
        FROM message_embeddings
        WHERE modelVersion = :modelVersion
    """)
    suspend fun getAllEmbeddings(
        modelVersion: Int = MessageEmbeddingEntity.CURRENT_MODEL_VERSION
    ): List<MessageEmbeddingProjection>

    @Query("""
        SELECT m.id AS messageId,
               e.conversationId AS conversationId,
               m.senderName AS senderName,
               m.messageText AS messageText,
               m.timestamp AS timestamp,
               e.embeddingInt8 AS embeddingInt8,
               e.quantScale AS quantScale
        FROM notification_messages m
        INNER JOIN message_embeddings e ON m.id = e.messageId
        WHERE e.conversationId = :conversationId
          AND e.modelVersion = :modelVersion
          AND m.timestamp >= :sinceMillis
          AND m.status NOT IN ('DELETED_NOTICE', 'PREVIEW_HIDDEN')
        ORDER BY m.timestamp DESC, m.id DESC
        LIMIT :limit
    """)
    suspend fun getConversationEmbeddings(
        conversationId: String,
        sinceMillis: Long,
        limit: Int = 200,
        modelVersion: Int = MessageEmbeddingEntity.CURRENT_MODEL_VERSION
    ): List<ConversationEmbeddingTuple>

    @Query("""
        SELECT
            (SELECT COUNT(*) FROM notification_messages
             WHERE status NOT IN ('DELETED_NOTICE', 'PREVIEW_HIDDEN')
               AND LENGTH(TRIM(messageText)) >= 4
               AND senderName != 'You' COLLATE NOCASE
               AND senderName != 'Me' COLLATE NOCASE) AS totalEmbeddableMessages,
            (SELECT COUNT(*) FROM message_embeddings WHERE modelVersion = :modelVersion) AS embeddedMessagesCount
    """)
    fun observeIndexingStats(
        modelVersion: Int = MessageEmbeddingEntity.CURRENT_MODEL_VERSION
    ): Flow<AiIndexingStats>

    @Query("DELETE FROM message_embeddings")
    suspend fun deleteAll(): Int
}
