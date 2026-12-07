package com.wamemory.app.data.repository

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val isBiometricEnabled: Boolean = false,
    val isAutoMediaScanEnabled: Boolean = false,
    val retentionDays: Int = 30, // 7, 30, 90, or 0 = Never
    val hasCompletedOnboarding: Boolean = false,
    val isWaNotificationCaptureEnabled: Boolean = true,
    val isWaBusinessCaptureEnabled: Boolean = true,
    val isInstagramCaptureEnabled: Boolean = true,
    val isCallLogCaptureEnabled: Boolean = true,
    val isAiMediaOcrEnabled: Boolean = true,
    val isAiSemanticSearchEnabled: Boolean = true,
    val isAiSmartVaultEnabled: Boolean = true,
    val isAiBackfillWhileChargingOnly: Boolean = false,
    val lastBackupTimestamp: Long = 0L,
    val lastAutoCleanupTimestamp: Long = 0L,
    val lastAutoCleanupDeletedCount: Int = 0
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
            retentionDays = prefs.getInt(KEY_RETENTION_DAYS, 30),
            hasCompletedOnboarding = prefs.getBoolean(KEY_ONBOARDING, false),
            isWaNotificationCaptureEnabled = prefs.getBoolean(KEY_WA_CAPTURE, true),
            isWaBusinessCaptureEnabled = prefs.getBoolean(KEY_WAB_CAPTURE, true),
            isInstagramCaptureEnabled = prefs.getBoolean(KEY_INSTAGRAM_CAPTURE, true),
            isCallLogCaptureEnabled = prefs.getBoolean(KEY_CALL_LOG_CAPTURE, true),
            isAiMediaOcrEnabled = prefs.getBoolean(KEY_AI_MEDIA_OCR, true),
            isAiSemanticSearchEnabled = prefs.getBoolean(KEY_AI_SEMANTIC_SEARCH, true),
            isAiSmartVaultEnabled = prefs.getBoolean(KEY_AI_SMART_VAULT, true),
            isAiBackfillWhileChargingOnly = prefs.getBoolean(KEY_AI_CHARGING_ONLY, false),
            lastBackupTimestamp = prefs.getLong(KEY_LAST_BACKUP, 0L),
            lastAutoCleanupTimestamp = prefs.getLong(KEY_LAST_AUTO_CLEANUP_TS, 0L),
            lastAutoCleanupDeletedCount = prefs.getInt(KEY_LAST_AUTO_CLEANUP_COUNT, 0)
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

    fun setCallLogCaptureEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CALL_LOG_CAPTURE, enabled).apply()
        _settings.value = _settings.value.copy(isCallLogCaptureEnabled = enabled)
    }

    fun setAiMediaOcrEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AI_MEDIA_OCR, enabled).apply()
        _settings.value = _settings.value.copy(isAiMediaOcrEnabled = enabled)
    }

    fun setAiSemanticSearchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AI_SEMANTIC_SEARCH, enabled).apply()
        _settings.value = _settings.value.copy(isAiSemanticSearchEnabled = enabled)
    }

    fun setAiSmartVaultEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AI_SMART_VAULT, enabled).apply()
        _settings.value = _settings.value.copy(isAiSmartVaultEnabled = enabled)
    }

    fun setAiBackfillWhileChargingOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AI_CHARGING_ONLY, enabled).apply()
        _settings.value = _settings.value.copy(isAiBackfillWhileChargingOnly = enabled)
        com.wamemory.app.worker.AiIndexingWorker.enqueuePeriodic(context, requiresCharging = enabled)
    }

    fun updateLastBackupTimestamp(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_BACKUP, timestamp).apply()
        _settings.value = _settings.value.copy(lastBackupTimestamp = timestamp)
    }

    fun recordAutoCleanupResult(timestamp: Long, deletedMessages: Int, deletedMedia: Int) {
        val total = deletedMessages + deletedMedia
        prefs.edit()
            .putLong(KEY_LAST_AUTO_CLEANUP_TS, timestamp)
            .putInt(KEY_LAST_AUTO_CLEANUP_COUNT, total)
            .apply()
        _settings.value = _settings.value.copy(
            lastAutoCleanupTimestamp = timestamp,
            lastAutoCleanupDeletedCount = total
        )
    }

    fun getStartupMaintenanceVersion(): Int =
        prefs.getInt(KEY_STARTUP_MAINTENANCE_VERSION, 0)

    fun setStartupMaintenanceVersion(version: Int) {
        prefs.edit().putInt(KEY_STARTUP_MAINTENANCE_VERSION, version).apply()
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

    private fun isValidInstagramHandleCandidate(raw: String?): Boolean {
        val trimmed = raw?.trim()?.removePrefix("(")?.removeSuffix(")")?.trim().orEmpty()
        if (trimmed.length !in 2..40) return false
        if (trimmed.contains(" ") || trimmed.contains(":")) return false
        if (trimmed.equals("Instagram", ignoreCase = true) ||
            trimmed.equals("Instagram Direct", ignoreCase = true) ||
            trimmed.equals("WhatsApp", ignoreCase = true) ||
            trimmed.equals("You", ignoreCase = true) ||
            trimmed.equals("Me", ignoreCase = true) ||
            trimmed.equals("Unknown", ignoreCase = true)
        ) return false
        if (Regex("^\\d+$").matches(trimmed)) return false
        return true
    }

    fun getKnownInstagramHandles(): Set<String> =
        prefs.getStringSet(KEY_KNOWN_IG_SELF_HANDLES, emptySet())?.toSet().orEmpty()

    fun recordInstagramHandles(handles: Collection<String>) {
        val validNew = handles.mapNotNull { candidate ->
            candidate.trim().removePrefix("(").removeSuffix(")").trim().takeIf { isValidInstagramHandleCandidate(it) }
        }
        if (validNew.isEmpty()) return
        val current = getKnownInstagramHandles().toMutableSet()
        val lowerExisting = current.mapTo(HashSet()) { it.lowercase() }
        var added = false
        for (h in validNew) {
            if (lowerExisting.add(h.lowercase())) {
                current.add(h)
                added = true
            }
        }
        if (added) {
            prefs.edit().putStringSet(KEY_KNOWN_IG_SELF_HANDLES, current).apply()
        }
    }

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
        private const val KEY_CALL_LOG_CAPTURE = "key_call_log_capture"
        private const val KEY_AI_MEDIA_OCR = "key_ai_media_ocr"
        private const val KEY_AI_SEMANTIC_SEARCH = "key_ai_semantic_search"
        private const val KEY_AI_SMART_VAULT = "key_ai_smart_vault"
        private const val KEY_AI_CHARGING_ONLY = "key_ai_charging_only"
        private const val KEY_LAST_BACKUP = "key_last_backup"
        private const val KEY_LAST_AUTO_CLEANUP_TS = "key_last_auto_cleanup_ts"
        private const val KEY_LAST_AUTO_CLEANUP_COUNT = "key_last_auto_cleanup_count"
        private const val KEY_PINNED_CONVERSATIONS = "key_pinned_conversations"
        private const val KEY_STARTUP_MAINTENANCE_VERSION = "key_startup_maintenance_version"
        private const val KEY_KNOWN_IG_SELF_HANDLES = "key_known_ig_self_handles"
    }
}
