package com.wamemory.app.ui.screens.vault

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.dao.VaultStorageBreakdown
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class KeepForeverFilter(val label: String) {
    ALL("All"),
    MESSAGES("Messages"),
    MEDIA("Media"),
    VOICE_NOTES("Voice Notes")
}

sealed interface ProtectedVaultEntry {
    val key: String
    val protectedTimestamp: Long

    data class ProtectedMessage(
        val message: NotificationMessageEntity
    ) : ProtectedVaultEntry {
        override val key: String = "p_msg_${message.id}"
        override val protectedTimestamp: Long = message.protectedAt ?: message.timestamp
    }

    data class ProtectedMedia(
        val media: MediaFileEntity
    ) : ProtectedVaultEntry {
        override val key: String = "p_media_${media.id}"
        override val protectedTimestamp: Long = media.protectedAt ?: media.dateAddedMillis
    }
}

class KeepForeverVaultViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val notificationDao = app.database.notificationDao()
    private val mediaDao = app.database.mediaDao()
    private val vaultManager = app.vaultManager

    private val _selectedFilter = MutableStateFlow(KeepForeverFilter.ALL)
    val selectedFilter: StateFlow<KeepForeverFilter> = _selectedFilter.asStateFlow()

    val protectedMessages: StateFlow<List<NotificationMessageEntity>> = notificationDao
        .getProtectedMessages()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val protectedMedia: StateFlow<List<MediaFileEntity>> = mediaDao
        .getProtectedMedia()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vaultBreakdown: StateFlow<VaultStorageBreakdown> = mediaDao
        .observeVaultStorageBreakdown()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultStorageBreakdown())

    val filteredEntries: StateFlow<List<ProtectedVaultEntry>> = combine(
        _selectedFilter,
        protectedMessages,
        protectedMedia
    ) { filter, msgs, media ->
        val entries = when (filter) {
            KeepForeverFilter.ALL -> {
                msgs.map { ProtectedVaultEntry.ProtectedMessage(it) } +
                    media.map { ProtectedVaultEntry.ProtectedMedia(it) }
            }
            KeepForeverFilter.MESSAGES -> {
                msgs.filter {
                    it.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_VOICE &&
                        it.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_AUDIO
                }.map { ProtectedVaultEntry.ProtectedMessage(it) }
            }
            KeepForeverFilter.MEDIA -> {
                media.filter { it.mediaType != MediaFileEntity.TYPE_AUDIO }
                    .map { ProtectedVaultEntry.ProtectedMedia(it) }
            }
            KeepForeverFilter.VOICE_NOTES -> {
                val voiceMedia = media.filter { it.mediaType == MediaFileEntity.TYPE_AUDIO }
                    .map { ProtectedVaultEntry.ProtectedMedia(it) }
                val voiceMsgs = msgs.filter {
                    it.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VOICE ||
                        it.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_AUDIO
                }.map { ProtectedVaultEntry.ProtectedMessage(it) }
                voiceMedia + voiceMsgs
            }
        }
        entries.sortedByDescending { it.protectedTimestamp }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectFilter(filter: KeepForeverFilter) {
        _selectedFilter.value = filter
    }

    fun unprotectMessage(messageId: Long) {
        viewModelScope.launch {
            vaultManager.setMessageProtected(messageId, false)
        }
    }

    fun unprotectMedia(mediaId: Long) {
        viewModelScope.launch {
            vaultManager.unprotectMedia(mediaId)
        }
    }
}
