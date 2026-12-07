package com.wamemory.app.ui.screens.messages

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.ai.ThreadSummaryResult
import com.wamemory.app.data.local.dao.ConversationDetailStats
import com.wamemory.app.data.local.dao.ConversationFilterCounts
import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.entity.BookmarkEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.data.repository.VoiceNoteLookupResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MessagesViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val notificationRepo = app.notificationRepository
    private val settingsRepo = app.settingsRepository
    private val bookmarkRepo = app.bookmarkRepository

    val pinnedConversationKeys: StateFlow<Set<String>> = settingsRepo.pinnedConversationKeys

    private val _chatFilterMode = MutableStateFlow("ALL")
    val chatFilterMode: StateFlow<String> = _chatFilterMode.asStateFlow()

    private val _chatSearchQuery = MutableStateFlow("")
    val chatSearchQuery: StateFlow<String> = _chatSearchQuery.asStateFlow()

    val filterCounts: StateFlow<ConversationFilterCounts> = notificationRepo
        .getConversationFilterCounts()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            ConversationFilterCounts(0, 0, 0, 0, 0, 0, 0, 0)
        )

    private val debouncedChatSearchQuery: Flow<String> = _chatSearchQuery
        .debounce { query -> if (query.isBlank()) 0L else 180L }
        .distinctUntilChanged()

    val pagedConversations: Flow<PagingData<ConversationSummary>> = combine(
        _chatFilterMode,
        debouncedChatSearchQuery,
        pinnedConversationKeys
    ) { mode, query, pinnedKeys ->
        Triple(mode, query, pinnedKeys)
    }.flatMapLatest { (mode, query, pinnedKeys) ->
        notificationRepo.getConversationSummariesPaged(
            filterMode = mode,
            query = query,
            pinnedKeys = pinnedKeys
        )
    }.cachedIn(viewModelScope)

    val conversations: StateFlow<List<ConversationSummary>> = combine(
        notificationRepo.conversationSummaries,
        pinnedConversationKeys
    ) { conversations, pinnedKeys ->
        conversations.sortedWith(
            compareByDescending<ConversationSummary> { conversationKey(it) in pinnedKeys }
                .thenByDescending { it.messageCount }
                .thenByDescending { it.latestTimestamp }
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setChatFilterMode(mode: String) {
        _chatFilterMode.value = mode
    }

    fun setChatSearchQuery(query: String) {
        _chatSearchQuery.value = query
    }

    val bookmarkedMessageIds: StateFlow<Set<Long>> = bookmarkRepo
        .bookmarkedIds(BookmarkEntity.TYPE_MESSAGE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    data class SelectedConversation(
        val title: String,
        val packageName: String?,
        val conversationId: String = ""
    )

    private val _currentConversation = MutableStateFlow<SelectedConversation?>(null)
    val currentConversation: StateFlow<SelectedConversation?> = _currentConversation.asStateFlow()

    private val _currentConversationTitle = MutableStateFlow<String?>(null)
    val currentConversationTitle: StateFlow<String?> = _currentConversationTitle.asStateFlow()

    val currentConversationMessages: StateFlow<List<NotificationMessageEntity>> = _currentConversation
        .flatMapLatest { conv ->
            if (conv == null || (conv.title.isBlank() && conv.conversationId.isBlank())) flowOf(emptyList())
            else notificationRepo.getMessagesForConversation(conv.title, conv.packageName, conv.conversationId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectConversation(title: String, packageName: String? = null, conversationId: String = "") {
        _currentConversationTitle.value = title
        _currentConversation.value = SelectedConversation(title, packageName, conversationId)
        viewModelScope.launch {
            notificationRepo.markConversationRead(title, packageName, conversationId)
        }
    }

    fun getMessagesFlow(
        title: String,
        packageName: String? = null,
        conversationId: String = ""
    ): Flow<List<NotificationMessageEntity>> {
        return notificationRepo.getMessagesForConversation(title, packageName, conversationId)
    }

    fun getPagedMessagesFlow(
        conversationId: String,
        conversationTitle: String,
        packageName: String?,
        filterMode: String,
        query: String
    ): Flow<PagingData<NotificationMessageEntity>> {
        return notificationRepo.getMessagesForConversationPaged(
            conversationId = conversationId,
            conversationTitle = conversationTitle,
            packageName = packageName,
            filterMode = filterMode,
            query = query
        ).cachedIn(viewModelScope)
    }

    fun getConversationDetailStats(
        conversationId: String,
        conversationTitle: String,
        packageName: String?
    ): Flow<ConversationDetailStats> {
        return notificationRepo.getConversationDetailStats(conversationId, conversationTitle, packageName)
    }

    suspend fun getMessagePositionDesc(
        conversationId: String,
        conversationTitle: String,
        packageName: String?,
        targetMessageId: Long
    ): Int {
        return notificationRepo.getMessagePositionDesc(conversationId, conversationTitle, packageName, targetMessageId)
    }

    private suspend fun resolvePendingMediaForConversation(
        title: String,
        packageName: String? = null,
        conversationId: String = ""
    ) {
        try {
            val messages = notificationRepo.getMessagesForConversationList(title, packageName, conversationId)
            for (msg in messages) {
                val thumb = msg.thumbnailPath
                val isAvatar = com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath(thumb)
                if (isAvatar) {
                    notificationRepo.updateThumbnailPath(msg.id, null)
                    if (!thumb.isNullOrBlank()) {
                        withContext(Dispatchers.IO) {
                            try { java.io.File(thumb).delete() } catch (_: Exception) {}
                        }
                    }
                } else if (!thumb.isNullOrBlank()) {
                    val existsAndNonEmpty = withContext(Dispatchers.IO) {
                        val file = java.io.File(thumb)
                        file.exists() && file.length() > 0L
                    }
                    if (!existsAndNonEmpty) {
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

    fun deleteConversation(title: String, packageName: String? = null, conversationId: String = "") {
        viewModelScope.launch {
            notificationRepo.getMessagesForConversationList(title, packageName, conversationId).forEach { message ->
                bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MESSAGE, message.id, false)
            }
            notificationRepo.deleteConversation(title, packageName, conversationId)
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
            notificationRepo.markConversationRead(
                conversation.conversationTitle,
                conversation.packageName,
                conversation.conversationId
            )
        }
    }

    fun isConversationPinned(conversation: ConversationSummary): Boolean =
        conversationKey(conversation) in pinnedConversationKeys.value

    fun setMessageBookmarked(messageId: Long, bookmarked: Boolean) {
        viewModelScope.launch {
            bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MESSAGE, messageId, bookmarked)
        }
    }

    fun toggleMessageProtected(messageId: Long, protect: Boolean) {
        viewModelScope.launch {
            app.vaultManager.setMessageProtected(messageId, protect)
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
            if (!videoPath.isNullOrBlank() && message.thumbnailPath.isNullOrBlank()) {
                notificationRepo.updateThumbnailPath(message.id, videoPath)
            }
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
            if (!imagePath.isNullOrBlank() && message.thumbnailPath.isNullOrBlank()) {
                notificationRepo.updateThumbnailPath(message.id, imagePath)
            }
            onResult(imagePath, !hasFolders)
        }
    }

    fun findPlayableAudio(message: NotificationMessageEntity, onResult: (String?, Boolean) -> Unit) {
        viewModelScope.launch {
            val hasFolders = app.mediaRepository.hasActiveFolderSubscriptions()
            val audioPath = app.mediaRepository.findPlayableAudioForNotification(
                timestamp = message.timestamp,
                conversationTitle = message.conversationTitle,
                packageName = message.packageName
            )
            if (!audioPath.isNullOrBlank() && message.thumbnailPath.isNullOrBlank()) {
                notificationRepo.updateThumbnailPath(message.id, audioPath)
            }
            onResult(audioPath, !hasFolders)
        }
    }

    fun findPlayableAudioWithStatus(
        message: NotificationMessageEntity,
        onResult: (VoiceNoteLookupResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = app.mediaRepository.findPlayableAudioResult(
                timestamp = message.timestamp,
                conversationTitle = message.conversationTitle,
                packageName = message.packageName,
                existingPath = message.thumbnailPath,
                messageId = message.id
            )
            val audioPath = result.filePath
            if (!audioPath.isNullOrBlank() && message.thumbnailPath.isNullOrBlank()) {
                notificationRepo.updateThumbnailPath(message.id, audioPath)
            }
            onResult(result)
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

    enum class CatchMeUpWindow(val label: String) {
        LAST_24H("Last 24h"),
        LAST_7D("Last 7d"),
        LAST_100("Last 100 msgs")
    }

    private val _catchMeUpSummary = MutableStateFlow<ThreadSummaryResult?>(null)
    val catchMeUpSummary: StateFlow<ThreadSummaryResult?> = _catchMeUpSummary.asStateFlow()

    private val _isSummarizing = MutableStateFlow(false)
    val isSummarizing: StateFlow<Boolean> = _isSummarizing.asStateFlow()

    fun summarizeConversation(
        conversationId: String,
        conversationTitle: String,
        packageName: String?,
        window: CatchMeUpWindow
    ) {
        viewModelScope.launch {
            _isSummarizing.value = true
            try {
                val resolvedConvId = conversationId.ifBlank {
                    com.wamemory.app.data.local.entity.NotificationMessageEntity.generateConversationId(
                        packageName = packageName ?: com.wamemory.app.data.local.entity.NotificationMessageEntity.PKG_WHATSAPP,
                        isGroup = false,
                        conversationTitle = conversationTitle
                    )
                }
                val now = System.currentTimeMillis()
                val (sinceMillis, limit) = when (window) {
                    CatchMeUpWindow.LAST_24H -> (now - 86_400_000L) to 200
                    CatchMeUpWindow.LAST_7D -> (now - 7L * 86_400_000L) to 200
                    CatchMeUpWindow.LAST_100 -> 0L to 100
                }
                _catchMeUpSummary.value = app.threadSummarizer.summarizeConversation(
                    conversationId = resolvedConvId,
                    sinceMillis = sinceMillis,
                    limit = limit,
                    topK = 5
                )
            } finally {
                _isSummarizing.value = false
            }
        }
    }

    fun clearCatchMeUp() {
        _catchMeUpSummary.value = null
    }
}
