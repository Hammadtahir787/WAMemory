package com.wamemory.app.ui.screens.bookmarks

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.entity.BookmarkEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface BookmarkContent {
    val bookmarkId: Long
    data class Message(
        override val bookmarkId: Long,
        val message: NotificationMessageEntity
    ) : BookmarkContent

    data class Media(
        override val bookmarkId: Long,
        val media: MediaFileEntity
    ) : BookmarkContent
}

class BookmarksViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as WAMemoryApplication
    private val bookmarkRepo = app.bookmarkRepository

    val bookmarks: StateFlow<List<BookmarkContent>> = combine(
        bookmarkRepo.bookmarks,
        app.notificationRepository.allNotifications,
        app.mediaRepository.allMedia
    ) { entries, messages, media ->
        val messagesById = messages.associateBy { it.id }
        val mediaById = media.associateBy { it.id }
        entries.mapNotNull { bookmark ->
            when (bookmark.itemType) {
                BookmarkEntity.TYPE_MESSAGE -> messagesById[bookmark.itemId]?.let {
                    BookmarkContent.Message(bookmark.id, it)
                }
                BookmarkEntity.TYPE_MEDIA -> mediaById[bookmark.itemId]?.let {
                    BookmarkContent.Media(bookmark.id, it)
                }
                else -> null
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun remove(content: BookmarkContent) {
        viewModelScope.launch {
            when (content) {
                is BookmarkContent.Message -> bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MESSAGE, content.message.id, false)
                is BookmarkContent.Media -> bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MEDIA, content.media.id, false)
            }
        }
    }
}
