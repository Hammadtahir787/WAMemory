package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Entity representing an indexed and locally archived media item from WhatsApp.
 */
@Entity(
    tableName = "media_files",
    indices = [
        Index(value = ["checksumSha256"], unique = true),
        Index(value = ["mediaType"]),
        Index(value = ["dateAddedMillis"])
    ]
)
data class MediaFileEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val uriString: String,
    val fileName: String,
    val relativePath: String = "",
    val mimeType: String,
    val fileSizeBytes: Long,
    val dateAddedMillis: Long,
    val mediaType: String, // "IMAGE", "VIDEO", "AUDIO", "DOCUMENT"
    val isArchivedToPrivate: Boolean = false,
    val privateStoragePath: String? = null,
    val checksumSha256: String,
    val associatedConversation: String? = null,
    val indexedAtMillis: Long = System.currentTimeMillis()
) {
    companion object {
        const val TYPE_IMAGE = "IMAGE"
        const val TYPE_VIDEO = "VIDEO"
        const val TYPE_AUDIO = "AUDIO"
        const val TYPE_DOCUMENT = "DOCUMENT"
    }
}
