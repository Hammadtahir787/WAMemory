package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Entity representing a SAF-granted directory subscription for WhatsApp media monitoring.
 */
@Entity(
    tableName = "folder_subscriptions",
    indices = [
        Index(value = ["treeUriString"], unique = true)
    ]
)
data class FolderSubscriptionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val treeUriString: String,
    val displayName: String,
    val folderType: String, // "WHATSAPP_MAIN", "WHATSAPP_IMAGES", "WHATSAPP_VIDEOS", "WHATSAPP_BUSINESS", "CUSTOM"
    val lastScannedMillis: Long = 0,
    val fileCount: Int = 0,
    val isAutoScanEnabled: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis()
)
