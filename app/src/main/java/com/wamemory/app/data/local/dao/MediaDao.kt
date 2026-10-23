package com.wamemory.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.wamemory.app.data.local.entity.MediaFileEntity
import kotlinx.coroutines.flow.Flow

data class MediaStorageSummary(
    val totalFiles: Int,
    val totalSizeBytes: Long,
    val imageCount: Int,
    val imageSizeBytes: Long,
    val videoCount: Int,
    val videoSizeBytes: Long,
    val audioCount: Int,
    val audioSizeBytes: Long,
    val docCount: Int,
    val docSizeBytes: Long
)

@Dao
interface MediaDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(media: MediaFileEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(mediaList: List<MediaFileEntity>): List<Long>

    @Update
    suspend fun update(media: MediaFileEntity)

    @Query("SELECT * FROM media_files WHERE id = :id")
    suspend fun getById(id: Long): MediaFileEntity?

    @Query("SELECT * FROM media_files WHERE checksumSha256 = :checksum LIMIT 1")
    suspend fun findByChecksum(checksum: String): MediaFileEntity?

    @Query("SELECT * FROM media_files WHERE uriString = :uriString LIMIT 1")
    suspend fun findByUri(uriString: String): MediaFileEntity?

    @Query("SELECT * FROM media_files WHERE privateStoragePath = :path OR uriString = :path LIMIT 1")
    suspend fun findByPath(path: String): MediaFileEntity?

    @Query("SELECT * FROM media_files ORDER BY dateAddedMillis DESC")
    suspend fun getAllMediaList(): List<MediaFileEntity>

    @Query("""
        SELECT * FROM media_files 
        WHERE associatedConversation = :conversation 
          AND (:mediaType IS NULL OR mediaType = :mediaType)
        ORDER BY dateAddedMillis DESC
    """)
    fun getMediaByConversation(conversation: String, mediaType: String? = null): Flow<List<MediaFileEntity>>

    @Query("""
        SELECT * FROM media_files 
        WHERE associatedConversation = :conversation 
          AND (:mediaType IS NULL OR mediaType = :mediaType)
        ORDER BY dateAddedMillis DESC
    """)
    suspend fun getMediaListByConversation(conversation: String, mediaType: String? = null): List<MediaFileEntity>

    @Query("""
        SELECT * FROM media_files 
        WHERE mediaType = :mediaType 
          AND dateAddedMillis BETWEEN :minTime AND :maxTime 
        ORDER BY ABS(dateAddedMillis - :targetTime) ASC 
        LIMIT 1
    """)
    suspend fun findClosestMedia(
        mediaType: String,
        targetTime: Long,
        minTime: Long,
        maxTime: Long
    ): MediaFileEntity?

    @Query("""
        SELECT * FROM media_files 
        WHERE mediaType = :mediaType 
        ORDER BY ABS(dateAddedMillis - :targetTime) ASC 
        LIMIT 1
    """)
    suspend fun findClosestMediaAnyTime(
        mediaType: String,
        targetTime: Long
    ): MediaFileEntity?

    @Query("SELECT * FROM media_files ORDER BY dateAddedMillis DESC")
    fun getAllMedia(): Flow<List<MediaFileEntity>>

    @Query("SELECT * FROM media_files WHERE mediaType = :mediaType ORDER BY dateAddedMillis DESC")
    fun getMediaByType(mediaType: String): Flow<List<MediaFileEntity>>

    @Query("SELECT COUNT(*) FROM media_files WHERE mediaType = :mediaType")
    suspend fun countByType(mediaType: String): Int

    @Query("SELECT COUNT(*) FROM media_files")
    suspend fun countTotal(): Int

    @Query("""
        SELECT * FROM media_files 
        WHERE (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%')
          AND (:mediaType IS NULL OR mediaType = :mediaType)
        ORDER BY dateAddedMillis DESC
    """)
    fun searchMedia(query: String, mediaType: String?): Flow<List<MediaFileEntity>>

    @Query("""
        SELECT 
            COUNT(*) AS totalFiles,
            COALESCE(SUM(fileSizeBytes), 0) AS totalSizeBytes,
            SUM(CASE WHEN mediaType = 'IMAGE' THEN 1 ELSE 0 END) AS imageCount,
            COALESCE(SUM(CASE WHEN mediaType = 'IMAGE' THEN fileSizeBytes ELSE 0 END), 0) AS imageSizeBytes,
            SUM(CASE WHEN mediaType = 'VIDEO' THEN 1 ELSE 0 END) AS videoCount,
            COALESCE(SUM(CASE WHEN mediaType = 'VIDEO' THEN fileSizeBytes ELSE 0 END), 0) AS videoSizeBytes,
            SUM(CASE WHEN mediaType = 'AUDIO' THEN 1 ELSE 0 END) AS audioCount,
            COALESCE(SUM(CASE WHEN mediaType = 'AUDIO' THEN fileSizeBytes ELSE 0 END), 0) AS audioSizeBytes,
            SUM(CASE WHEN mediaType = 'DOCUMENT' THEN 1 ELSE 0 END) AS docCount,
            COALESCE(SUM(CASE WHEN mediaType = 'DOCUMENT' THEN fileSizeBytes ELSE 0 END), 0) AS docSizeBytes
        FROM media_files
    """)
    fun getStorageSummary(): Flow<MediaStorageSummary>

    @Query("DELETE FROM media_files WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM media_files")
    suspend fun deleteAll(): Int

    @Query("SELECT * FROM media_files")
    suspend fun getAllForBackup(): List<MediaFileEntity>

    @Query("""
        UPDATE media_files 
        SET mediaType = 'IMAGE' 
        WHERE mediaType = 'VIDEO' 
          AND (mimeType LIKE 'image/%' OR fileName LIKE '%.jpg' OR fileName LIKE '%.jpeg' OR fileName LIKE '%.webp' OR fileName LIKE '%.png')
    """)
    suspend fun fixMismatchedImageVideoRecords(): Int
}
