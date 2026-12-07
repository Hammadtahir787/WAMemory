package com.wamemory.app.data.local.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.wamemory.app.data.local.entity.MediaFileEntity
import kotlinx.coroutines.flow.Flow

data class IndexedMediaSignature(
    val uriString: String,
    val dateAddedMillis: Long,
    val fileSizeBytes: Long,
    val isArchivedToPrivate: Boolean,
    val privateStoragePath: String?,
    val fileName: String
)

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

data class AiMediaStats(
    val totalImages: Int = 0,
    val analyzedImages: Int = 0
)

data class VaultStorageBreakdown(
    val vaultCount: Int = 0,
    val vaultSizeBytes: Long = 0L,
    val regularCount: Int = 0,
    val regularSizeBytes: Long = 0L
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

    @Query("SELECT * FROM media_files WHERE fileName = :fileName AND fileSizeBytes = :fileSizeBytes AND dateAddedMillis = :dateAddedMillis LIMIT 1")
    suspend fun findByMetadata(fileName: String, fileSizeBytes: Long, dateAddedMillis: Long): MediaFileEntity?

    @Query("SELECT uriString, dateAddedMillis, fileSizeBytes, isArchivedToPrivate, privateStoragePath, fileName FROM media_files")
    suspend fun getAllIndexedSignatures(): List<IndexedMediaSignature>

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
        LIMIT 10
    """)
    suspend fun findClosestMediaCandidates(
        mediaType: String,
        targetTime: Long,
        minTime: Long,
        maxTime: Long
    ): List<MediaFileEntity>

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

    @Query("SELECT * FROM media_files ORDER BY dateAddedMillis DESC, id DESC")
    fun getAllMediaPagedNewest(): PagingSource<Int, MediaFileEntity>

    @Query("SELECT * FROM media_files WHERE mediaType = :mediaType ORDER BY dateAddedMillis DESC, id DESC")
    fun getMediaByTypePagedNewest(mediaType: String): PagingSource<Int, MediaFileEntity>

    @Query("""
        SELECT * FROM media_files 
        WHERE (:mediaType IS NULL OR mediaType = :mediaType)
          AND (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%'
               OR (ocrText IS NOT NULL AND ocrText LIKE '%' || :query || '%')
               OR (aiTags IS NOT NULL AND aiTags LIKE '%' || :query || '%'))
        ORDER BY dateAddedMillis DESC, id DESC
    """)
    fun getMediaPagedNewest(mediaType: String?, query: String): PagingSource<Int, MediaFileEntity>

    @Query("""
        SELECT * FROM media_files 
        WHERE (:mediaType IS NULL OR mediaType = :mediaType)
          AND (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%'
               OR (ocrText IS NOT NULL AND ocrText LIKE '%' || :query || '%')
               OR (aiTags IS NOT NULL AND aiTags LIKE '%' || :query || '%'))
        ORDER BY dateAddedMillis ASC, id ASC
    """)
    fun getMediaPagedOldest(mediaType: String?, query: String): PagingSource<Int, MediaFileEntity>

    @Query("""
        SELECT * FROM media_files 
        WHERE (:mediaType IS NULL OR mediaType = :mediaType)
          AND (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%'
               OR (ocrText IS NOT NULL AND ocrText LIKE '%' || :query || '%')
               OR (aiTags IS NOT NULL AND aiTags LIKE '%' || :query || '%'))
        ORDER BY fileSizeBytes DESC, id DESC
    """)
    fun getMediaPagedSizeDesc(mediaType: String?, query: String): PagingSource<Int, MediaFileEntity>

    @Query("""
        SELECT * FROM media_files 
        WHERE (:mediaType IS NULL OR mediaType = :mediaType)
          AND (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%'
               OR (ocrText IS NOT NULL AND ocrText LIKE '%' || :query || '%')
               OR (aiTags IS NOT NULL AND aiTags LIKE '%' || :query || '%'))
        ORDER BY LOWER(fileName) ASC, id ASC
    """)
    fun getMediaPagedNameAsc(mediaType: String?, query: String): PagingSource<Int, MediaFileEntity>

    @Query("""
        SELECT * FROM media_files
        WHERE mediaType = 'IMAGE'
          AND (
              (:aiFilter = 'AI_RECEIPT' AND aiTags LIKE '%Receipt%')
              OR (:aiFilter = 'AI_NOTES' AND (aiTags LIKE '%Notes%' OR aiTags LIKE '%Document%' OR aiTags LIKE '%Slide%'))
              OR (:aiFilter = 'AI_SCREENSHOT' AND aiTags LIKE '%Screenshot%')
              OR (:aiFilter = 'AI_TEXT' AND ocrText IS NOT NULL AND TRIM(ocrText) != '')
          )
          AND (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%'
               OR (ocrText IS NOT NULL AND ocrText LIKE '%' || :query || '%')
               OR (aiTags IS NOT NULL AND aiTags LIKE '%' || :query || '%'))
        ORDER BY dateAddedMillis DESC, id DESC
    """)
    fun getMediaByAiFilterPagedNewest(aiFilter: String, query: String): PagingSource<Int, MediaFileEntity>

    @Query("SELECT COUNT(*) FROM media_files WHERE mediaType = :mediaType")
    suspend fun countByType(mediaType: String): Int

    @Query("SELECT COUNT(*) FROM media_files")
    suspend fun countTotal(): Int

    @Query("""
        SELECT * FROM media_files 
        WHERE (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%'
               OR (ocrText IS NOT NULL AND ocrText LIKE '%' || :query || '%')
               OR (aiTags IS NOT NULL AND aiTags LIKE '%' || :query || '%'))
          AND (:mediaType IS NULL OR mediaType = :mediaType)
        ORDER BY dateAddedMillis DESC
    """)
    fun searchMedia(query: String, mediaType: String?): Flow<List<MediaFileEntity>>

    @Query("""
        SELECT * FROM media_files
        WHERE mediaType = 'IMAGE'
          AND aiAnalyzedAtMillis IS NULL
          AND isArchivedToPrivate = 1
          AND privateStoragePath IS NOT NULL
        ORDER BY dateAddedMillis DESC, id DESC
        LIMIT :limit
    """)
    suspend fun getUnanalyzedImages(limit: Int = 10): List<MediaFileEntity>

    @Query("""
        UPDATE media_files
        SET ocrText = :ocrText,
            aiTags = :aiTags,
            perceptualHash = :perceptualHash,
            blurScore = :blurScore,
            aiAnalyzedAtMillis = :analyzedAtMillis
        WHERE id = :id
    """)
    suspend fun updateAiAnalysis(
        id: Long,
        ocrText: String?,
        aiTags: String?,
        perceptualHash: Long?,
        blurScore: Float?,
        analyzedAtMillis: Long
    )

    @Query("""
        SELECT * FROM media_files
        WHERE mediaType = 'IMAGE'
          AND perceptualHash IS NOT NULL
        ORDER BY dateAddedMillis DESC, id DESC
    """)
    suspend fun getAllImageHashes(): List<MediaFileEntity>

    @Query("""
        SELECT * FROM media_files
        WHERE mediaType = 'IMAGE'
          AND blurScore IS NOT NULL
          AND blurScore < :threshold
        ORDER BY blurScore ASC, dateAddedMillis DESC
    """)
    suspend fun getBlurryImages(threshold: Float = 100f): List<MediaFileEntity>

    @Query("DELETE FROM media_files WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("""
        SELECT m.* FROM media_files m
        INNER JOIN media_files_fts fts ON m.rowid = fts.docid
        WHERE media_files_fts MATCH :ftsQuery
        ORDER BY m.dateAddedMillis DESC, m.id DESC
        LIMIT :limit
    """)
    suspend fun searchMediaFts(ftsQuery: String, limit: Int = 30): List<MediaFileEntity>

    @Query("""
        SELECT
            COALESCE(SUM(CASE WHEN mediaType = 'IMAGE' THEN 1 ELSE 0 END), 0) AS totalImages,
            COALESCE(SUM(CASE WHEN mediaType = 'IMAGE' AND aiAnalyzedAtMillis IS NOT NULL THEN 1 ELSE 0 END), 0) AS analyzedImages
        FROM media_files
    """)
    fun observeAiMediaStats(): Flow<AiMediaStats>

    @Query("""
        SELECT 
            COUNT(*) AS totalFiles,
            COALESCE(SUM(fileSizeBytes), 0) AS totalSizeBytes,
            COALESCE(SUM(CASE WHEN mediaType = 'IMAGE' THEN 1 ELSE 0 END), 0) AS imageCount,
            COALESCE(SUM(CASE WHEN mediaType = 'IMAGE' THEN fileSizeBytes ELSE 0 END), 0) AS imageSizeBytes,
            COALESCE(SUM(CASE WHEN mediaType = 'VIDEO' THEN 1 ELSE 0 END), 0) AS videoCount,
            COALESCE(SUM(CASE WHEN mediaType = 'VIDEO' THEN fileSizeBytes ELSE 0 END), 0) AS videoSizeBytes,
            COALESCE(SUM(CASE WHEN mediaType = 'AUDIO' THEN 1 ELSE 0 END), 0) AS audioCount,
            COALESCE(SUM(CASE WHEN mediaType = 'AUDIO' THEN fileSizeBytes ELSE 0 END), 0) AS audioSizeBytes,
            COALESCE(SUM(CASE WHEN mediaType = 'DOCUMENT' THEN 1 ELSE 0 END), 0) AS docCount,
            COALESCE(SUM(CASE WHEN mediaType = 'DOCUMENT' THEN fileSizeBytes ELSE 0 END), 0) AS docSizeBytes
        FROM media_files
    """)
    fun getStorageSummary(): Flow<MediaStorageSummary>

    @Query("UPDATE media_files SET isProtected = :isProtected, protectedAt = :protectedAt WHERE id = :id")
    suspend fun toggleProtection(id: Long, isProtected: Boolean, protectedAt: Long?): Int

    @Query("""
        UPDATE media_files
        SET isProtected = :isProtected,
            protectedAt = :protectedAt,
            privateStoragePath = :privateStoragePath,
            isArchivedToPrivate = :isArchivedToPrivate
        WHERE id = :id
    """)
    suspend fun updateProtectionWithPath(
        id: Long,
        isProtected: Boolean,
        protectedAt: Long?,
        privateStoragePath: String?,
        isArchivedToPrivate: Boolean
    ): Int

    @Query("SELECT * FROM media_files WHERE isProtected = 1 ORDER BY protectedAt DESC, id DESC")
    fun getProtectedMedia(): Flow<List<MediaFileEntity>>

    @Query("""
        SELECT * FROM media_files
        WHERE isProtected = 1
          AND (:query = '' OR fileName LIKE '%' || :query || '%' OR relativePath LIKE '%' || :query || '%'
               OR (ocrText IS NOT NULL AND ocrText LIKE '%' || :query || '%')
               OR (aiTags IS NOT NULL AND aiTags LIKE '%' || :query || '%'))
        ORDER BY protectedAt DESC, id DESC
    """)
    fun getProtectedMediaPaged(query: String): PagingSource<Int, MediaFileEntity>

    @Query("SELECT * FROM media_files WHERE isProtected = 0 AND dateAddedMillis < :cutoffTimestamp")
    suspend fun getExpiredUnprotectedMedia(cutoffTimestamp: Long): List<MediaFileEntity>

    @Query("DELETE FROM media_files WHERE isProtected = 0 AND dateAddedMillis < :cutoffTimestamp")
    suspend fun deleteExpiredUnprotectedMedia(cutoffTimestamp: Long): Int

    @Query("DELETE FROM media_files WHERE isProtected = 0")
    suspend fun deleteUnprotectedMedia(): Int

    @Query("""
        SELECT
            COALESCE(SUM(CASE WHEN isProtected = 1 THEN 1 ELSE 0 END), 0) AS vaultCount,
            COALESCE(SUM(CASE WHEN isProtected = 1 THEN fileSizeBytes ELSE 0 END), 0) AS vaultSizeBytes,
            COALESCE(SUM(CASE WHEN isProtected = 0 THEN 1 ELSE 0 END), 0) AS regularCount,
            COALESCE(SUM(CASE WHEN isProtected = 0 THEN fileSizeBytes ELSE 0 END), 0) AS regularSizeBytes
        FROM media_files
    """)
    fun observeVaultStorageBreakdown(): Flow<VaultStorageBreakdown>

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
