package com.wamemory.app.data.repository

import android.content.Context
import android.net.Uri
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Manages permanent "Keep Forever (Vault)" protection for messages and media files.
 * Protected media files are stored inside dedicated `context.filesDir/vault/` storage and
 * skipped by all automated and bulk cleanup routines.
 */
class VaultManager(
    private val context: Context,
    private val notificationDao: NotificationDao,
    private val mediaDao: MediaDao
) {

    fun getVaultDir(): File = getVaultDirectory(context)

    fun isInsideVault(file: File): Boolean = isInsideVault(context, file)

    fun isInsideVaultPath(path: String?): Boolean = isInsideVaultPath(context, path)

    suspend fun setMessageProtected(
        messageId: Long,
        protect: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = withContext(Dispatchers.IO) {
        val updated = notificationDao.toggleProtection(
            id = messageId,
            isProtected = protect,
            protectedAt = if (protect) nowMillis else null
        )
        updated > 0
    }

    suspend fun protectMedia(
        mediaId: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): MediaFileEntity? = withContext(Dispatchers.IO) {
        val media = mediaDao.getById(mediaId) ?: return@withContext null
        val vaultDir = getVaultDirectory(context)

        val currentFile = media.privateStoragePath
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.exists() && it.isFile && it.length() > 0L }

        val targetPath: String? = when {
            currentFile != null && isInsideVault(context, currentFile) -> {
                currentFile.absolutePath
            }
            else -> {
                val safeName = media.fileName
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .ifBlank { "vault_${media.id}" }
                val destFile = File(vaultDir, "vault_${media.id}_${nowMillis}_$safeName")
                val copied = copyToTargetFile(media, currentFile, destFile)
                if (copied) {
                    // Clean up redundant non-vault app-private copy if owned inside app dirs
                    if (currentFile != null && !isInsideVault(context, currentFile) && isAppOwnedFile(currentFile)) {
                        try { currentFile.delete() } catch (_: Throwable) {}
                    }
                    destFile.absolutePath
                } else {
                    media.privateStoragePath
                }
            }
        }

        val hasPrivatePath = !targetPath.isNullOrBlank()
        mediaDao.updateProtectionWithPath(
            id = media.id,
            isProtected = true,
            protectedAt = nowMillis,
            privateStoragePath = targetPath,
            isArchivedToPrivate = hasPrivatePath || media.isArchivedToPrivate
        )
        mediaDao.getById(media.id) ?: media.copy(
            isProtected = true,
            protectedAt = nowMillis,
            privateStoragePath = targetPath,
            isArchivedToPrivate = hasPrivatePath || media.isArchivedToPrivate
        )
    }

    suspend fun unprotectMedia(mediaId: Long): MediaFileEntity? = withContext(Dispatchers.IO) {
        val media = mediaDao.getById(mediaId) ?: return@withContext null
        val currentFile = media.privateStoragePath
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.exists() && it.isFile }

        if (currentFile != null && isInsideVault(context, currentFile)) {
            val regularDir = File(
                context.getExternalFilesDir(null) ?: context.filesDir,
                "archived_media/${media.mediaType}"
            ).apply { if (!exists()) mkdirs() }
            val safeName = media.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { currentFile.name }
            val destFile = File(regularDir, "${media.id}_$safeName")
            val movedBack = copyFileSafely(currentFile, destFile)
            if (movedBack) {
                try { currentFile.delete() } catch (_: Throwable) {}
                mediaDao.updateProtectionWithPath(
                    id = media.id,
                    isProtected = false,
                    protectedAt = null,
                    privateStoragePath = destFile.absolutePath,
                    isArchivedToPrivate = true
                )
            } else {
                mediaDao.toggleProtection(media.id, isProtected = false, protectedAt = null)
            }
        } else {
            mediaDao.toggleProtection(media.id, isProtected = false, protectedAt = null)
        }
        mediaDao.getById(media.id) ?: media.copy(isProtected = false, protectedAt = null)
    }

    suspend fun toggleMediaProtected(mediaId: Long, protect: Boolean): MediaFileEntity? {
        return if (protect) protectMedia(mediaId) else unprotectMedia(mediaId)
    }

    private fun copyToTargetFile(
        media: MediaFileEntity,
        existingPrivateFile: File?,
        destFile: File
    ): Boolean {
        if (existingPrivateFile != null) {
            return copyFileSafely(existingPrivateFile, destFile)
        }
        return try {
            val uri = Uri.parse(media.uriString)
            val input = context.contentResolver.openInputStream(uri) ?: return false
            val tmpFile = File(destFile.parentFile, "${destFile.name}.tmp")
            input.use { src ->
                FileOutputStream(tmpFile).use { out ->
                    src.copyTo(out)
                }
            }
            if (tmpFile.exists() && tmpFile.length() > 0L) {
                if (destFile.exists()) destFile.delete()
                tmpFile.renameTo(destFile)
            } else {
                tmpFile.delete()
                false
            }
        } catch (t: Throwable) {
            AppLog.w(TAG, "Failed to copy URI media into vault: ${t.message}")
            false
        }
    }

    private fun copyFileSafely(source: File, destFile: File): Boolean {
        return try {
            val tmpFile = File(destFile.parentFile, "${destFile.name}.tmp")
            source.inputStream().use { input ->
                FileOutputStream(tmpFile).use { out ->
                    input.copyTo(out)
                }
            }
            if (tmpFile.exists() && tmpFile.length() > 0L) {
                if (destFile.exists()) destFile.delete()
                tmpFile.renameTo(destFile)
            } else {
                tmpFile.delete()
                false
            }
        } catch (t: Throwable) {
            AppLog.w(TAG, "Failed to copy local file to vault/archive: ${t.message}")
            false
        }
    }

    private fun isAppOwnedFile(file: File): Boolean {
        return try {
            val canonical = file.canonicalPath
            val internalRoot = context.filesDir.canonicalPath
            val externalRoot = context.getExternalFilesDir(null)?.canonicalPath
            canonical.startsWith(internalRoot) || (externalRoot != null && canonical.startsWith(externalRoot))
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val TAG = "VaultManager"
        const val VAULT_DIR_NAME = "vault"

        fun getVaultDirectory(context: Context): File =
            File(context.filesDir, VAULT_DIR_NAME).apply {
                if (!exists()) mkdirs()
            }

        fun isInsideVault(context: Context, file: File): Boolean {
            return try {
                val vaultRoot = File(context.filesDir, VAULT_DIR_NAME).canonicalPath
                val target = file.canonicalPath
                target == vaultRoot || target.startsWith("$vaultRoot${File.separator}")
            } catch (_: Throwable) {
                false
            }
        }

        fun isInsideVaultPath(context: Context, path: String?): Boolean {
            if (path.isNullOrBlank()) return false
            return isInsideVault(context, File(path))
        }
    }
}
