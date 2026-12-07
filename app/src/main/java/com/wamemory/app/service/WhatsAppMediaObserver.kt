package com.wamemory.app.service

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import com.wamemory.app.data.repository.MediaRepository
import com.wamemory.app.util.MediaHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Watches accessible WhatsApp and WhatsApp Business media directories (including
 * nested Voice Notes weekly subfolders such as 202649/) using FileObserver.
 *
 * When WhatsApp finishes writing a file (CLOSE_WRITE / MOVED_TO), this observer
 * archives it on Dispatchers.IO via MediaRepository.processMediaFile() so voice notes,
 * photos, and videos are preserved immediately before local cleanup or View Once expiration.
 */
class WhatsAppMediaObserver(
    private val mediaRepository: MediaRepository,
    private val context: Context? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val observers = ConcurrentHashMap<String, FileObserver>()
    private val safObservers = ConcurrentHashMap<String, ContentObserver>()
    private val recentEvents = ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastSafTriggerMillis: Long = 0L

    @Volatile
    private var isStarted = false

    fun start() {
        isStarted = true
        scope.launch {
            refreshWatchedFolders()
        }
    }

    fun stop() {
        isStarted = false
        observers.values.forEach { observer ->
            try {
                observer.stopWatching()
            } catch (_: Exception) {}
        }
        observers.clear()
        context?.contentResolver?.let { cr ->
            safObservers.values.forEach { obs ->
                try { cr.unregisterContentObserver(obs) } catch (_: Exception) {}
            }
        }
        safObservers.clear()
        recentEvents.clear()
    }

    fun syncSafObservers(treeUris: List<Uri>) {
        val ctx = context ?: return
        val cr = ctx.contentResolver
        for (treeUri in treeUris) {
            val key = treeUri.toString()
            if (safObservers.containsKey(key)) continue
            try {
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        onChange(selfChange, null)
                    }

                    override fun onChange(selfChange: Boolean, uri: Uri?) {
                        if (!isStarted) return
                        val now = System.currentTimeMillis()
                        if (now - lastSafTriggerMillis < 600L) return
                        lastSafTriggerMillis = now
                        scope.launch {
                            try {
                                mediaRepository.scanAndArchiveFolders(
                                    urgentRecentOnlyMillis = System.currentTimeMillis() - 5 * 60_000L
                                )
                            } catch (_: Exception) {}
                        }
                    }
                }
                cr.registerContentObserver(childrenUri, true, obs)
                safObservers[key] = obs
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register SAF ContentObserver for $treeUri: ${e.message}")
            }
        }
    }

    fun refreshWatchedFolders() {
        if (!isStarted) return

        val roots = collectWatchableRoots()
        roots.forEach { root ->
            watchRecursively(root, maxDepth = 3)
        }

        val ctx = context
        if (ctx != null) {
            scope.launch {
                try {
                    val activeTreeUris = mediaRepository.getActiveSubscriptionUris()
                    if (activeTreeUris.isNotEmpty()) {
                        syncSafObservers(activeTreeUris)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun collectWatchableRoots(): List<File> {
        val extStorage = Environment.getExternalStorageDirectory()
        val baseMediaDirs = listOf(
            File(extStorage, "Android/media/com.whatsapp/WhatsApp/Media"),
            File(extStorage, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
            File(extStorage, "WhatsApp/Media"),
            File(extStorage, "WhatsApp Business/Media")
        )

        val subDirNames = listOf(
            "WhatsApp Voice Notes",
            "WhatsApp Business Voice Notes",
            "WhatsApp Audio",
            "WhatsApp Business Audio",
            "WhatsApp Images",
            "WhatsApp Business Images",
            "WhatsApp Video",
            "WhatsApp Business Video"
        )

        val targets = mutableListOf<File>()
        for (base in baseMediaDirs) {
            if (!base.exists() || !base.canRead()) continue
            for (name in subDirNames) {
                val dir = File(base, name)
                if (dir.exists() && dir.isDirectory && dir.canRead()) {
                    targets.add(dir)
                }
            }
        }
        return targets.distinctBy { it.absolutePath }
    }

    private fun watchRecursively(dir: File, maxDepth: Int, depth: Int = 0) {
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return
        if (dir.name.startsWith(".")) return

        registerSingleDirectoryObserver(dir, remainingDepth = maxDepth - depth)

        if (depth < maxDepth) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.isDirectory && !child.name.startsWith(".")) {
                    watchRecursively(child, maxDepth, depth + 1)
                }
            }
        }
    }

    private fun registerSingleDirectoryObserver(dir: File, remainingDepth: Int) {
        val dirPath = dir.absolutePath
        if (observers.containsKey(dirPath)) return

        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.CREATE
        val observer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, mask) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(dir, event, path, remainingDepth)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(dirPath, mask) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(dir, event, path, remainingDepth)
                }
            }
        }

        try {
            observer.startWatching()
            observers[dirPath] = observer
        } catch (e: Exception) {
            Log.w(TAG, "Failed to watch directory $dirPath: ${e.message}")
        }
    }

    private fun handleFileEvent(parentDir: File, event: Int, relativeChildName: String?, remainingDepth: Int) {
        if (!isStarted || relativeChildName.isNullOrBlank()) return
        if (relativeChildName.startsWith(".") || relativeChildName.equals(".nomedia", ignoreCase = true)) return

        val targetFile = File(parentDir, relativeChildName)
        val cleanEvent = event and FileObserver.ALL_EVENTS

        if ((cleanEvent and FileObserver.CREATE) != 0 && targetFile.isDirectory && remainingDepth > 0) {
            // New weekly Voice Notes folder (e.g., 202649/) created -> start watching it immediately
            watchRecursively(targetFile, maxDepth = remainingDepth, depth = 0)
            return
        }

        val isWriteFinished = (cleanEvent and FileObserver.CLOSE_WRITE) != 0 ||
            (cleanEvent and FileObserver.MOVED_TO) != 0
        if (!isWriteFinished || !targetFile.isFile) return

        val canonicalPath = targetFile.absolutePath
        val now = System.currentTimeMillis()
        val lastSeen = recentEvents[canonicalPath] ?: 0L
        if (now - lastSeen < DEBOUNCE_WINDOW_MS) return
        recentEvents[canonicalPath] = now

        // Prune stale entries from debounce map periodically
        if (recentEvents.size > 512) {
            recentEvents.entries.removeIf { now - it.value > 60_000L }
        }

        scope.launch {
            try {
                // Allow filesystem metadata/size flush to settle briefly
                if (targetFile.length() == 0L) {
                    delay(250L)
                }
                if (!targetFile.exists() || !targetFile.canRead() || targetFile.length() <= 0L) return@launch

                val mimeType = MediaHelper.getMimeType(targetFile.name)
                if (!MediaHelper.isSupportedMedia(targetFile.name, mimeType)) return@launch

                val relativeFolder = "${parentDir.parentFile?.name.orEmpty()}/${parentDir.name}".trim('/')
                mediaRepository.processMediaFile(
                    uri = Uri.fromFile(targetFile),
                    rawFileName = targetFile.name,
                    mimeTypeHint = mimeType,
                    lastModifiedMillis = targetFile.lastModified(),
                    relativePath = relativeFolder,
                    diagnostics = null,
                    fileSizeHint = targetFile.length(),
                    indexedCache = null
                )
            } catch (e: Exception) {
                Log.w(TAG, "Error archiving observed file ${targetFile.name}: ${e.message}")
            }
        }
    }

    companion object {
        private const val TAG = "WhatsAppMediaObserver"
        private const val DEBOUNCE_WINDOW_MS = 1_500L
    }
}
