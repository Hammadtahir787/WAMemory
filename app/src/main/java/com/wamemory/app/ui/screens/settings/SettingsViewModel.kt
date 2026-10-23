package com.wamemory.app.ui.screens.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.backup.BackupMetadata
import com.wamemory.app.data.local.dao.MediaStorageSummary
import com.wamemory.app.data.repository.AppSettings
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

    private val _backupOpState = MutableStateFlow<String?>(null)
    val backupOpState: StateFlow<String?> = _backupOpState.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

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

    fun clearAllMessages() {
        viewModelScope.launch {
            notificationRepo.clearHistory()
        }
    }

    fun clearAllMedia() {
        viewModelScope.launch {
            mediaRepo.clearAllMedia()
        }
    }

    fun clearFullArchive() {
        viewModelScope.launch {
            notificationRepo.clearHistory()
            mediaRepo.clearAllMedia()
        }
    }
}
