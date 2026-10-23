package com.wamemory.app.ui.screens.dashboard

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.dao.MediaStorageSummary
import com.wamemory.app.data.local.dao.NotificationStats
import com.wamemory.app.service.WhatsAppNotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DashboardViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val notificationRepo = app.notificationRepository
    private val mediaRepo = app.mediaRepository

    val stats: StateFlow<NotificationStats> = notificationRepo.getStats()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            NotificationStats(0, 0, 0, 0)
        )

    val storageSummary: StateFlow<MediaStorageSummary> = mediaRepo.storageSummary
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            MediaStorageSummary(0, 0L, 0, 0L, 0, 0L, 0, 0L, 0, 0L)
        )

    val recentConversations: StateFlow<List<ConversationSummary>> = notificationRepo.conversationSummaries
        .map { it.take(5) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    private val _isPermissionGranted = MutableStateFlow(false)
    val isPermissionGranted: StateFlow<Boolean> = _isPermissionGranted.asStateFlow()

    val isServiceConnected: StateFlow<Boolean> = WhatsAppNotificationListenerService.isConnected

    val activeFoldersCount: StateFlow<Int> = mediaRepo.folderSubscriptions
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    sealed class SyncState {
        object Idle : SyncState()
        object Scanning : SyncState()
        data class Success(val result: com.wamemory.app.data.repository.SyncResult) : SyncState()
        data class Failure(val error: String) : SyncState()
    }

    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    init {
        checkPermission()
        // Synchronize and index any existing notification media so counters reflect local storage immediately
        viewModelScope.launch {
            try {
                mediaRepo.syncAndRecalculateMedia()
            } catch (_: Exception) {}
        }
    }

    fun checkPermission() {
        val granted = WhatsAppNotificationListenerService.isPermissionGranted(getApplication())
        _isPermissionGranted.value = granted
        if (granted && !WhatsAppNotificationListenerService.isConnected.value) {
            WhatsAppNotificationListenerService.rebindService(getApplication())
        }
    }

    fun dismissSyncFeedback() {
        _syncState.value = SyncState.Idle
    }

    fun triggerMediaScan() {
        viewModelScope.launch {
            _isScanning.value = true
            _syncState.value = SyncState.Scanning
            try {
                val result = mediaRepo.syncAndRecalculateMedia()
                _syncState.value = if (result.success) {
                    SyncState.Success(result)
                } else {
                    SyncState.Failure(result.message)
                }
            } catch (e: Exception) {
                _syncState.value = SyncState.Failure(e.localizedMessage ?: "Sync operation failed")
            } finally {
                _isScanning.value = false
            }
        }
    }
}
