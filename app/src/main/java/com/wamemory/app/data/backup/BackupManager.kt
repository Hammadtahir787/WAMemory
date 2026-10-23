package com.wamemory.app.data.backup

import android.content.Context
import android.net.Uri
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.data.repository.MediaRepository
import com.wamemory.app.data.repository.NotificationRepository
import com.wamemory.app.data.security.KeystoreHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

data class BackupMetadata(
    val version: Int,
    val timestamp: Long,
    val messageCount: Int,
    val mediaCount: Int
)

class BackupManager(
    private val context: Context,
    private val notificationRepository: NotificationRepository,
    private val mediaRepository: MediaRepository
) {

    suspend fun createEncryptedBackup(outputStream: OutputStream, passphrase: String): BackupMetadata =
        withContext(Dispatchers.IO) {
            val messages = notificationRepository.getAllForBackup()
            val media = mediaRepository.getAllForBackup()

            val rootJson = JSONObject().apply {
                put("version", BACKUP_VERSION)
                put("timestamp", System.currentTimeMillis())

                val messagesArray = JSONArray()
                for (msg in messages) {
                    messagesArray.put(
                        JSONObject().apply {
                            put("packageName", msg.packageName)
                            put("conversationTitle", msg.conversationTitle)
                            put("senderName", msg.senderName)
                            put("messageText", msg.messageText)
                            put("timestamp", msg.timestamp)
                            put("postTimeMillis", msg.postTimeMillis)
                            put("isGroup", msg.isGroup)
                            put("groupTitle", msg.groupTitle ?: JSONObject.NULL)
                            put("notificationKey", msg.notificationKey)
                            put("isHiddenPreview", msg.isHiddenPreview)
                            put("mediaTypeHint", msg.mediaTypeHint ?: JSONObject.NULL)
                            put("status", msg.status)
                            put("isEdited", msg.isEdited)
                            put("originalText", msg.originalText ?: JSONObject.NULL)
                        }
                    )
                }
                put("messages", messagesArray)

                val mediaArray = JSONArray()
                for (item in media) {
                    mediaArray.put(
                        JSONObject().apply {
                            put("uriString", item.uriString)
                            put("fileName", item.fileName)
                            put("relativePath", item.relativePath)
                            put("mimeType", item.mimeType)
                            put("fileSizeBytes", item.fileSizeBytes)
                            put("dateAddedMillis", item.dateAddedMillis)
                            put("mediaType", item.mediaType)
                            put("checksumSha256", item.checksumSha256)
                        }
                    )
                }
                put("media", mediaArray)
            }

            val jsonBytes = rootJson.toString().toByteArray(StandardCharsets.UTF_8)
            val encryptedBytes = KeystoreHelper.encryptWithPassword(jsonBytes, passphrase)

            outputStream.use { it.write(encryptedBytes) }

            BackupMetadata(
                version = BACKUP_VERSION,
                timestamp = System.currentTimeMillis(),
                messageCount = messages.size,
                mediaCount = media.size
            )
        }

    suspend fun restoreEncryptedBackup(inputStream: InputStream, passphrase: String): BackupMetadata =
        withContext(Dispatchers.IO) {
            val encryptedBytes = inputStream.use { it.readBytes() }
            val decryptedBytes = KeystoreHelper.decryptWithPassword(encryptedBytes, passphrase)
            val jsonString = String(decryptedBytes, StandardCharsets.UTF_8)

            val rootJson = JSONObject(jsonString)
            val version = rootJson.getInt("version")
            val timestamp = rootJson.getLong("timestamp")

            val messagesArray = rootJson.getJSONArray("messages")
            val restoredMessages = mutableListOf<NotificationMessageEntity>()

            for (i in 0 until messagesArray.length()) {
                val obj = messagesArray.getJSONObject(i)
                restoredMessages.add(
                    NotificationMessageEntity(
                        id = 0,
                        packageName = obj.getString("packageName"),
                        conversationTitle = obj.getString("conversationTitle"),
                        senderName = obj.getString("senderName"),
                        messageText = obj.getString("messageText"),
                        timestamp = obj.getLong("timestamp"),
                        postTimeMillis = obj.getLong("postTimeMillis"),
                        isGroup = obj.getBoolean("isGroup"),
                        groupTitle = if (obj.isNull("groupTitle")) null else obj.getString("groupTitle"),
                        notificationKey = obj.optString("notificationKey", ""),
                        isHiddenPreview = obj.optBoolean("isHiddenPreview", false),
                        mediaTypeHint = if (obj.isNull("mediaTypeHint")) null else obj.getString("mediaTypeHint"),
                        status = obj.optString("status", NotificationMessageEntity.STATUS_CAPTURED),
                        isEdited = obj.optBoolean("isEdited", false),
                        originalText = if (obj.isNull("originalText")) null else obj.getString("originalText"),
                        isRead = true
                    )
                )
            }

            if (restoredMessages.isNotEmpty()) {
                notificationRepository.restoreMessages(restoredMessages)
            }

            val mediaArray = rootJson.optJSONArray("media")
            val mediaCount = mediaArray?.length() ?: 0

            BackupMetadata(
                version = version,
                timestamp = timestamp,
                messageCount = restoredMessages.size,
                mediaCount = mediaCount
            )
        }

    companion object {
        const val BACKUP_VERSION = 1
        const val BACKUP_FILE_EXTENSION = ".wambak"
    }
}
