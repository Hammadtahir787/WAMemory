package com.wamemory.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderSubscriptionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(folder: FolderSubscriptionEntity): Long

    @Update
    suspend fun update(folder: FolderSubscriptionEntity)

    @Query("SELECT * FROM folder_subscriptions WHERE id = :id")
    suspend fun getById(id: Long): FolderSubscriptionEntity?

    @Query("SELECT * FROM folder_subscriptions WHERE treeUriString = :uriString LIMIT 1")
    suspend fun findByUri(uriString: String): FolderSubscriptionEntity?

    @Query("SELECT * FROM folder_subscriptions ORDER BY createdAtMillis ASC")
    fun getAllFolders(): Flow<List<FolderSubscriptionEntity>>

    @Query("SELECT * FROM folder_subscriptions WHERE isAutoScanEnabled = 1")
    suspend fun getAutoScanFolders(): List<FolderSubscriptionEntity>

    @Query("UPDATE folder_subscriptions SET lastScannedMillis = :scanTime, fileCount = :count WHERE id = :id")
    suspend fun updateScanResult(id: Long, scanTime: Long, count: Int)

    @Query("DELETE FROM folder_subscriptions WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM folder_subscriptions")
    suspend fun deleteAll(): Int
}
