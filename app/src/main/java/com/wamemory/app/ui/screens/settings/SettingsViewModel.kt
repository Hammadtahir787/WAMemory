package com.wamemory.app.ui.screens.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.backup.BackupMetadata
import com.wamemory.app.data.local.dao.AiIndexingStats
import com.wamemory.app.data.local.dao.AiMediaStats
import com.wamemory.app.data.local.dao.MediaStorageSummary
import com.wamemory.app.data.local.dao.SmartVaultStats
import com.wamemory.app.data.local.dao.VaultStorageBreakdown
import com.wamemory.app.data.repository.AppSettings
import com.wamemory.app.data.repository.VoiceNoteAccessStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val settingsRepo = app.settingsRepository
    private val mediaRepo = app.mediaRepository
    private val notificationRepo = app.notificationRepository
    private val backupManager = app.backupManager

    val settings: StateFlow<AppSettings> = settingsRepo.settings

    val storageSummary: StateFlow<MediaStorageSummary> = mediaRepo.storageSummary
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            MediaStorageSummary(0, 0L, 0, 0L, 0, 0L, 0, 0L, 0, 0L)
        )

    val aiMediaStats: StateFlow<AiMediaStats> = mediaRepo.aiMediaStats
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AiMediaStats())

    val aiEmbeddingStats: StateFlow<AiIndexingStats> = app.database.embeddingDao()
        .observeIndexingStats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AiIndexingStats())

    val smartVaultStats: StateFlow<SmartVaultStats> = app.database.smartVaultDao()
        .observeSmartVaultStats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SmartVaultStats())

    val vaultStorageBreakdown: StateFlow<VaultStorageBreakdown> = mediaRepo.vaultStorageBreakdown
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultStorageBreakdown())

    private val _backupOpState = MutableStateFlow<String?>(null)
    val backupOpState: StateFlow<String?> = _backupOpState.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _voiceNoteAccessStatus = MutableStateFlow(VoiceNoteAccessStatus())
    val voiceNoteAccessStatus: StateFlow<VoiceNoteAccessStatus> = _voiceNoteAccessStatus.asStateFlow()

    fun refreshVoiceNoteAccessStatus() {
        viewModelScope.launch {
            _voiceNoteAccessStatus.value = mediaRepo.getVoiceNoteAccessStatus()
        }
    }

    fun addVoiceNotesFolderAndScan(uri: android.net.Uri, onResult: (Int) -> Unit) {
        viewModelScope.launch {
            val displayName = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/') ?: "WhatsApp Voice Notes"
            mediaRepo.addFolderSubscription(uri, displayName)
            val archived = mediaRepo.scanAndArchiveFolders(
                targetMediaType = com.wamemory.app.data.local.entity.MediaFileEntity.TYPE_AUDIO
            )
            _voiceNoteAccessStatus.value = mediaRepo.getVoiceNoteAccessStatus()
            onResult(archived)
        }
    }

    fun toggleBiometric(enabled: Boolean) {
        settingsRepo.setBiometricEnabled(enabled)
    }

    fun toggleAutoScan(enabled: Boolean) {
        settingsRepo.setAutoMediaScanEnabled(enabled)
    }

    fun setRetentionDays(days: Int) {
        settingsRepo.setRetentionDays(days)
    }

    fun toggleWaCapture(enabled: Boolean) {
        settingsRepo.setWaCaptureEnabled(enabled)
    }

    fun toggleWaBusinessCapture(enabled: Boolean) {
        settingsRepo.setWaBusinessCaptureEnabled(enabled)
    }

    fun toggleInstagramCapture(enabled: Boolean) {
        settingsRepo.setInstagramCaptureEnabled(enabled)
    }

    fun toggleCallLogCapture(enabled: Boolean) {
        settingsRepo.setCallLogCaptureEnabled(enabled)
    }

    fun toggleAiMediaOcr(enabled: Boolean) {
        settingsRepo.setAiMediaOcrEnabled(enabled)
        if (enabled) runAiIndexingNow()
    }

    fun toggleAiSemanticSearch(enabled: Boolean) {
        settingsRepo.setAiSemanticSearchEnabled(enabled)
        if (enabled) runAiIndexingNow()
    }

    fun toggleAiSmartVault(enabled: Boolean) {
        settingsRepo.setAiSmartVaultEnabled(enabled)
        if (enabled) runAiIndexingNow()
    }

    fun toggleAiBackfillChargingOnly(enabled: Boolean) {
        settingsRepo.setAiBackfillWhileChargingOnly(enabled)
    }

    fun runAiIndexingNow() {
        com.wamemory.app.worker.AiIndexingWorker.enqueueIncremental(
            context = app,
            delaySeconds = 0L,
            forceFull = true,
            requiresCharging = false
        )
    }

    fun runAutoCleanupNow() {
        com.wamemory.app.worker.AutoCleanupWorker.runNow(app)
    }

    fun setOnboardingCompleted() {
        settingsRepo.setOnboardingCompleted(true)
    }

    fun exportBackup(outputStream: OutputStream, passphrase: String, onResult: (Result<BackupMetadata>) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _backupOpState.value = "Encrypting backup..."
            try {
                val metadata = backupManager.createEncryptedBackup(outputStream, passphrase)
                settingsRepo.updateLastBackupTimestamp(metadata.timestamp)
                _backupOpState.value = "Backup created (${metadata.messageCount} messages, ${metadata.mediaCount} media files)"
                onResult(Result.success(metadata))
            } catch (e: Exception) {
                _backupOpState.value = "Backup failed: ${e.message}"
                onResult(Result.failure(e))
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun importBackup(inputStream: InputStream, passphrase: String, onResult: (Result<BackupMetadata>) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _backupOpState.value = "Decrypting & restoring backup..."
            try {
                val metadata = backupManager.restoreEncryptedBackup(inputStream, passphrase)
                _backupOpState.value = "Restored ${metadata.messageCount} messages successfully"
                onResult(Result.success(metadata))
            } catch (e: Exception) {
                _backupOpState.value = "Restore failed: ${e.message}"
                onResult(Result.failure(e))
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearAllMessages(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                notificationRepo.clearHistory()
                app.bookmarkRepository.removeOrphanedBookmarks()
            } finally {
                _isBusy.value = false
                onComplete()
            }
        }
    }

    fun clearAllMedia(onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            var deleted = 0
            try {
                deleted = mediaRepo.clearAllMedia()
                app.bookmarkRepository.removeOrphanedBookmarks()
            } finally {
                _isBusy.value = false
                onComplete(deleted)
            }
        }
    }

    fun clearFullArchive(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                notificationRepo.clearHistory()
                mediaRepo.clearAllMedia()
                app.bookmarkRepository.removeOrphanedBookmarks()
            } finally {
                _isBusy.value = false
                onComplete()
            }
        }
    }
}
