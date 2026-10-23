package com.wamemory.app.data.repository

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val isBiometricEnabled: Boolean = false,
    val isAutoMediaScanEnabled: Boolean = false,
    val retentionDays: Int = 0, // 0 = Keep forever
    val hasCompletedOnboarding: Boolean = false,
    val isWaNotificationCaptureEnabled: Boolean = true,
    val isWaBusinessCaptureEnabled: Boolean = true,
    val isInstagramCaptureEnabled: Boolean = true,
    val lastBackupTimestamp: Long = 0L
)

class SettingsRepository(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("wamemory_settings_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _pinnedConversationKeys = MutableStateFlow(loadPinnedConversationKeys())
    val pinnedConversationKeys: StateFlow<Set<String>> = _pinnedConversationKeys.asStateFlow()

    private fun loadSettings(): AppSettings {
        return AppSettings(
            isBiometricEnabled = prefs.getBoolean(KEY_BIOMETRIC, false),
            isAutoMediaScanEnabled = prefs.getBoolean(KEY_AUTO_MEDIA_SCAN, false),
            retentionDays = prefs.getInt(KEY_RETENTION_DAYS, 0),
            hasCompletedOnboarding = prefs.getBoolean(KEY_ONBOARDING, false),
            isWaNotificationCaptureEnabled = prefs.getBoolean(KEY_WA_CAPTURE, true),
            isWaBusinessCaptureEnabled = prefs.getBoolean(KEY_WAB_CAPTURE, true),
            isInstagramCaptureEnabled = prefs.getBoolean(KEY_INSTAGRAM_CAPTURE, true),
            lastBackupTimestamp = prefs.getLong(KEY_LAST_BACKUP, 0L)
        )
    }

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
        _settings.value = _settings.value.copy(isBiometricEnabled = enabled)
    }

    fun setAutoMediaScanEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_MEDIA_SCAN, enabled).apply()
        _settings.value = _settings.value.copy(isAutoMediaScanEnabled = enabled)
        com.wamemory.app.worker.MediaArchiveWorker.updateSchedule(context, enabled)
    }

    fun setRetentionDays(days: Int) {
        prefs.edit().putInt(KEY_RETENTION_DAYS, days).apply()
        _settings.value = _settings.value.copy(retentionDays = days)
    }

    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING, completed).apply()
        _settings.value = _settings.value.copy(hasCompletedOnboarding = completed)
    }

    fun setWaCaptureEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WA_CAPTURE, enabled).apply()
        _settings.value = _settings.value.copy(isWaNotificationCaptureEnabled = enabled)
    }

    fun setWaBusinessCaptureEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAB_CAPTURE, enabled).apply()
        _settings.value = _settings.value.copy(isWaBusinessCaptureEnabled = enabled)
    }

    fun setInstagramCaptureEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_INSTAGRAM_CAPTURE, enabled).apply()
        _settings.value = _settings.value.copy(isInstagramCaptureEnabled = enabled)
    }

    fun updateLastBackupTimestamp(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_BACKUP, timestamp).apply()
        _settings.value = _settings.value.copy(lastBackupTimestamp = timestamp)
    }

    fun setConversationPinned(packageName: String, conversationTitle: String, pinned: Boolean) {
        val key = conversationKey(packageName, conversationTitle)
        val updated = _pinnedConversationKeys.value.toMutableSet().apply {
            if (pinned) add(key) else remove(key)
        }.toSet()
        prefs.edit().putStringSet(KEY_PINNED_CONVERSATIONS, updated).apply()
        _pinnedConversationKeys.value = updated
    }

    fun isConversationPinned(packageName: String, conversationTitle: String): Boolean =
        conversationKey(packageName, conversationTitle) in _pinnedConversationKeys.value

    private fun loadPinnedConversationKeys(): Set<String> =
        prefs.getStringSet(KEY_PINNED_CONVERSATIONS, emptySet())?.toSet().orEmpty()

    private fun conversationKey(packageName: String, conversationTitle: String): String =
        "$packageName\u0000$conversationTitle"

    companion object {
        private const val KEY_BIOMETRIC = "key_biometric"
        private const val KEY_AUTO_MEDIA_SCAN = "key_auto_media_scan"
        private const val KEY_RETENTION_DAYS = "key_retention_days"
        private const val KEY_ONBOARDING = "key_onboarding"
        private const val KEY_WA_CAPTURE = "key_wa_capture"
        private const val KEY_WAB_CAPTURE = "key_wab_capture"
        private const val KEY_INSTAGRAM_CAPTURE = "key_instagram_capture"
        private const val KEY_LAST_BACKUP = "key_last_backup"
        private const val KEY_PINNED_CONVERSATIONS = "key_pinned_conversations"
    }
}
