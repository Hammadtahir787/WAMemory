package com.wamemory.app.util

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Extracts and saves media thumbnails from WhatsApp and Instagram notification payloads.
 *
 * Notifications may include genuine media payloads in:
 * 1. MessagingStyle.Message.dataUri / raw android.messages uri — inline photo/video/audio URI
 * 2. EXTRA_PICTURE (BigPictureStyle) / android.pictureIcon — preview bitmap of a sent/received photo
 *
 * Note: EXTRA_LARGE_ICON / android.largeIcon.big is strictly reserved for contact avatars (DPs) and
 * must never be archived as a message media thumbnail (especially for View Once notifications).
 * The saved path is stored in NotificationMessageEntity.thumbnailPath.
 */
object NotificationMediaExtractor {

    private const val TAG = "NotifMediaExtractor"
    private const val THUMBNAIL_DIR = "notification_thumbnails"

    data class ExtractedMedia(
        val thumbnailPath: String?,
        val dataUri: String?,
        val dataMimeType: String?
    )

    /**
     * Extract thumbnail from a StatusBarNotification.
     * Returns the file path to the saved thumbnail, or null if nothing was extractable.
     */
    fun extractAndSaveThumbnail(
        context: Context,
        sbn: StatusBarNotification,
        entityFingerprint: String,
        messageTimestamp: Long = 0L,
        postTimeMillis: Long = sbn.postTime,
        conversationTitle: String? = null,
        isMediaOrViewOnce: Boolean = false
    ): ExtractedMedia {
        val notification = sbn.notification ?: return ExtractedMedia(null, null, null)
        val extras = notification.extras
        val pkg = sbn.packageName

        var savedPath: String? = null
        var dataUri: String? = null
        var dataMimeType: String? = null

        // 1. First priority: Try MessagingStyle data URIs (full media files: video, audio, full images)
        try {
            val messagingStyle = NotificationCompat.MessagingStyle
                .extractMessagingStyleFromNotification(notification)
            if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
                val candidateMsgs = if (messageTimestamp > 0L) {
                    val exact = messagingStyle.messages.find { it.timestamp == messageTimestamp }
                    if (exact != null) {
                        listOf(exact)
                    } else {
                        val closest = messagingStyle.messages.minByOrNull { kotlin.math.abs(it.timestamp - messageTimestamp) }
                        if (closest != null && kotlin.math.abs(closest.timestamp - messageTimestamp) <= 3500L) {
                            listOf(closest)
                        } else emptyList()
                    }
                } else {
                    listOfNotNull(messagingStyle.messages.lastOrNull())
                }

                for (msg in candidateMsgs) {
                    val msgDataUri = msg.dataUri
                    if (msgDataUri != null) {
                        val isVoiceMsg = msg.text?.toString()?.let { isAudioNoticeText(it) } == true
                        val resolvedMime = (msg.dataMimeType ?: try {
                            context.contentResolver.getType(msgDataUri)
                        } catch (_: Exception) { null } ?: if (isVoiceMsg) "audio/mp4" else "image/jpeg").lowercase()
                        if (isVoiceMsg && resolvedMime.startsWith("image/")) {
                            Log.d(TAG, "Skipping image dataUri for voice/audio message: mime=$resolvedMime")
                            continue
                        }
                        dataUri = msgDataUri.toString()
                        dataMimeType = resolvedMime
                        val msgTs = if (msg.timestamp > 0L) msg.timestamp else messageTimestamp
                        val copied = copyContentUri(
                            context = context,
                            uri = msgDataUri,
                            packageName = pkg,
                            entityFingerprint = entityFingerprint,
                            messageTimestamp = msgTs,
                            postTimeMillis = postTimeMillis,
                            mimeType = resolvedMime
                        )
                        if (copied != null) {
                            savedPath = copied
                            Log.d(TAG, "Extracted MessagingStyle dataUri: mime=$resolvedMime, saved=$copied")
                            break
                        } else {
                            Log.d(TAG, "MessagingStyle dataUri present but not readable: mime=$resolvedMime")
                        }
                    }
                }
            } else {
                // Fallback: raw android.messages parcelable bundles when compat MessagingStyle is unavailable
                @Suppress("DEPRECATION")
                val rawMessages = extras?.getParcelableArray("android.messages")
                if (rawMessages != null) {
                    val bundles = rawMessages.filterIsInstance<android.os.Bundle>()
                    val targetBundle = if (messageTimestamp > 0L && bundles.isNotEmpty()) {
                        bundles.find { it.getLong("time", 0L) == messageTimestamp }
                            ?: bundles.minByOrNull { kotlin.math.abs(it.getLong("time", 0L) - messageTimestamp) }
                                ?.takeIf { kotlin.math.abs(it.getLong("time", 0L) - messageTimestamp) <= 3500L }
                    } else bundles.lastOrNull()

                    val uriObj = targetBundle?.let {
                        @Suppress("DEPRECATION")
                        it.getParcelable<Uri>("uri") ?: it.getParcelable("dataUri")
                    }
                    if (uriObj != null) {
                        val isVoiceMsg = targetBundle.getCharSequence("text")?.toString()?.let { isAudioNoticeText(it) } == true
                        val resolvedMime = (targetBundle.getString("type")
                            ?: targetBundle.getString("dataMimeType")
                            ?: try { context.contentResolver.getType(uriObj) } catch (_: Exception) { null }
                            ?: if (isVoiceMsg) "audio/mp4" else "image/jpeg").lowercase()
                        if (!isVoiceMsg || !resolvedMime.startsWith("image/")) {
                            dataUri = uriObj.toString()
                            dataMimeType = resolvedMime
                            val msgTs = targetBundle.getLong("time", 0L).takeIf { it > 0L } ?: messageTimestamp
                            val copied = copyContentUri(
                                context = context,
                                uri = uriObj,
                                packageName = pkg,
                                entityFingerprint = entityFingerprint,
                                messageTimestamp = msgTs,
                                postTimeMillis = postTimeMillis,
                                mimeType = resolvedMime
                            )
                            if (copied != null) {
                                savedPath = copied
                                Log.d(TAG, "Extracted android.messages uri: mime=$resolvedMime, saved=$copied")
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract MessagingStyle media: ${e.message}")
        }

        // 2. Second priority: If no direct dataUri was readable, extract EXTRA_PICTURE (BigPictureStyle) preview
        // Guard: If messagingStyle is present with multiple messages, EXTRA_PICTURE is only valid
        // if this target message is the newest message arriving at the notification's postTime and not a deleted notice.
        val isEligibleForPictureExtra = if (savedPath == null) {
            val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            val targetMsg = if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
                if (messageTimestamp > 0L) {
                    messagingStyle.messages.find { it.timestamp == messageTimestamp }
                        ?: messagingStyle.messages.minByOrNull { kotlin.math.abs(it.timestamp - messageTimestamp) }
                } else messagingStyle.messages.lastOrNull()
            } else null

            val targetText = targetMsg?.text?.toString() ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            val isTargetDeleted = targetText?.let {
                it.contains("deleted", ignoreCase = true) || it.contains("unsent", ignoreCase = true)
            } == true
            val isTargetAudioOnly = targetText?.let { isAudioNoticeText(it) } == true

            if (isTargetDeleted || isTargetAudioOnly) {
                false
            } else if (messagingStyle != null && messagingStyle.messages.size > 1) {
                val newestMsg = messagingStyle.messages.lastOrNull()
                val isRecentPost = messageTimestamp <= 0L || kotlin.math.abs(postTimeMillis - messageTimestamp) <= 120_000L
                val isCloseToNewest = newestMsg == null || messageTimestamp <= 0L ||
                        newestMsg.timestamp == messageTimestamp ||
                        kotlin.math.abs(newestMsg.timestamp - messageTimestamp) <= 10_000L

                isRecentPost && isCloseToNewest
            } else true
        } else false

        if (savedPath == null && isEligibleForPictureExtra) {
            try {
                val pictureObj = extras?.get(Notification.EXTRA_PICTURE)
                if (pictureObj is Bitmap && pictureObj.width > 1 && pictureObj.height > 1) {
                    savedPath = saveBitmap(
                        context = context,
                        bitmap = pictureObj,
                        packageName = pkg,
                        entityFingerprint = entityFingerprint,
                        messageTimestamp = messageTimestamp,
                        postTimeMillis = postTimeMillis,
                        suffix = "picture"
                    )
                    Log.d(TAG, "Extracted EXTRA_PICTURE Bitmap: ${pictureObj.width}x${pictureObj.height}, saved=$savedPath")
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pictureObj is Icon) {
                    val bmp = extractBitmapFromIcon(context, pictureObj)
                    if (bmp != null && bmp.width > 1 && bmp.height > 1) {
                        savedPath = saveBitmap(
                            context = context,
                            bitmap = bmp,
                            packageName = pkg,
                            entityFingerprint = entityFingerprint,
                            messageTimestamp = messageTimestamp,
                            postTimeMillis = postTimeMillis,
                            suffix = "pic_icon"
                        )
                        Log.d(TAG, "Extracted EXTRA_PICTURE Icon: ${bmp.width}x${bmp.height}, saved=$savedPath")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to extract EXTRA_PICTURE: ${e.message}")
            }
        }

        // 2b. Try EXTRA_PICTURE_ICON ("android.pictureIcon") for Android 12+ (API 31+)
        if (savedPath == null && isEligibleForPictureExtra && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val iconObj = extras?.get("android.pictureIcon")
                if (iconObj is Icon) {
                    val bmp = extractBitmapFromIcon(context, iconObj)
                    if (bmp != null && bmp.width > 1 && bmp.height > 1) {
                        savedPath = saveBitmap(
                            context = context,
                            bitmap = bmp,
                            packageName = pkg,
                            entityFingerprint = entityFingerprint,
                            messageTimestamp = messageTimestamp,
                            postTimeMillis = postTimeMillis,
                            suffix = "pic_icon"
                        )
                        Log.d(TAG, "Extracted android.pictureIcon: ${bmp.width}x${bmp.height}, saved=$savedPath")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to extract android.pictureIcon: ${e.message}")
            }
        }

        // Never fall back to EXTRA_LARGE_ICON / android.largeIcon.big for media or View Once
        // previews: Android/WhatsApp uses largeIcon exclusively for the sender's circular DP.

        return ExtractedMedia(
            thumbnailPath = savedPath,
            dataUri = dataUri,
            dataMimeType = dataMimeType
        )
    }

    /**
     * Extracts Bitmap from an android.graphics.drawable.Icon instance safely.
     */
    fun extractBitmapFromIcon(context: Context, icon: Icon): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return try {
            val drawable = icon.loadDrawable(context) ?: return null
            if (drawable is android.graphics.drawable.BitmapDrawable) {
                return drawable.bitmap
            }
            val width = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 512
            val height = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 512
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bitmap
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to extract bitmap from icon: ${e.message}")
            null
        }
    }

    private fun saveBitmap(
        context: Context,
        bitmap: Bitmap,
        packageName: String,
        entityFingerprint: String,
        messageTimestamp: Long,
        postTimeMillis: Long,
        suffix: String
    ): String? {
        val dir = getThumbDir(context)
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9]"), "_")
        val safeTs = if (messageTimestamp > 0L) messageTimestamp else postTimeMillis
        val stableSeed = "$safePkg|$safeTs|$entityFingerprint|$suffix"
        val uniqueHash = com.wamemory.app.data.local.entity.NotificationMessageEntity.sha256(stableSeed).take(16)
        val file = File(dir, "thumb_${safePkg}_${safeTs}_${uniqueHash}_${suffix}.webp")
        if (file.exists() && file.length() > 0L) {
            return file.absolutePath // Exact same message already saved
        }
        val tmpFile = File(dir, "${file.name}.tmp")
        return try {
            FileOutputStream(tmpFile).use { fos ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(format, 85, fos)
                fos.flush()
            }
            if (tmpFile.exists() && tmpFile.length() > 0L) {
                if (file.exists()) file.delete()
                if (tmpFile.renameTo(file)) {
                    file.absolutePath
                } else {
                    if (tmpFile.exists()) tmpFile.delete()
                    null
                }
            } else {
                if (tmpFile.exists()) tmpFile.delete()
                null
            }
        } catch (e: IOException) {
            Log.e(TAG, "Failed to save bitmap: ${e.message}")
            if (tmpFile.exists()) tmpFile.delete()
            if (file.exists()) file.delete()
            null
        }
    }

    private fun copyContentUri(
        context: Context,
        uri: Uri,
        packageName: String,
        entityFingerprint: String,
        messageTimestamp: Long,
        postTimeMillis: Long,
        mimeType: String
    ): String? {
        val dir = getThumbDir(context)
        val ext = when {
            mimeType.contains("audio/mp4") || mimeType.contains("m4a") || mimeType.contains("aac") -> "m4a"
            mimeType.contains("ogg") || mimeType.contains("opus") || mimeType.contains("oga") -> "opus"
            mimeType.startsWith("audio/") -> when {
                mimeType.contains("mpeg") || mimeType.contains("mp3") -> "mp3"
                mimeType.contains("wav") -> "wav"
                mimeType.contains("amr") -> "amr"
                mimeType.contains("3gpp") || mimeType.contains("3gp") -> "3gp"
                mimeType.contains("flac") -> "flac"
                else -> "m4a"
            }
            mimeType.contains("jpeg") || mimeType.contains("jpg") -> "jpg"
            mimeType.contains("png") -> "png"
            mimeType.contains("webp") -> "webp"
            mimeType.contains("gif") -> "gif"
            mimeType.contains("mp4") || mimeType.contains("video") -> "mp4"
            mimeType.contains("pdf") -> "pdf"
            else -> "bin"
        }
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9]"), "_")
        val safeTs = if (messageTimestamp > 0L) messageTimestamp else postTimeMillis
        val stableSeed = "$safePkg|$safeTs|$entityFingerprint|$uri"
        val uniqueHash = com.wamemory.app.data.local.entity.NotificationMessageEntity.sha256(stableSeed).take(16)
        val file = File(dir, "thumb_${safePkg}_${safeTs}_${uniqueHash}_data.$ext")
        if (file.exists() && file.length() > 0L) {
            return file.absolutePath
        }
        val tmpFile = File(dir, "${file.name}.tmp")
        return try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                    }
                    output.flush()
                }
            }
            if (tmpFile.exists() && tmpFile.length() > 0L) {
                if (file.exists()) file.delete()
                if (tmpFile.renameTo(file)) {
                    file.absolutePath
                } else {
                    if (tmpFile.exists()) tmpFile.delete()
                    null
                }
            } else {
                if (tmpFile.exists()) tmpFile.delete()
                null
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading content URI: ${e.message}")
            if (tmpFile.exists()) tmpFile.delete()
            if (file.exists()) file.delete()
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to copy content URI: ${e.message}")
            if (tmpFile.exists()) tmpFile.delete()
            if (file.exists()) file.delete()
            null
        }
    }

    private fun getThumbDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, THUMBNAIL_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * Checks if a path points to a contact avatar / profile picture (DP).
     */
    fun isAvatarOrDpPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val lower = path.lowercase()
        return (lower.endsWith("_icon.webp") && !lower.endsWith("_picture_icon.webp")) ||
            lower.endsWith("_large_icon_big.webp") ||
            lower.endsWith("_large_preview.webp")
    }

    private fun isAudioNoticeText(text: String): Boolean {
        val lower = text.lowercase()
        return text.contains("🎤") ||
            text.contains("🎵") ||
            lower.contains("voice message") ||
            lower.contains("voice note") ||
            lower.contains("sent an audio") ||
            lower.contains("sent a voice")
    }

    fun isPlayableAudioPath(pathOrName: String?): Boolean {
        if (pathOrName.isNullOrBlank()) return false
        val lower = pathOrName.lowercase()
        return lower.endsWith(".opus") ||
            lower.endsWith(".ogg") ||
            lower.endsWith(".oga") ||
            lower.endsWith(".m4a") ||
            lower.endsWith(".aac") ||
            lower.endsWith(".mp3") ||
            lower.endsWith(".wav") ||
            lower.endsWith(".amr") ||
            lower.endsWith(".flac") ||
            lower.endsWith(".3gp")
    }

    fun isNonAudioImagePath(pathOrName: String?): Boolean {
        if (pathOrName.isNullOrBlank()) return false
        val lower = pathOrName.lowercase()
        return lower.endsWith(".webp") ||
            lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".png") ||
            lower.endsWith(".gif") ||
            lower.endsWith(".bmp")
    }

    /**
     * Verify whether a previously saved thumbnail still exists on disk,
     * rejecting sender profile pictures (DPs / avatars).
     */
    fun thumbnailExists(path: String?): Boolean {
        if (path.isNullOrBlank() || isAvatarOrDpPath(path)) return false
        val file = File(path)
        return file.exists() && file.length() > 0L
    }
}
