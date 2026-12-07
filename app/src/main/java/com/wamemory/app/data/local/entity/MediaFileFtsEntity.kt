package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.Fts4

/**
 * Full-Text Search (FTS4) virtual table backed by [MediaFileEntity].
 * Enables instant offline search over OCR-extracted text and AI tags in archived images.
 */
@Fts4(contentEntity = MediaFileEntity::class)
@Entity(tableName = "media_files_fts")
data class MediaFileFtsEntity(
    val fileName: String,
    val relativePath: String,
    val ocrText: String?,
    val aiTags: String?,
    val associatedConversation: String?
)
