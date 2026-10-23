package com.wamemory.app.ui.screens.vault

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Sealed class representing items in the unified Vault timeline.
 */
sealed class VaultItem : Comparable<VaultItem> {
    abstract val timestampMillis: Long
    abstract val id: String // Unique identifier for LazyColumn key

    data class MediaItem(val media: MediaFileEntity) : VaultItem() {
        override val timestampMillis: Long = media.dateAddedMillis
        override val id: String = "media_${media.id}"
    }

    data class MessageItem(val message: NotificationMessageEntity) : VaultItem() {
        override val timestampMillis: Long = message.timestamp
        override val id: String = "msg_${message.id}"
    }

    override fun compareTo(other: VaultItem): Int {
        // Newest first
        val cmp = other.timestampMillis.compareTo(this.timestampMillis)
        return if (cmp != 0) cmp else other.id.compareTo(this.id)
    }
}

enum class VaultTab(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    VOICE_NOTES("Voice"),
    MESSAGES("Messages")
}

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val mediaRepo = app.mediaRepository
    private val notifRepo = app.notificationRepository

    private val _selectedTab = MutableStateFlow(VaultTab.ALL)
    val selectedTab: StateFlow<VaultTab> = _selectedTab.asStateFlow()

    // All media from SAF scanning
    val allMedia: StateFlow<List<MediaFileEntity>> = mediaRepo.allMedia
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val photoMedia: StateFlow<List<MediaFileEntity>> = mediaRepo.getMediaByType(MediaFileEntity.TYPE_IMAGE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val videoMedia: StateFlow<List<MediaFileEntity>> = mediaRepo.getMediaByType(MediaFileEntity.TYPE_VIDEO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val audioMedia: StateFlow<List<MediaFileEntity>> = mediaRepo.getMediaByType(MediaFileEntity.TYPE_AUDIO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // All notification messages
    val allMessages: StateFlow<List<NotificationMessageEntity>> = notifRepo.allNotifications
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Search and filtering states for Messages tab
    private val _messageQuery = MutableStateFlow("")
    val messageQuery: StateFlow<String> = _messageQuery.asStateFlow()

    private val _messageSourceFilter = MutableStateFlow("ALL") // "ALL", "WHATSAPP", "INSTAGRAM"
    val messageSourceFilter: StateFlow<String> = _messageSourceFilter.asStateFlow()

    private val _messageDatePreset = MutableStateFlow("ALL") // "ALL", "TODAY", "WEEK", "MONTH"
    val messageDatePreset: StateFlow<String> = _messageDatePreset.asStateFlow()

    val filteredMessages: StateFlow<List<NotificationMessageEntity>> = combine(
        allMessages,
        _messageQuery,
        _messageSourceFilter,
        _messageDatePreset
    ) { messages, query, source, datePreset ->
        val cutoffTime = calculateDateCutoff(datePreset)
        val q = query.trim()

        messages.filter { msg ->
            val matchesSource = when (source) {
                "WHATSAPP" -> msg.packageName == NotificationMessageEntity.PKG_WHATSAPP ||
                        msg.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
                "INSTAGRAM" -> msg.packageName == NotificationMessageEntity.PKG_INSTAGRAM
                else -> true
            }

            val matchesDate = cutoffTime == null || msg.timestamp >= cutoffTime

            val matchesQuery = q.isEmpty() ||
                    msg.messageText.contains(q, ignoreCase = true) ||
                    msg.senderName.contains(q, ignoreCase = true) ||
                    msg.conversationTitle.contains(q, ignoreCase = true)

            matchesSource && matchesDate && matchesQuery
        }.sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setMessageQuery(q: String) {
        _messageQuery.value = q
    }

    fun setMessageSourceFilter(source: String) {
        _messageSourceFilter.value = source
    }

    fun setMessageDatePreset(preset: String) {
        _messageDatePreset.value = preset
    }

    private fun calculateDateCutoff(preset: String): Long? {
        val calendar = java.util.Calendar.getInstance()
        return when (preset) {
            "TODAY" -> {
                calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
                calendar.set(java.util.Calendar.MINUTE, 0)
                calendar.set(java.util.Calendar.SECOND, 0)
                calendar.set(java.util.Calendar.MILLISECOND, 0)
                calendar.timeInMillis
            }
            "WEEK" -> System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000L
            "MONTH" -> System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000L
            else -> null
        }
    }

    // Messages with media hints (photo/video/sticker notifications)
    val mediaMessages: StateFlow<List<NotificationMessageEntity>> = notifRepo.allNotifications
        .map { list ->
            list.filter { msg ->
                msg.mediaTypeHint != null &&
                    msg.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Unified vault items for the "All" tab
    val vaultItems: StateFlow<List<VaultItem>> = combine(allMedia, allMessages) { media, messages ->
        val items = mutableListOf<VaultItem>()
        media.forEach { items.add(VaultItem.MediaItem(it)) }
        messages.forEach { items.add(VaultItem.MessageItem(it)) }
        items.sorted()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _vaultAllSourceFilter = MutableStateFlow("ALL") // "ALL", "WHATSAPP", "INSTAGRAM"
    val vaultAllSourceFilter: StateFlow<String> = _vaultAllSourceFilter.asStateFlow()

    fun setVaultAllSourceFilter(source: String) {
        _vaultAllSourceFilter.value = source
    }

    val filteredVaultItems: StateFlow<List<VaultItem>> = combine(vaultItems, _vaultAllSourceFilter) { items, source ->
        when (source) {
            "WHATSAPP" -> items.filter { item ->
                when (item) {
                    is VaultItem.MediaItem -> true
                    is VaultItem.MessageItem -> item.message.packageName == NotificationMessageEntity.PKG_WHATSAPP ||
                            item.message.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
                }
            }
            "INSTAGRAM" -> items.filter { item ->
                when (item) {
                    is VaultItem.MediaItem -> false
                    is VaultItem.MessageItem -> item.message.packageName == NotificationMessageEntity.PKG_INSTAGRAM
                }
            }
            else -> items
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Folder subscriptions
    val folderSubscriptions = mediaRepo.folderSubscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _scanFeedbackMessage = MutableStateFlow<String?>(null)
    val scanFeedbackMessage: StateFlow<String?> = _scanFeedbackMessage.asStateFlow()

    fun selectTab(tab: VaultTab) {
        _selectedTab.value = tab
    }

    fun dismissFeedback() {
        _scanFeedbackMessage.value = null
    }

    fun addFolderSubscription(treeUri: Uri, displayName: String) {
        viewModelScope.launch {
            mediaRepo.addFolderSubscription(treeUri, displayName, "CUSTOM")
            scanNow()
        }
    }

    val scanDiagnostics = mediaRepo.lastDiagnostics

    fun scanNow() {
        viewModelScope.launch {
            _isScanning.value = true
            try {
                val count = mediaRepo.scanAndArchiveFolders()
                val diag = mediaRepo.lastDiagnostics.value
                val imgCount = diag?.imagesSuccessfullyArchived ?: 0
                val vidCount = diag?.videosArchived ?: 0
                val totalImgs = diag?.imagesReturnedByQuery ?: 0

                _scanFeedbackMessage.value = when {
                    count > 0 -> "Archived $count new file(s) ($imgCount photos, $vidCount videos). Photos in Vault: $totalImgs"
                    diag?.hasVideoOnlyFolderSubscription == true -> "Scan finished: Active folder is only 'WhatsApp Video'. Tap 'Select Media Folder' below to add 'WhatsApp Images'."
                    else -> "Scan completed: No new media found (Photos in Vault: $totalImgs)"
                }
            } catch (e: Exception) {
                _scanFeedbackMessage.value = "Scan error: ${e.message}"
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun deleteMedia(id: Long) {
        viewModelScope.launch {
            mediaRepo.deleteMedia(id)
        }
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch {
            notifRepo.deleteMessage(id)
        }
    }
}
