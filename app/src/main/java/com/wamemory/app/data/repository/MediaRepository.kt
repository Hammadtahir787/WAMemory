package com.wamemory.app.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import android.os.Environment
import com.wamemory.app.data.local.dao.FolderSubscriptionDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.MediaStorageSummary
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.util.AppLog
import com.wamemory.app.util.MediaHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

class MediaRepository(
    private val context: Context,
    private val mediaDao: MediaDao,
    private val folderDao: FolderSubscriptionDao,
    private val notificationDao: NotificationDao? = null
) {

    val allMedia: Flow<List<MediaFileEntity>> = mediaDao.getAllMedia()
    val storageSummary: Flow<MediaStorageSummary> = mediaDao.getStorageSummary()
    val folderSubscriptions: Flow<List<FolderSubscriptionEntity>> = folderDao.getAllFolders()

    init {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                mediaDao.fixMismatchedImageVideoRecords()
            } catch (_: Exception) {}
        }
    }

    private val _lastDiagnostics = MutableStateFlow<MediaScanDiagnostics?>(null)
    val lastDiagnostics: StateFlow<MediaScanDiagnostics?> = _lastDiagnostics.asStateFlow()

    fun getMediaByType(type: String): Flow<List<MediaFileEntity>> {
        return mediaDao.getMediaByType(type)
    }

    fun searchMedia(query: String, mediaType: String?): Flow<List<MediaFileEntity>> {
        return mediaDao.searchMedia(query.trim(), mediaType)
    }

    suspend fun getMediaById(id: Long): MediaFileEntity? = withContext(Dispatchers.IO) {
        mediaDao.getById(id)
    }

    suspend fun findMediaByPath(path: String): MediaFileEntity? = withContext(Dispatchers.IO) {
        mediaDao.findByPath(path)
    }

    fun getMediaByConversation(conversation: String, mediaType: String? = null): Flow<List<MediaFileEntity>> {
        return mediaDao.getMediaByConversation(conversation, mediaType)
    }

    suspend fun addFolderSubscription(treeUri: Uri, displayName: String, folderType: String = "CUSTOM"): Long {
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

    suspend fun scanAndArchiveFolders(targetMediaType: String? = null): Int = withContext(Dispatchers.IO) {
        val activeFolders = folderDao.getAutoScanFolders()
        val diagnostics = MediaScanDiagnostics()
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
                targetMediaType = targetMediaType
            )
            folderDao.updateScanResult(folder.id, System.currentTimeMillis(), result.totalDiscovered)
            totalNewMediaArchived += result.newlyArchived
            Log.d(TAG, "Folder ${folder.id} (${folder.displayName}) scanned: discovered=${result.totalDiscovered}, newlyArchived=${result.newlyArchived}")
        }

        // Also scan standard WhatsApp media directories on device if accessible
        val stdDirs = getStandardWhatsAppMediaDirs()
        for (dir in stdDirs) {
            val res = scanStandardDirectory(dir, "", diagnostics, targetMediaType)
            totalNewMediaArchived += res.newlyArchived
        }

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

    /**
     * Traverses a SAF directory tree, using direct fast cursor queries with DocumentFile fallback.
     */
    private suspend fun scanDirectory(
        treeUri: Uri,
        dirUri: Uri,
        relativePath: String,
        diagnostics: MediaScanDiagnostics,
        targetMediaType: String? = null
    ): ScanFolderResult {
        var totalDiscovered = 0
        var newlyArchived = 0

        var cursorQueriedSuccessfully = false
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
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )

            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                cursorQueriedSuccessfully = true
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val childDocId = if (idIdx >= 0) cursor.getString(idIdx) else null ?: continue
                    val rawName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val childMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    val childMod = if (modIdx >= 0) cursor.getLong(modIdx) else 0L

                    // Resolve clean file name, falling back to document ID if name query was null
                    val resolvedName = MediaHelper.cleanFileName(rawName).ifBlank {
                        val fallbackCandidate = childDocId.substringAfterLast('/').substringAfterLast("%2F")
                        MediaHelper.cleanFileName(fallbackCandidate)
                    }

                    if (DocumentsContract.Document.MIME_TYPE_DIR == childMime) {
                        // Directory traversal: skip hidden folders like .trash, .statuses, .thumbnails
                        if (resolvedName.startsWith(".")) {
                            continue
                        }
                        if (targetMediaType == MediaFileEntity.TYPE_VIDEO) {
                            val lower = resolvedName.lowercase()
                            // If scanning only for videos, skip non-video folders
                            if (lower.contains("image") || lower.contains("photo") ||
                                lower.contains("audio") || lower.contains("voice") ||
                                lower.contains("sticker") || lower.contains("doc") ||
                                lower.contains("wallpaper") || lower.contains("gif")
                            ) {
                                continue
                            }
                        }
                        val subPath = if (relativePath.isEmpty()) resolvedName else "$relativePath/$resolvedName"
                        val childDirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                        val subResult = scanDirectory(treeUri, childDirUri, subPath, diagnostics, targetMediaType)
                        totalDiscovered += subResult.totalDiscovered
                        newlyArchived += subResult.newlyArchived
                    } else {
                        // Content file
                        if (targetMediaType == MediaFileEntity.TYPE_VIDEO) {
                            val lower = resolvedName.lowercase()
                            val isVid = childMime?.startsWith("video/") == true ||
                                    lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
                                    lower.endsWith(".3gp") || lower.endsWith(".mov") ||
                                    lower.endsWith(".webm") || lower.endsWith(".avi")
                            if (!isVid) {
                                continue
                            }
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
                        val childFileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                        val archived = processMediaFile(
                            uri = childFileUri,
                            rawFileName = resolvedName,
                            mimeTypeHint = childMime,
                            lastModifiedMillis = childMod,
                            relativePath = relativePath,
                            diagnostics = diagnostics
                        )
                        if (archived) {
                            newlyArchived++
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cursor query on $relativePath failed: ${e.message}; using DocumentFile fallback")
            cursorQueriedSuccessfully = false
        }

        if (!cursorQueriedSuccessfully) {
            // Fallback to DocumentFile traversal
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
                val subResult = scanDirectoryRecursiveDocumentFile(treeUri, dir, relativePath, diagnostics, targetMediaType)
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
        targetMediaType: String? = null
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
                if (resolvedName.startsWith(".")) {
                    continue
                }
                if (targetMediaType == MediaFileEntity.TYPE_VIDEO) {
                    val lower = resolvedName.lowercase()
                    if (lower.contains("image") || lower.contains("photo") ||
                        lower.contains("audio") || lower.contains("voice") ||
                        lower.contains("sticker") || lower.contains("doc") ||
                        lower.contains("wallpaper") || lower.contains("gif")
                    ) {
                        continue
                    }
                }
                val subPath = if (relativePath.isEmpty()) resolvedName else "$relativePath/$resolvedName"
                val subResult = scanDirectoryRecursiveDocumentFile(treeUri, file, subPath, diagnostics, targetMediaType)
                totalDiscovered += subResult.totalDiscovered
                newlyArchived += subResult.newlyArchived
            } else {
                val mimeType = file.type
                if (targetMediaType == MediaFileEntity.TYPE_VIDEO) {
                    val lower = resolvedName.lowercase()
                    val isVid = mimeType?.startsWith("video/") == true ||
                            lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
                            lower.endsWith(".3gp") || lower.endsWith(".mov") ||
                            lower.endsWith(".webm") || lower.endsWith(".avi")
                    if (!isVid) {
                        continue
                    }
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
                        diagnostics = diagnostics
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
            diagnostics = null
        )
    }

    /**
     * Primary media ingestion function. Copies the file into private storage, computes SHA-256,
     * prevents duplicate storage, and inserts the MediaFileEntity into Room DB with rich diagnostics.
     */
    suspend fun processMediaFile(
        uri: Uri,
        rawFileName: String?,
        mimeTypeHint: String?,
        lastModifiedMillis: Long,
        relativePath: String,
        diagnostics: MediaScanDiagnostics? = null
    ): Boolean = withContext(Dispatchers.IO) {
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

        // 1. Fast path: check if URI is already indexed and already points to an existing private file
        val existingByUri = mediaDao.findByUri(uri.toString())
        if (existingByUri != null && existingByUri.isArchivedToPrivate && !existingByUri.privateStoragePath.isNullOrBlank()) {
            val privateFile = File(existingByUri.privateStoragePath)
            if (privateFile.exists() && privateFile.length() > 0L) {
                if (mediaType == MediaFileEntity.TYPE_IMAGE) {
                    diagnostics?.imagesSkippedAlreadyArchived?.let { diagnostics.imagesSkippedAlreadyArchived++ }
                }
                linkMediaToNotification(existingByUri.privateStoragePath, mediaType, existingByUri.dateAddedMillis)
                return@withContext false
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
            linkMediaToNotification(pathToLink, mediaType, dateAdded = if (lastModifiedMillis > 0) lastModifiedMillis else System.currentTimeMillis())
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
        linkMediaToNotification(finalPath, mediaType, dateAdded)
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

            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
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
        if (item != null) {
            item.privateStoragePath?.let { path ->
                val file = File(path)
                if (file.exists()) file.delete()
            }
            mediaDao.deleteById(id)
        }
    }

    suspend fun deleteMediaBatch(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        ids.forEach { id ->
            val item = mediaDao.getById(id)
            if (item != null) {
                item.privateStoragePath?.let { path ->
                    val file = File(path)
                    if (file.exists()) file.delete()
                }
                mediaDao.deleteById(id)
            }
        }
    }

    suspend fun clearAllMedia() = withContext(Dispatchers.IO) {
        val baseMediaDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "archived_media")
        if (baseMediaDir.exists()) {
            baseMediaDir.deleteRecursively()
        }
        mediaDao.deleteAll()
    }

    suspend fun getAllForBackup(): List<MediaFileEntity> {
        return mediaDao.getAllForBackup()
    }

    fun calculateChecksum(file: File): String? {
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

        val mimeType = MediaHelper.getMimeType(file.name)
        val isVideoExt = nameLower.endsWith(".mp4") || nameLower.endsWith(".mkv") || nameLower.endsWith(".3gp") || nameLower.endsWith(".webm") || nameLower.endsWith(".mov") || nameLower.endsWith(".avi")
        val isAudioExt = nameLower.endsWith(".opus") || nameLower.endsWith(".ogg") || nameLower.endsWith(".m4a") || nameLower.endsWith(".mp3") || nameLower.endsWith(".wav") || nameLower.endsWith(".aac")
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

        val checksum = calculateChecksum(file) ?: return@withContext null

        val existing = mediaDao.findByChecksum(checksum) ?: mediaDao.findByPath(file.absolutePath)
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

    fun getStandardWhatsAppMediaDirs(): List<File> {
        val extStorage = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            File(extStorage, "Android/media/com.whatsapp/WhatsApp/Media"),
            File(extStorage, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
            File(extStorage, "WhatsApp/Media")
        )
        return candidates.filter { it.exists() && it.canRead() }
    }

    private suspend fun scanStandardDirectory(
        dir: File,
        relativePath: String,
        diagnostics: MediaScanDiagnostics,
        targetMediaType: String? = null
    ): ScanFolderResult {
        var totalDiscovered = 0
        var newlyArchived = 0

        val files = dir.listFiles() ?: return ScanFolderResult(0, 0)
        for (file in files) {
            if (file.name.startsWith(".")) continue

            if (file.isDirectory) {
                if (targetMediaType == MediaFileEntity.TYPE_VIDEO) {
                    val lower = file.name.lowercase()
                    if (lower.contains("image") || lower.contains("photo") ||
                        lower.contains("audio") || lower.contains("voice") ||
                        lower.contains("sticker") || lower.contains("doc") ||
                        lower.contains("wallpaper") || lower.contains("gif")
                    ) {
                        continue
                    }
                }
                val subPath = if (relativePath.isEmpty()) file.name else "$relativePath/${file.name}"
                val subResult = scanStandardDirectory(file, subPath, diagnostics, targetMediaType)
                totalDiscovered += subResult.totalDiscovered
                newlyArchived += subResult.newlyArchived
            } else if (file.isFile) {
                val mimeType = MediaHelper.getMimeType(file.name)
                if (targetMediaType == MediaFileEntity.TYPE_VIDEO) {
                    val lower = file.name.lowercase()
                    val isVid = mimeType.startsWith("video/") ||
                            lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
                            lower.endsWith(".3gp") || lower.endsWith(".mov") ||
                            lower.endsWith(".webm") || lower.endsWith(".avi")
                    if (!isVid) {
                        continue
                    }
                }
                if (!MediaHelper.isSupportedMedia(file.name, mimeType)) continue

                totalDiscovered++
                val archived = processMediaFile(
                    uri = Uri.fromFile(file),
                    rawFileName = file.name,
                    mimeTypeHint = mimeType,
                    lastModifiedMillis = file.lastModified(),
                    relativePath = relativePath,
                    diagnostics = diagnostics
                )
                if (archived) {
                    newlyArchived++
                }
            }
        }
        return ScanFolderResult(totalDiscovered, newlyArchived)
    }

    private suspend fun linkMediaToNotification(filePath: String, mediaType: String, dateAdded: Long) {
        val notifDao = notificationDao ?: return
        try {
            val matchingMsg = notifDao.findMatchingMediaNotification(
                mediaType = mediaType,
                mediaTime = dateAdded,
                minTime = dateAdded - 120_000L,
                maxTime = dateAdded + 120_000L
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
                notifDao.update(matchingMsg.copy(thumbnailPath = filePath, mediaTypeHint = updatedHint))
                Log.i(TAG, "DIAGNOSTIC: Successfully linked $mediaType ($filePath) to notification message ID=${matchingMsg.id}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed linking media to notification: ${e.message}")
        }
    }

    /**
     * Resolves an actual viewable image file associated with a notification event.
     * Searches database archived media files as well as active SAF folders.
     */
    suspend fun findViewableImageForNotification(
        timestamp: Long,
        conversationTitle: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (timestamp <= 0L) return@withContext null
        // Match strictly within +/- 60 seconds of notification arrival
        val fromDb = mediaDao.findClosestMedia(
            mediaType = MediaFileEntity.TYPE_IMAGE,
            targetTime = timestamp,
            minTime = timestamp - 60_000L,
            maxTime = timestamp + 60_000L
        )

        if (fromDb != null) {
            val path = fromDb.privateStoragePath
            if (!path.isNullOrBlank() && File(path).let { it.exists() && it.length() > 0L }) {
                return@withContext path
            }
        }
        null
    }

    suspend fun syncAndRecalculateMedia(): SyncResult = withContext(Dispatchers.IO) {
        try {
            var newlyArchived = 0

            // 1. Index local media files from app private storage recursively (both notification_thumbnails and archived_media)
            val privateDirs = listOfNotNull(
                File(context.getExternalFilesDir(null) ?: context.filesDir, "notification_thumbnails"),
                File(context.filesDir, "notification_thumbnails"),
                File(context.getExternalFilesDir(null) ?: context.filesDir, "archived_media"),
                File(context.filesDir, "archived_media")
            ).distinct()

            for (dir in privateDirs) {
                if (dir.exists() && dir.canRead()) {
                    dir.walkTopDown().filter { it.isFile && it.length() > 0L }.forEach { f ->
                        val name = f.name.lowercase()
                        if (!name.endsWith("_icon.webp") && !name.endsWith("_large_icon_big.webp")) {
                            val entity = registerLocalMediaFile(f.absolutePath)
                            if (entity != null) newlyArchived++
                        }
                    }
                }
            }

            // 2. Index files referenced in notification_messages
            val notifDao = notificationDao
            val allNotifs = if (notifDao != null) notifDao.getAllNotificationsList() else emptyList()
            for (msg in allNotifs) {
                if (!msg.thumbnailPath.isNullOrBlank()) {
                    val f = File(msg.thumbnailPath)
                    if (f.exists() && f.length() > 0L) {
                        val entity = registerLocalMediaFile(
                            filePath = f.absolutePath,
                            conversationTitle = msg.conversationTitle,
                            mediaTypeHint = msg.mediaTypeHint,
                            timestamp = msg.timestamp
                        )
                        if (entity != null) newlyArchived++
                    }
                }
            }

            // 3. Scan standard device WhatsApp media directories if accessible
            val stdDirs = getStandardWhatsAppMediaDirs()
            val diagnostics = MediaScanDiagnostics()
            for (dir in stdDirs) {
                val res = scanStandardDirectory(dir, "", diagnostics)
                newlyArchived += res.newlyArchived
            }

            // 4. Scan configured SAF folders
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
                activeFolders.isEmpty() && stdDirs.isEmpty() -> "Sync complete: 0 media files found. Connect your WhatsApp Media folder in Settings to archive incoming photos and videos."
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
    }
}
