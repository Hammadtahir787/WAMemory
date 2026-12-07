package com.wamemory.app.ui.screens.search

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.ai.LocalRagResult
import com.wamemory.app.data.local.entity.NotificationMessageEntity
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SearchViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val notificationRepo = app.notificationRepository

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _selectedPackage = MutableStateFlow<String?>(null)
    val selectedPackage: StateFlow<String?> = _selectedPackage.asStateFlow()

    private val _senderName = MutableStateFlow<String?>(null)
    val senderName: StateFlow<String?> = _senderName.asStateFlow()

    private val _dateRangePreset = MutableStateFlow("ALL") // "ALL", "TODAY", "WEEK", "MONTH"
    val dateRangePreset: StateFlow<String> = _dateRangePreset.asStateFlow()

    private val _isDeletedOnly = MutableStateFlow<Boolean?>(null)
    val isDeletedOnly: StateFlow<Boolean?> = _isDeletedOnly.asStateFlow()

    private val _isEditedOnly = MutableStateFlow<Boolean?>(null)
    val isEditedOnly: StateFlow<Boolean?> = _isEditedOnly.asStateFlow()

    private val _isSemanticMode = MutableStateFlow(false)
    val isSemanticMode: StateFlow<Boolean> = _isSemanticMode.asStateFlow()

    private val _isSemanticSearching = MutableStateFlow(false)
    val isSemanticSearching: StateFlow<Boolean> = _isSemanticSearching.asStateFlow()

    private val _semanticRagResult = MutableStateFlow<LocalRagResult?>(null)
    val semanticRagResult: StateFlow<LocalRagResult?> = _semanticRagResult.asStateFlow()

    private val debouncedQuery: Flow<String> = _query
        .debounce { q -> if (q.isBlank()) 0L else 180L }
        .distinctUntilChanged()

    init {
        viewModelScope.launch {
            combine(debouncedQuery, _isSemanticMode) { q, semantic -> q to semantic }
                .collect { (q, semantic) ->
                    if (!semantic || q.trim().length < 2) {
                        _semanticRagResult.value = null
                        _isSemanticSearching.value = false
                        return@collect
                    }
                    _isSemanticSearching.value = true
                    try {
                        _semanticRagResult.value = app.localRagEngine.searchAndAnswer(q)
                    } catch (_: Exception) {
                        _semanticRagResult.value = null
                    } finally {
                        _isSemanticSearching.value = false
                    }
                }
        }
    }

    private val searchParamsFlow = combine(
        combine(debouncedQuery, _selectedPackage, _senderName) { q, pkg, sender ->
            Triple(q, pkg, sender)
        },
        combine(_dateRangePreset, _isDeletedOnly, _isEditedOnly) { datePreset, isDel, isEd ->
            Triple(datePreset, isDel, isEd)
        }
    ) { (q, pkg, sender), (datePreset, isDel, isEd) ->
        val (startTime, endTime) = calculateDateRange(datePreset)
        SearchParams(q, pkg, sender, startTime, endTime, isDel, isEd)
    }

    val pagedSearchResults: Flow<PagingData<NotificationMessageEntity>> = searchParamsFlow
        .flatMapLatest { params ->
            notificationRepo.searchPaged(
                query = params.query,
                packageName = params.pkg,
                senderName = params.sender,
                startTime = params.start,
                endTime = params.end,
                isDeleted = params.isDeleted,
                isEdited = params.isEdited
            )
        }
        .cachedIn(viewModelScope)

    val searchResults: StateFlow<List<NotificationMessageEntity>> = searchParamsFlow
        .flatMapLatest { params ->
            notificationRepo.search(
                query = params.query,
                packageName = params.pkg,
                senderName = params.sender,
                startTime = params.start,
                endTime = params.end,
                isDeleted = params.isDeleted,
                isEdited = params.isEdited
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setQuery(text: String) {
        _query.value = text
    }

    fun setPackageFilter(pkg: String?) {
        _selectedPackage.value = pkg
    }

    fun setSenderFilter(sender: String?) {
        _senderName.value = sender
    }

    fun setDateRangePreset(preset: String) {
        _dateRangePreset.value = preset
    }

    fun setDeletedOnly(deleted: Boolean?) {
        _isDeletedOnly.value = deleted
    }

    fun setEditedOnly(edited: Boolean?) {
        _isEditedOnly.value = edited
    }

    fun setSemanticMode(enabled: Boolean) {
        _isSemanticMode.value = enabled
        if (enabled) {
            com.wamemory.app.worker.AiIndexingWorker.enqueueIncremental(app, delaySeconds = 0L)
        }
    }

    private fun calculateDateRange(preset: String): Pair<Long?, Long?> {
        val now = System.currentTimeMillis()
        val calendar = Calendar.getInstance()
        return when (preset) {
            "TODAY" -> {
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                Pair(calendar.timeInMillis, now)
            }
            "WEEK" -> {
                Pair(now - 7 * 24 * 60 * 60 * 1000L, now)
            }
            "MONTH" -> {
                Pair(now - 30L * 24 * 60 * 60 * 1000L, now)
            }
            else -> Pair(null, null)
        }
    }

    private data class SearchParams(
        val query: String,
        val pkg: String?,
        val sender: String?,
        val start: Long?,
        val end: Long?,
        val isDeleted: Boolean?,
        val isEdited: Boolean?
    )
}
