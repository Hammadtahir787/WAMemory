package com.wamemory.app.ui.screens.media

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.ai.PerceptualHashAnalyzer
import com.wamemory.app.data.local.dao.AiMediaStats
import com.wamemory.app.data.local.dao.MediaStorageSummary
import com.wamemory.app.data.local.dao.VaultStorageBreakdown
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import com.wamemory.app.data.local.entity.BookmarkEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MediaSortOrder(val displayName: String) {
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    SIZE_DESC("Largest first"),
    NAME_ASC("Name (A-Z)")
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MediaViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WAMemoryApplication
    private val mediaRepo = app.mediaRepository
    private val bookmarkRepo = app.bookmarkRepository

    private val _selectedTab = MutableStateFlow("ALL")
    val selectedTab: StateFlow<String> = _selectedTab.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOrder = MutableStateFlow(MediaSortOrder.NEWEST)
    val sortOrder: StateFlow<MediaSortOrder> = _sortOrder.asStateFlow()

    val storageSummary: StateFlow<MediaStorageSummary?> = mediaRepo.storageSummary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val vaultStorageBreakdown: StateFlow<VaultStorageBreakdown> = mediaRepo.vaultStorageBreakdown
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultStorageBreakdown())

    val aiMediaStats: StateFlow<AiMediaStats> = mediaRepo.aiMediaStats
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AiMediaStats())

    val folderSubscriptions: StateFlow<List<FolderSubscriptionEntity>> = mediaRepo.folderSubscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarkedMediaIds: StateFlow<Set<Long>> = bookmarkRepo
        .bookmarkedIds(BookmarkEntity.TYPE_MEDIA)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val debouncedMediaSearchQuery: Flow<String> = _searchQuery
        .debounce { query -> if (query.isBlank()) 0L else 180L }
        .distinctUntilChanged()

    val pagedMedia: Flow<PagingData<MediaFileEntity>> = combine(
        _selectedTab,
        debouncedMediaSearchQuery,
        _sortOrder
    ) { tab, query, sort ->
        Triple(if (tab == "ALL") null else tab, query, sort.name)
    }.flatMapLatest { (mediaType, query, sortOrderName) ->
        mediaRepo.getMediaPaged(
            mediaType = mediaType,
            query = query,
            sortOrder = sortOrderName
        )
    }.cachedIn(viewModelScope)

    val mediaList: StateFlow<List<MediaFileEntity>> = combine(
        mediaRepo.allMedia,
        _selectedTab,
        _searchQuery,
        _sortOrder
    ) { allMedia, tab, query, sort ->
        var list = if (tab == "ALL") {
            allMedia
        } else {
            allMedia.filter { it.mediaType.equals(tab, ignoreCase = true) }
        }

        if (query.isNotBlank()) {
            val q = query.trim()
            list = list.filter {
                it.fileName.contains(q, ignoreCase = true) ||
                (it.relativePath?.contains(q, ignoreCase = true) == true)
            }
        }

        when (sort) {
            MediaSortOrder.NEWEST -> list.sortedByDescending { it.dateAddedMillis }
            MediaSortOrder.OLDEST -> list.sortedBy { it.dateAddedMillis }
            MediaSortOrder.SIZE_DESC -> list.sortedByDescending { it.fileSizeBytes }
            MediaSortOrder.NAME_ASC -> list.sortedBy { it.fileName.lowercase() }
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _selectedMedia = MutableStateFlow<MediaFileEntity?>(null)
    val selectedMedia: StateFlow<MediaFileEntity?> = _selectedMedia.asStateFlow()

    private val _activeAudioPlaying = MutableStateFlow<MediaFileEntity?>(null)
    val activeAudioPlaying: StateFlow<MediaFileEntity?> = _activeAudioPlaying.asStateFlow()

    private val _selectedMediaForDetails = MutableStateFlow<MediaFileEntity?>(null)
    val selectedMediaForDetails: StateFlow<MediaFileEntity?> = _selectedMediaForDetails.asStateFlow()

    fun selectTab(tab: String) {
        _selectedTab.value = tab
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSortOrder(order: MediaSortOrder) {
        _sortOrder.value = order
    }

    suspend fun getMediaById(id: Long): MediaFileEntity? {
        return mediaRepo.getMediaById(id)
    }

    suspend fun findMediaByPath(path: String): MediaFileEntity? {
        return mediaRepo.findMediaByPath(path)
    }

    fun selectMedia(media: MediaFileEntity?) {
        _selectedMedia.value = media
    }

    fun setActiveAudio(media: MediaFileEntity?) {
        _activeAudioPlaying.value = media
    }

    fun showMediaDetails(media: MediaFileEntity?) {
        _selectedMediaForDetails.value = media
    }

    fun addFolderSubscription(treeUri: Uri, displayName: String, folderType: String = "CUSTOM") {
        viewModelScope.launch {
            mediaRepo.addFolderSubscription(treeUri, displayName, folderType)
            scanNow()
        }
    }

    fun removeFolder(id: Long) {
        viewModelScope.launch {
            mediaRepo.removeFolderSubscription(id)
        }
    }

    private val _scanFeedbackMessage = MutableStateFlow<String?>(null)
    val scanFeedbackMessage: StateFlow<String?> = _scanFeedbackMessage.asStateFlow()

    fun dismissFeedback() {
        _scanFeedbackMessage.value = null
    }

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
                    count > 0 -> "Archived $count new file(s) ($imgCount photos, $vidCount videos). Total photos in vault: $totalImgs"
                    diag?.hasVideoOnlyFolderSubscription == true -> "Scan finished: Subscription is scoped to 'WhatsApp Video'. Connect 'WhatsApp Images' to archive photos."
                    else -> "Scan complete: All files up to date (Photos: $totalImgs)"
                }
                if (app.settingsRepository.settings.value.isAiMediaOcrEnabled) {
                    com.wamemory.app.worker.AiIndexingWorker.enqueueIncremental(app, delaySeconds = 1L)
                }
            } catch (e: Exception) {
                _scanFeedbackMessage.value = "Scan encountered an issue: ${e.message}"
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun deleteMedia(id: Long) {
        viewModelScope.launch {
            bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MEDIA, id, false)
            mediaRepo.deleteMedia(id)
            if (_selectedMediaForDetails.value?.id == id) {
                _selectedMediaForDetails.value = null
            }
            if (_activeAudioPlaying.value?.id == id) {
                _activeAudioPlaying.value = null
            }
        }
    }

    fun setMediaBookmarked(mediaId: Long, bookmarked: Boolean) {
        viewModelScope.launch {
            bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MEDIA, mediaId, bookmarked)
        }
    }

    fun toggleMediaProtected(mediaId: Long, protect: Boolean, onDone: (MediaFileEntity?) -> Unit = {}) {
        viewModelScope.launch {
            val updated = app.vaultManager.toggleMediaProtected(mediaId, protect)
            if (updated != null && _selectedMediaForDetails.value?.id == mediaId) {
                _selectedMediaForDetails.value = updated
            }
            onDone(updated)
        }
    }

    private val _selectedMediaIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedMediaIds: StateFlow<Set<Long>> = _selectedMediaIds.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    fun enterSelectionMode(initialSelectedId: Long? = null) {
        _isSelectionMode.value = true
        _selectedMediaIds.value = if (initialSelectedId != null) setOf(initialSelectedId) else emptySet()
    }

    fun exitSelectionMode() {
        _isSelectionMode.value = false
        _selectedMediaIds.value = emptySet()
    }

    fun toggleMediaSelection(id: Long) {
        val current = _selectedMediaIds.value.toMutableSet()
        if (id in current) {
            current.remove(id)
            if (current.isEmpty()) {
                _isSelectionMode.value = false
            }
        } else {
            current.add(id)
        }
        _selectedMediaIds.value = current
    }

    fun selectAllMedia(allIds: List<Long>) {
        _selectedMediaIds.value = allIds.toSet()
        _isSelectionMode.value = true
    }

    fun deselectAllMedia() {
        _selectedMediaIds.value = emptySet()
    }

    fun deleteSelectedMedia() {
        val idsToDelete = _selectedMediaIds.value.toList()
        if (idsToDelete.isEmpty()) return
        viewModelScope.launch {
            idsToDelete.forEach { id ->
                bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MEDIA, id, false)
            }
            mediaRepo.deleteMediaBatch(idsToDelete)
            exitSelectionMode()
        }
    }

    suspend fun findPlayableVideo(timestamp: Long, conversationTitle: String? = null): String? {
        return mediaRepo.findPlayableVideoForNotification(timestamp, conversationTitle)
    }

    data class MediaCleanupData(
        val duplicateGroups: List<List<MediaFileEntity>> = emptyList(),
        val blurryImages: List<MediaFileEntity> = emptyList()
    )

    private val _cleanupData = MutableStateFlow(MediaCleanupData())
    val cleanupData: StateFlow<MediaCleanupData> = _cleanupData.asStateFlow()

    private val _isLoadingCleanup = MutableStateFlow(false)
    val isLoadingCleanup: StateFlow<Boolean> = _isLoadingCleanup.asStateFlow()

    fun loadCleanupCandidates() {
        viewModelScope.launch(Dispatchers.IO) {
            _isLoadingCleanup.value = true
            try {
                val mediaDao = app.database.mediaDao()
                val hashed = mediaDao.getAllImageHashes()
                val dupGroups = PerceptualHashAnalyzer.groupNearDuplicates(
                    items = hashed,
                    hashSelector = { it.perceptualHash },
                    maxHamming = PerceptualHashAnalyzer.DEFAULT_DUPLICATE_HAMMING_THRESHOLD
                )
                val blurry = mediaDao.getBlurryImages(PerceptualHashAnalyzer.DEFAULT_BLUR_THRESHOLD)
                _cleanupData.value = MediaCleanupData(
                    duplicateGroups = dupGroups,
                    blurryImages = blurry
                )
            } finally {
                _isLoadingCleanup.value = false
            }
        }
    }

    fun deleteCleanupBatch(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            ids.forEach { id ->
                bookmarkRepo.setBookmarked(BookmarkEntity.TYPE_MEDIA, id, false)
            }
            mediaRepo.deleteMediaBatch(ids)
            loadCleanupCandidates()
        }
    }
}
