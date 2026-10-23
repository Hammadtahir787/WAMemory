package com.wamemory.app.data.repository

import com.wamemory.app.data.local.dao.BookmarkDao
import com.wamemory.app.data.local.entity.BookmarkEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class BookmarkRepository(private val bookmarkDao: BookmarkDao) {
    val bookmarks: Flow<List<BookmarkEntity>> = bookmarkDao.getAll()

    fun bookmarkedIds(itemType: String): Flow<Set<Long>> =
        bookmarkDao.getItemIds(itemType).map { it.toSet() }

    suspend fun setBookmarked(itemType: String, itemId: Long, bookmarked: Boolean) {
        if (bookmarked) {
            bookmarkDao.insert(BookmarkEntity(itemType = itemType, itemId = itemId))
        } else {
            bookmarkDao.delete(itemType, itemId)
        }
    }

    suspend fun removeOrphanedBookmarks() {
        bookmarkDao.removeMissingMessageBookmarks()
        bookmarkDao.removeMissingMediaBookmarks()
    }
}
