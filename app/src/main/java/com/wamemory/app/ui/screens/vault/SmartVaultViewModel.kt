package com.wamemory.app.ui.screens.vault

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.dao.SmartVaultStats
import com.wamemory.app.data.local.entity.ExtractedEntity
import com.wamemory.app.worker.AiIndexingWorker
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

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SmartVaultViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val smartVaultDao = app.database.smartVaultDao()
    private val notificationDao = app.database.notificationDao()

    private val _selectedTypeFilter = MutableStateFlow<String?>(null)
    val selectedTypeFilter: StateFlow<String?> = _selectedTypeFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val stats: StateFlow<SmartVaultStats> = smartVaultDao
        .observeSmartVaultStats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SmartVaultStats())

    private val debouncedQuery = _searchQuery
        .debounce { q -> if (q.isBlank()) 0L else 180L }
        .distinctUntilChanged()

    val pagedEntities: Flow<PagingData<ExtractedEntity>> = combine(
        _selectedTypeFilter,
        debouncedQuery
    ) { filter, query ->
        filter to query.trim()
    }.flatMapLatest { (filter, query) ->
        Pager(
            config = PagingConfig(
                pageSize = 30,
                prefetchDistance = 10,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                smartVaultDao.getVaultEntitiesPaged(
                    typeFilter = filter,
                    query = query
                )
            }
        ).flow
    }.cachedIn(viewModelScope)

    fun setTypeFilter(type: String?) {
        _selectedTypeFilter.value = type
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun deleteEntity(id: Long) {
        viewModelScope.launch {
            smartVaultDao.deleteById(id)
        }
    }

    fun triggerExtractionScan() {
        AiIndexingWorker.enqueueIncremental(
            context = app,
            delaySeconds = 0L,
            forceFull = true,
            requiresCharging = false
        )
    }

    suspend fun resolveSourceMessageNavigation(messageId: Long?, conversationId: String): Pair<String, String?>? {
        if (messageId != null) {
            val msg = notificationDao.getById(messageId)
            if (msg != null) {
                return msg.conversationTitle to msg.packageName
            }
        }
        if (conversationId.isNotBlank()) {
            val fallbackTitle = conversationId.substringAfter("::", conversationId).substringBefore(" [")
            return fallbackTitle.ifBlank { conversationId } to null
        }
        return null
    }
}
