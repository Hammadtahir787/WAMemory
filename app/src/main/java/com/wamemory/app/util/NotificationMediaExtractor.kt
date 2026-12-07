package com.wamemory.app.util

import android.app.Notification
import android.app.Person
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.wamemory.app.service.NotificationParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt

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
    const val VIEW_ONCE_DIR = "view_once"
    const val VIEW_ONCE_VERIFIED_PREFIX = "vo_att_"

    data class ExtractedMedia(
        val thumbnailPath: String?,
        val dataUri: String?,
        val dataMimeType: String?
    )

    enum class ViewOnceCaptureSource {
        NONE,
        MESSAGING_STYLE_DATA_URI,
        RAW_ANDROID_MESSAGES_URI,
        EXTRA_PICTURE,
        EXTRA_PICTURE_ICON,
        WEARABLE_EXTENDER_PAGE
    }

    data class ViewOnceExtractionResult(
        val localPath: String?,
        val source: ViewOnceCaptureSource,
        val rejectedAsAvatarCount: Int = 0
    )

    data class ViewOnceAvatarBlocklist(
        val hashes: Set<String> = emptySet(),
        val rgbGrids: List<IntArray> = emptyList()
    )

    data class ViewOnceImageCandidate(
        val source: ViewOnceCaptureSource,
        val bytes: ByteArray? = null,
        val width: Int = 0,
        val height: Int = 0,
        val pixelGrid: IntArray? = null,
        val contentHash: String? = null
    )

    data class PictureExtraMessageMeta(
        val timestamp: Long,
        val text: String?,
        val isSelf: Boolean = false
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
                    messagingStyle.messages.lastOrNull { it.timestamp == messageTimestamp }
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
                val isTargetNewest = targetMsg == null || newestMsg == null || targetMsg === newestMsg
                val isCloseToNewest = newestMsg == null || messageTimestamp <= 0L ||
                        kotlin.math.abs(newestMsg.timestamp - messageTimestamp) <= 1_000L

                isRecentPost && isTargetNewest && isCloseToNewest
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
     * Rejects Icon.TYPE_RESOURCE and falls back to ContentResolver for Icon.TYPE_URI.
     */
    fun extractBitmapFromIcon(context: Context, icon: Icon): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && icon.type == Icon.TYPE_RESOURCE) {
            return null
        }
        try {
            val drawable = icon.loadDrawable(context)
            if (drawable != null) {
                if (drawable is android.graphics.drawable.BitmapDrawable) {
                    return drawable.bitmap
                }
                val width = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 512
                val height = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 512
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                return bitmap
            }
        } catch (e: Throwable) {
            Log.w(TAG, "loadDrawable failed for icon: ${e.message}")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val isUriIcon = icon.type == Icon.TYPE_URI ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && icon.type == Icon.TYPE_URI_ADAPTIVE_BITMAP)
            if (isUriIcon) {
                return try {
                    val uri = icon.uri
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException reading URI icon: ${e.message}")
                    null
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed reading URI icon stream: ${e.message}")
                    null
                }
            }
        }
        return null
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

    fun getViewOnceDir(context: Context): File {
        val dir = File(context.filesDir, VIEW_ONCE_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun isViewOnceArchivePath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return path.contains("/$VIEW_ONCE_DIR/", ignoreCase = true) ||
            path.contains("\\$VIEW_ONCE_DIR\\", ignoreCase = true)
    }

    /**
     * Inspects a WhatsApp / WhatsApp Business View Once notification strictly for genuine
     * attachment previews across all legitimate non-rooted Android notification sources:
     * 1. `MessagingStyle.Message.dataUri`
     * 2. Raw `android.messages` `"uri"` / `"dataUri"` (and nested `"extras"`)
     * 3. `Notification.EXTRA_PICTURE`
     * 4. `"android.pictureIcon"`
     * 5. `Notification.WearableExtender.pages`
     *
     * Every candidate (including `dataUri`) is verified against the sender avatar blocklist
     * and circular-mask DP detector. NEVER uses `EXTRA_LARGE_ICON`, `EXTRA_LARGE_ICON_BIG`,
     * `notification.getLargeIcon()`, `Person.icon`, `WearableExtender.background`, or `_pfp` files.
     *
     * Returns `null` when WhatsApp exposes no genuine attachment preview (normal for View Once).
     */
    suspend fun extractViewOncePreview(
        context: Context,
        sbn: StatusBarNotification,
        entityFingerprint: String,
        messageTimestamp: Long = 0L,
        postTimeMillis: Long = sbn.postTime,
        conversationTitle: String? = null,
        senderName: String? = null
    ): String? = extractViewOncePreviewDetailed(
        context = context,
        sbn = sbn,
        entityFingerprint = entityFingerprint,
        messageTimestamp = messageTimestamp,
        postTimeMillis = postTimeMillis,
        conversationTitle = conversationTitle,
        senderName = senderName
    ).localPath

    suspend fun extractViewOncePreviewDetailed(
        context: Context,
        sbn: StatusBarNotification,
        entityFingerprint: String,
        messageTimestamp: Long = 0L,
        postTimeMillis: Long = sbn.postTime,
        conversationTitle: String? = null,
        senderName: String? = null
    ): ViewOnceExtractionResult = withContext(Dispatchers.IO) {
        val notification = sbn.notification
            ?: return@withContext ViewOnceExtractionResult(null, ViewOnceCaptureSource.NONE, 0)
        val extras = notification.extras
        val pkg = sbn.packageName
        val safeTs = if (messageTimestamp > 0L) messageTimestamp else postTimeMillis

        val messagingStyle = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        } catch (_: Throwable) {
            null
        }
        val selfName = messagingStyle?.user?.name?.toString()?.trim()
            ?: extras?.getCharSequence("android.selfDisplayName")?.toString()?.trim()

        val blocklist = buildAvatarBlocklist(
            context = context,
            packageName = pkg,
            notification = notification,
            extras = extras,
            messagingStyle = messagingStyle,
            selfName = selfName,
            conversationTitle = conversationTitle,
            senderName = senderName
        )
        var rejectedAsAvatarCount = 0

        // Source 1: MessagingStyle.Message.dataUri
        try {
            if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
                val matched = selectTargetMessagingStyleMessages(
                    messages = messagingStyle.messages,
                    selfName = selfName,
                    messageTimestamp = messageTimestamp
                )
                for (msg in matched) {
                    val dataUri = msg.dataUri ?: continue
                    val msgText = msg.text?.toString()
                    if (isDeletedOrAudioText(msgText)) continue
                    val mime = (msg.dataMimeType ?: try {
                        context.contentResolver.getType(dataUri)
                    } catch (_: Exception) { null })?.lowercase()?.trim().orEmpty()
                    if (!isEligibleImageMime(mime)) continue

                    when (val outcome = saveViewOnceUriChecked(
                        context = context,
                        uri = dataUri,
                        packageName = pkg,
                        entityFingerprint = entityFingerprint,
                        timestampMillis = if (msg.timestamp > 0L) msg.timestamp else safeTs,
                        blocklist = blocklist
                    )) {
                        is UriSaveOutcome.Saved -> return@withContext ViewOnceExtractionResult(
                            localPath = outcome.path,
                            source = ViewOnceCaptureSource.MESSAGING_STYLE_DATA_URI,
                            rejectedAsAvatarCount = rejectedAsAvatarCount
                        )
                        is UriSaveOutcome.RejectedAvatar -> rejectedAsAvatarCount++
                        is UriSaveOutcome.Unavailable -> Unit
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "View Once MessagingStyle inspection failed: ${e.message}")
        }

        // Source 2: Raw android.messages ("uri" / "dataUri" + nested "extras") whenever Source 1 yielded nothing
        try {
            @Suppress("DEPRECATION")
            val rawMessages = extras?.getParcelableArray("android.messages")
            val bundles = rawMessages?.filterIsInstance<Bundle>().orEmpty()
            if (bundles.isNotEmpty()) {
                val matchedBundles = selectTargetRawMessageBundles(
                    bundles = bundles,
                    selfName = selfName,
                    messageTimestamp = messageTimestamp
                )
                for (bundle in matchedBundles) {
                    val uriObj = extractUriFromMessageBundle(bundle) ?: continue
                    val msgText = bundle.getCharSequence("text")?.toString()
                    if (isDeletedOrAudioText(msgText)) continue
                    val nestedExtras = bundle.getBundle("extras")
                    val mime = (bundle.getString("type")
                        ?: bundle.getString("dataMimeType")
                        ?: nestedExtras?.getString("type")
                        ?: nestedExtras?.getString("dataMimeType")
                        ?: try { context.contentResolver.getType(uriObj) } catch (_: Exception) { null })
                        ?.lowercase()?.trim().orEmpty()
                    if (!isEligibleImageMime(mime)) continue

                    val bundleTs = bundle.getLong("time", 0L).takeIf { it > 0L } ?: safeTs
                    when (val outcome = saveViewOnceUriChecked(
                        context = context,
                        uri = uriObj,
                        packageName = pkg,
                        entityFingerprint = entityFingerprint,
                        timestampMillis = bundleTs,
                        blocklist = blocklist
                    )) {
                        is UriSaveOutcome.Saved -> return@withContext ViewOnceExtractionResult(
                            localPath = outcome.path,
                            source = ViewOnceCaptureSource.RAW_ANDROID_MESSAGES_URI,
                            rejectedAsAvatarCount = rejectedAsAvatarCount
                        )
                        is UriSaveOutcome.RejectedAvatar -> rejectedAsAvatarCount++
                        is UriSaveOutcome.Unavailable -> Unit
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "View Once raw android.messages inspection failed: ${e.message}")
        }

        // Sources 3 & 4: Notification.EXTRA_PICTURE and android.pictureIcon (with multi-message guard)
        if (isEligibleForViewOncePictureExtra(extras, messagingStyle, selfName, messageTimestamp, postTimeMillis)) {
            val pictureCandidates = listOf(
                Triple("picture", ViewOnceCaptureSource.EXTRA_PICTURE, extras?.get(Notification.EXTRA_PICTURE)),
                Triple("picture_icon", ViewOnceCaptureSource.EXTRA_PICTURE_ICON, extras?.get("android.pictureIcon"))
            )
            for ((tag, source, rawPic) in pictureCandidates) {
                val picBmp = extractBitmapFromExtra(context, rawPic) ?: continue
                if (isBlockedOrCircularAvatarBitmap(picBmp, blocklist)) {
                    rejectedAsAvatarCount++
                    Log.d(TAG, "Skipping $tag for View Once because it matches sender avatar/DP")
                    continue
                }
                val saved = saveViewOnceBitmapAsJpeg(context, picBmp, pkg, entityFingerprint, safeTs, tag)
                if (!saved.isNullOrBlank()) {
                    return@withContext ViewOnceExtractionResult(
                        localPath = saved,
                        source = source,
                        rejectedAsAvatarCount = rejectedAsAvatarCount
                    )
                }
            }
        }

        // Source 5: WearableExtender.pages (never WearableExtender.background)
        try {
            val pages = NotificationCompat.WearableExtender(notification).pages
                .ifEmpty { Notification.WearableExtender(notification).pages }
            for ((pageIdx, page) in pages.withIndex()) {
                val pageExtras = page.extras
                val pageStyle = try {
                    NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(page)
                } catch (_: Throwable) {
                    null
                }
                if (pageStyle != null && pageStyle.messages.isNotEmpty()) {
                    val matched = selectTargetMessagingStyleMessages(pageStyle.messages, selfName, messageTimestamp)
                    for (msg in matched) {
                        val uri = msg.dataUri ?: continue
                        if (isDeletedOrAudioText(msg.text?.toString())) continue
                        val mime = (msg.dataMimeType ?: try {
                            context.contentResolver.getType(uri)
                        } catch (_: Exception) { null })?.lowercase()?.trim().orEmpty()
                        if (!isEligibleImageMime(mime)) continue
                        when (val outcome = saveViewOnceUriChecked(
                            context = context,
                            uri = uri,
                            packageName = pkg,
                            entityFingerprint = entityFingerprint,
                            timestampMillis = if (msg.timestamp > 0L) msg.timestamp else safeTs,
                            blocklist = blocklist
                        )) {
                            is UriSaveOutcome.Saved -> return@withContext ViewOnceExtractionResult(
                                localPath = outcome.path,
                                source = ViewOnceCaptureSource.WEARABLE_EXTENDER_PAGE,
                                rejectedAsAvatarCount = rejectedAsAvatarCount
                            )
                            is UriSaveOutcome.RejectedAvatar -> rejectedAsAvatarCount++
                            is UriSaveOutcome.Unavailable -> Unit
                        }
                    }
                }
                @Suppress("DEPRECATION")
                val pageRawMsgs = pageExtras?.getParcelableArray("android.messages")?.filterIsInstance<Bundle>().orEmpty()
                for (bundle in selectTargetRawMessageBundles(pageRawMsgs, selfName, messageTimestamp)) {
                    val uri = extractUriFromMessageBundle(bundle) ?: continue
                    if (isDeletedOrAudioText(bundle.getCharSequence("text")?.toString())) continue
                    val nested = bundle.getBundle("extras")
                    val mime = (bundle.getString("type")
                        ?: bundle.getString("dataMimeType")
                        ?: nested?.getString("type")
                        ?: nested?.getString("dataMimeType")
                        ?: try { context.contentResolver.getType(uri) } catch (_: Exception) { null })
                        ?.lowercase()?.trim().orEmpty()
                    if (!isEligibleImageMime(mime)) continue
                    when (val outcome = saveViewOnceUriChecked(
                        context = context,
                        uri = uri,
                        packageName = pkg,
                        entityFingerprint = entityFingerprint,
                        timestampMillis = bundle.getLong("time", 0L).takeIf { it > 0L } ?: safeTs,
                        blocklist = blocklist
                    )) {
                        is UriSaveOutcome.Saved -> return@withContext ViewOnceExtractionResult(
                            localPath = outcome.path,
                            source = ViewOnceCaptureSource.WEARABLE_EXTENDER_PAGE,
                            rejectedAsAvatarCount = rejectedAsAvatarCount
                        )
                        is UriSaveOutcome.RejectedAvatar -> rejectedAsAvatarCount++
                        is UriSaveOutcome.Unavailable -> Unit
                    }
                }
                val pagePics = listOf(
                    "wear_pic_$pageIdx" to pageExtras?.get(Notification.EXTRA_PICTURE),
                    "wear_pic_icon_$pageIdx" to pageExtras?.get("android.pictureIcon")
                )
                for ((tag, rawPic) in pagePics) {
                    val bmp = extractBitmapFromExtra(context, rawPic) ?: continue
                    if (isBlockedOrCircularAvatarBitmap(bmp, blocklist)) {
                        rejectedAsAvatarCount++
                        continue
                    }
                    val saved = saveViewOnceBitmapAsJpeg(context, bmp, pkg, entityFingerprint, safeTs, tag)
                    if (!saved.isNullOrBlank()) {
                        return@withContext ViewOnceExtractionResult(
                            localPath = saved,
                            source = ViewOnceCaptureSource.WEARABLE_EXTENDER_PAGE,
                            rejectedAsAvatarCount = rejectedAsAvatarCount
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "View Once WearableExtender.pages inspection failed: ${e.message}")
        }

        ViewOnceExtractionResult(
            localPath = null,
            source = ViewOnceCaptureSource.NONE,
            rejectedAsAvatarCount = rejectedAsAvatarCount
        )
    }

    private sealed class UriSaveOutcome {
        data class Saved(val path: String) : UriSaveOutcome()
        object RejectedAvatar : UriSaveOutcome()
        object Unavailable : UriSaveOutcome()
    }

    private fun saveViewOnceUriChecked(
        context: Context,
        uri: Uri,
        packageName: String,
        entityFingerprint: String,
        timestampMillis: Long,
        blocklist: ViewOnceAvatarBlocklist
    ): UriSaveOutcome {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading View Once URI: ${e.message}")
            null
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to read View Once URI: ${e.message}")
            null
        } ?: return UriSaveOutcome.Unavailable

        if (bytes.isEmpty()) return UriSaveOutcome.Unavailable

        val decoded = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }

        if (decoded != null) {
            try {
                if (decoded.width <= 1 || decoded.height <= 1) return UriSaveOutcome.Unavailable
                if (isBlockedOrCircularAvatarBitmap(decoded, blocklist)) {
                    return UriSaveOutcome.RejectedAvatar
                }
                val saved = saveViewOnceBitmapAsJpeg(
                    context = context,
                    bitmap = decoded,
                    packageName = packageName,
                    entityFingerprint = entityFingerprint,
                    timestampMillis = timestampMillis,
                    sourceTag = "uri"
                )
                return if (!saved.isNullOrBlank()) UriSaveOutcome.Saved(saved) else UriSaveOutcome.Unavailable
            } finally {
                decoded.recycle()
            }
        }

        if (!isSupportedImageBytes(bytes)) return UriSaveOutcome.Unavailable
        val contentHash = sha256Hex(bytes)
        if (contentHash in blocklist.hashes) return UriSaveOutcome.RejectedAvatar

        val saved = writeRawViewOnceBytesAsJpeg(
            context = context,
            bytes = bytes,
            packageName = packageName,
            entityFingerprint = entityFingerprint,
            timestampMillis = timestampMillis,
            sourceTag = "raw_uri"
        )
        return if (!saved.isNullOrBlank()) UriSaveOutcome.Saved(saved) else UriSaveOutcome.Unavailable
    }

    private fun isEligibleImageMime(mime: String): Boolean {
        if (mime.startsWith("audio/") || mime.startsWith("video/")) return false
        return mime.startsWith("image/") ||
            mime.isBlank() ||
            mime == "application/octet-stream"
    }

    private fun isDeletedOrAudioText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return text.contains("deleted", ignoreCase = true) ||
            text.contains("unsent", ignoreCase = true) ||
            isAudioNoticeText(text)
    }

    private fun selectTargetMessagingStyleMessages(
        messages: List<NotificationCompat.MessagingStyle.Message>,
        selfName: String?,
        messageTimestamp: Long
    ): List<NotificationCompat.MessagingStyle.Message> {
        val nonSelfMessages = messages.filter { msg ->
            msg.person != null &&
                !NotificationParser.isSelfName(msg.person?.name?.toString(), selfName)
        }
        val nonSelfWithUri = nonSelfMessages.filter { it.dataUri != null }
        if (nonSelfWithUri.isEmpty()) return emptyList()
        if (messageTimestamp > 0L) {
            val exact = nonSelfWithUri.filter { it.timestamp == messageTimestamp }
            if (exact.isNotEmpty()) return exact
            val closest = nonSelfWithUri.minByOrNull { abs(it.timestamp - messageTimestamp) }
            if (closest != null && abs(closest.timestamp - messageTimestamp) <= 5_000L) {
                return listOf(closest)
            }
            if (nonSelfMessages.size == 1 && nonSelfWithUri.size == 1) {
                val single = nonSelfWithUri.single()
                val txt = single.text?.toString().orEmpty()
                val mime = single.dataMimeType?.lowercase().orEmpty()
                val isViewOnceOrMedia = NotificationParser.isExplicitViewOnceMarker(txt) ||
                    mime.startsWith("image/") ||
                    mime.isBlank() ||
                    mime == "application/octet-stream" ||
                    txt.isBlank() ||
                    txt.contains("photo", ignoreCase = true)
                if (isViewOnceOrMedia && !isDeletedOrAudioText(txt)) {
                    return listOf(single)
                }
            }
            return emptyList()
        }
        return listOf(nonSelfWithUri.last())
    }

    private fun extractUriFromMessageBundle(bundle: Bundle): Uri? {
        @Suppress("DEPRECATION")
        val direct = bundle.getParcelable<Uri>("uri") ?: bundle.getParcelable<Uri>("dataUri")
        if (direct != null) return direct
        val nested = bundle.getBundle("extras")
        if (nested != null) {
            @Suppress("DEPRECATION")
            val nestedUri = nested.getParcelable<Uri>("uri") ?: nested.getParcelable<Uri>("dataUri")
            if (nestedUri != null) return nestedUri
        }
        return null
    }

    private fun selectTargetRawMessageBundles(
        bundles: List<Bundle>,
        selfName: String?,
        messageTimestamp: Long
    ): List<Bundle> {
        val nonSelfBundles = bundles.filter { bundle ->
            val sender = bundle.getCharSequence("sender")?.toString()
            val personName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                bundle.getParcelable<Person>("sender_person")?.name?.toString()
            } else null
            val resolvedSender = sender ?: personName
            !NotificationParser.isSelfName(resolvedSender, selfName)
        }
        val nonSelfWithUri = nonSelfBundles.filter { extractUriFromMessageBundle(it) != null }
        if (nonSelfWithUri.isEmpty()) return emptyList()
        if (messageTimestamp > 0L) {
            val exact = nonSelfWithUri.filter { it.getLong("time", 0L) == messageTimestamp }
            if (exact.isNotEmpty()) return exact
            val closest = nonSelfWithUri.minByOrNull { abs(it.getLong("time", 0L) - messageTimestamp) }
            if (closest != null && abs(closest.getLong("time", 0L) - messageTimestamp) <= 5_000L) {
                return listOf(closest)
            }
            if (nonSelfBundles.size == 1 && nonSelfWithUri.size == 1) {
                val single = nonSelfWithUri.single()
                val txt = single.getCharSequence("text")?.toString().orEmpty()
                if (!isDeletedOrAudioText(txt)) {
                    return listOf(single)
                }
            }
            return emptyList()
        }
        return listOf(nonSelfWithUri.last())
    }

    private fun isEligibleForViewOncePictureExtra(
        extras: Bundle?,
        messagingStyle: NotificationCompat.MessagingStyle?,
        selfName: String?,
        messageTimestamp: Long,
        postTimeMillis: Long
    ): Boolean {
        val fallbackText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val metas = messagingStyle?.messages?.map { msg ->
            PictureExtraMessageMeta(
                timestamp = msg.timestamp,
                text = msg.text?.toString(),
                isSelf = msg.person == null || NotificationParser.isSelfName(msg.person?.name?.toString(), selfName)
            )
        }.orEmpty()
        return isPictureExtraEligibleForBatch(
            messages = metas,
            fallbackText = fallbackText,
            messageTimestamp = messageTimestamp,
            postTimeMillis = postTimeMillis
        )
    }

    internal fun isPictureExtraEligibleForBatch(
        messages: List<PictureExtraMessageMeta>,
        fallbackText: String?,
        messageTimestamp: Long,
        postTimeMillis: Long
    ): Boolean {
        if (messages.isEmpty()) {
            return !isDeletedOrAudioText(fallbackText)
        }
        val nonSelfMsgs = messages.filter { !it.isSelf }
        if (nonSelfMsgs.isEmpty()) return false
        val targetMsg = if (messageTimestamp > 0L) {
            nonSelfMsgs.lastOrNull { it.timestamp == messageTimestamp }
                ?: nonSelfMsgs.minByOrNull { abs(it.timestamp - messageTimestamp) }
        } else {
            nonSelfMsgs.lastOrNull()
        }
        val targetText = targetMsg?.text ?: fallbackText
        if (isDeletedOrAudioText(targetText)) return false

        if (messages.size > 1) {
            val newestEligible = nonSelfMsgs.lastOrNull { !isDeletedOrAudioText(it.text) }
            val isRecentPost = messageTimestamp <= 0L || abs(postTimeMillis - messageTimestamp) <= 120_000L
            val isTargetNewest = targetMsg == null || newestEligible == null || targetMsg === newestEligible
            val isNewestMatch = newestEligible == null || messageTimestamp <= 0L ||
                abs(newestEligible.timestamp - messageTimestamp) <= 1_000L
            return isRecentPost && isTargetNewest && isNewestMatch
        }
        return true
    }

    private fun buildAvatarBlocklist(
        context: Context,
        packageName: String,
        notification: Notification,
        extras: Bundle?,
        messagingStyle: NotificationCompat.MessagingStyle?,
        selfName: String?,
        conversationTitle: String?,
        senderName: String?
    ): ViewOnceAvatarBlocklist {
        val hashes = HashSet<String>()
        val rgbGrids = mutableListOf<IntArray>()

        fun addAvatarBitmap(bmp: Bitmap?) {
            if (bmp == null || bmp.width <= 1 || bmp.height <= 1) return
            computeBitmapHash(bmp)?.let { hashes.add(it) }
            computeNormalizedRgbGrid(bmp)?.let { rgbGrids.add(it) }
        }

        val rawAvatarExtras = listOfNotNull(
            @Suppress("DEPRECATION")
            extras?.get(Notification.EXTRA_LARGE_ICON),
            @Suppress("DEPRECATION")
            extras?.get("android.largeIcon.big"),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) notification.getLargeIcon() else null,
            @Suppress("DEPRECATION")
            notification.largeIcon
        )
        for (rawAvatar in rawAvatarExtras) {
            addAvatarBitmap(extractBitmapFromExtra(context, rawAvatar))
        }

        // Non-self MessagingStyle person icons
        try {
            messagingStyle?.messages?.forEach { msg ->
                val person = msg.person ?: return@forEach
                if (NotificationParser.isSelfName(person.name?.toString(), selfName)) return@forEach
                val personIcon = person.icon ?: return@forEach
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val bmp = try {
                        extractBitmapFromIcon(context, personIcon.toIcon(context))
                    } catch (_: Throwable) {
                        null
                    }
                    addAvatarBitmap(bmp)
                }
            }
        } catch (_: Throwable) {}

        // Raw android.messages "sender_person" (API 28+) icons
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                @Suppress("DEPRECATION")
                val rawMessages = extras?.getParcelableArray("android.messages")
                rawMessages?.filterIsInstance<Bundle>()?.forEach { bundle ->
                    @Suppress("DEPRECATION")
                    val senderPerson = bundle.getParcelable<Person>("sender_person")
                        ?: bundle.getBundle("extras")?.getParcelable<Person>("sender_person")
                    if (senderPerson != null && !NotificationParser.isSelfName(senderPerson.name?.toString(), selfName)) {
                        senderPerson.icon?.let { icon ->
                            addAvatarBitmap(extractBitmapFromIcon(context, icon))
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        // WearableExtender.background (WhatsApp often populates this with the contact's uncropped DP)
        try {
            @Suppress("DEPRECATION")
            val wearBg = NotificationCompat.WearableExtender(notification).background
                ?: extras?.getBundle("android.wearable.EXTENSIONS")?.let { wearBundle ->
                    @Suppress("DEPRECATION")
                    wearBundle.getParcelable<Bitmap>("background")
                }
            addAvatarBitmap(wearBg)
        } catch (_: Throwable) {}

        // Saved contact DP files from AvatarHelper
        val contactNames = listOfNotNull(
            conversationTitle?.trim()?.takeIf { it.isNotBlank() },
            senderName?.trim()?.takeIf { it.isNotBlank() }
        ).distinctBy { it.lowercase() }
        for (name in contactNames) {
            val avatarFile = try {
                AvatarHelper.getAvatarFile(context, name, packageName)
            } catch (_: Throwable) {
                null
            }
            if (avatarFile != null && avatarFile.exists() && avatarFile.length() > 0L) {
                val decoded = try {
                    BitmapFactory.decodeFile(avatarFile.absolutePath)
                } catch (_: Throwable) {
                    null
                }
                if (decoded != null) {
                    try {
                        addAvatarBitmap(decoded)
                    } finally {
                        decoded.recycle()
                    }
                }
            }
        }

        return ViewOnceAvatarBlocklist(hashes = hashes, rgbGrids = rgbGrids)
    }

    private fun isBlockedOrCircularAvatarBitmap(
        bitmap: Bitmap,
        blocklist: ViewOnceAvatarBlocklist
    ): Boolean {
        val hash = computeBitmapHash(bitmap)
        if (hash != null && hash in blocklist.hashes) return true
        if (isLikelyCircularAvatarBitmap(bitmap)) return true
        if (blocklist.rgbGrids.isNotEmpty()) {
            val grid = computeNormalizedRgbGrid(bitmap)
            if (grid != null && blocklist.rgbGrids.any { areRgbGridsSimilar(grid, it) }) {
                return true
            }
        }
        return false
    }

    // -------------------------------------------------------------------------
    // Pure-Kotlin View Once Seams (testable on JVM without Android shadows)
    // -------------------------------------------------------------------------

    fun isSupportedImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 3) return false
        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return true
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            return true
        }
        // GIF: GIF87a / GIF89a
        if (bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte() && (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
            bytes[5] == 'a'.code.toByte()
        ) {
            return true
        }
        // BMP: BM
        if (bytes.size >= 6 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) {
            return true
        }
        // WebP: RIFF....WEBP
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            return true
        }
        // HEIF / AVIF: ....ftyp<brand>
        if (bytes.size >= 12 &&
            bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
        ) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII)
            if (brand == "heic" || brand == "heix" || brand == "hevc" || brand == "hevx" ||
                brand == "mif1" || brand == "msf1" || brand == "avif" || brand == "avis"
            ) {
                return true
            }
        }
        return false
    }

    fun isAvatarLikePixelGrid(pixels: IntArray, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return true
        if (width != height || width > 512) return false
        val inset = (width / 16).coerceAtLeast(1).coerceAtMost((width - 1) / 2)
        val cornerPoints = listOf(
            0 to 0,
            width - 1 to 0,
            0 to height - 1,
            width - 1 to height - 1,
            inset to inset,
            (width - 1 - inset) to inset,
            inset to (height - 1 - inset),
            (width - 1 - inset) to (height - 1 - inset)
        )
        val allCornersMasked = cornerPoints.all { (x, y) ->
            val px = pixels[y * width + x]
            val a = (px ushr 24) and 0xFF
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            a <= 12 || (r <= 10 && g <= 10 && b <= 10)
        }
        if (!allCornersMasked) return false

        val edgeMidpoints = listOf(
            (width / 2) to inset,
            (width / 2) to (height - 1 - inset),
            inset to (height / 2),
            (width - 1 - inset) to (height / 2)
        )
        val allEdgesOpaque = edgeMidpoints.all { (x, y) ->
            val px = pixels[y * width + x]
            ((px ushr 24) and 0xFF) > 200
        }
        val nonBlackEdgesCount = edgeMidpoints.count { (x, y) ->
            val px = pixels[y * width + x]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            (r + g + b) > 30
        }
        if (!allEdgesOpaque || nonBlackEdgesCount < 3) return false

        val centerPx = pixels[(height / 2) * width + (width / 2)]
        val centerAlpha = (centerPx ushr 24) and 0xFF
        val centerBrightness = ((centerPx ushr 16) and 0xFF) +
            ((centerPx ushr 8) and 0xFF) +
            (centerPx and 0xFF)
        return centerAlpha > 200 && centerBrightness > 45
    }

    fun areRgbGridsSimilar(
        gridA: IntArray,
        gridB: IntArray,
        maxMeanChannelDiff: Double = 12.0
    ): Boolean {
        if (gridA.isEmpty() || gridB.isEmpty() || gridA.size != gridB.size) return false
        if (compareNormalizedGrids(gridA, gridB, maxMeanChannelDiff)) return true
        if (gridA.size == 256 && gridB.size == 256) {
            val croppedA = cropCenter70Grid16x16(gridA)
            if (compareNormalizedGrids(croppedA, gridB, maxMeanChannelDiff)) return true
            val croppedB = cropCenter70Grid16x16(gridB)
            if (compareNormalizedGrids(gridA, croppedB, maxMeanChannelDiff)) return true
        }
        return false
    }

    private fun compareNormalizedGrids(
        gridA: IntArray,
        gridB: IntArray,
        maxMeanChannelDiff: Double
    ): Boolean {
        val aHasAlpha = gridA.any { ((it ushr 24) and 0xFF) != 0 }
        val bHasAlpha = gridB.any { ((it ushr 24) and 0xFF) != 0 }
        var diffSum = 0L
        var compared = 0
        for (i in gridA.indices) {
            val pa = gridA[i]
            val pb = gridB[i]
            val aa = if (aHasAlpha) (pa ushr 24) and 0xFF else 255
            val ab = if (bHasAlpha) (pb ushr 24) and 0xFF else 255
            if (aa <= 128 || ab <= 128) continue
            val ra = (pa ushr 16) and 0xFF
            val ga = (pa ushr 8) and 0xFF
            val ba = pa and 0xFF
            val rb = (pb ushr 16) and 0xFF
            val gb = (pb ushr 8) and 0xFF
            val bb = pb and 0xFF
            diffSum += abs(ra - rb) + abs(ga - gb) + abs(ba - bb)
            compared++
        }
        val minRequired = (gridA.size / 4).coerceAtLeast(1)
        if (compared < minRequired) return false
        val meanDiff = diffSum.toDouble() / (compared * 3.0)
        return meanDiff <= maxMeanChannelDiff
    }

    private fun cropCenter70Grid16x16(grid: IntArray): IntArray {
        val side = 16
        val out = IntArray(side * side)
        val hasAlpha = grid.any { ((it ushr 24) and 0xFF) != 0 }
        val start = 0.15 * (side - 1)
        val span = 0.70 * (side - 1)
        for (y in 0 until side) {
            val sy = start + (y.toDouble() / (side - 1)) * span
            val y0 = sy.toInt().coerceIn(0, side - 1)
            val y1 = (y0 + 1).coerceIn(0, side - 1)
            val wy = sy - y0
            for (x in 0 until side) {
                val sx = start + (x.toDouble() / (side - 1)) * span
                val x0 = sx.toInt().coerceIn(0, side - 1)
                val x1 = (x0 + 1).coerceIn(0, side - 1)
                val wx = sx - x0

                val p00 = grid[y0 * side + x0]
                val p10 = grid[y0 * side + x1]
                val p01 = grid[y1 * side + x0]
                val p11 = grid[y1 * side + x1]

                fun interpChannel(shift: Int): Int {
                    val c00 = (p00 ushr shift) and 0xFF
                    val c10 = (p10 ushr shift) and 0xFF
                    val c01 = (p01 ushr shift) and 0xFF
                    val c11 = (p11 ushr shift) and 0xFF
                    val top = c00 * (1.0 - wx) + c10 * wx
                    val bottom = c01 * (1.0 - wx) + c11 * wx
                    return (top * (1.0 - wy) + bottom * wy).roundToInt().coerceIn(0, 255)
                }

                val a = if (hasAlpha) interpChannel(24) else 255
                val r = interpChannel(16)
                val g = interpChannel(8)
                val b = interpChannel(0)
                out[y * side + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    fun extractViewOnceFromCandidates(
        candidates: List<ViewOnceImageCandidate>,
        avatarBlocklist: ViewOnceAvatarBlocklist,
        onSave: (ViewOnceImageCandidate) -> String?
    ): ViewOnceExtractionResult {
        var rejectedAsAvatarCount = 0
        for (candidate in candidates) {
            if (candidate.bytes != null && (candidate.bytes.isEmpty() || !isSupportedImageBytes(candidate.bytes))) {
                continue
            }
            val matchesHash = candidate.contentHash != null && candidate.contentHash in avatarBlocklist.hashes
            val matchesGrid = candidate.pixelGrid != null &&
                avatarBlocklist.rgbGrids.any { blockGrid -> areRgbGridsSimilar(candidate.pixelGrid, blockGrid) }
            val matchesCircularMask = if (candidate.pixelGrid != null) {
                when {
                    candidate.width > 0 && candidate.height > 0 &&
                        candidate.pixelGrid.size >= candidate.width * candidate.height ->
                        isAvatarLikePixelGrid(candidate.pixelGrid, candidate.width, candidate.height)
                    candidate.pixelGrid.size == 256 &&
                        (candidate.width == 0 || (candidate.width == candidate.height && candidate.width <= 512)) ->
                        isAvatarLikePixelGrid(candidate.pixelGrid, 16, 16)
                    else -> false
                }
            } else {
                false
            }
            if (matchesHash || matchesGrid || matchesCircularMask) {
                rejectedAsAvatarCount++
                continue
            }
            val savedPath = onSave(candidate)
            if (!savedPath.isNullOrBlank()) {
                return ViewOnceExtractionResult(
                    localPath = savedPath,
                    source = candidate.source,
                    rejectedAsAvatarCount = rejectedAsAvatarCount
                )
            }
        }
        return ViewOnceExtractionResult(
            localPath = null,
            source = ViewOnceCaptureSource.NONE,
            rejectedAsAvatarCount = rejectedAsAvatarCount
        )
    }

    /**
     * Detects a mistakenly saved View Once preview path (avatar/DP filename, legacy unverified
     * `vo_<pkg>_...jpg` produced before large-icon fallback removal, or a circular DP bitmap).
     * For verified `vo_att_*` files on disk, only rejects if `isAvatarOrDpPath` or transparent
     * circular-mask corners (`alpha <= 12`), preventing false positives on dark-cornered JPEGs.
     */
    fun isInvalidViewOncePreviewPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return true
        if (isAvatarOrDpPath(path)) return true
        val file = File(path)
        val lowerName = file.name.lowercase()
        // Legacy files named `vo_<pkg>_...jpg` (without `vo_att_`) came from the removed large-icon fallback.
        if (isViewOnceArchivePath(path) && lowerName.startsWith("vo_") && !lowerName.startsWith(VIEW_ONCE_VERIFIED_PREFIX)) {
            return true
        }
        if (file.exists() && file.length() > 0L) {
            if (lowerName.startsWith(VIEW_ONCE_VERIFIED_PREFIX)) {
                return hasTransparentCircularMaskFile(file)
            }
            if (isLikelyCircularAvatarFile(file)) {
                return true
            }
        }
        return false
    }

    fun isLikelyCircularAvatarFile(file: File): Boolean {
        return try {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return false
            try {
                isLikelyCircularAvatarBitmap(bmp)
            } finally {
                bmp.recycle()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun hasTransparentCircularMaskFile(file: File): Boolean {
        return try {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return false
            try {
                hasTransparentCircularCorners(bmp)
            } finally {
                bmp.recycle()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun hasTransparentCircularCorners(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return true
        if (w != h || w > 512) return false
        val inset = (w / 16).coerceAtLeast(1).coerceAtMost((w - 1) / 2)
        val cornerOffsets = listOf(
            0 to 0,
            w - 1 to 0,
            0 to h - 1,
            w - 1 to h - 1,
            inset to inset,
            (w - 1 - inset) to inset,
            inset to (h - 1 - inset),
            (w - 1 - inset) to (h - 1 - inset)
        )
        val allCornersTransparent = cornerOffsets.all { (x, y) ->
            val px = bitmap.getPixel(x, y)
            ((px ushr 24) and 0xFF) <= 12
        }
        if (!allCornersTransparent) return false
        val centerPx = bitmap.getPixel(w / 2, h / 2)
        val centerAlpha = (centerPx ushr 24) and 0xFF
        val centerBrightness = ((centerPx ushr 16) and 0xFF) +
            ((centerPx ushr 8) and 0xFF) +
            (centerPx and 0xFF)
        return centerAlpha > 200 && centerBrightness > 45
    }

    internal fun isLikelyCircularAvatarBitmap(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return true
        if (w != h || w > 512) return false
        return try {
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            isAvatarLikePixelGrid(pixels, w, h)
        } catch (_: Throwable) {
            false
        }
    }

    private fun extractBitmapFromExtra(context: Context, value: Any?): Bitmap? {
        return when {
            value is Bitmap && value.width > 1 && value.height > 1 -> value
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && value is Icon -> {
                extractBitmapFromIcon(context, value)?.takeIf { it.width > 1 && it.height > 1 }
            }
            else -> null
        }
    }

    private fun computeNormalizedRgbGrid(bitmap: Bitmap): IntArray? {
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

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun computeBitmapHash(bitmap: Bitmap): String? {
        return try {
            val baos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
            sha256Hex(baos.toByteArray())
        } catch (_: Throwable) {
            null
        }
    }

    internal fun saveViewOnceBitmapAsJpeg(
        context: Context,
        bitmap: Bitmap,
        packageName: String,
        entityFingerprint: String,
        timestampMillis: Long,
        sourceTag: String = "preview"
    ): String? {
        val dir = getViewOnceDir(context)
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9]"), "_")
        val safeTs = if (timestampMillis > 0L) timestampMillis else System.currentTimeMillis()
        val seed = "$safePkg|$safeTs|$entityFingerprint|$sourceTag"
        val uniqueId = com.wamemory.app.data.local.entity.NotificationMessageEntity.sha256(seed).take(16)
        val file = File(dir, "${VIEW_ONCE_VERIFIED_PREFIX}${safePkg}_${safeTs}_${uniqueId}.jpg")
        if (file.exists() && file.length() > 0L) return file.absolutePath
        val tmpFile = File(dir, "${file.name}.tmp")
        return try {
            FileOutputStream(tmpFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                fos.flush()
            }
            if (tmpFile.exists() && tmpFile.length() > 0L) {
                if (file.exists()) file.delete()
                if (tmpFile.renameTo(file)) file.absolutePath else {
                    tmpFile.copyTo(file, overwrite = true)
                    tmpFile.delete()
                    file.absolutePath
                }
            } else {
                if (tmpFile.exists()) tmpFile.delete()
                null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed saving View Once JPEG: ${e.message}")
            if (tmpFile.exists()) tmpFile.delete()
            null
        }
    }

    fun saveViewOnceStreamAsJpeg(
        context: Context,
        inputStream: InputStream,
        packageName: String,
        timestampMillis: Long
    ): String? = saveViewOnceStreamAsJpeg(
        context = context,
        inputStream = inputStream,
        packageName = packageName,
        entityFingerprint = "",
        timestampMillis = timestampMillis
    )

    fun saveViewOnceStreamAsJpeg(
        context: Context,
        inputStream: InputStream,
        packageName: String,
        entityFingerprint: String,
        timestampMillis: Long
    ): String? {
        val bytes = try {
            inputStream.use { it.readBytes() }
        } catch (_: Throwable) {
            return null
        }
        return saveViewOnceBytesAsJpeg(
            context = context,
            bytes = bytes,
            packageName = packageName,
            entityFingerprint = entityFingerprint,
            timestampMillis = timestampMillis,
            sourceTag = "uri"
        )
    }

    fun saveViewOnceBytesAsJpeg(
        context: Context,
        bytes: ByteArray,
        packageName: String,
        entityFingerprint: String = "",
        timestampMillis: Long,
        sourceTag: String = "uri"
    ): String? {
        if (bytes.isEmpty()) return null
        val effectiveFp = entityFingerprint.ifBlank { sha256Hex(bytes) }

        val decoded = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
        if (decoded != null) {
            try {
                if (decoded.width <= 1 || decoded.height <= 1) return null
                if (isLikelyCircularAvatarBitmap(decoded)) return null
                return saveViewOnceBitmapAsJpeg(context, decoded, packageName, effectiveFp, timestampMillis, sourceTag)
            } finally {
                decoded.recycle()
            }
        }

        if (!isSupportedImageBytes(bytes)) return null
        return writeRawViewOnceBytesAsJpeg(
            context = context,
            bytes = bytes,
            packageName = packageName,
            entityFingerprint = effectiveFp,
            timestampMillis = timestampMillis,
            sourceTag = "raw_$sourceTag"
        )
    }

    private fun writeRawViewOnceBytesAsJpeg(
        context: Context,
        bytes: ByteArray,
        packageName: String,
        entityFingerprint: String,
        timestampMillis: Long,
        sourceTag: String
    ): String? {
        if (bytes.isEmpty()) return null
        val dir = getViewOnceDir(context)
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9]"), "_")
        val safeTs = if (timestampMillis > 0L) timestampMillis else System.currentTimeMillis()
        val effectiveFp = entityFingerprint.ifBlank { sha256Hex(bytes) }
        val seed = "$safePkg|$safeTs|$effectiveFp|$sourceTag"
        val uniqueId = com.wamemory.app.data.local.entity.NotificationMessageEntity.sha256(seed).take(16)
        val file = File(dir, "${VIEW_ONCE_VERIFIED_PREFIX}${safePkg}_${safeTs}_${uniqueId}.jpg")
        if (file.exists() && file.length() > 0L) return file.absolutePath
        val tmpFile = File(dir, "${file.name}.tmp")
        return try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
            }
            if (tmpFile.exists() && tmpFile.length() > 0L) {
                if (file.exists()) file.delete()
                if (tmpFile.renameTo(file)) file.absolutePath else {
                    tmpFile.copyTo(file, overwrite = true)
                    tmpFile.delete()
                    file.absolutePath
                }
            } else {
                if (tmpFile.exists()) tmpFile.delete()
                null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed saving View Once stream: ${e.message}")
            if (tmpFile.exists()) tmpFile.delete()
            null
        }
    }

    /**
     * Checks if a path points to a contact avatar / profile picture (DP).
     */
    fun isAvatarOrDpPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val lower = path.lowercase()
        return lower.contains("/contact_avatars/") ||
            lower.contains("\\contact_avatars\\") ||
            lower.endsWith("_pfp.png") ||
            lower.endsWith("_pfp.webp") ||
            (lower.endsWith("_icon.webp") &&
                !lower.endsWith("_picture_icon.webp") &&
                !lower.endsWith("_pic_icon.webp")) ||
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
