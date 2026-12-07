package com.wamemory.app.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import android.os.Environment
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.wamemory.app.data.local.dao.AiMediaStats
import com.wamemory.app.data.local.dao.FolderSubscriptionDao
import com.wamemory.app.data.local.dao.IndexedMediaSignature
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.MediaStorageSummary
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.dao.VaultStorageBreakdown
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.service.NotificationParser
import com.wamemory.app.util.AppLog
import com.wamemory.app.util.MediaHelper
import com.wamemory.app.util.NotificationMediaExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Result of a manual or scheduled media sync operation.
 */
data class SyncResult(
    val success: Boolean,
    val newFilesArchived: Int,
    val totalFiles: Int,
    val totalSizeBytes: Long,
    val imageCount: Int,
    val videoCount: Int,
    val audioCount: Int,
    val docCount: Int,
    val message: String
)

/**
 * Detailed diagnostics for media scanning and archiving operations, tracking image pipeline stages.
 */
data class MediaScanDiagnostics(
    var imagesDiscovered: Int = 0,
    var imagesSuccessfullyRead: Int = 0,
    var imagesSuccessfullyArchived: Int = 0,
    var imageDatabaseInsertions: Int = 0,
    var imagesReturnedByQuery: Int = 0,
    var imagesSkippedAlreadyArchived: Int = 0,
    var imagesSkippedDuplicateChecksum: Int = 0,
    var imagesSkippedNotSupported: Int = 0,
    var imagesFailedRead: Int = 0,
    var imagesFailedOther: Int = 0,
    val failureReasons: MutableList<String> = mutableListOf(),

    var videosDiscovered: Int = 0,
    var videosArchived: Int = 0,
    var audioDiscovered: Int = 0,
    var audioArchived: Int = 0,
    var docsDiscovered: Int = 0,
    var docsArchived: Int = 0,
    var totalDiscovered: Int = 0,
    var totalArchived: Int = 0,
    var hasVideoOnlyFolderSubscription: Boolean = false
) {
    fun summary(): String {
        return buildString {
            appendLine("=== WAMemory Media Scan Diagnostics ===")
            appendLine("Images Discovered: $imagesDiscovered")
            appendLine("Images Successfully Read: $imagesSuccessfullyRead")
            appendLine("Images Successfully Archived: $imagesSuccessfullyArchived")
            appendLine("Image Database Insertions: $imageDatabaseInsertions")
            appendLine("Images Returned by Photos Query: $imagesReturnedByQuery")
            appendLine("Images Skipped (Already Archived): $imagesSkippedAlreadyArchived")
            appendLine("Images Skipped (Duplicate Checksum): $imagesSkippedDuplicateChecksum")
            appendLine("Images Skipped (Not Supported): $imagesSkippedNotSupported")
            appendLine("Images Failed (Read Error): $imagesFailedRead")
            appendLine("Images Failed (Other): $imagesFailedOther")
            if (failureReasons.isNotEmpty()) {
                appendLine("Failure Reasons (sample ${failureReasons.size}):")
                failureReasons.take(8).forEach { appendLine("  - $it") }
            }
            appendLine("Videos Discovered: $videosDiscovered, Archived: $videosArchived")
            appendLine("Audio Discovered: $audioDiscovered, Archived: $audioArchived")
            appendLine("Total Files Discovered: $totalDiscovered, Total Newly Archived: $totalArchived")
            if (hasVideoOnlyFolderSubscription) {
                appendLine("NOTE: A folder subscription is scoped exclusively to 'WhatsApp Video'. Images require 'WhatsApp Images' or 'WhatsApp Media' folder access.")
            }
            appendLine("========================================")
        }
    }
}

open class MediaRepository(
    private val context: Context,
    private val mediaDao: MediaDao,
    private val folderDao: FolderSubscriptionDao,
    private val notificationDao: NotificationDao? = null
) {

    private val scanMutex = Mutex()
    private val mediaStatePrefs by lazy {
        context.getSharedPreferences("wamemory_media_state", Context.MODE_PRIVATE)
    }

    private fun getClearedAtWatermark(): Long =
        try { mediaStatePrefs.getLong(KEY_CLEARED_AT_MILLIS, 0L) } catch (_: Throwable) { 0L }

    internal fun shouldSkipForClearedWatermark(lastModifiedMillis: Long): Boolean {
        val clearedAt = getClearedAtWatermark()
        return clearedAt > 0L && lastModifiedMillis in 1L..clearedAt
    }

    private fun setClearedAtWatermark(timestampMillis: Long) {
        try { mediaStatePrefs.edit().putLong(KEY_CLEARED_AT_MILLIS, timestampMillis).apply() } catch (_: Throwable) {}
    }

    val allMedia: Flow<List<MediaFileEntity>> = mediaDao.getAllMedia().flowOn(Dispatchers.IO)
    val storageSummary: Flow<MediaStorageSummary> = mediaDao.getStorageSummary().flowOn(Dispatchers.IO)
    val vaultStorageBreakdown: Flow<VaultStorageBreakdown> = mediaDao.observeVaultStorageBreakdown().flowOn(Dispatchers.IO)
    val aiMediaStats: Flow<AiMediaStats> = mediaDao.observeAiMediaStats().flowOn(Dispatchers.IO)
    val folderSubscriptions: Flow<List<FolderSubscriptionEntity>> = folderDao.getAllFolders().flowOn(Dispatchers.IO)

    private val _lastDiagnostics = MutableStateFlow<MediaScanDiagnostics?>(null)
    val lastDiagnostics: StateFlow<MediaScanDiagnostics?> = _lastDiagnostics.asStateFlow()

    fun getMediaPaged(
        mediaType: String?,
        query: String,
        sortOrder: String
    ): Flow<PagingData<MediaFileEntity>> {
        return Pager(
            config = PagingConfig(
                pageSize = 30,
                initialLoadSize = 45,
                prefetchDistance = 12,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                val cleanQuery = query.trim()
                if (mediaType == "VAULT") {
                    mediaDao.getProtectedMediaPaged(cleanQuery)
                } else if (mediaType != null && mediaType.startsWith("AI_")) {
                    mediaDao.getMediaByAiFilterPagedNewest(mediaType, cleanQuery)
                } else if (cleanQuery.isEmpty() && sortOrder == "NEWEST") {
                    if (mediaType == null) {
                        mediaDao.getAllMediaPagedNewest()
                    } else {
                        mediaDao.getMediaByTypePagedNewest(mediaType)
                    }
                } else {
                    when (sortOrder) {
                        "OLDEST" -> mediaDao.getMediaPagedOldest(mediaType, cleanQuery)
                        "SIZE_DESC" -> mediaDao.getMediaPagedSizeDesc(mediaType, cleanQuery)
                        "NAME_ASC" -> mediaDao.getMediaPagedNameAsc(mediaType, cleanQuery)
                        else -> mediaDao.getMediaPagedNewest(mediaType, cleanQuery)
                    }
                }
            }
        ).flow.flowOn(Dispatchers.IO)
    }

    fun getMediaByType(type: String): Flow<List<MediaFileEntity>> {
        return mediaDao.getMediaByType(type).flowOn(Dispatchers.IO)
    }

    fun searchMedia(query: String, mediaType: String?): Flow<List<MediaFileEntity>> {
        return mediaDao.searchMedia(query.trim(), mediaType).flowOn(Dispatchers.IO)
    }

    suspend fun getMediaById(id: Long): MediaFileEntity? = withContext(Dispatchers.IO) {
        mediaDao.getById(id)
    }

    suspend fun findMediaByPath(path: String): MediaFileEntity? = withContext(Dispatchers.IO) {
        mediaDao.findByPath(path)
    }

    fun getMediaByConversation(conversation: String, mediaType: String? = null): Flow<List<MediaFileEntity>> {
        return mediaDao.getMediaByConversation(conversation, mediaType).flowOn(Dispatchers.IO)
    }

    class IndexedCache(signatures: List<IndexedMediaSignature>) {
        val byUri = HashMap<String, IndexedMediaSignature>(signatures.size)
        val byMeta = HashMap<String, IndexedMediaSignature>(signatures.size)

        init {
            for (sig in signatures) {
                byUri[sig.uriString] = sig
                if (sig.fileSizeBytes > 0L && sig.dateAddedMillis > 0L && sig.fileName.isNotBlank()) {
                    byMeta["${sig.fileName}|${sig.fileSizeBytes}|${sig.dateAddedMillis}"] = sig
                }
            }
        }

        fun findUnchanged(uriString: String, fileName: String, fileSize: Long, lastModified: Long): IndexedMediaSignature? {
            val byU = byUri[uriString]
            if (byU != null && byU.isArchivedToPrivate && !byU.privateStoragePath.isNullOrBlank()) {
                val timeUnchanged = lastModified <= 0L || byU.dateAddedMillis == lastModified
                val sizeUnchanged = fileSize <= 0L || byU.fileSizeBytes == fileSize
                if (timeUnchanged && sizeUnchanged) return byU
            }
            if (fileSize > 0L && lastModified > 0L && fileName.isNotBlank()) {
                val byM = byMeta["$fileName|$fileSize|$lastModified"]
                if (byM != null && byM.isArchivedToPrivate && !byM.privateStoragePath.isNullOrBlank()) {
                    return byM
                }
            }
            return null
        }

        fun record(entity: MediaFileEntity) {
            val sig = IndexedMediaSignature(
                uriString = entity.uriString,
                dateAddedMillis = entity.dateAddedMillis,
                fileSizeBytes = entity.fileSizeBytes,
                isArchivedToPrivate = entity.isArchivedToPrivate,
                privateStoragePath = entity.privateStoragePath,
                fileName = entity.fileName
            )
            byUri[sig.uriString] = sig
            if (sig.fileSizeBytes > 0L && sig.dateAddedMillis > 0L && sig.fileName.isNotBlank()) {
                byMeta["${sig.fileName}|${sig.fileSizeBytes}|${sig.dateAddedMillis}"] = sig
            }
        }
    }

    suspend fun addFolderSubscription(treeUri: Uri, displayName: String, folderType: String = "CUSTOM"): Long {
        // User explicitly attached/reactivated a folder: reset clear watermark so its files can be archived
        setClearedAtWatermark(0L)
        val existing = folderDao.findByUri(treeUri.toString())
        if (existing != null) {
            if (!existing.isAutoScanEnabled) {
                folderDao.update(existing.copy(isAutoScanEnabled = true))
            }
            return existing.id
        }

        // Detect if the user granted a specific subfolder (e.g. WhatsApp Images vs WhatsApp Video)
        val lower = displayName.lowercase()
        val detectedType = when {
            lower.contains("image") -> "WHATSAPP_IMAGES"
            lower.contains("video") -> "WHATSAPP_VIDEOS"
            lower.contains("voice") || lower.contains("audio") -> "WHATSAPP_AUDIO"
            lower.contains("media") -> "WHATSAPP_MAIN"
            else -> folderType
        }

        val entity = FolderSubscriptionEntity(
            treeUriString = treeUri.toString(),
            displayName = displayName,
            folderType = detectedType,
            isAutoScanEnabled = true
        )
        val id = folderDao.insert(entity)

        // Automatically ensure auto-scan is active in settings and WorkManager is running
        try {
            (context.applicationContext as? com.wamemory.app.WAMemoryApplication)?.settingsRepository?.setAutoMediaScanEnabled(true)
        } catch (_: Exception) {}

        return id
    }

    suspend fun removeFolderSubscription(id: Long) {
        folderDao.deleteById(id)
    }

    fun hasPersistedPermission(treeUri: Uri): Boolean {
        return try {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isReadPermission
            }
        } catch (e: Exception) {
            false
        }
    }

    data class ScanFolderResult(
        val totalDiscovered: Int,
        val newlyArchived: Int
    )

    suspend fun scanAndArchiveFolders(
        targetMediaType: String? = null,
        urgentRecentOnlyMillis: Long = 0L
    ): Int = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            val activeFolders = folderDao.getAutoScanFolders()
            val diagnostics = MediaScanDiagnostics()
            val indexedCache = IndexedCache(mediaDao.getAllIndexedSignatures())
            var totalNewMediaArchived = 0

            // Check if user has only WhatsApp Video folder subscriptions
            var hasVideoFolder = false
            var hasImagesOrMediaFolder = false
            for (f in activeFolders) {
                val dName = f.displayName.lowercase()
                val uriStr = f.treeUriString.lowercase()
                if (dName.contains("image") || uriStr.contains("image") || dName.contains("media") || uriStr.contains("media")) {
                    hasImagesOrMediaFolder = true
                }
                if (dName.contains("video") || uriStr.contains("video")) {
                    hasVideoFolder = true
                }
            }
            if (hasVideoFolder && !hasImagesOrMediaFolder) {
                diagnostics.hasVideoOnlyFolderSubscription = true
                Log.w(TAG, "DIAGNOSTIC: Active subscriptions are scoped to 'WhatsApp Video'. Images require 'WhatsApp Images' access.")
            }

            for (folder in activeFolders) {
                val treeUri = Uri.parse(folder.treeUriString)

                // Verify persisted read permission
                if (!hasPersistedPermission(treeUri)) {
                    Log.w(TAG, "Folder subscription ${folder.id} ($treeUri) has no persisted read permission; skipping")
                    diagnostics.failureReasons.add("Subscription ${folder.displayName}: missing persisted read permission")
                    continue
                }

                val result = scanDirectory(
                    treeUri = treeUri,
                    dirUri = treeUri,
                    relativePath = "",
                    diagnostics = diagnostics,
                    targetMediaType = targetMediaType,
                    indexedCache = indexedCache,
                    urgentRecentOnlyMillis = urgentRecentOnlyMillis
                )
                if (urgentRecentOnlyMillis <= 0L) {
                    folderDao.updateScanResult(folder.id, System.currentTimeMillis(), result.totalDiscovered)
                }
                totalNewMediaArchived += result.newlyArchived
                Log.d(TAG, "Folder ${folder.id} (${folder.displayName}) scanned: discovered=${result.totalDiscovered}, newlyArchived=${result.newlyArchived}")
            }

            // Also scan standard WhatsApp media directories on device if accessible (including Voice Notes weekly subfolders)
            val stdDirs = getStandardWhatsAppMediaDirs()
            for (dir in stdDirs) {
                val res = scanStandardDirectory(dir, "", diagnostics, targetMediaType, indexedCache, urgentRecentOnlyMillis)
                totalNewMediaArchived += res.newlyArchived
            }

            // Always attempt a fast re-link pass so newly captured notifications or just-archived files connect promptly
            relinkUnlinkedMediaNotificationsInternal()

            // Query database to get actual photo count currently stored
            try {
                val currentPhotoCount = mediaDao.countByType(MediaFileEntity.TYPE_IMAGE)
                diagnostics.imagesReturnedByQuery = currentPhotoCount
            } catch (e: Exception) {
                Log.w(TAG, "Error querying photo count for diagnostics: ${e.message}")
            }

            diagnostics.totalArchived = totalNewMediaArchived
            diagnostics.totalDiscovered = diagnostics.imagesDiscovered + diagnostics.videosDiscovered + diagnostics.audioDiscovered + diagnostics.docsDiscovered
            _lastDiagnostics.value = diagnostics

            val diagSummary = diagnostics.summary()
            Log.i(TAG, diagSummary)
            AppLog.i(TAG, diagSummary)

            totalNewMediaArchived
        }
    }

    private fun shouldSkipDirectoryForTarget(
        dirName: String,
        targetMediaType: String?,
        urgentRecentOnlyMillis: Long = 0L
    ): Boolean {
        if (dirName.startsWith(".")) return true
        val lower = dirName.lowercase()
        if (urgentRecentOnlyMillis > 0L && lower == "sent") {
            return true
        }
        return when (targetMediaType) {
            MediaFileEntity.TYPE_VIDEO ->
                lower.contains("image") || lower.contains("photo") ||
                    lower.contains("audio") || lower.contains("voice") ||
                    lower.contains("sticker") || lower.contains("doc") ||
                    lower.contains("wallpaper") || lower.contains("gif")
            MediaFileEntity.TYPE_AUDIO ->
                lower.contains("image") || lower.contains("photo") ||
                    lower.contains("video") || lower.contains("sticker") ||
                    lower.contains("doc") || lower.contains("wallpaper") ||
                    lower.contains("gif")
            MediaFileEntity.TYPE_IMAGE ->
                lower.contains("video") || lower.contains("audio") ||
                    lower.contains("voice") || lower.contains("sticker") ||
                    lower.contains("doc") || lower.contains("wallpaper")
            else -> false
        }
    }

    private fun matchesTargetMediaType(fileName: String, mimeType: String?, targetMediaType: String?): Boolean {
        if (targetMediaType == null) return true
        val resolvedMime = MediaHelper.getMimeType(fileName, mimeType)
        return MediaHelper.determineMediaType(resolvedMime, fileName) == targetMediaType
    }

    /**
     * Traverses a SAF directory tree recursively (including Voice Notes weekly subfolders),
     * querying size + lastModified so unchanged files are skipped before opening streams or hashing.
     */
    private data class PendingSafFile(
        val docId: String,
        val resolvedName: String,
        val mime: String?,
        val lastModified: Long,
        val size: Long
    )

    private data class PendingSafDir(
        val docId: String,
        val resolvedName: String
    )

    private suspend fun scanDirectory(
        treeUri: Uri,
        dirUri: Uri,
        relativePath: String,
        diagnostics: MediaScanDiagnostics,
        targetMediaType: String? = null,
        indexedCache: IndexedCache? = null,
        urgentRecentOnlyMillis: Long = 0L
    ): ScanFolderResult {
        var totalDiscovered = 0
        var newlyArchived = 0

        var cursorQueriedSuccessfully = false
        val pendingFiles = mutableListOf<PendingSafFile>()
        val pendingDirs = mutableListOf<PendingSafDir>()

        try {
            val docId = if (DocumentsContract.isDocumentUri(context, dirUri)) {
                DocumentsContract.getDocumentId(dirUri)
            } else {
                DocumentsContract.getTreeDocumentId(treeUri)
            }

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE
            )

            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                cursorQueriedSuccessfully = true
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                while (cursor.moveToNext()) {
                    val childDocId = if (idIdx >= 0) cursor.getString(idIdx) else null ?: continue
                    val rawName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val childMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    val childMod = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                    val childSize = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else -1L

                    // Resolve clean file name, falling back to document ID if name query was null
                    val resolvedName = MediaHelper.cleanFileName(rawName).ifBlank {
                        val fallbackCandidate = childDocId.substringAfterLast('/').substringAfterLast("%2F")
                        MediaHelper.cleanFileName(fallbackCandidate)
                    }

                    if (DocumentsContract.Document.MIME_TYPE_DIR == childMime) {
                        if (!shouldSkipDirectoryForTarget(resolvedName, targetMediaType, urgentRecentOnlyMillis)) {
                            pendingDirs.add(PendingSafDir(childDocId, resolvedName))
                        }
                    } else {
                        if (!matchesTargetMediaType(resolvedName, childMime, targetMediaType)) {
                            continue
                        }
                        if (!MediaHelper.isSupportedMedia(resolvedName, childMime)) {
                            if (childMime?.startsWith("image/") == true ||
                                resolvedName.endsWith(".jpg", ignoreCase = true) ||
                                resolvedName.endsWith(".jpeg", ignoreCase = true) ||
                                resolvedName.endsWith(".png", ignoreCase = true) ||
                                resolvedName.endsWith(".webp", ignoreCase = true)
                            ) {
                                diagnostics.imagesSkippedNotSupported++
                            }
                            continue
                        }

                        totalDiscovered++
                        if (urgentRecentOnlyMillis > 0L && childMod in 1L until urgentRecentOnlyMillis) {
                            continue
                        }
                        pendingFiles.add(PendingSafFile(childDocId, resolvedName, childMime, childMod, childSize))
                    }
                }
            }

            if (cursorQueriedSuccessfully) {
                // Process newest files in the current directory FIRST before descending into subfolders (Private/Sent)
                pendingFiles.sortByDescending { it.lastModified }
                for (item in pendingFiles) {
                    val childFileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, item.docId)
                    val archived = processMediaFile(
                        uri = childFileUri,
                        rawFileName = item.resolvedName,
                        mimeTypeHint = item.mime,
                        lastModifiedMillis = item.lastModified,
                        relativePath = relativePath,
                        diagnostics = diagnostics,
                        fileSizeHint = item.size,
                        indexedCache = indexedCache
                    )
                    if (archived) {
                        newlyArchived++
                    }
                }

                for (subDir in pendingDirs) {
                    val subPath = if (relativePath.isEmpty()) subDir.resolvedName else "$relativePath/${subDir.resolvedName}"
                    val childDirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, subDir.docId)
                    val subResult = scanDirectory(
                        treeUri = treeUri,
                        dirUri = childDirUri,
                        relativePath = subPath,
                        diagnostics = diagnostics,
                        targetMediaType = targetMediaType,
                        indexedCache = indexedCache,
                        urgentRecentOnlyMillis = urgentRecentOnlyMillis
                    )
                    totalDiscovered += subResult.totalDiscovered
                    newlyArchived += subResult.newlyArchived
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cursor query on $relativePath failed: ${e.message}; using DocumentFile fallback")
            cursorQueriedSuccessfully = false
        }

        if (!cursorQueriedSuccessfully) {
            val dir = try {
                if (DocumentsContract.isDocumentUri(context, dirUri)) {
                    DocumentFile.fromSingleUri(context, dirUri)
                } else {
                    DocumentFile.fromTreeUri(context, dirUri)
                }
            } catch (e: Exception) {
                null
            }

            if (dir != null && dir.exists() && dir.canRead()) {
                val subResult = scanDirectoryRecursiveDocumentFile(treeUri, dir, relativePath, diagnostics, targetMediaType, indexedCache)
                totalDiscovered += subResult.totalDiscovered
                newlyArchived += subResult.newlyArchived
            }
        }

        return ScanFolderResult(totalDiscovered, newlyArchived)
    }

    private suspend fun scanDirectoryRecursiveDocumentFile(
        treeUri: Uri,
        dir: DocumentFile,
        relativePath: String,
        diagnostics: MediaScanDiagnostics,
        targetMediaType: String? = null,
        indexedCache: IndexedCache? = null
    ): ScanFolderResult {
        var totalDiscovered = 0
        var newlyArchived = 0

        val files = try {
            dir.listFiles()
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException listing files in directory ($relativePath): ${e.message}")
            diagnostics.failureReasons.add("SecurityException in $relativePath: ${e.message}")
            emptyArray()
        } catch (e: Exception) {
            Log.e(TAG, "Exception listing files in directory ($relativePath): ${e.message}")
            diagnostics.failureReasons.add("Exception in $relativePath: ${e.message}")
            emptyArray()
        }

        for (file in files) {
            val rawName = file.name
            val resolvedName = MediaHelper.cleanFileName(rawName).ifBlank {
                val fallbackCandidate = file.uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast("%2F")
                MediaHelper.cleanFileName(fallbackCandidate)
            }

            if (resolvedName.isBlank()) continue

            if (file.isDirectory) {
                if (shouldSkipDirectoryForTarget(resolvedName, targetMediaType)) {
                    continue
                }
                val subPath = if (relativePath.isEmpty()) resolvedName else "$relativePath/$resolvedName"
                val subResult = scanDirectoryRecursiveDocumentFile(treeUri, file, subPath, diagnostics, targetMediaType, indexedCache)
                totalDiscovered += subResult.totalDiscovered
                newlyArchived += subResult.newlyArchived
            } else {
                val mimeType = file.type
                if (!matchesTargetMediaType(resolvedName, mimeType, targetMediaType)) {
                    continue
                }
                if (!MediaHelper.isSupportedMedia(resolvedName, mimeType)) {
                    if (mimeType?.startsWith("image/") == true ||
                        resolvedName.endsWith(".jpg", ignoreCase = true) ||
                        resolvedName.endsWith(".jpeg", ignoreCase = true) ||
                        resolvedName.endsWith(".png", ignoreCase = true) ||
                        resolvedName.endsWith(".webp", ignoreCase = true)
                    ) {
                        diagnostics.imagesSkippedNotSupported++
                    }
                    continue
                }

                totalDiscovered++
                try {
                    val archived = processMediaFile(
                        uri = file.uri,
                        rawFileName = resolvedName,
                        mimeTypeHint = mimeType,
                        lastModifiedMillis = file.lastModified(),
                        relativePath = relativePath,
                        diagnostics = diagnostics,
                        fileSizeHint = file.length(),
                        indexedCache = indexedCache
                    )
                    if (archived) {
                        newlyArchived++
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Exception processing media file $resolvedName: ${e.message}")
                    diagnostics.failureReasons.add("Failed processing $resolvedName: ${e.message}")
                }
            }
        }
        return ScanFolderResult(totalDiscovered, newlyArchived)
    }

    /**
     * Backward-compatible overload for callers passing DocumentFile.
     */
    suspend fun processMediaFile(docFile: DocumentFile, relativePath: String): Boolean {
        return processMediaFile(
            uri = docFile.uri,
            rawFileName = docFile.name,
            mimeTypeHint = docFile.type,
            lastModifiedMillis = docFile.lastModified(),
            relativePath = relativePath,
            diagnostics = null,
            fileSizeHint = docFile.length()
        )
    }

    /**
     * Primary media ingestion function. Tracks (uri, lastModified, fileSize) to skip unchanged files
     * before reading streams or computing SHA-256, then archives new/modified files atomically.
     */
    suspend fun processMediaFile(
        uri: Uri,
        rawFileName: String?,
        mimeTypeHint: String?,
        lastModifiedMillis: Long,
        relativePath: String,
        diagnostics: MediaScanDiagnostics? = null,
        fileSizeHint: Long = -1L,
        indexedCache: IndexedCache? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (shouldSkipForClearedWatermark(lastModifiedMillis)) {
            return@withContext false
        }
        val cleanName = MediaHelper.cleanFileName(rawFileName)
        val mimeType = MediaHelper.getMimeType(cleanName, mimeTypeHint)
        val mediaType = MediaHelper.determineMediaType(mimeType, cleanName)

        // Ensure file name has appropriate extension based on resolved mimeType if missing
        val finalFileName = if (!cleanName.contains('.')) {
            when {
                mimeType.startsWith("image/png") -> "$cleanName.png"
                mimeType.startsWith("image/webp") -> "$cleanName.webp"
                mimeType.startsWith("image/gif") -> "$cleanName.gif"
                mimeType.startsWith("image/") -> "$cleanName.jpg"
                mimeType.startsWith("video/") -> "$cleanName.mp4"
                mimeType.startsWith("audio/") -> "$cleanName.opus"
                else -> cleanName
            }
        } else {
            cleanName
        }

        // Track discovery by media type
        when (mediaType) {
            MediaFileEntity.TYPE_IMAGE -> diagnostics?.imagesDiscovered?.let { diagnostics.imagesDiscovered++ }
            MediaFileEntity.TYPE_VIDEO -> diagnostics?.videosDiscovered?.let { diagnostics.videosDiscovered++ }
            MediaFileEntity.TYPE_AUDIO -> diagnostics?.audioDiscovered?.let { diagnostics.audioDiscovered++ }
            else -> diagnostics?.docsDiscovered?.let { diagnostics.docsDiscovered++ }
        }

        // 1. Zero-rehash fast skip: check in-memory signature cache (uri + lastModified + fileSize) and metadata
        val uriStr = uri.toString()
        val cachedMatch = indexedCache?.findUnchanged(uriStr, finalFileName, fileSizeHint, lastModifiedMillis)
        if (cachedMatch != null && !cachedMatch.privateStoragePath.isNullOrBlank()) {
            val privateFile = File(cachedMatch.privateStoragePath)
            if (privateFile.exists() && privateFile.length() > 0L) {
                if (mediaType == MediaFileEntity.TYPE_IMAGE) {
                    diagnostics?.imagesSkippedAlreadyArchived?.let { diagnostics.imagesSkippedAlreadyArchived++ }
                }
                return@withContext false
            }
        }

        // 1b. DB fallback fast path: check URI or (fileName + fileSize + lastModified) before reading stream/SHA-256
        val existingByUri = mediaDao.findByUri(uriStr)
        if (existingByUri != null && existingByUri.isArchivedToPrivate && !existingByUri.privateStoragePath.isNullOrBlank()) {
            val timeUnchanged = lastModifiedMillis <= 0L || existingByUri.dateAddedMillis == lastModifiedMillis
            val sizeUnchanged = fileSizeHint <= 0L || existingByUri.fileSizeBytes == fileSizeHint
            val privateFile = File(existingByUri.privateStoragePath)
            if (timeUnchanged && sizeUnchanged && privateFile.exists() && privateFile.length() > 0L) {
                if (mediaType == MediaFileEntity.TYPE_IMAGE) {
                    diagnostics?.imagesSkippedAlreadyArchived?.let { diagnostics.imagesSkippedAlreadyArchived++ }
                }
                indexedCache?.record(existingByUri)
                return@withContext false
            }
        }

        if (fileSizeHint > 0L && lastModifiedMillis > 0L) {
            val existingByMeta = mediaDao.findByMetadata(finalFileName, fileSizeHint, lastModifiedMillis)
            if (existingByMeta != null && existingByMeta.isArchivedToPrivate && !existingByMeta.privateStoragePath.isNullOrBlank()) {
                val privateFile = File(existingByMeta.privateStoragePath)
                if (privateFile.exists() && privateFile.length() > 0L) {
                    if (mediaType == MediaFileEntity.TYPE_IMAGE) {
                        diagnostics?.imagesSkippedAlreadyArchived?.let { diagnostics.imagesSkippedAlreadyArchived++ }
                    }
                    indexedCache?.record(existingByMeta)
                    return@withContext false
                }
            }
        }

        // 2. Stream copy to private storage atomically while computing SHA-256
        val copyResult = copyToPrivateStorageWithChecksum(uri, finalFileName, mediaType)
        if (copyResult == null) {
            Log.e(TAG, "Failed to copy media file from SAF URI into private archive: $finalFileName ($uri)")
            if (mediaType == MediaFileEntity.TYPE_IMAGE) {
                diagnostics?.imagesFailedRead?.let { diagnostics.imagesFailedRead++ }
                diagnostics?.failureReasons?.add("Failed to read stream for image: $finalFileName")
            }
            return@withContext false
        }

        val (finalPath, checksum, actualSize) = copyResult

        if (mediaType == MediaFileEntity.TYPE_IMAGE) {
            diagnostics?.imagesSuccessfullyRead?.let { diagnostics.imagesSuccessfullyRead++ }
        }

        // 3. Deduplication check by SHA-256
        val existingByChecksum = mediaDao.findByChecksum(checksum)
        if (existingByChecksum != null) {
            // Content duplicate: clean up redundant copied file if different
            if (existingByChecksum.privateStoragePath != finalPath) {
                val duplicateFile = File(finalPath)
                if (duplicateFile.exists()) {
                    duplicateFile.delete()
                }
            }
            if (mediaType == MediaFileEntity.TYPE_IMAGE) {
                diagnostics?.imagesSkippedDuplicateChecksum?.let { diagnostics.imagesSkippedDuplicateChecksum++ }
            }
            val pathToLink = existingByChecksum.privateStoragePath ?: finalPath
            linkMediaToNotification(
                filePath = pathToLink,
                mediaType = mediaType,
                dateAdded = if (lastModifiedMillis > 0) lastModifiedMillis else System.currentTimeMillis(),
                conversationTitle = existingByChecksum.associatedConversation,
                relativePath = relativePath.ifBlank { existingByChecksum.relativePath }
            )
            Log.d(TAG, "Skipped duplicate media item: checksum matches existing record ($finalFileName)")
            return@withContext false
        }

        // 4. Record successful copy in database
        val dateAdded = if (lastModifiedMillis > 0) lastModifiedMillis else System.currentTimeMillis()
        val entity = MediaFileEntity(
            uriString = uri.toString(),
            fileName = finalFileName,
            relativePath = relativePath,
            mimeType = mimeType,
            fileSizeBytes = actualSize,
            dateAddedMillis = dateAdded,
            mediaType = mediaType,
            isArchivedToPrivate = true,
            privateStoragePath = finalPath,
            checksumSha256 = checksum
        )

        val insertedId = mediaDao.insert(entity)
        if (insertedId <= 0) {
            Log.w(TAG, "Media insert returned $insertedId for $finalFileName (possible IGNORE conflict)")
            if (mediaType == MediaFileEntity.TYPE_IMAGE) {
                diagnostics?.imagesFailedOther?.let { diagnostics.imagesFailedOther++ }
                diagnostics?.failureReasons?.add("Database insert returned $insertedId for $finalFileName")
            }
            return@withContext false
        }
        indexedCache?.record(entity.copy(id = insertedId))

        if (mediaType == MediaFileEntity.TYPE_IMAGE) {
            diagnostics?.imageDatabaseInsertions?.let { diagnostics.imageDatabaseInsertions++ }
            diagnostics?.imagesSuccessfullyArchived?.let { diagnostics.imagesSuccessfullyArchived++ }
        } else if (mediaType == MediaFileEntity.TYPE_VIDEO) {
            diagnostics?.videosArchived?.let { diagnostics.videosArchived++ }
        } else if (mediaType == MediaFileEntity.TYPE_AUDIO) {
            diagnostics?.audioArchived?.let { diagnostics.audioArchived++ }
        } else {
            diagnostics?.docsArchived?.let { diagnostics.docsArchived++ }
        }

        Log.d(TAG, "Archived media file: ID=$insertedId, type=$mediaType, size=$actualSize bytes, name=$finalFileName")
        linkMediaToNotification(
            filePath = finalPath,
            mediaType = mediaType,
            dateAdded = dateAdded,
            conversationTitle = null,
            relativePath = relativePath
        )
        true
    }

    data class CopyResult(
        val absolutePath: String,
        val checksumSha256: String,
        val sizeBytes: Long
    )

    private fun copyToPrivateStorageWithChecksum(uri: Uri, fileName: String, mediaType: String): CopyResult? {
        val sanitized = MediaHelper.sanitizeFileName(fileName)
        val mediaDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "archived_media/$mediaType")
        if (!mediaDir.exists()) {
            mediaDir.mkdirs()
        }

        val tempFile = File(mediaDir, "temp_${System.currentTimeMillis()}_$sanitized")
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var bytesWritten = 0L

            val inputStream = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                File(uri.path!!).inputStream()
            } else {
                context.contentResolver.openInputStream(uri)
            } ?: return null
            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        digest.update(buffer, 0, bytesRead)
                        bytesWritten += bytesRead
                    }
                    output.flush()
                }
            }

            if (bytesWritten == 0L || !tempFile.exists()) {
                if (tempFile.exists()) tempFile.delete()
                return null
            }

            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            val finalFile = File(mediaDir, "${System.currentTimeMillis()}_$sanitized")
            val renamed = tempFile.renameTo(finalFile)
            if (!renamed) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            CopyResult(
                absolutePath = finalFile.absolutePath,
                checksumSha256 = checksum,
                sizeBytes = finalFile.length()
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error copying stream to private storage: ${e.message}")
            if (tempFile.exists()) {
                tempFile.delete()
            }
            null
        }
    }

    fun isSupportedMedia(fileName: String?, mimeType: String? = null): Boolean {
        return MediaHelper.isSupportedMedia(fileName, mimeType)
    }

    suspend fun deleteMedia(id: Long) = withContext(Dispatchers.IO) {
        val item = mediaDao.getById(id)
        if (item != null && !item.isProtected) {
            item.privateStoragePath?.let { path ->
                if (!VaultManager.isInsideVaultPath(context, path)) {
                    val file = File(path)
                    if (file.exists()) file.delete()
                }
            }
            mediaDao.deleteById(id)
        }
    }

    suspend fun deleteMediaBatch(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        ids.forEach { id ->
            val item = mediaDao.getById(id)
            if (item != null && !item.isProtected) {
                item.privateStoragePath?.let { path ->
                    if (!VaultManager.isInsideVaultPath(context, path)) {
                        val file = File(path)
                        if (file.exists()) file.delete()
                    }
                }
                mediaDao.deleteById(id)
            }
        }
    }

    suspend fun clearAllMedia(): Int = withContext(Dispatchers.IO) {
        try {
            androidx.work.WorkManager.getInstance(context)
                .cancelUniqueWork(com.wamemory.app.worker.MediaArchiveWorker.WORK_NAME_NOTIFICATION)
        } catch (_: Throwable) {}

        val clearTimestamp = System.currentTimeMillis()
        setClearedAtWatermark(clearTimestamp)

        scanMutex.withLock {
            // Re-stamp inside lock so no concurrent scan ends after watermark timestamp
            setClearedAtWatermark(System.currentTimeMillis())

            val trackedPaths = try {
                mediaDao.getAllMediaList()
                    .filter { !it.isProtected }
                    .mapNotNull { it.privateStoragePath }
            } catch (_: Throwable) {
                emptyList()
            }

            val privateMediaDirs = listOfNotNull(
                File(context.getExternalFilesDir(null) ?: context.filesDir, "archived_media"),
                File(context.filesDir, "archived_media"),
                File(context.getExternalFilesDir(null) ?: context.filesDir, "notification_thumbnails"),
                File(context.filesDir, "notification_thumbnails")
            ).distinct()

            for (dir in privateMediaDirs) {
                if (dir.exists() && !VaultManager.isInsideVault(context, dir)) {
                    dir.listFiles()?.forEach { child ->
                        if (!VaultManager.isInsideVault(context, child)) {
                            try { child.deleteRecursively() } catch (_: Throwable) {}
                        }
                    }
                }
            }

            for (path in trackedPaths) {
                if (path.isNotBlank() && !VaultManager.isInsideVaultPath(context, path)) {
                    val f = File(path)
                    if (f.exists() && !VaultManager.isInsideVault(context, f)) {
                        try { f.delete() } catch (_: Throwable) {}
                    }
                }
            }

            try {
                notificationDao?.clearAllMediaThumbnailLinks()
            } catch (_: Throwable) {}

            mediaDao.deleteUnprotectedMedia()
        }
    }

    suspend fun getAllForBackup(): List<MediaFileEntity> = withContext(Dispatchers.IO) {
        mediaDao.getAllForBackup()
    }

    suspend fun calculateChecksum(file: File): String? = withContext(Dispatchers.IO) {
        calculateChecksumSync(file)
    }

    private fun calculateChecksumSync(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(8192)
                var bytesRead: Int
                while (input.read(buf).also { bytesRead = it } != -1) {
                    digest.update(buf, 0, bytesRead)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed calculating checksum for ${file.name}: ${e.message}")
            null
        }
    }

    suspend fun registerLocalMediaFile(
        filePath: String,
        conversationTitle: String? = null,
        mediaTypeHint: String? = null,
        timestamp: Long = System.currentTimeMillis()
    ): MediaFileEntity? = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists() || file.length() <= 0L) {
            return@withContext null
        }

        val nameLower = file.name.lowercase()
        if (nameLower.endsWith("_icon.webp") || nameLower.endsWith("_large_icon_big.webp")) {
            return@withContext null
        }

        // Check by path/URI BEFORE calculating SHA-256 so unchanged files aren't re-hashed!
        val existingByPath = mediaDao.findByPath(file.absolutePath)
        if (existingByPath != null) {
            if (conversationTitle != null && existingByPath.associatedConversation.isNullOrBlank()) {
                val updated = existingByPath.copy(associatedConversation = conversationTitle)
                mediaDao.update(updated)
                return@withContext updated
            }
            return@withContext existingByPath
        }

        val mimeType = MediaHelper.getMimeType(file.name)
        val isVideoExt = nameLower.endsWith(".mp4") || nameLower.endsWith(".mkv") || nameLower.endsWith(".3gp") || nameLower.endsWith(".webm") || nameLower.endsWith(".mov") || nameLower.endsWith(".avi")
        val isAudioExt = nameLower.endsWith(".opus") || nameLower.endsWith(".ogg") || nameLower.endsWith(".m4a") || nameLower.endsWith(".mp3") || nameLower.endsWith(".wav") || nameLower.endsWith(".aac") || nameLower.endsWith(".amr") || nameLower.endsWith(".flac")
        val isDocExt = nameLower.endsWith(".pdf") || nameLower.endsWith(".doc") || nameLower.endsWith(".docx") || nameLower.endsWith(".txt")
        val isImageExt = nameLower.endsWith(".jpg") || nameLower.endsWith(".jpeg") || nameLower.endsWith(".webp") || nameLower.endsWith(".png") || nameLower.endsWith(".gif") || nameLower.endsWith(".bmp")

        val resolvedMediaType = when {
            isVideoExt || mimeType.startsWith("video/") -> MediaFileEntity.TYPE_VIDEO
            isAudioExt || mimeType.startsWith("audio/") -> MediaFileEntity.TYPE_AUDIO
            isDocExt || mimeType.startsWith("application/") -> MediaFileEntity.TYPE_DOCUMENT
            isImageExt || mimeType.startsWith("image/") -> MediaFileEntity.TYPE_IMAGE
            mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VIDEO && !isImageExt -> MediaFileEntity.TYPE_VIDEO
            mediaTypeHint in listOf(NotificationMessageEntity.MEDIA_HINT_AUDIO, NotificationMessageEntity.MEDIA_HINT_VOICE) && !isImageExt -> MediaFileEntity.TYPE_AUDIO
            else -> MediaFileEntity.TYPE_IMAGE
        }

        val checksum = calculateChecksumSync(file) ?: return@withContext null

        val existing = mediaDao.findByChecksum(checksum)
        if (existing != null) {
            if (conversationTitle != null && existing.associatedConversation.isNullOrBlank()) {
                val updated = existing.copy(associatedConversation = conversationTitle)
                mediaDao.update(updated)
                return@withContext updated
            }
            return@withContext existing
        }

        val entity = MediaFileEntity(
            uriString = Uri.fromFile(file).toString(),
            fileName = file.name,
            relativePath = file.parentFile?.name ?: "notification_thumbnails",
            mimeType = mimeType,
            fileSizeBytes = file.length(),
            dateAddedMillis = if (timestamp > 0) timestamp else file.lastModified(),
            mediaType = resolvedMediaType,
            isArchivedToPrivate = true,
            privateStoragePath = file.absolutePath,
            checksumSha256 = checksum,
            associatedConversation = conversationTitle
        )

        val id = mediaDao.insert(entity)
        if (id > 0) entity.copy(id = id) else null
    }

    /**
     * Resolves an actual playable .mp4 video file associated with a notification event.
     * Searches database archived media files as well as standard WhatsApp device directories.
     */
    suspend fun hasActiveFolderSubscriptions(): Boolean = withContext(Dispatchers.IO) {
        val folders = folderDao.getAutoScanFolders()
        folders.any { hasPersistedPermission(Uri.parse(it.treeUriString)) }
    }

    suspend fun getActiveSubscriptionUris(): List<Uri> = withContext(Dispatchers.IO) {
        folderDao.getAutoScanFolders()
            .map { Uri.parse(it.treeUriString) }
            .filter { hasPersistedPermission(it) }
    }

    /**
     * Resolves an actual playable .mp4 video file associated with a notification event.
     * Searches database archived media files as well as active SAF folders and standard directories.
     */
    suspend fun findPlayableVideoForNotification(
        timestamp: Long,
        conversationTitle: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val isVideoFile = { name: String ->
            val l = name.lowercase()
            l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".3gp") ||
                    l.endsWith(".mov") || l.endsWith(".webm") || l.endsWith(".avi")
        }

        val checkDbForVideo: suspend () -> String? = {
            val target = if (timestamp > 0L) timestamp else System.currentTimeMillis()
            // Try +/- 5 minutes window if timestamp was provided (reasonable window for auto-download)
            val fromDb = if (timestamp > 0L) {
                mediaDao.findClosestMedia(
                    mediaType = MediaFileEntity.TYPE_VIDEO,
                    targetTime = timestamp,
                    minTime = timestamp - 300_000L,
                    maxTime = timestamp + 300_000L
                )
            } else null

            if (fromDb != null) {
                val path = fromDb.privateStoragePath
                if (!path.isNullOrBlank() && File(path).let { it.exists() && it.length() > 0L && isVideoFile(it.name) }) {
                    path
                } else if (fromDb.uriString.isNotBlank() && isVideoFile(fromDb.uriString)) {
                    fromDb.uriString
                } else null
            } else null
        }

        // Step 1: Check media_files in DB
        val initialMatch = checkDbForVideo()
        if (initialMatch != null) return@withContext initialMatch

        // Step 2: If active SAF folders exist, trigger a fast video-only scan to catch recently downloaded files
        val activeFolders = folderDao.getAutoScanFolders()
        if (activeFolders.isNotEmpty()) {
            try {
                scanAndArchiveFolders(targetMediaType = MediaFileEntity.TYPE_VIDEO)
            } catch (e: Exception) {
                Log.w(TAG, "Quick scan in findPlayableVideoForNotification failed: ${e.message}")
            }
            val matchAfterScan = checkDbForVideo()
            if (matchAfterScan != null) return@withContext matchAfterScan
        }

        // Step 3: Scan standard device WhatsApp video directories
        val stdDirs = getStandardWhatsAppMediaDirs()
        for (baseDir in stdDirs) {
            val videoDirs = listOf(
                File(baseDir, "WhatsApp Video"),
                File(baseDir, "WhatsApp Video/Private"),
                File(baseDir, "WhatsApp Video/Sent"),
                File(baseDir, "WhatsApp Business Video"),
                File(baseDir, "WhatsApp Business Video/Private"),
                File(baseDir, "WhatsApp Business Video/Sent")
            )
            for (vDir in videoDirs) {
                if (vDir.exists() && vDir.canRead()) {
                    val candidateFiles = vDir.listFiles() ?: continue
                    val matching = candidateFiles
                        .filter { it.isFile && it.length() > 0L && isVideoFile(it.name) }
                        .let { list ->
                            if (timestamp > 0L) {
                                list.minByOrNull { kotlin.math.abs(it.lastModified() - timestamp) }
                            } else {
                                list.maxByOrNull { it.lastModified() }
                            }
                        }

                    if (matching != null) {
                        if (timestamp <= 0L || kotlin.math.abs(matching.lastModified() - timestamp) <= 7_200_000L) {
                            return@withContext matching.absolutePath
                        }
                    }
                }
            }
        }

        null
    }

    suspend fun hasAccessibleMediaSources(): Boolean {
        return hasActiveFolderSubscriptions() || getStandardWhatsAppMediaDirs().isNotEmpty()
    }

    open fun getStandardWhatsAppMediaDirs(): List<File> {
        val extStorage = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            File(extStorage, "Android/media/com.whatsapp/WhatsApp/Media"),
            File(extStorage, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
            File(extStorage, "WhatsApp/Media")
        )
        return candidates.filter { it.exists() && it.canRead() }
    }

    internal fun selectUrgentStandardFiles(
        children: Array<File>?,
        targetMediaType: String?,
        urgentRecentOnlyMillis: Long
    ): Pair<List<File>, List<File>> {
        if (children == null) return emptyList<File>() to emptyList()
        val childFiles = children
            .filter { file ->
                file.isFile &&
                    !file.name.startsWith(".") &&
                    MediaHelper.isSupportedMedia(file.name, MediaHelper.getMimeType(file.name)) &&
                    matchesTargetMediaType(file.name, MediaHelper.getMimeType(file.name), targetMediaType) &&
                    !(urgentRecentOnlyMillis > 0L && file.lastModified() in 1L until urgentRecentOnlyMillis)
            }
            .sortedByDescending { it.lastModified() }

        val childDirs = children.filter {
            it.isDirectory && !shouldSkipDirectoryForTarget(it.name, targetMediaType, urgentRecentOnlyMillis)
        }
        return childFiles to childDirs
    }

    private suspend fun scanStandardDirectory(
        dir: File,
        relativePath: String,
        diagnostics: MediaScanDiagnostics,
        targetMediaType: String? = null,
        indexedCache: IndexedCache? = null,
        urgentRecentOnlyMillis: Long = 0L
    ): ScanFolderResult {
        var totalDiscovered = 0
        var newlyArchived = 0

        val (childFiles, childDirs) = selectUrgentStandardFiles(
            children = dir.listFiles(),
            targetMediaType = targetMediaType,
            urgentRecentOnlyMillis = urgentRecentOnlyMillis
        )

        for (file in childFiles) {
            val mimeType = MediaHelper.getMimeType(file.name)
            totalDiscovered++
            val archived = processMediaFile(
                uri = Uri.fromFile(file),
                rawFileName = file.name,
                mimeTypeHint = mimeType,
                lastModifiedMillis = file.lastModified(),
                relativePath = relativePath,
                diagnostics = diagnostics,
                fileSizeHint = file.length(),
                indexedCache = indexedCache
            )
            if (archived) {
                newlyArchived++
            }
        }

        for (subDir in childDirs) {
            val subPath = if (relativePath.isEmpty()) subDir.name else "$relativePath/${subDir.name}"
            val subResult = scanStandardDirectory(subDir, subPath, diagnostics, targetMediaType, indexedCache, urgentRecentOnlyMillis)
            totalDiscovered += subResult.totalDiscovered
            newlyArchived += subResult.newlyArchived
        }
        return ScanFolderResult(totalDiscovered, newlyArchived)
    }

    internal fun isMediaCandidateValidForMessage(
        candidate: MediaFileEntity,
        messageTitle: String,
        messageTimestamp: Long,
        isSelfSender: Boolean = false
    ): Boolean {
        val path = candidate.privateStoragePath ?: return false
        if (path.contains("notification_thumbnails", ignoreCase = true) ||
            candidate.relativePath.contains("notification_thumbnails", ignoreCase = true)
        ) {
            return false
        }
        if (!isSelfSender && candidate.relativePath.contains("Sent", ignoreCase = true)) {
            return false
        }
        if (!candidate.associatedConversation.isNullOrBlank() &&
            !candidate.associatedConversation.equals(messageTitle, ignoreCase = true)
        ) {
            return false
        }
        if (candidate.associatedConversation.isNullOrBlank()) {
            val delta = kotlin.math.abs(candidate.dateAddedMillis - messageTimestamp)
            if (delta > STRICT_LINK_WINDOW_MS) return false
        }
        return true
    }

    private suspend fun linkMediaToNotification(
        filePath: String,
        mediaType: String,
        dateAdded: Long,
        conversationTitle: String? = null,
        relativePath: String = ""
    ) {
        val notifDao = notificationDao ?: return
        try {
            if (filePath.contains("notification_thumbnails", ignoreCase = true) ||
                relativePath.contains("Sent", ignoreCase = true)
            ) {
                return
            }
            // Never bind the exact same physical media file to multiple distinct messages
            if (notifDao.countMessagesWithThumbnail(filePath) > 0) {
                return
            }
            val minTime = dateAdded - STRICT_LINK_WINDOW_MS
            val maxTime = dateAdded + STRICT_LINK_WINDOW_MS
            if (conversationTitle.isNullOrBlank()) {
                val distinctConvs = notifDao.countDistinctUnlinkedConversations(mediaType, minTime, maxTime)
                if (distinctConvs > 1) {
                    Log.d(TAG, "Skipping ambiguous media link ($distinctConvs concurrent chats around $dateAdded)")
                    return
                }
            }
            val matchingMsg = notifDao.findMatchingMediaNotification(
                mediaType = mediaType,
                mediaTime = dateAdded,
                minTime = minTime,
                maxTime = maxTime,
                conversationTitle = conversationTitle
            )
            if (matchingMsg != null) {
                val updatedHint = if (matchingMsg.mediaTypeHint == null || matchingMsg.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE) {
                    when (mediaType) {
                        MediaFileEntity.TYPE_IMAGE -> NotificationMessageEntity.MEDIA_HINT_PHOTO
                        MediaFileEntity.TYPE_VIDEO -> NotificationMessageEntity.MEDIA_HINT_VIDEO
                        MediaFileEntity.TYPE_AUDIO -> NotificationMessageEntity.MEDIA_HINT_AUDIO
                        else -> matchingMsg.mediaTypeHint
                    }
                } else matchingMsg.mediaTypeHint
                val keepViewOnce = NotificationParser.isExplicitViewOnceMarker(matchingMsg.messageText)
                notifDao.update(
                    matchingMsg.copy(
                        thumbnailPath = filePath,
                        mediaTypeHint = updatedHint,
                        isViewOnce = if (keepViewOnce) matchingMsg.isViewOnce else false
                    )
                )
                Log.i(TAG, "DIAGNOSTIC: Successfully linked $mediaType ($filePath) to notification message ID=${matchingMsg.id}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed linking media to notification: ${e.message}")
        }
    }

    suspend fun relinkUnlinkedMediaNotifications(): Int = withContext(Dispatchers.IO) {
        relinkUnlinkedMediaNotificationsInternal()
    }

    private suspend fun relinkUnlinkedMediaNotificationsInternal(): Int {
        val notifDao = notificationDao ?: return 0
        var linkedCount = 0
        try {
            val claimedPaths = notifDao.getAllLinkedThumbnailPaths().toMutableSet()
            val unlinked = notifDao.getUnlinkedMediaNotifications(limit = 150)
            for (msg in unlinked) {
                if (NotificationParser.isExplicitViewOnceMarker(msg.messageText)) {
                    continue
                }
                val targetMediaType = when (msg.mediaTypeHint) {
                    NotificationMessageEntity.MEDIA_HINT_PHOTO -> MediaFileEntity.TYPE_IMAGE
                    NotificationMessageEntity.MEDIA_HINT_VIDEO -> MediaFileEntity.TYPE_VIDEO
                    NotificationMessageEntity.MEDIA_HINT_VOICE,
                    NotificationMessageEntity.MEDIA_HINT_AUDIO -> MediaFileEntity.TYPE_AUDIO
                    else -> continue
                }
                val isSelf = msg.senderName.equals("You", ignoreCase = true) ||
                    msg.senderName.equals("Me", ignoreCase = true)
                val candidates = mediaDao.findClosestMediaCandidates(
                    mediaType = targetMediaType,
                    targetTime = msg.timestamp,
                    minTime = msg.timestamp - STRICT_LINK_WINDOW_MS,
                    maxTime = msg.timestamp + STRICT_LINK_WINDOW_MS
                )
                val chosen = candidates.firstOrNull { candidate ->
                    val path = candidate.privateStoragePath
                    !path.isNullOrBlank() &&
                        path !in claimedPaths &&
                        isMediaCandidateValidForMessage(candidate, msg.conversationTitle, msg.timestamp, isSelf) &&
                        File(path).let { it.exists() && it.length() > 0L }
                } ?: continue

                if (chosen.associatedConversation.isNullOrBlank()) {
                    val distinctConvs = notifDao.countDistinctUnlinkedConversations(
                        mediaType = targetMediaType,
                        minTime = chosen.dateAddedMillis - STRICT_LINK_WINDOW_MS,
                        maxTime = chosen.dateAddedMillis + STRICT_LINK_WINDOW_MS
                    )
                    if (distinctConvs > 1) continue
                }

                val path = chosen.privateStoragePath ?: continue
                claimedPaths.add(path)
                val keepViewOnce = NotificationParser.isExplicitViewOnceMarker(msg.messageText)
                notifDao.update(
                    msg.copy(
                        thumbnailPath = path,
                        isViewOnce = if (keepViewOnce) msg.isViewOnce else false
                    )
                )
                linkedCount++
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error relinking unlinked media notifications: ${e.message}")
        }
        return linkedCount
    }

    /**
     * Audits existing message -> thumbnailPath links and clears any cross-chat, outgoing Sent/,
     * stale timestamp (>25s), or duplicate-shared thumbnail links caused by earlier loose relinking.
     */
    suspend fun repairCrossChatMediaLinks(): Int = withContext(Dispatchers.IO) {
        val notifDao = notificationDao ?: return@withContext 0
        try {
            val withThumbs = notifDao.getMessagesWithThumbnails()
            if (withThumbs.isEmpty()) return@withContext 0

            val mediaByPath = mediaDao.getAllMediaList()
                .mapNotNull { m -> m.privateStoragePath?.let { it to m } }
                .toMap()

            val idsToClear = LinkedHashSet<Long>()
            val validByPath = HashMap<String, MutableList<NotificationMessageEntity>>()

            for (msg in withThumbs) {
                val path = msg.thumbnailPath ?: continue
                val isVoiceOrAudioMsg = msg.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_VOICE ||
                    msg.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_AUDIO
                if (NotificationMediaExtractor.isAvatarOrDpPath(path) ||
                    (isVoiceOrAudioMsg && NotificationMediaExtractor.isNonAudioImagePath(path))
                ) {
                    idsToClear.add(msg.id)
                    mediaByPath[path]?.let { mediaDao.deleteById(it.id) }
                    if (NotificationMediaExtractor.isAvatarOrDpPath(path) || path.contains("notification_thumbnails", ignoreCase = true)) {
                        try { File(path).delete() } catch (_: Exception) {}
                    }
                    continue
                }
                val isSelf = msg.senderName.equals("You", ignoreCase = true) ||
                    msg.senderName.equals("Me", ignoreCase = true)
                val media = mediaByPath[path]

                var mismatch = false
                if (media != null) {
                    if (!isSelf && media.relativePath.contains("Sent", ignoreCase = true)) {
                        mismatch = true
                    } else if (!media.associatedConversation.isNullOrBlank() &&
                        !media.associatedConversation.equals(msg.conversationTitle, ignoreCase = true)
                    ) {
                        mismatch = true
                    } else if (media.associatedConversation.isNullOrBlank() &&
                        kotlin.math.abs(media.dateAddedMillis - msg.timestamp) > STRICT_LINK_WINDOW_MS
                    ) {
                        mismatch = true
                    }
                } else if (path.contains("notification_thumbnails", ignoreCase = true)) {
                    val thumbTs = Regex("thumb_[^_]+_(\\d+)_").find(File(path).name)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    if (thumbTs != null &&
                        kotlin.math.abs(thumbTs - msg.timestamp) > 15_000L &&
                        kotlin.math.abs(thumbTs - msg.postTimeMillis) > 15_000L
                    ) {
                        mismatch = true
                    }
                }

                if (mismatch) {
                    idsToClear.add(msg.id)
                } else {
                    validByPath.getOrPut(path) { mutableListOf() }.add(msg)
                }
            }

            // Never leave the exact same physical file attached to multiple distinct messages
            for ((path, group) in validByPath) {
                if (group.size > 1) {
                    val mediaTs = mediaByPath[path]?.dateAddedMillis
                    val keeper = if (mediaTs != null) {
                        group.minByOrNull { kotlin.math.abs(it.timestamp - mediaTs) }
                    } else {
                        group.maxByOrNull { it.timestamp }
                    }
                    group.forEach { m ->
                        if (keeper != null && m.id != keeper.id) {
                            idsToClear.add(m.id)
                        }
                    }
                }
            }

            if (idsToClear.isNotEmpty()) {
                notifDao.clearThumbnailByIds(idsToClear.toList())
                Log.i(TAG, "Repaired/cleared ${idsToClear.size} mismatched or duplicate cross-chat thumbnail links")
            }
            idsToClear.size
        } catch (e: Exception) {
            Log.w(TAG, "repairCrossChatMediaLinks failed: ${e.message}")
            0
        }
    }

    /**
     * Resolves an actual viewable image file associated with a notification event.
     * Searches unclaimed conversation-compatible archived media within strict timing window.
     */
    suspend fun findViewableImageForNotification(
        timestamp: Long,
        conversationTitle: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (timestamp <= 0L) return@withContext null

        val findInDb: suspend () -> String? = {
            val claimedPaths = notificationDao?.getAllLinkedThumbnailPaths()?.toSet() ?: emptySet()
            val candidates = mediaDao.findClosestMediaCandidates(
                mediaType = MediaFileEntity.TYPE_IMAGE,
                targetTime = timestamp,
                minTime = timestamp - STRICT_LINK_WINDOW_MS,
                maxTime = timestamp + STRICT_LINK_WINDOW_MS
            )
            val best = candidates.firstOrNull { candidate ->
                val path = candidate.privateStoragePath
                !path.isNullOrBlank() &&
                    path !in claimedPaths &&
                    isMediaCandidateValidForMessage(
                        candidate = candidate,
                        messageTitle = conversationTitle.orEmpty(),
                        messageTimestamp = timestamp,
                        isSelfSender = false
                    ) &&
                    File(path).let { it.exists() && it.length() > 0L }
            }
            best?.privateStoragePath
        }

        findInDb()?.let { return@withContext it }

        if (folderDao.getAutoScanFolders().isNotEmpty()) {
            try {
                scanAndArchiveFolders(
                    targetMediaType = MediaFileEntity.TYPE_IMAGE,
                    urgentRecentOnlyMillis = if (timestamp > 0L) timestamp - 15 * 60_000L else 0L
                )
            } catch (_: Exception) {}
            findInDb()?.let { return@withContext it }
        }

        // Standard device fallback scanning WhatsApp Images / Private directories
        val isImgFile = { name: String ->
            val l = name.lowercase()
            l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png") || l.endsWith(".webp")
        }
        for (baseDir in getStandardWhatsAppMediaDirs()) {
            val imgDirs = listOf(
                File(baseDir, "WhatsApp Images"),
                File(baseDir, "WhatsApp Images/Private"),
                File(baseDir, "WhatsApp Business Images"),
                File(baseDir, "WhatsApp Business Images/Private")
            )
            for (dir in imgDirs) {
                if (dir.exists() && dir.canRead()) {
                    val match = dir.listFiles()
                        ?.filter { it.isFile && it.length() > 0L && isImgFile(it.name) }
                        ?.minByOrNull { kotlin.math.abs(it.lastModified() - timestamp) }
                    if (match != null && kotlin.math.abs(match.lastModified() - timestamp) <= STRICT_LINK_WINDOW_MS) {
                        return@withContext match.absolutePath
                    }
                }
            }
        }
        null
    }

    /**
     * Resolves an archived or accessible WhatsApp Voice Note / audio file (.opus, .ogg, .m4a, .aac, .mp3)
     * matching a voice/audio notification event, scanning nested Voice Notes weekly subfolders if needed.
     */
    suspend fun findPlayableAudioForNotification(
        timestamp: Long,
        conversationTitle: String? = null,
        packageName: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val isAudioFile = { name: String ->
            NotificationMediaExtractor.isPlayableAudioPath(name)
        }

        val isAudioCandidateAllowed: (MediaFileEntity) -> Boolean = { candidate ->
            val conv = candidate.associatedConversation
            val matchesConv = conv.isNullOrBlank() || conversationTitle.isNullOrBlank() ||
                conv.equals(conversationTitle, ignoreCase = true)
            val isSentFolder = candidate.relativePath.contains("Sent", ignoreCase = true)
            val matchesPkg = when (packageName) {
                NotificationMessageEntity.PKG_INSTAGRAM ->
                    (!conv.isNullOrBlank() && conv.equals(conversationTitle, ignoreCase = true)) ||
                        candidate.relativePath.contains("notification_thumbnails", ignoreCase = true) ||
                        candidate.relativePath.contains("instagram", ignoreCase = true)
                else -> true
            }
            matchesConv && !isSentFolder && matchesPkg
        }

        val checkDbForAudio: suspend () -> String? = {
            if (timestamp > 0L) {
                val claimedPaths = notificationDao?.getAllLinkedThumbnailPaths()?.toSet() ?: emptySet()
                val candidates = mediaDao.findClosestMediaCandidates(
                    mediaType = MediaFileEntity.TYPE_AUDIO,
                    targetTime = timestamp,
                    minTime = timestamp - 300_000L,
                    maxTime = timestamp + 300_000L
                ).filter { isAudioCandidateAllowed(it) }

                val strictWindowCandidates = candidates.filter {
                    kotlin.math.abs(it.dateAddedMillis - timestamp) <= STRICT_LINK_WINDOW_MS
                }
                val pool = strictWindowCandidates.ifEmpty { candidates }
                val chosen = pool.firstOrNull { candidate ->
                    val p = candidate.privateStoragePath
                    !p.isNullOrBlank() && p !in claimedPaths && File(p).let { it.exists() && it.length() > 0L && isAudioFile(it.name) }
                } ?: pool.firstOrNull { candidate ->
                    val p = candidate.privateStoragePath
                    !p.isNullOrBlank() && File(p).let { it.exists() && it.length() > 0L && isAudioFile(it.name) }
                } ?: pool.firstOrNull { candidate ->
                    candidate.uriString.startsWith("content://") && isAudioFile(candidate.fileName)
                }

                chosen?.privateStoragePath ?: chosen?.uriString?.takeIf { it.startsWith("content://") && isAudioFile(chosen.fileName) }
            } else null
        }

        checkDbForAudio()?.let { return@withContext it }

        if (packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
            return@withContext null
        }

        val activeFolders = folderDao.getAutoScanFolders()
        if (activeFolders.isNotEmpty()) {
            try {
                scanAndArchiveFolders(
                    targetMediaType = MediaFileEntity.TYPE_AUDIO,
                    urgentRecentOnlyMillis = if (timestamp > 0L) timestamp - 15 * 60_000L else 0L
                )
            } catch (e: Exception) {
                Log.w(TAG, "Quick audio scan failed: ${e.message}")
            }
            checkDbForAudio()?.let { return@withContext it }
        }

        // Standard device fallback scanning WhatsApp Voice Notes (recursive weekly subfolders) & WhatsApp Audio
        val stdDirs = getStandardWhatsAppMediaDirs()
        for (baseDir in stdDirs) {
            val audioRoots = listOf(
                File(baseDir, "WhatsApp Voice Notes"),
                File(baseDir, "WhatsApp Audio"),
                File(baseDir, "WhatsApp Business Voice Notes"),
                File(baseDir, "WhatsApp Business Audio")
            )
            val candidates = mutableListOf<File>()
            for (root in audioRoots) {
                if (root.exists() && root.canRead()) {
                    root.walkTopDown()
                        .maxDepth(4)
                        .filter { it.isFile && it.length() > 0L && isAudioFile(it.name) }
                        .forEach { candidates.add(it) }
                }
            }
            val matching = if (timestamp > 0L) {
                candidates.minByOrNull { kotlin.math.abs(it.lastModified() - timestamp) }
            } else {
                candidates.maxByOrNull { it.lastModified() }
            }
            if (matching != null && (timestamp <= 0L || kotlin.math.abs(matching.lastModified() - timestamp) <= 300_000L)) {
                processMediaFile(
                    uri = Uri.fromFile(matching),
                    rawFileName = matching.name,
                    mimeTypeHint = MediaHelper.getMimeType(matching.name),
                    lastModifiedMillis = matching.lastModified(),
                    relativePath = matching.parentFile?.name ?: "WhatsApp Voice Notes",
                    fileSizeHint = matching.length()
                )
                return@withContext checkDbForAudio() ?: matching.absolutePath
            }
        }
        null
    }

    suspend fun syncAndRecalculateMedia(): SyncResult = withContext(Dispatchers.IO) {
        try {
            var newlyArchived = 0
            val initialCache = IndexedCache(mediaDao.getAllIndexedSignatures())
            val knownPrivatePaths = initialCache.byUri.values
                .mapNotNull { it.privateStoragePath }
                .toHashSet()

            // 1. Index local media files from app private storage not yet registered in DB (avoiding re-hashing known files!)
            val privateDirs = listOfNotNull(
                File(context.getExternalFilesDir(null) ?: context.filesDir, "notification_thumbnails"),
                File(context.filesDir, "notification_thumbnails"),
                File(context.getExternalFilesDir(null) ?: context.filesDir, "archived_media"),
                File(context.filesDir, "archived_media")
            ).distinct()

            for (dir in privateDirs) {
                if (dir.exists() && dir.canRead()) {
                    dir.walkTopDown().filter { it.isFile && it.length() > 0L }.forEach { f ->
                        if (!NotificationMediaExtractor.isAvatarOrDpPath(f.name) &&
                            f.absolutePath !in knownPrivatePaths
                        ) {
                            val entity = registerLocalMediaFile(f.absolutePath)
                            if (entity != null) {
                                knownPrivatePaths.add(f.absolutePath)
                                newlyArchived++
                            }
                        }
                    }
                }
            }

            // 2. Index files referenced in notification_messages if not already tracked
            val notifDao = notificationDao
            val allNotifs = if (notifDao != null) notifDao.getAllNotificationsList() else emptyList()
            for (msg in allNotifs) {
                val thumbPath = msg.thumbnailPath
                if (!thumbPath.isNullOrBlank() &&
                    !NotificationMediaExtractor.isAvatarOrDpPath(thumbPath) &&
                    thumbPath !in knownPrivatePaths
                ) {
                    val f = File(thumbPath)
                    if (f.exists() && f.length() > 0L) {
                        val entity = registerLocalMediaFile(
                            filePath = f.absolutePath,
                            conversationTitle = msg.conversationTitle,
                            mediaTypeHint = msg.mediaTypeHint,
                            timestamp = msg.timestamp
                        )
                        if (entity != null) {
                            knownPrivatePaths.add(f.absolutePath)
                            newlyArchived++
                        }
                    }
                }
            }

            // 3. Scan configured SAF folders + standard directories (inside scanAndArchiveFolders with fast skip cache)
            val safArchived = scanAndArchiveFolders()
            newlyArchived += safArchived

            // 5. Prune any stale media records where private storage file no longer exists
            val existingMediaInDb = mediaDao.getAllMediaList()
            for (m in existingMediaInDb) {
                val p = m.privateStoragePath
                if (m.isArchivedToPrivate && !p.isNullOrBlank()) {
                    val f = File(p)
                    if (!f.exists() || f.length() == 0L) {
                        mediaDao.deleteById(m.id)
                    }
                }
            }

            // 5b. Correct any legacy records where image thumbnails were miscategorized as videos
            mediaDao.fixMismatchedImageVideoRecords()

            // 6. Query actual storage summary directly from mediaDao
            val currentMedia = mediaDao.getAllMediaList()
            val totalFiles = currentMedia.size
            val totalBytes = currentMedia.sumOf { it.fileSizeBytes }
            val imageCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_IMAGE }
            val videoCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_VIDEO }
            val audioCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_AUDIO }
            val docCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_DOCUMENT }

            val activeFolders = folderDao.getAutoScanFolders()
            val formattedTotal = formatBytes(totalBytes)
            val message = when {
                newlyArchived > 0 -> "Sync complete: Archived $newlyArchived new media files. Total: $totalFiles files ($formattedTotal)."
                totalFiles > 0 -> "Sync complete: All media up to date ($totalFiles files, $formattedTotal)."
                activeFolders.isEmpty() && getStandardWhatsAppMediaDirs().isEmpty() -> "Sync complete: 0 media files found. Connect your WhatsApp Media folder in Settings to archive incoming photos, videos, and voice notes."
                else -> "Sync complete: No new media found on device."
            }

            SyncResult(
                success = true,
                newFilesArchived = newlyArchived,
                totalFiles = totalFiles,
                totalSizeBytes = totalBytes,
                imageCount = imageCount,
                videoCount = videoCount,
                audioCount = audioCount,
                docCount = docCount,
                message = message
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error during syncAndRecalculateMedia", e)
            val currentMedia = mediaDao.getAllMediaList()
            val totalBytes = currentMedia.sumOf { it.fileSizeBytes }
            SyncResult(
                success = false,
                newFilesArchived = 0,
                totalFiles = currentMedia.size,
                totalSizeBytes = totalBytes,
                imageCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_IMAGE },
                videoCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_VIDEO },
                audioCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_AUDIO },
                docCount = currentMedia.count { it.mediaType == MediaFileEntity.TYPE_DOCUMENT },
                message = "Sync failed: ${e.localizedMessage ?: "Unknown error"}"
            )
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt().coerceIn(0, units.size - 1)
        val value = bytes / Math.pow(1024.0, digitGroups.toDouble())
        return if (digitGroups == 0) "$bytes B" else String.format(java.util.Locale.US, "%.1f %s", value, units[digitGroups])
    }

    companion object {
        private const val TAG = "MediaRepository"
        private const val KEY_CLEARED_AT_MILLIS = "key_media_cleared_at_millis"
        const val STRICT_LINK_WINDOW_MS = 25_000L
    }
}
