package com.wamemory.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.wamemory.app.data.local.entity.BookmarkEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAtMillis DESC")
    fun getAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT itemId FROM bookmarks WHERE itemType = :itemType")
    fun getItemIds(itemType: String): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE itemType = :itemType AND itemId = :itemId")
    suspend fun delete(itemType: String, itemId: Long): Int

    @Query("DELETE FROM bookmarks WHERE itemType = :itemType AND itemId NOT IN (SELECT id FROM notification_messages)")
    suspend fun removeMissingMessageBookmarks(itemType: String = BookmarkEntity.TYPE_MESSAGE): Int

    @Query("DELETE FROM bookmarks WHERE itemType = :itemType AND itemId NOT IN (SELECT id FROM media_files)")
    suspend fun removeMissingMediaBookmarks(itemType: String = BookmarkEntity.TYPE_MEDIA): Int
}
