package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A local shortcut to an archived message or media item. */
@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["itemType", "itemId"], unique = true)]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemType: String,
    val itemId: Long,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    companion object {
        const val TYPE_MESSAGE = "MESSAGE"
        const val TYPE_MEDIA = "MEDIA"
    }
}
