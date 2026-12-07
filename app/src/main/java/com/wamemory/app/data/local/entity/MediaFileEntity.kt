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
        Index(value = ["dateAddedMillis"]),
        Index(value = ["uriString"]),
        Index(value = ["uriString", "dateAddedMillis", "fileSizeBytes"]),
        Index(value = ["fileName", "fileSizeBytes", "dateAddedMillis"]),
        Index(value = ["mediaType", "dateAddedMillis"]),
        Index(value = ["conversationId"]),
        Index(value = ["aiAnalyzedAtMillis"]),
        Index(value = ["perceptualHash"]),
        Index(value = ["blurScore"]),
        Index(value = ["isProtected"]),
        Index(value = ["isProtected", "protectedAt"])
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
    val indexedAtMillis: Long = System.currentTimeMillis(),
    val conversationId: String? = null,
    val ocrText: String? = null,
    val aiTags: String? = null,
    val aiAnalyzedAtMillis: Long? = null,
    val perceptualHash: Long? = null,
    val blurScore: Float? = null,
    val isProtected: Boolean = false,
    val protectedAt: Long? = null
) {
    companion object {
        const val TYPE_IMAGE = "IMAGE"
        const val TYPE_VIDEO = "VIDEO"
        const val TYPE_AUDIO = "AUDIO"
        const val TYPE_DOCUMENT = "DOCUMENT"
    }
}
