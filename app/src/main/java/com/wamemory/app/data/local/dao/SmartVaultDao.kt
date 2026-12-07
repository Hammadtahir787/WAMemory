package com.wamemory.app.data.local.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.wamemory.app.data.local.entity.ExtractedEntity
import kotlinx.coroutines.flow.Flow

data class SmartVaultStats(
    val totalEntities: Int = 0,
    val upcomingDeadlines: Int = 0
)

@Dao
interface SmartVaultDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun upsertAll(entities: List<ExtractedEntity>)

    @Query("""
        SELECT * FROM extracted_entities
        WHERE (:typeFilter IS NULL OR :typeFilter = '' OR entityType = :typeFilter)
          AND (
              :query = ''
              OR rawValue LIKE '%' || :query || '%'
              OR normalizedValue LIKE '%' || :query || '%'
              OR contextSnippet LIKE '%' || :query || '%'
          )
        ORDER BY createdAtMillis DESC, id DESC
    """)
    fun getVaultEntitiesPaged(
        typeFilter: String?,
        query: String
    ): PagingSource<Int, ExtractedEntity>

    @Query("""
        SELECT * FROM extracted_entities
        WHERE entityType = 'DEADLINE'
          AND (eventTimestampMillis IS NULL OR eventTimestampMillis >= :fromMillis)
        ORDER BY COALESCE(eventTimestampMillis, createdAtMillis) ASC
        LIMIT :limit
    """)
    suspend fun getUpcomingDeadlines(fromMillis: Long, limit: Int = 30): List<ExtractedEntity>

    @Query("""
        SELECT
            (SELECT COUNT(*) FROM extracted_entities) AS totalEntities,
            (SELECT COUNT(*) FROM extracted_entities
             WHERE entityType = 'DEADLINE'
               AND (eventTimestampMillis IS NULL OR eventTimestampMillis >= :fromMillis)) AS upcomingDeadlines
    """)
    fun observeSmartVaultStats(fromMillis: Long = System.currentTimeMillis() - 86_400_000L): Flow<SmartVaultStats>

    @Query("DELETE FROM extracted_entities WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM extracted_entities")
    suspend fun deleteAll(): Int
}
