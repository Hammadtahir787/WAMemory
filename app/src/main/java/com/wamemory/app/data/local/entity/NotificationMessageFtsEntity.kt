package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.Fts4

/**
 * Full-Text Search (FTS4) virtual table backed by [NotificationMessageEntity].
 * Enables sub-millisecond keyword search across large notification archives on [Dispatchers.IO].
 */
@Fts4(contentEntity = NotificationMessageEntity::class)
@Entity(tableName = "notification_messages_fts")
data class NotificationMessageFtsEntity(
    val conversationTitle: String,
    val senderName: String,
    val messageText: String
)
