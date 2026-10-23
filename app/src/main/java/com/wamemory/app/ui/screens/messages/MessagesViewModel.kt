package com.wamemory.app.ui.screens.messages

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.entity.BookmarkEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class MessagesViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val notificationRepo = app.notificationRepository
    private val settingsRepo = app.settingsRepository
    private val bookmarkRepo = app.bookmarkRepository

    val pinnedConversationKeys: StateFlow<Set<String>> = settingsRepo.pinnedConversationKeys

    val conversations: StateFlow<List<ConversationSummary>> = combine(
        notificationRepo.conversationSummaries,
        pinnedConversationKeys
    ) { conversations, pinnedKeys ->
        conversations.sortedWith(
            compareByDescending<ConversationSummary> { conversationKey(it) in pinnedKeys }
                .thenByDescending { it.messageCount }
                .thenByDescending { it.latestTimestamp }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarkedMessageIds: StateFlow<Set<Long>> = bookmarkRepo
        .bookmarkedIds(BookmarkEntity.TYPE_MESSAGE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    data class SelectedConversation(val title: String, val packageName: String?)

    private val _currentConversation = MutableStateFlow<SelectedConversation?>(null)
    val currentConversation: StateFlow<SelectedConversation?> = _currentConversation.asStateFlow()

    private val _currentConversationTitle = MutableStateFlow<String?>(null)
    val currentConversationTitle: StateFlow<String?> = _currentConversationTitle.asStateFlow()

    val currentConversationMessages: StateFlow<List<NotificationMessageEntity>> = _currentConversation
        .flatMapLatest { conv ->
            if (conv == null || conv.title.isBlank()) flowOf(emptyList())
            else notificationRepo.getMessagesForConversation(conv.title, conv.packageName)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectConversation(title: String, packageName: String? = null) {
        _currentConversationTitle.value = title
        _currentConversation.value = SelectedConversation(title, packageName)
        viewModelScope.launch {
            notificationRepo.markConversationRead(title, packageName)
            resolvePendingMediaForConversation(title, packageName)
        }
    }

    fun getMessagesFlow(title: String, packageName: String? = null): Flow<List<NotificationMessageEntity>> {
        return notificationRepo.getMessagesForConversation(title, packageName)
    }

    private suspend fun resolvePendingMediaForConversation(title: String, packageName: String? = null) {
        try {
            val messages = notificationRepo.getMessagesForConversationList(title, packageName)
            for (msg in messages) {
                val thumb = msg.thumbnailPath
                val isAvatar = com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath(thumb)
                if (isAvatar) {
                    notificationRepo.updateThumbnailPath(msg.id, null)
                    if (!thumb.isNullOrBlank()) {
                        try { java.io.File(thumb).delete() } catch (_: Exception) {}
                    }
                } else if (!thumb.isNullOrBlank()) {
                    val file = java.io.File(thumb)
                    if (!file.exists() || file.length() == 0L) {
                        notificationRepo.updateThumbnailPath(msg.id, null)
                    }
                }
            }
        } catch (_: Exception) {}
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch {
            bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MESSAGE, id, false)
            notificationRepo.deleteMessage(id)
        }
    }

    fun deleteConversation(title: String, packageName: String? = null) {
        viewModelScope.launch {
            notificationRepo.getMessagesForConversationList(title, packageName).forEach { message ->
                bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MESSAGE, message.id, false)
            }
            notificationRepo.deleteConversation(title, packageName)
        }
    }

    fun setConversationPinned(conversation: ConversationSummary, pinned: Boolean) {
        settingsRepo.setConversationPinned(
            packageName = conversation.packageName,
            conversationTitle = conversation.conversationTitle,
            pinned = pinned
        )
    }

    fun markAllAsRead() {
        viewModelScope.launch {
            notificationRepo.markAllAsRead()
        }
    }

    fun markConversationAsRead(conversation: ConversationSummary) {
        viewModelScope.launch {
            notificationRepo.markConversationRead(conversation.conversationTitle, conversation.packageName)
        }
    }

    fun isConversationPinned(conversation: ConversationSummary): Boolean =
        conversationKey(conversation) in pinnedConversationKeys.value

    fun setMessageBookmarked(messageId: Long, bookmarked: Boolean) {
        viewModelScope.launch {
            bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MESSAGE, messageId, bookmarked)
        }
    }

    private fun conversationKey(conversation: ConversationSummary): String =
        "${conversation.packageName}\u0000${conversation.conversationTitle}"

    fun findPlayableVideo(message: NotificationMessageEntity, onResult: (String?) -> Unit) {
        findPlayableVideo(message) { path, _ -> onResult(path) }
    }

    fun findPlayableVideo(message: NotificationMessageEntity, onResult: (String?, Boolean) -> Unit) {
        viewModelScope.launch {
            val hasFolders = app.mediaRepository.hasActiveFolderSubscriptions()
            val videoPath = app.mediaRepository.findPlayableVideoForNotification(
                timestamp = message.timestamp,
                conversationTitle = message.conversationTitle
            )
            onResult(videoPath, !hasFolders)
        }
    }

    fun findViewableImage(message: NotificationMessageEntity, onResult: (String?, Boolean) -> Unit) {
        viewModelScope.launch {
            val hasFolders = app.mediaRepository.hasActiveFolderSubscriptions()
            val imagePath = app.mediaRepository.findViewableImageForNotification(
                timestamp = message.timestamp,
                conversationTitle = message.conversationTitle
            )
            onResult(imagePath, !hasFolders)
        }
    }

    fun addFolderAndScan(uri: android.net.Uri, onResult: (Int) -> Unit) {
        viewModelScope.launch {
            val displayName = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/') ?: "WhatsApp Media"
            app.mediaRepository.addFolderSubscription(uri, displayName)
            val newlyArchived = app.mediaRepository.scanAndArchiveFolders()
            onResult(newlyArchived)
        }
    }

    fun scanFolders(onResult: (Int) -> Unit) {
        viewModelScope.launch {
            val newlyArchived = app.mediaRepository.scanAndArchiveFolders()
            onResult(newlyArchived)
        }
    }
}
