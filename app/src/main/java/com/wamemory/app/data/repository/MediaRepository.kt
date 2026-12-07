package com.wamemory.app.data.repository

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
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
import com.wamemory.app.util.AvatarHelper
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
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

data class VoiceNoteAccessStatus(
    val hasAllFilesAccess: Boolean = false,
    val hasMediaAudioPermission: Boolean = false,
    val hasSafFolderAccess: Boolean = false,
    val hasReadableStandardDirs: Boolean = false
) {
    val hasAnyAccess: Boolean
        get() = hasAllFilesAccess || hasMediaAudioPermission || hasSafFolderAccess || hasReadableStandardDirs

    val hasDirectVoiceNotesAccess: Boolean
        get() = hasAllFilesAccess || hasSafFolderAccess || hasReadableStandardDirs

    val summaryLabel: String
        get() = when {
            hasAllFilesAccess -> "All Files Access granted"
            hasSafFolderAccess -> "WhatsApp folder connected via SAF"
            hasReadableStandardDirs -> "WhatsApp directory readable"
            hasMediaAudioPermission -> "Audio permission only (grant All Files or Folder for Voice Notes)"
            else -> "Permission required to read WhatsApp Voice Notes"
        }
}

data class VoiceNoteLookupResult(
    val filePath: String? = null,
    val missingPermission: Boolean = false,
    val timedOut: Boolean = false,
    val errorMessage: String? = null,
    val accessStatus: VoiceNoteAccessStatus = VoiceNoteAccessStatus()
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
    private val claimedVoSourcesLock = Any()
    private val claimedVoSourcesCache = HashMap<String, String>()
    private var claimedVoSourcesLoaded = false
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

    open fun hasPersistedPermission(treeUri: Uri): Boolean {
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

                // Traverse newest subdirectories (e.g. latest WhatsApp Voice Notes week like 202649) first
                pendingDirs.sortByDescending { it.resolvedName }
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
                File(context.getExternalFilesDir(null) ?: context.filesDir, VOICE_NOTES_DIR_NAME),
                File(context.filesDir, VOICE_NOTES_DIR_NAME),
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

        val uriStr = try {
            Uri.fromFile(file)?.toString()
        } catch (_: Throwable) {
            null
        } ?: "file://${file.absolutePath}"

        val entity = MediaFileEntity(
            uriString = uriStr,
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

    open fun hasImageMediaStorePermission(): Boolean {
        return try {
            val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                false
            }
            if (hasAllFiles) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED) {
                    return true
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
                ) {
                    return true
                }
                false
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    open suspend fun hasAccessibleImageSources(): Boolean = withContext(Dispatchers.IO) {
        try {
            hasActiveFolderSubscriptions() ||
                getStandardWhatsAppMediaDirs().isNotEmpty() ||
                hasImageMediaStorePermission()
        } catch (_: Throwable) {
            false
        }
    }

    open fun getStandardWhatsAppMediaDirs(): List<File> {
        val extStorage = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            File(extStorage, "Android/media/com.whatsapp/WhatsApp/Media"),
            File(extStorage, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
            File(extStorage, "WhatsApp/Media"),
            File(extStorage, "WhatsApp Business/Media")
        )
        return candidates.filter { it.exists() && it.canRead() }
    }

    fun getVoiceNotesStorageDir(): File {
        return File(context.filesDir, VOICE_NOTES_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    open suspend fun getVoiceNoteAccessStatus(): VoiceNoteAccessStatus = withContext(Dispatchers.IO) {
        val allFilesGranted = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }

        val mediaAudioGranted = try {
            val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }

        val safGranted = try {
            hasActiveFolderSubscriptions()
        } catch (_: Throwable) {
            false
        }

        val readableDirs = try {
            getStandardWhatsAppMediaDirs().any { baseDir ->
                resolveVoiceNoteAudioRoots(baseDir, packageName = null).any { it.exists() && it.canRead() } ||
                    baseDir.canRead()
            }
        } catch (_: Throwable) {
            false
        }

        VoiceNoteAccessStatus(
            hasAllFilesAccess = allFilesGranted,
            hasMediaAudioPermission = mediaAudioGranted,
            hasSafFolderAccess = safGranted,
            hasReadableStandardDirs = readableDirs
        )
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
        }.sortedByDescending { it.name }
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
                if (matchingMsg.isViewOnce || NotificationParser.isExplicitViewOnceMarker(matchingMsg.messageText)) {
                    return
                }
                val updatedHint = if (matchingMsg.mediaTypeHint == null || matchingMsg.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE) {
                    when (mediaType) {
                        MediaFileEntity.TYPE_IMAGE -> NotificationMessageEntity.MEDIA_HINT_PHOTO
                        MediaFileEntity.TYPE_VIDEO -> NotificationMessageEntity.MEDIA_HINT_VIDEO
                        MediaFileEntity.TYPE_AUDIO -> NotificationMessageEntity.MEDIA_HINT_AUDIO
                        else -> matchingMsg.mediaTypeHint
                    }
                } else matchingMsg.mediaTypeHint
                notifDao.update(
                    matchingMsg.copy(
                        thumbnailPath = filePath,
                        mediaTypeHint = updatedHint,
                        isViewOnce = false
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
                if (msg.isViewOnce || NotificationParser.isExplicitViewOnceMarker(msg.messageText)) {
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
                if (NotificationMediaExtractor.isViewOnceArchivePath(path) &&
                    !NotificationMediaExtractor.isInvalidViewOncePreviewPath(path)
                ) continue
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
     * Cleans up View Once records where a circular sender profile picture (DP) or legacy
     * unverified large-icon preview was mistakenly saved in `viewOnceLocalPath`.
     * Genuine verified View Once attachments (`vo_att_*`) and non-View-Once media are untouched.
     */
    suspend fun cleanupInvalidViewOnceAvatars(): Int = withContext(Dispatchers.IO) {
        val notifDao = notificationDao ?: return@withContext 0
        try {
            val viewOnceRows = notifDao.getViewOnceMessagesWithLocalPath()
            if (viewOnceRows.isEmpty()) return@withContext 0

            val idsToClear = LinkedHashSet<Long>()
            for (msg in viewOnceRows) {
                val path = msg.viewOnceLocalPath ?: continue
                if (NotificationMediaExtractor.isInvalidViewOncePreviewPath(path)) {
                    idsToClear.add(msg.id)
                    if (NotificationMediaExtractor.isViewOnceArchivePath(path) ||
                        NotificationMediaExtractor.isAvatarOrDpPath(path)
                    ) {
                        try {
                            val f = File(path)
                            if (f.exists()) f.delete()
                        } catch (_: Exception) {}
                    }
                }
            }

            if (idsToClear.isNotEmpty()) {
                notifDao.clearViewOnceLocalPathByIds(idsToClear.toList())
                Log.i(TAG, "Cleared ${idsToClear.size} invalid View Once avatar/DP preview paths")
            }
            idsToClear.size
        } catch (e: Exception) {
            Log.w(TAG, "cleanupInvalidViewOnceAvatars failed: ${e.message}")
            0
        }
    }

    /**
     * Captures an exposed View Once image from legitimate non-rooted accessible Android sources
     * (standard accessible WhatsApp image dirs, persisted SAF folders, or MediaStore.Images.Media
     * when granted), verifies it is unclaimed and not a sender DP, copies it atomically into
     * `filesDir/view_once/vo_att_*.jpg`, and links `viewOnceLocalPath` on [messageId].
     */
    suspend fun captureViewOnceImageInWindow(
        timestampMillis: Long,
        conversationTitle: String,
        packageName: String,
        messageId: Long,
        windowMillis: Long = VIEW_ONCE_ARRIVAL_WINDOW_MS
    ): String? = withContext(Dispatchers.IO) {
        val notifDao = notificationDao
        val existingMsg = if (messageId > 0L && notifDao != null) notifDao.getById(messageId) else null

        val existingVoPath = existingMsg?.viewOnceLocalPath
        if (!existingVoPath.isNullOrBlank() &&
            !NotificationMediaExtractor.isInvalidViewOncePreviewPath(existingVoPath) &&
            File(existingVoPath).let { it.exists() && it.length() > 0L }
        ) {
            return@withContext existingVoPath
        }

        if (packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
            return@withContext null
        }

        val targetTs = if (timestampMillis > 0L) {
            timestampMillis
        } else {
            existingMsg?.timestamp?.takeIf { it > 0L } ?: System.currentTimeMillis()
        }
        val entityFingerprint = existingMsg?.fingerprint.orEmpty()

        // Ambiguity guard: never guess across concurrent unlinked image/View Once chats
        if (notifDao != null && targetTs > 0L) {
            val distinctConvs = notifDao.countDistinctUnlinkedConversations(
                mediaType = MediaFileEntity.TYPE_IMAGE,
                minTime = targetTs - windowMillis,
                maxTime = targetTs + windowMillis
            )
            if (distinctConvs > 1) {
                Log.d(TAG, "Skipping View Once accessible capture ($distinctConvs concurrent chats around $targetTs)")
                return@withContext null
            }
        }

        val claimedPaths = ((notifDao?.getAllLinkedThumbnailPaths().orEmpty()) +
            (notifDao?.getAllLinkedViewOncePaths().orEmpty())).toSet()

        val avatarFile = try {
            if (conversationTitle.isNotBlank()) {
                AvatarHelper.getAvatarFile(context, conversationTitle, packageName)
                    ?: run {
                        val cleanConv = NotificationMessageEntity.normalizeTitle(conversationTitle) ?: conversationTitle.trim()
                        val avatarDir = File(context.filesDir, "contact_avatars")
                        val key = NotificationMessageEntity.sha256("$packageName|$cleanConv".lowercase())
                        listOf(File(avatarDir, "${key}_pfp.png"), File(avatarDir, "${key}_pfp.webp"))
                            .firstOrNull { it.exists() && it.length() > 0L }
                    }
            } else null
        } catch (_: Throwable) {
            null
        }
        val avatarSha256 = avatarFile?.takeIf { it.exists() && it.length() > 0L }?.let { calculateChecksumSync(it) }
        val avatarGrid = avatarFile?.takeIf { it.exists() && it.length() > 0L }?.let { loadRgbGridFromFile(it) }

        // 1. Standard accessible WhatsApp image dirs (WhatsApp Images / Private)
        val stdCandidates = collectViewOnceImageCandidatesFromStandardDirs(
            baseDirs = getStandardWhatsAppMediaDirs(),
            targetTimestamp = targetTs,
            windowMillis = windowMillis,
            packageName = packageName
        )
        for (file in stdCandidates) {
            val uriStr = try {
                Uri.fromFile(file)?.toString()
            } catch (_: Throwable) {
                null
            } ?: "file://${file.absolutePath}"
            val saved = tryClaimAndSaveViewOnceCandidate(
                filePath = file.absolutePath,
                uriString = uriStr,
                fileName = file.name,
                fileSizeBytes = file.length(),
                lastModifiedMillis = file.lastModified(),
                conversationTitle = conversationTitle,
                packageName = packageName,
                entityFingerprint = entityFingerprint,
                targetTimestamp = targetTs,
                claimedPaths = claimedPaths,
                avatarFile = avatarFile,
                avatarSha256 = avatarSha256,
                avatarGrid = avatarGrid,
                isCircularDp = { NotificationMediaExtractor.isLikelyCircularAvatarFile(file) },
                streamProvider = { file.inputStream() }
            )
            if (saved != null) {
                markViewOnceCandidateClaimed(
                    filePath = file.absolutePath,
                    uriString = uriStr,
                    fileName = file.name,
                    fileSizeBytes = file.length(),
                    lastModifiedMillis = file.lastModified(),
                    sha256 = saved.sha256,
                    savedViewOncePath = saved.savedPath,
                    conversationTitle = conversationTitle,
                    targetTimestamp = targetTs
                )
                attachViewOncePathToMessage(notifDao, messageId, saved.savedPath)
                return@withContext saved.savedPath
            }
        }

        // 2. Active SAF OpenDocumentTree subscriptions (newest-first, image types only)
        val safCandidates = collectViewOnceImageCandidatesFromSafFolders(
            targetTimestamp = targetTs,
            windowMillis = windowMillis,
            packageName = packageName
        )
        for (saf in safCandidates) {
            val safUriStr = saf.docUri.toString()
            val saved = tryClaimAndSaveViewOnceCandidate(
                filePath = safUriStr,
                uriString = safUriStr,
                fileName = saf.name,
                fileSizeBytes = saf.sizeBytes,
                lastModifiedMillis = saf.lastModified,
                conversationTitle = conversationTitle,
                packageName = packageName,
                entityFingerprint = entityFingerprint,
                targetTimestamp = targetTs,
                claimedPaths = claimedPaths,
                avatarFile = avatarFile,
                avatarSha256 = avatarSha256,
                avatarGrid = avatarGrid,
                isCircularDp = { false },
                streamProvider = { context.contentResolver.openInputStream(saf.docUri) }
            )
            if (saved != null) {
                markViewOnceCandidateClaimed(
                    filePath = safUriStr,
                    uriString = safUriStr,
                    fileName = saf.name,
                    fileSizeBytes = saf.sizeBytes,
                    lastModifiedMillis = saf.lastModified,
                    sha256 = saved.sha256,
                    savedViewOncePath = saved.savedPath,
                    conversationTitle = conversationTitle,
                    targetTimestamp = targetTs
                )
                attachViewOncePathToMessage(notifDao, messageId, saved.savedPath)
                return@withContext saved.savedPath
            }
        }

        // 3. MediaStore.Images.Media.EXTERNAL_CONTENT_URI (ONLY when runtime/storage permission granted)
        if (hasImageMediaStorePermission()) {
            val msCandidates = collectViewOnceImageCandidatesFromMediaStore(
                targetTimestamp = targetTs,
                windowMillis = windowMillis,
                packageName = packageName
            )
            for (ms in msCandidates) {
                val msPath = ms.dataPath ?: ms.contentUri.toString()
                val msUriStr = ms.contentUri.toString()
                val saved = tryClaimAndSaveViewOnceCandidate(
                    filePath = msPath,
                    uriString = msUriStr,
                    fileName = ms.name,
                    fileSizeBytes = ms.sizeBytes,
                    lastModifiedMillis = ms.modMillis,
                    conversationTitle = conversationTitle,
                    packageName = packageName,
                    entityFingerprint = entityFingerprint,
                    targetTimestamp = targetTs,
                    claimedPaths = claimedPaths,
                    avatarFile = avatarFile,
                    avatarSha256 = avatarSha256,
                    avatarGrid = avatarGrid,
                    isCircularDp = { false },
                    streamProvider = { context.contentResolver.openInputStream(ms.contentUri) }
                )
                if (saved != null) {
                    markViewOnceCandidateClaimed(
                        filePath = msPath,
                        uriString = msUriStr,
                        fileName = ms.name,
                        fileSizeBytes = ms.sizeBytes,
                        lastModifiedMillis = ms.modMillis,
                        sha256 = saved.sha256,
                        savedViewOncePath = saved.savedPath,
                        conversationTitle = conversationTitle,
                        targetTimestamp = targetTs
                    )
                    attachViewOncePathToMessage(notifDao, messageId, saved.savedPath)
                    return@withContext saved.savedPath
                }
            }
        }

        null
    }

    private data class SavedViewOnceCandidate(
        val savedPath: String,
        val sha256: String
    )

    private fun getClaimedViewOnceSourcesFile(): File {
        val dir = File(context.filesDir, NotificationMediaExtractor.VIEW_ONCE_DIR)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "claimed_sources.txt")
    }

    private fun loadClaimedViewOnceSourcesLocked() {
        if (claimedVoSourcesLoaded) return
        claimedVoSourcesLoaded = true
        try {
            val file = getClaimedViewOnceSourcesFile()
            if (file.exists() && file.canRead()) {
                file.forEachLine(Charsets.UTF_8) { line ->
                    val sep = line.indexOf('\t')
                    if (sep > 0) {
                        val key = line.substring(0, sep)
                        val conv = line.substring(sep + 1)
                        if (key.isNotBlank()) {
                            claimedVoSourcesCache[key] = conv
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun isClaimedInViewOnceLedger(
        filePath: String,
        uriString: String,
        sha256: String
    ): Boolean {
        synchronized(claimedVoSourcesLock) {
            loadClaimedViewOnceSourcesLocked()
            if (filePath.isNotBlank() && claimedVoSourcesCache.containsKey(filePath)) return true
            if (uriString.isNotBlank() && claimedVoSourcesCache.containsKey(uriString)) return true
            if (sha256.isNotBlank() && claimedVoSourcesCache.containsKey("sha256:$sha256")) return true
            return false
        }
    }

    private fun recordClaimedViewOnceSourceInLedger(
        filePath: String,
        uriString: String,
        sha256: String,
        conversationTitle: String
    ) {
        val safeConv = conversationTitle.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
            .ifBlank { "__claimed__" }
        val keys = buildList {
            if (filePath.isNotBlank()) add(filePath)
            if (uriString.isNotBlank() && uriString != filePath) add(uriString)
            if (sha256.isNotBlank()) add("sha256:$sha256")
        }
        if (keys.isEmpty()) return
        synchronized(claimedVoSourcesLock) {
            loadClaimedViewOnceSourcesLocked()
            val newEntries = mutableListOf<Pair<String, String>>()
            for (k in keys) {
                if (!claimedVoSourcesCache.containsKey(k)) {
                    claimedVoSourcesCache[k] = safeConv
                    newEntries.add(k to safeConv)
                }
            }
            if (newEntries.isNotEmpty()) {
                try {
                    val file = getClaimedViewOnceSourcesFile()
                    file.appendText(
                        newEntries.joinToString(separator = "") { (k, v) -> "$k\t$v\n" },
                        Charsets.UTF_8
                    )
                } catch (_: Throwable) {}
            }
        }
    }

    private suspend fun markViewOnceCandidateClaimed(
        filePath: String,
        uriString: String,
        fileName: String,
        fileSizeBytes: Long,
        lastModifiedMillis: Long,
        sha256: String,
        savedViewOncePath: String,
        conversationTitle: String,
        targetTimestamp: Long
    ) {
        recordClaimedViewOnceSourceInLedger(
            filePath = filePath,
            uriString = uriString,
            sha256 = sha256,
            conversationTitle = conversationTitle
        )
        if (conversationTitle.isBlank()) return
        try {
            val matchedRows = buildList {
                if (sha256.isNotBlank()) mediaDao.findByChecksum(sha256)?.let { add(it) }
                if (uriString.isNotBlank()) mediaDao.findByUri(uriString)?.let { add(it) }
                if (filePath.isNotBlank()) mediaDao.findByPath(filePath)?.let { add(it) }
                if (fileSizeBytes > 0L && lastModifiedMillis > 0L && fileName.isNotBlank()) {
                    mediaDao.findByMetadata(fileName, fileSizeBytes, lastModifiedMillis)?.let { add(it) }
                }
            }.distinctBy { it.id }

            if (matchedRows.isNotEmpty()) {
                for (row in matchedRows) {
                    if (row.associatedConversation.isNullOrBlank()) {
                        try {
                            mediaDao.update(row.copy(associatedConversation = conversationTitle))
                        } catch (_: Throwable) {}
                    }
                }
            } else {
                val safeSize = fileSizeBytes.takeIf { it > 0L } ?: File(savedViewOncePath).length()
                val safeTs = if (lastModifiedMillis > 0L) lastModifiedMillis else targetTimestamp
                val entity = MediaFileEntity(
                    uriString = uriString.ifBlank { "file://$savedViewOncePath" },
                    fileName = fileName.ifBlank { File(savedViewOncePath).name },
                    relativePath = NotificationMediaExtractor.VIEW_ONCE_DIR,
                    mimeType = MediaHelper.getMimeType(fileName.ifBlank { savedViewOncePath }),
                    fileSizeBytes = safeSize,
                    dateAddedMillis = safeTs,
                    mediaType = MediaFileEntity.TYPE_IMAGE,
                    isArchivedToPrivate = true,
                    privateStoragePath = savedViewOncePath,
                    checksumSha256 = sha256,
                    associatedConversation = conversationTitle
                )
                try {
                    mediaDao.insert(entity)
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    private suspend fun attachViewOncePathToMessage(
        notifDao: NotificationDao?,
        messageId: Long,
        viewOncePath: String
    ) {
        if (notifDao == null || messageId <= 0L) return
        try {
            val existing = notifDao.getById(messageId) ?: return
            val upgradedHint = if (existing.mediaTypeHint == null ||
                existing.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE
            ) {
                NotificationMessageEntity.MEDIA_HINT_PHOTO
            } else {
                existing.mediaTypeHint
            }
            notifDao.update(
                existing.copy(
                    viewOnceLocalPath = viewOncePath,
                    isViewOnce = true,
                    status = NotificationMessageEntity.STATUS_CAPTURED,
                    mediaTypeHint = upgradedHint
                )
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed attaching View Once path to message $messageId: ${e.message}")
        }
    }

    private suspend fun tryClaimAndSaveViewOnceCandidate(
        filePath: String,
        uriString: String,
        fileName: String,
        fileSizeBytes: Long,
        lastModifiedMillis: Long,
        conversationTitle: String,
        packageName: String,
        entityFingerprint: String,
        targetTimestamp: Long,
        claimedPaths: Set<String>,
        avatarFile: File?,
        avatarSha256: String?,
        avatarGrid: IntArray?,
        isCircularDp: () -> Boolean,
        streamProvider: () -> java.io.InputStream?
    ): SavedViewOnceCandidate? {
        if (NotificationMediaExtractor.isAvatarOrDpPath(filePath) ||
            NotificationMediaExtractor.isAvatarOrDpPath(fileName)
        ) {
            return null
        }
        if (avatarFile != null && filePath == avatarFile.absolutePath) {
            return null
        }
        if (isCircularDp()) {
            return null
        }

        val bytes = try {
            streamProvider()?.use { it.readBytes() }
        } catch (_: SecurityException) {
            null
        } catch (_: Throwable) {
            null
        } ?: return null

        if (bytes.isEmpty()) return null

        val sha256 = sha256HexBytes(bytes)
        if (avatarSha256 != null && sha256 == avatarSha256) {
            return null
        }

        if (isViewOnceCandidateClaimedOrMismatched(
                filePath = filePath,
                uriString = uriString,
                fileName = fileName,
                fileSizeBytes = fileSizeBytes,
                lastModifiedMillis = lastModifiedMillis,
                sha256 = sha256,
                conversationTitle = conversationTitle,
                claimedPaths = claimedPaths
            )
        ) {
            return null
        }

        if (avatarGrid != null && isBytesSimilarToAvatarGrid(bytes, avatarGrid)) {
            return null
        }

        val saveTs = if (lastModifiedMillis > 0L) lastModifiedMillis else targetTimestamp
        val savedPath = NotificationMediaExtractor.saveViewOnceStreamAsJpeg(
            context = context,
            inputStream = ByteArrayInputStream(bytes),
            packageName = packageName,
            entityFingerprint = entityFingerprint,
            timestampMillis = saveTs
        ) ?: return null
        return SavedViewOnceCandidate(savedPath = savedPath, sha256 = sha256)
    }

    internal suspend fun isViewOnceCandidateClaimedOrMismatched(
        filePath: String,
        uriString: String,
        fileName: String,
        fileSizeBytes: Long,
        lastModifiedMillis: Long,
        sha256: String,
        conversationTitle: String,
        claimedPaths: Set<String>
    ): Boolean {
        if (filePath in claimedPaths || uriString in claimedPaths) {
            return true
        }
        if (isClaimedInViewOnceLedger(filePath = filePath, uriString = uriString, sha256 = sha256)) {
            return true
        }

        val candidates = mutableListOf<MediaFileEntity>()
        try {
            mediaDao.findByPath(filePath)?.let { candidates.add(it) }
            if (uriString != filePath) {
                mediaDao.findByUri(uriString)?.let { candidates.add(it) }
            }
            if (fileSizeBytes > 0L && lastModifiedMillis > 0L && fileName.isNotBlank()) {
                mediaDao.findByMetadata(fileName, fileSizeBytes, lastModifiedMillis)?.let { candidates.add(it) }
            }
            if (sha256.isNotBlank()) {
                mediaDao.findByChecksum(sha256)?.let { candidates.add(it) }
            }
        } catch (_: Throwable) {
            return false
        }

        for (existing in candidates) {
            val archivedPath = existing.privateStoragePath
            if (!archivedPath.isNullOrBlank() && archivedPath in claimedPaths) {
                return true
            }
            val assocConv = existing.associatedConversation
            if (!assocConv.isNullOrBlank() &&
                conversationTitle.isNotBlank() &&
                !assocConv.equals(conversationTitle, ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    internal fun resolveViewOnceImageRoots(baseDir: File, packageName: String?): List<File> {
        val baseLower = baseDir.absolutePath.replace('\\', '/').lowercase()
        val isBusinessDir = baseLower.contains("com.whatsapp.w4b") || baseLower.contains("whatsapp business")
        if (packageName == NotificationMessageEntity.PKG_WHATSAPP && isBusinessDir) {
            return emptyList()
        }
        if (packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS &&
            (baseLower.contains("com.whatsapp/") || (baseLower.contains("whatsapp/") && !isBusinessDir))
        ) {
            return emptyList()
        }

        val rootNames = when (packageName) {
            NotificationMessageEntity.PKG_WHATSAPP_BUSINESS -> listOf(
                "WhatsApp Business Images",
                "WhatsApp Business Images/Private"
            )
            NotificationMessageEntity.PKG_WHATSAPP -> listOf(
                "WhatsApp Images",
                "WhatsApp Images/Private"
            )
            else -> listOf(
                "WhatsApp Images",
                "WhatsApp Images/Private",
                "WhatsApp Business Images",
                "WhatsApp Business Images/Private"
            )
        }
        val list = mutableListOf<File>()
        if (baseDir.name.equals("WhatsApp Images", ignoreCase = true) ||
            baseDir.name.equals("WhatsApp Business Images", ignoreCase = true)
        ) {
            list.add(baseDir)
            list.add(File(baseDir, "Private"))
        }
        rootNames.forEach { rel -> list.add(File(baseDir, rel)) }
        return list.distinctBy { it.absolutePath }
    }

    internal fun collectViewOnceImageCandidatesFromStandardDirs(
        baseDirs: List<File>,
        targetTimestamp: Long,
        windowMillis: Long,
        packageName: String? = null
    ): List<File> {
        val candidates = mutableListOf<File>()
        for (baseDir in baseDirs) {
            val roots = resolveViewOnceImageRoots(baseDir, packageName)
            for (root in roots) {
                if (!root.exists() || !root.canRead() || !root.isDirectory) continue
                val children = root.listFiles() ?: continue
                for (entry in children) {
                    if (!entry.isFile) continue
                    if (isExcludedViewOnceFileOrDirName(entry.name)) continue
                    if (entry.length() <= 0L) continue
                    val mime = MediaHelper.getMimeType(entry.name)
                    if (!MediaHelper.isSupportedMedia(entry.name, mime) ||
                        MediaHelper.determineMediaType(mime, entry.name) != MediaFileEntity.TYPE_IMAGE
                    ) {
                        continue
                    }
                    if (NotificationMediaExtractor.isAvatarOrDpPath(entry.name)) continue
                    val inWindow = targetTimestamp <= 0L || windowMillis <= 0L ||
                        kotlin.math.abs(entry.lastModified() - targetTimestamp) <= windowMillis
                    if (inWindow) {
                        candidates.add(entry)
                    }
                }
            }
        }
        return candidates.sortedWith(
            compareBy<File> { if (targetTimestamp > 0L) kotlin.math.abs(it.lastModified() - targetTimestamp) else 0L }
                .thenByDescending { it.lastModified() }
        )
    }

    private data class SafImageMatch(
        val docUri: Uri,
        val name: String,
        val lastModified: Long,
        val sizeBytes: Long
    )

    private suspend fun collectViewOnceImageCandidatesFromSafFolders(
        targetTimestamp: Long,
        windowMillis: Long,
        packageName: String
    ): List<SafImageMatch> {
        val folders = try {
            folderDao.getAutoScanFolders()
        } catch (_: Throwable) {
            return emptyList()
        }
        if (folders.isEmpty()) return emptyList()

        val matches = mutableListOf<SafImageMatch>()
        for (folder in folders) {
            val treeUri = try {
                Uri.parse(folder.treeUriString)
            } catch (_: Throwable) {
                continue
            } ?: continue
            if (!hasPersistedPermission(treeUri)) continue
            if (!isSafFolderCompatibleWithPackage(folder.displayName, folder.treeUriString, packageName)) {
                continue
            }
            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (_: Throwable) {
                continue
            } ?: continue
            val rootDirUri = try {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            } catch (_: Throwable) {
                continue
            } ?: continue

            collectSafImageCandidates(
                treeUri = treeUri,
                dirUri = rootDirUri,
                dirName = folder.displayName,
                depth = 0,
                maxDepth = 3,
                targetTimestamp = targetTimestamp,
                windowMillis = windowMillis,
                packageName = packageName,
                out = matches
            )
        }

        return matches.sortedWith(
            compareBy<SafImageMatch> { if (targetTimestamp > 0L) kotlin.math.abs(it.lastModified - targetTimestamp) else 0L }
                .thenByDescending { it.lastModified }
        )
    }

    private fun collectSafImageCandidates(
        treeUri: Uri,
        dirUri: Uri,
        dirName: String,
        depth: Int,
        maxDepth: Int,
        targetTimestamp: Long,
        windowMillis: Long,
        packageName: String,
        out: MutableList<SafImageMatch>
    ) {
        if (depth > maxDepth) return
        val childrenUri = try {
            val docId = DocumentsContract.getDocumentId(dirUri)
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        } catch (_: Throwable) {
            return
        }
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )
        val subDirs = mutableListOf<Pair<String, String>>()
        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    val childId = if (idIdx >= 0) cursor.getString(idIdx) ?: continue else continue
                    val childName = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
                    if (isExcludedViewOnceFileOrDirName(childName)) continue
                    val childMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
                    val childMod = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                    val childSize = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L

                    if (childMime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (isSafSubdirEligibleForViewOnceImage(depth, dirName, childName, packageName)) {
                            subDirs.add(childId to childName)
                        }
                    } else if (childSize > 0L &&
                        !NotificationMediaExtractor.isAvatarOrDpPath(childName) &&
                        matchesTargetMediaType(childName, childMime, MediaFileEntity.TYPE_IMAGE) &&
                        MediaHelper.isSupportedMedia(childName, childMime)
                    ) {
                        val inWindow = targetTimestamp <= 0L || windowMillis <= 0L ||
                            kotlin.math.abs(childMod - targetTimestamp) <= windowMillis
                        if (inWindow) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            if (fileUri != null) {
                                out.add(SafImageMatch(fileUri, childName, childMod, childSize))
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            return
        }

        // Traverse Private/ and newest subfolders first
        subDirs.sortedWith(
            compareByDescending<Pair<String, String>> { it.second.equals("Private", ignoreCase = true) }
                .thenByDescending { it.second }
        ).forEach { (childId, childName) ->
            val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId) ?: return@forEach
            collectSafImageCandidates(
                treeUri = treeUri,
                dirUri = childUri,
                dirName = childName,
                depth = depth + 1,
                maxDepth = maxDepth,
                targetTimestamp = targetTimestamp,
                windowMillis = windowMillis,
                packageName = packageName,
                out = out
            )
        }
    }

    internal fun isSafFolderCompatibleWithPackage(
        displayName: String,
        treeUriString: String,
        packageName: String
    ): Boolean {
        val combined = "$displayName $treeUriString".lowercase()
        val isBusiness = combined.contains("whatsapp business") || combined.contains("com.whatsapp.w4b")
        val isPersonal = combined.contains("com.whatsapp/") ||
            combined.contains("com.whatsapp%2f") ||
            (combined.contains("whatsapp images") && !isBusiness)
        return when (packageName) {
            NotificationMessageEntity.PKG_WHATSAPP_BUSINESS -> !isPersonal
            NotificationMessageEntity.PKG_WHATSAPP -> !isBusiness
            else -> true
        }
    }

    private fun isSafSubdirEligibleForViewOnceImage(
        depth: Int,
        parentDirName: String,
        childDirName: String,
        packageName: String
    ): Boolean {
        if (isExcludedViewOnceFileOrDirName(childDirName)) return false
        val lower = childDirName.lowercase()
        if (lower == "sent" || lower == "profile" || lower == "profile pictures" ||
            lower == "avatar" || lower == "avatars" || lower == ".statuses" ||
            lower.contains("video") || lower.contains("audio") ||
            lower.contains("voice") || lower.contains("doc") ||
            lower.contains("sticker") || lower.contains("wallpaper")
        ) {
            return false
        }
        val parentLower = parentDirName.lowercase()
        if (depth == 0 && !parentLower.contains("image")) {
            val wantsBusiness = packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
            if (!lower.contains("image")) return false
            if (wantsBusiness && !lower.contains("business")) return false
            if (!wantsBusiness && packageName == NotificationMessageEntity.PKG_WHATSAPP && lower.contains("business")) return false
        }
        return true
    }

    private data class MediaStoreImageCandidate(
        val contentUri: Uri,
        val name: String,
        val modMillis: Long,
        val sizeBytes: Long,
        val dataPath: String?
    )

    private fun collectViewOnceImageCandidatesFromMediaStore(
        targetTimestamp: Long,
        windowMillis: Long,
        packageName: String
    ): List<MediaStoreImageCandidate> {
        val hasWindow = targetTimestamp > 0L && windowMillis > 0L
        val minSec = if (hasWindow) ((targetTimestamp - windowMillis) / 1000L - 1L).coerceAtLeast(0L) else 0L
        val maxSec = if (hasWindow) ((targetTimestamp + windowMillis) / 1000L + 1L) else Long.MAX_VALUE

        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            add(MediaStore.Images.Media.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val selection = if (hasWindow) {
            "${MediaStore.Images.Media.DATE_MODIFIED} >= ? AND ${MediaStore.Images.Media.DATE_MODIFIED} <= ? AND ${MediaStore.Images.Media.SIZE} > 0"
        } else {
            "${MediaStore.Images.Media.SIZE} > 0"
        }
        val selectionArgs = if (hasWindow) arrayOf(minSec.toString(), maxSec.toString()) else null
        val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

        val candidates = mutableListOf<MediaStoreImageCandidate>()
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val modIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else -1
                @Suppress("DEPRECATION")
                val dataIdx = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                } else -1

                while (cursor.moveToNext() && candidates.size < 30) {
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
                    if (isExcludedViewOnceFileOrDirName(name)) continue
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    if (size <= 0L) continue
                    val modMillis = if (modIdx >= 0) cursor.getLong(modIdx) * 1000L else 0L
                    if (hasWindow && kotlin.math.abs(modMillis - targetTimestamp) > windowMillis + 1_000L) continue
                    val pathInfo = when {
                        relIdx >= 0 -> cursor.getString(relIdx)
                        dataIdx >= 0 -> cursor.getString(dataIdx)
                        else -> null
                    }
                    if (!isEligibleWhatsAppMediaStoreImagePath(pathInfo, name, packageName)) continue
                    val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    candidates.add(
                        MediaStoreImageCandidate(
                            contentUri = contentUri,
                            name = name,
                            modMillis = modMillis,
                            sizeBytes = size,
                            dataPath = pathInfo
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: Throwable) {
            return emptyList()
        }

        return candidates.sortedWith(
            compareBy<MediaStoreImageCandidate> { if (targetTimestamp > 0L) kotlin.math.abs(it.modMillis - targetTimestamp) else 0L }
                .thenByDescending { it.modMillis }
        )
    }

    internal fun isEligibleWhatsAppMediaStoreImagePath(
        relativeOrDataPath: String?,
        fileName: String,
        packageName: String
    ): Boolean {
        if (isExcludedViewOnceFileOrDirName(fileName)) return false
        if (NotificationMediaExtractor.isAvatarOrDpPath(fileName) ||
            NotificationMediaExtractor.isAvatarOrDpPath(relativeOrDataPath)
        ) {
            return false
        }
        val mime = MediaHelper.getMimeType(fileName)
        if (!MediaHelper.isSupportedMedia(fileName, mime) ||
            MediaHelper.determineMediaType(mime, fileName) != MediaFileEntity.TYPE_IMAGE
        ) {
            return false
        }
        val normPath = relativeOrDataPath.orEmpty().replace('\\', '/').trim()
        if (normPath.isEmpty()) return false
        val lowerPath = normPath.lowercase()
        val segments = lowerPath.split('/').filter { it.isNotBlank() }
        if (segments.any {
                it == "sent" || it == "profile" || it == "profile pictures" ||
                    it == "avatar" || it == "avatars" || it == ".statuses" ||
                    it.startsWith(".")
            }
        ) {
            return false
        }
        if (lowerPath.contains("sticker") || lowerPath.contains("wallpaper")) {
            return false
        }
        val isWaBusinessPath = lowerPath.contains("whatsapp business images") ||
            lowerPath.contains("com.whatsapp.w4b")
        val isWaPersonalPath = lowerPath.contains("whatsapp images") && !isWaBusinessPath
        return when (packageName) {
            NotificationMessageEntity.PKG_WHATSAPP_BUSINESS -> isWaBusinessPath
            NotificationMessageEntity.PKG_WHATSAPP -> isWaPersonalPath
            else -> isWaPersonalPath || isWaBusinessPath
        }
    }

    private fun isExcludedViewOnceFileOrDirName(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(".")) return true
        val lower = trimmed.lowercase()
        return lower == "sent" ||
            lower == "profile" ||
            lower == "profile pictures" ||
            lower == "avatar" ||
            lower == "avatars" ||
            lower == ".statuses" ||
            lower.endsWith(".tmp") ||
            lower.endsWith(".enc") ||
            lower.endsWith(".download") ||
            lower.endsWith(".crdownload")
    }

    private fun sha256HexBytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun loadRgbGridFromFile(file: File): IntArray? {
        return try {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            try {
                computeRgbGrid16x16(bmp)
            } finally {
                bmp.recycle()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isBytesSimilarToAvatarGrid(bytes: ByteArray, avatarGrid: IntArray): Boolean {
        return try {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
            try {
                val grid = computeRgbGrid16x16(bmp) ?: return false
                NotificationMediaExtractor.areRgbGridsSimilar(grid, avatarGrid)
            } finally {
                bmp.recycle()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun computeRgbGrid16x16(bitmap: Bitmap): IntArray? {
        return try {
            val side = 16
            val scaled = if (bitmap.width == side && bitmap.height == side) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, side, side, true)
            }
            try {
                val pixels = IntArray(side * side)
                scaled.getPixels(pixels, 0, side, 0, 0, side, side)
                pixels
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        } catch (_: Throwable) {
            null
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
    ): String? = findPlayableAudioResult(
        timestamp = timestamp,
        conversationTitle = conversationTitle,
        packageName = packageName
    ).filePath

    /**
     * Captures a newly downloaded WhatsApp Voice Note matching [timestampMillis] within [windowMillis]
     * (default ±30s), copies it immediately into `context.filesDir/voice_notes/`, registers it in
     * `media_files`, and attaches its local path to [messageId] if provided.
     */
    suspend fun captureVoiceNoteInWindow(
        timestampMillis: Long,
        conversationTitle: String? = null,
        packageName: String? = null,
        messageId: Long? = null,
        windowMillis: Long = VOICE_NOTE_ARRIVAL_WINDOW_MS
    ): String? = withContext(Dispatchers.IO) {
        if (packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
            return@withContext null
        }

        val notifDao = notificationDao
        if (messageId != null && messageId > 0L && notifDao != null) {
            val existingMsg = notifDao.getById(messageId)
            val savedPath = existingMsg?.thumbnailPath
            if (!savedPath.isNullOrBlank() &&
                NotificationMediaExtractor.isPlayableAudioPath(savedPath) &&
                File(savedPath).let { it.exists() && it.length() > 0L }
            ) {
                return@withContext savedPath
            }
        }

        val claimedPaths = notifDao?.getAllLinkedThumbnailPaths()?.toSet() ?: emptySet()
        val localFile = findAndCopyMatchingVoiceNoteToInternalStorage(
            targetTimestamp = timestampMillis,
            windowMillis = windowMillis,
            conversationTitle = conversationTitle,
            packageName = packageName,
            claimedPaths = claimedPaths,
            latestWeeklyOnly = false
        ) ?: return@withContext null

        val registered = registerLocalMediaFile(
            filePath = localFile.absolutePath,
            conversationTitle = conversationTitle,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_VOICE,
            timestamp = if (timestampMillis > 0L) timestampMillis else localFile.lastModified()
        )
        val storedPath = registered?.privateStoragePath ?: localFile.absolutePath

        if (messageId != null && messageId > 0L && notifDao != null) {
            attachVoiceNotePathToMessage(notifDao, messageId, storedPath)
        } else {
            linkMediaToNotification(
                filePath = storedPath,
                mediaType = MediaFileEntity.TYPE_AUDIO,
                dateAdded = if (timestampMillis > 0L) timestampMillis else localFile.lastModified(),
                conversationTitle = conversationTitle,
                relativePath = VOICE_NOTES_DIR_NAME
            )
        }
        storedPath
    }

    /**
     * Resolves a playable voice note with explicit permission checks, one-time weekly-subfolder scan
     * (±60s fallback on tap), immediate copy to `filesDir/voice_notes/`, and a hard timeout guard so
     * the UI never hangs on "Finding voice note...".
     */
    suspend fun findPlayableAudioResult(
        timestamp: Long,
        conversationTitle: String? = null,
        packageName: String? = null,
        existingPath: String? = null,
        messageId: Long? = null,
        timeoutMillis: Long = VOICE_NOTE_LOOKUP_TIMEOUT_MS
    ): VoiceNoteLookupResult = withContext(Dispatchers.IO) {
        if (!existingPath.isNullOrBlank() && NotificationMediaExtractor.isPlayableAudioPath(existingPath)) {
            if (existingPath.startsWith("content://")) {
                return@withContext VoiceNoteLookupResult(filePath = existingPath)
            }
            val existingFile = File(existingPath)
            if (existingFile.exists() && existingFile.length() > 0L) {
                return@withContext VoiceNoteLookupResult(filePath = existingFile.absolutePath)
            }
        }

        val notifDao = notificationDao
        if (messageId != null && messageId > 0L && notifDao != null) {
            val savedPath = notifDao.getById(messageId)?.thumbnailPath
            if (!savedPath.isNullOrBlank() && NotificationMediaExtractor.isPlayableAudioPath(savedPath)) {
                val savedFile = File(savedPath)
                if (savedPath.startsWith("content://") || (savedFile.exists() && savedFile.length() > 0L)) {
                    return@withContext VoiceNoteLookupResult(filePath = savedPath)
                }
            }
        }

        val timedResult = withTimeoutOrNull(timeoutMillis) {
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
                    val claimedPaths = notifDao?.getAllLinkedThumbnailPaths()?.toSet() ?: emptySet()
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
                        !p.isNullOrBlank() && p !in claimedPaths && File(p).let {
                            it.exists() && it.length() > 0L && NotificationMediaExtractor.isPlayableAudioPath(it.name)
                        }
                    } ?: pool.firstOrNull { candidate ->
                        val p = candidate.privateStoragePath
                        !p.isNullOrBlank() && File(p).let {
                            it.exists() && it.length() > 0L && NotificationMediaExtractor.isPlayableAudioPath(it.name)
                        }
                    } ?: pool.firstOrNull { candidate ->
                        candidate.uriString.startsWith("content://") && NotificationMediaExtractor.isPlayableAudioPath(candidate.fileName)
                    }

                    chosen?.privateStoragePath ?: chosen?.uriString?.takeIf {
                        it.startsWith("content://") && NotificationMediaExtractor.isPlayableAudioPath(chosen.fileName)
                    }
                } else null
            }

            checkDbForAudio()?.let { dbAudioPath ->
                if (messageId != null && messageId > 0L && notifDao != null) {
                    attachVoiceNotePathToMessage(notifDao, messageId, dbAudioPath)
                }
                return@withTimeoutOrNull VoiceNoteLookupResult(filePath = dbAudioPath)
            }

            if (packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
                return@withTimeoutOrNull VoiceNoteLookupResult(
                    filePath = null,
                    errorMessage = "Instagram voice note audio was not exposed in the notification"
                )
            }

            val accessStatus = getVoiceNoteAccessStatus()
            if (!accessStatus.hasAnyAccess) {
                return@withTimeoutOrNull VoiceNoteLookupResult(
                    filePath = null,
                    missingPermission = true,
                    accessStatus = accessStatus,
                    errorMessage = "Storage permission required to access WhatsApp Voice Notes."
                )
            }

            val claimedPaths = notifDao?.getAllLinkedThumbnailPaths()?.toSet() ?: emptySet()
            val copiedVoiceNote = findAndCopyMatchingVoiceNoteToInternalStorage(
                targetTimestamp = timestamp,
                windowMillis = VOICE_NOTE_TAP_WINDOW_MS,
                conversationTitle = conversationTitle,
                packageName = packageName,
                claimedPaths = claimedPaths,
                latestWeeklyOnly = true,
                allowMediaStore = accessStatus.hasMediaAudioPermission
            )

            if (copiedVoiceNote != null && copiedVoiceNote.exists() && copiedVoiceNote.length() > 0L) {
                val registered = registerLocalMediaFile(
                    filePath = copiedVoiceNote.absolutePath,
                    conversationTitle = conversationTitle,
                    mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_VOICE,
                    timestamp = if (timestamp > 0L) timestamp else copiedVoiceNote.lastModified()
                )
                val finalPath = registered?.privateStoragePath ?: copiedVoiceNote.absolutePath
                if (messageId != null && messageId > 0L && notifDao != null) {
                    attachVoiceNotePathToMessage(notifDao, messageId, finalPath)
                }
                return@withTimeoutOrNull VoiceNoteLookupResult(
                    filePath = finalPath,
                    accessStatus = accessStatus
                )
            }

            // One-time SAF audio archive pass if standard/fast copy didn't resolve yet
            val activeFolders = try {
                folderDao.getAutoScanFolders()
            } catch (_: Throwable) {
                emptyList()
            }
            if (activeFolders.isNotEmpty()) {
                try {
                    scanAndArchiveFolders(
                        targetMediaType = MediaFileEntity.TYPE_AUDIO,
                        urgentRecentOnlyMillis = if (timestamp > 0L) timestamp - VOICE_NOTE_TAP_WINDOW_MS else 0L
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Quick audio scan failed: ${e.message}")
                }
                checkDbForAudio()?.let { safDbPath ->
                    if (messageId != null && messageId > 0L && notifDao != null) {
                        attachVoiceNotePathToMessage(notifDao, messageId, safDbPath)
                    }
                    return@withTimeoutOrNull VoiceNoteLookupResult(
                        filePath = safDbPath,
                        accessStatus = accessStatus
                    )
                }
            }

            if (!accessStatus.hasDirectVoiceNotesAccess) {
                return@withTimeoutOrNull VoiceNoteLookupResult(
                    filePath = null,
                    missingPermission = true,
                    accessStatus = accessStatus,
                    errorMessage = "WhatsApp Voice Notes folder requires All Files Access or folder permission."
                )
            }

            VoiceNoteLookupResult(
                filePath = null,
                missingPermission = false,
                accessStatus = accessStatus,
                errorMessage = VOICE_NOTE_NOT_FOUND_MESSAGE
            )
        }

        if (timedResult == null) {
            return@withContext VoiceNoteLookupResult(
                filePath = null,
                timedOut = true,
                accessStatus = getVoiceNoteAccessStatus(),
                errorMessage = VOICE_NOTE_NOT_FOUND_MESSAGE
            )
        }
        timedResult
    }

    private suspend fun attachVoiceNotePathToMessage(
        notifDao: NotificationDao,
        messageId: Long,
        audioPath: String
    ) {
        try {
            val existing = notifDao.getById(messageId) ?: return
            val curThumb = existing.thumbnailPath
            val canReplace = curThumb.isNullOrBlank() ||
                !NotificationMediaExtractor.isPlayableAudioPath(curThumb) ||
                !File(curThumb).let { it.exists() && it.length() > 0L }
            if (canReplace) {
                notifDao.update(
                    existing.copy(
                        thumbnailPath = audioPath,
                        mediaTypeHint = if (existing.mediaTypeHint == null || existing.mediaTypeHint == NotificationMessageEntity.MEDIA_HINT_NONE) {
                            NotificationMessageEntity.MEDIA_HINT_VOICE
                        } else {
                            existing.mediaTypeHint
                        }
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed attaching voice note path to message $messageId: ${e.message}")
        }
    }

    private suspend fun findAndCopyMatchingVoiceNoteToInternalStorage(
        targetTimestamp: Long,
        windowMillis: Long,
        conversationTitle: String?,
        packageName: String?,
        claimedPaths: Set<String>,
        latestWeeklyOnly: Boolean,
        allowMediaStore: Boolean = false
    ): File? {
        // 1. Standard Android 11+ & Legacy storage paths (including weekly YYYYWW subfolders)
        val stdDirs = getStandardWhatsAppMediaDirs()
        val stdCandidates = collectVoiceNoteCandidatesFromStandardDirs(
            baseDirs = stdDirs,
            targetTimestamp = targetTimestamp,
            windowMillis = windowMillis,
            packageName = packageName,
            latestWeeklyOnly = latestWeeklyOnly
        )
        for (candidate in stdCandidates) {
            if (isSourceAudioAlreadyClaimed(candidate.name, candidate.length(), candidate.lastModified(), claimedPaths)) {
                continue
            }
            val copied = copyStreamToVoiceNotesDir(
                inputProvider = { candidate.inputStream() },
                rawFileName = candidate.name,
                timestampMillis = if (candidate.lastModified() > 0L) candidate.lastModified() else targetTimestamp
            )
            if (copied != null) return copied
        }

        // 2. SAF tree folders (newest weekly subfolder first, e.g. WhatsApp Voice Notes/202649/)
        val safFile = findAndCopyVoiceNoteFromSafFolders(
            targetTimestamp = targetTimestamp,
            windowMillis = windowMillis,
            claimedPaths = claimedPaths
        )
        if (safFile != null) return safFile

        // 3. MediaStore Audio fallback when READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE is granted
        if (allowMediaStore) {
            return findAndCopyVoiceNoteFromMediaStore(
                targetTimestamp = targetTimestamp,
                windowMillis = windowMillis,
                claimedPaths = claimedPaths
            )
        }

        return null
    }

    private suspend fun isSourceAudioAlreadyClaimed(
        fileName: String,
        sizeBytes: Long,
        lastModifiedMillis: Long,
        claimedPaths: Set<String>
    ): Boolean {
        if (claimedPaths.isEmpty() || sizeBytes <= 0L || lastModifiedMillis <= 0L) return false
        return try {
            val existing = mediaDao.findByMetadata(fileName, sizeBytes, lastModifiedMillis)
            existing != null && !existing.privateStoragePath.isNullOrBlank() && existing.privateStoragePath in claimedPaths
        } catch (_: Throwable) {
            false
        }
    }

    internal fun resolveVoiceNoteAudioRoots(baseDir: File, packageName: String?): List<File> {
        val orderedNames = if (packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS) {
            listOf(
                "WhatsApp Business Voice Notes",
                "WhatsApp Business Audio",
                "WhatsApp Voice Notes",
                "WhatsApp Audio"
            )
        } else {
            listOf(
                "WhatsApp Voice Notes",
                "WhatsApp Audio",
                "WhatsApp Business Voice Notes",
                "WhatsApp Business Audio"
            )
        }
        val list = mutableListOf<File>()
        if (baseDir.name.contains("Voice Notes", ignoreCase = true) ||
            baseDir.name.contains("Audio", ignoreCase = true)
        ) {
            list.add(baseDir)
        }
        orderedNames.forEach { name -> list.add(File(baseDir, name)) }
        return list.distinctBy { it.absolutePath }
    }

    internal fun collectVoiceNoteCandidatesFromStandardDirs(
        baseDirs: List<File>,
        targetTimestamp: Long,
        windowMillis: Long,
        packageName: String? = null,
        latestWeeklyOnly: Boolean = false
    ): List<File> {
        val candidates = mutableListOf<File>()
        for (baseDir in baseDirs) {
            val roots = resolveVoiceNoteAudioRoots(baseDir, packageName)
            for (root in roots) {
                if (!root.exists() || !root.canRead() || !root.isDirectory) continue
                val children = root.listFiles() ?: continue

                // Any direct audio files (e.g. WhatsApp Audio root)
                children.filter { file ->
                    file.isFile &&
                        !file.name.startsWith(".") &&
                        file.length() > 0L &&
                        NotificationMediaExtractor.isPlayableAudioPath(file.name)
                }.forEach { candidates.add(it) }

                // Traverse weekly subfolders newest-first (e.g. 202649 before 202648), skipping Sent/
                val subDirs = children.filter { dir ->
                    dir.isDirectory &&
                        !dir.name.startsWith(".") &&
                        !dir.name.equals("Sent", ignoreCase = true) &&
                        !dir.name.equals(".Statuses", ignoreCase = true)
                }.sortedByDescending { it.name }

                val dirsToScan = if (latestWeeklyOnly) subDirs.take(3) else subDirs
                for (subDir in dirsToScan) {
                    collectAudioFromSubtree(subDir, depth = 1, maxDepth = 3, out = candidates)
                }
            }
        }

        val filtered = candidates.filter { file ->
            if (targetTimestamp <= 0L || windowMillis <= 0L) {
                true
            } else {
                kotlin.math.abs(file.lastModified() - targetTimestamp) <= windowMillis
            }
        }

        return filtered.sortedWith(
            compareByDescending<File> { it.extension.equals("opus", ignoreCase = true) }
                .thenBy { if (targetTimestamp > 0L) kotlin.math.abs(it.lastModified() - targetTimestamp) else 0L }
                .thenByDescending { it.lastModified() }
        )
    }

    private fun collectAudioFromSubtree(dir: File, depth: Int, maxDepth: Int, out: MutableList<File>) {
        if (depth > maxDepth || !dir.exists() || !dir.canRead()) return
        val entries = dir.listFiles() ?: return
        for (entry in entries) {
            if (entry.name.startsWith(".")) continue
            if (entry.isFile && entry.length() > 0L && NotificationMediaExtractor.isPlayableAudioPath(entry.name)) {
                out.add(entry)
            } else if (entry.isDirectory &&
                depth < maxDepth &&
                !entry.name.equals("Sent", ignoreCase = true) &&
                !entry.name.equals(".Statuses", ignoreCase = true)
            ) {
                collectAudioFromSubtree(entry, depth + 1, maxDepth, out)
            }
        }
    }

    private data class SafAudioMatch(
        val treeUri: Uri,
        val docUri: Uri,
        val name: String,
        val lastModified: Long,
        val sizeBytes: Long
    )

    private suspend fun findAndCopyVoiceNoteFromSafFolders(
        targetTimestamp: Long,
        windowMillis: Long,
        claimedPaths: Set<String>
    ): File? {
        val folders = try {
            folderDao.getAutoScanFolders()
        } catch (_: Throwable) {
            return null
        }
        if (folders.isEmpty()) return null

        val matches = mutableListOf<SafAudioMatch>()
        for (folder in folders) {
            val treeUri = try {
                Uri.parse(folder.treeUriString)
            } catch (_: Throwable) {
                continue
            }
            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (_: Throwable) {
                continue
            }
            val rootDirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            collectSafAudioCandidates(
                treeUri = treeUri,
                dirUri = rootDirUri,
                dirName = folder.displayName,
                depth = 0,
                maxDepth = 3,
                targetTimestamp = targetTimestamp,
                windowMillis = windowMillis,
                out = matches
            )
        }

        val sorted = matches.sortedWith(
            compareByDescending<SafAudioMatch> { it.name.endsWith(".opus", ignoreCase = true) }
                .thenBy { if (targetTimestamp > 0L) kotlin.math.abs(it.lastModified - targetTimestamp) else 0L }
                .thenByDescending { it.lastModified }
        )

        for (match in sorted) {
            if (isSourceAudioAlreadyClaimed(match.name, match.sizeBytes, match.lastModified, claimedPaths)) {
                continue
            }
            val copied = copyStreamToVoiceNotesDir(
                inputProvider = { context.contentResolver.openInputStream(match.docUri) },
                rawFileName = match.name,
                timestampMillis = if (match.lastModified > 0L) match.lastModified else targetTimestamp
            )
            if (copied != null) return copied
        }
        return null
    }

    private fun collectSafAudioCandidates(
        treeUri: Uri,
        dirUri: Uri,
        dirName: String,
        depth: Int,
        maxDepth: Int,
        targetTimestamp: Long,
        windowMillis: Long,
        out: MutableList<SafAudioMatch>
    ) {
        if (depth > maxDepth) return
        val childrenUri = try {
            val docId = DocumentsContract.getDocumentId(dirUri)
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        } catch (_: Throwable) {
            return
        }
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )
        val subDirs = mutableListOf<Pair<String, String>>()
        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    val childId = if (idIdx >= 0) cursor.getString(idIdx) ?: continue else continue
                    val childName = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
                    if (childName.startsWith(".")) continue
                    val childMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
                    val childMod = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                    val childSize = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L

                    if (childMime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        val isRelevantBranch = if (depth == 0 && (dirName.equals("Media", ignoreCase = true) || dirName.contains("WhatsApp", ignoreCase = true) && !dirName.contains("Voice", ignoreCase = true) && !dirName.contains("Audio", ignoreCase = true))) {
                            childName.contains("Voice Notes", ignoreCase = true) || childName.contains("Audio", ignoreCase = true)
                        } else {
                            !childName.equals("Sent", ignoreCase = true) && !childName.equals(".Statuses", ignoreCase = true)
                        }
                        if (isRelevantBranch) {
                            subDirs.add(childId to childName)
                        }
                    } else if (childSize > 0L && NotificationMediaExtractor.isPlayableAudioPath(childName)) {
                        val inWindow = targetTimestamp <= 0L || windowMillis <= 0L ||
                            kotlin.math.abs(childMod - targetTimestamp) <= windowMillis
                        if (inWindow) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            out.add(SafAudioMatch(treeUri, fileUri, childName, childMod, childSize))
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            return
        }

        // Traverse newest weekly subfolders (e.g. 202649) first
        subDirs.sortedByDescending { it.second }
            .take(4)
            .forEach { (childId, childName) ->
                val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                collectSafAudioCandidates(
                    treeUri = treeUri,
                    dirUri = childUri,
                    dirName = childName,
                    depth = depth + 1,
                    maxDepth = maxDepth,
                    targetTimestamp = targetTimestamp,
                    windowMillis = windowMillis,
                    out = out
                )
            }
    }

    private suspend fun findAndCopyVoiceNoteFromMediaStore(
        targetTimestamp: Long,
        windowMillis: Long,
        claimedPaths: Set<String>
    ): File? {
        val minSec = if (targetTimestamp > 0L && windowMillis > 0L) (targetTimestamp - windowMillis) / 1000L else 0L
        val maxSec = if (targetTimestamp > 0L && windowMillis > 0L) (targetTimestamp + windowMillis) / 1000L else Long.MAX_VALUE
        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.DATE_MODIFIED)
            add(MediaStore.Audio.Media.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        val selection = if (minSec > 0L) {
            "${MediaStore.Audio.Media.DATE_MODIFIED} >= ? AND ${MediaStore.Audio.Media.DATE_MODIFIED} <= ?"
        } else null
        val selectionArgs = if (minSec > 0L) arrayOf(minSec.toString(), maxSec.toString()) else null
        val sortOrder = "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"

        data class MsAudio(val uri: Uri, val name: String, val modMillis: Long, val size: Long, val isWhatsApp: Boolean)
        val candidates = mutableListOf<MsAudio>()
        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val modIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                } else -1
                while (cursor.moveToNext() && candidates.size < 25) {
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
                    if (!NotificationMediaExtractor.isPlayableAudioPath(name)) continue
                    val modMillis = if (modIdx >= 0) cursor.getLong(modIdx) * 1000L else 0L
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val rel = if (relIdx >= 0) cursor.getString(relIdx) ?: "" else ""
                    if (size <= 0L || rel.contains("/Sent", ignoreCase = true)) continue
                    val isWa = rel.contains("WhatsApp", ignoreCase = true) || name.startsWith("PTT-", ignoreCase = true)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    candidates.add(MsAudio(contentUri, name, modMillis, size, isWa))
                }
            }
        } catch (_: Throwable) {
            return null
        }

        val ordered = candidates.sortedWith(
            compareByDescending<MsAudio> { it.isWhatsApp }
                .thenByDescending { it.name.endsWith(".opus", ignoreCase = true) }
                .thenBy { if (targetTimestamp > 0L) kotlin.math.abs(it.modMillis - targetTimestamp) else 0L }
        )
        for (item in ordered) {
            if (isSourceAudioAlreadyClaimed(item.name, item.size, item.modMillis, claimedPaths)) {
                continue
            }
            val copied = copyStreamToVoiceNotesDir(
                inputProvider = { context.contentResolver.openInputStream(item.uri) },
                rawFileName = item.name,
                timestampMillis = if (item.modMillis > 0L) item.modMillis else targetTimestamp
            )
            if (copied != null) return copied
        }
        return null
    }

    private fun copyStreamToVoiceNotesDir(
        inputProvider: () -> java.io.InputStream?,
        rawFileName: String,
        timestampMillis: Long
    ): File? {
        val voiceDir = getVoiceNotesStorageDir()
        val sanitized = MediaHelper.sanitizeFileName(rawFileName).let { clean ->
            if (clean.contains('.')) clean else "$clean.opus"
        }
        val stamp = if (timestampMillis > 0L) timestampMillis else System.currentTimeMillis()
        val tempFile = File(voiceDir, "temp_${System.currentTimeMillis()}_$sanitized")
        return try {
            var bytesWritten = 0L
            val input = inputProvider() ?: return null
            input.use { stream ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(8192)
                    var read: Int
                    while (stream.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        bytesWritten += read
                    }
                    output.flush()
                }
            }
            if (bytesWritten <= 0L || !tempFile.exists()) {
                tempFile.delete()
                return null
            }
            var finalFile = File(voiceDir, "${stamp}_$sanitized")
            if (finalFile.exists()) {
                finalFile = File(voiceDir, "${stamp}_${System.nanoTime() % 100000}_$sanitized")
            }
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            if (timestampMillis > 0L) {
                try {
                    finalFile.setLastModified(timestampMillis)
                } catch (_: Throwable) {}
            }
            finalFile
        } catch (e: Exception) {
            Log.w(TAG, "Failed copying voice note to internal storage: ${e.message}")
            if (tempFile.exists()) {
                try { tempFile.delete() } catch (_: Throwable) {}
            }
            null
        }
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
        const val VOICE_NOTES_DIR_NAME = "voice_notes"
        const val VOICE_NOTE_ARRIVAL_WINDOW_MS = 30_000L
        const val VIEW_ONCE_ARRIVAL_WINDOW_MS = 15_000L
        const val VOICE_NOTE_TAP_WINDOW_MS = 60_000L
        const val VOICE_NOTE_LOOKUP_TIMEOUT_MS = 12_000L
        const val VOICE_NOTE_NOT_FOUND_MESSAGE = "Voice note not found — make sure WhatsApp media auto-download is enabled"
        const val STRICT_LINK_WINDOW_MS = 25_000L
    }
}
