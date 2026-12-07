package com.wamemory.app.util

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.service.NotificationParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

object AvatarHelper {

    private const val TAG = "AvatarHelper"
    private const val AVATAR_DIR = "contact_avatars"

    private val fileWriteLock = Any()
    private val NO_AVATAR_SENTINEL = File("")
    private val avatarCache = ConcurrentHashMap<String, File>()
    private val _avatarVersion = MutableStateFlow(0L)
    val avatarVersion: StateFlow<Long> = _avatarVersion.asStateFlow()

    fun getAvatarDir(context: Context): File {
        val dir = File(context.filesDir, AVATAR_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun isValidImageFile(file: File): Boolean {
        if (!file.exists() || file.length() < 12L) return false
        return try {
            val header = ByteArray(12)
            val read = FileInputStream(file).use { it.read(header) }
            if (read < 8) return false
            val isPng = header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
                header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()
            val isWebp = read >= 12 &&
                header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
                header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
            isPng || isWebp
        } catch (_: Exception) {
            false
        }
    }

    private fun findAvatarFileForKey(dir: File, key: String): File? {
        val png = File(dir, "${key}_pfp.png")
        if (isValidImageFile(png)) return png
        val webp = File(dir, "${key}_pfp.webp")
        if (isValidImageFile(webp)) return webp
        return null
    }

    /**
     * Retrieves the saved contact PFP / DP file for a given conversation.
     * Strictly scoped to [packageName] when provided so WhatsApp, Business, and Instagram
     * contacts with the same display name never leak each other's profile pictures.
     */
    fun getAvatarFile(context: Context, conversationTitle: String, packageName: String? = null): File? {
        val cleanConv = NotificationMessageEntity.normalizeTitle(conversationTitle) ?: conversationTitle.trim()
        if (cleanConv.isBlank() || NotificationMessageEntity.isGenericConversationTitle(cleanConv)) return null

        val cacheKey = "${packageName.orEmpty()}|${cleanConv.lowercase()}"
        avatarCache[cacheKey]?.let { cached ->
            if (cached === NO_AVATAR_SENTINEL) return null
            if (cached.exists() && cached.length() > 0L) return cached
            avatarCache.remove(cacheKey)
        }

        val dir = getAvatarDir(context)
        val resolved: File? = if (!packageName.isNullOrBlank()) {
            val key = NotificationMessageEntity.sha256("$packageName|$cleanConv".lowercase())
            findAvatarFileForKey(dir, key)
        } else {
            val pkgs = listOf(
                NotificationMessageEntity.PKG_WHATSAPP,
                NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
                NotificationMessageEntity.PKG_INSTAGRAM
            )
            var found: File? = null
            for (pkg in pkgs) {
                val key = NotificationMessageEntity.sha256("$pkg|$cleanConv".lowercase())
                found = findAvatarFileForKey(dir, key)
                if (found != null) break
            }
            if (found == null) {
                val titleOnlyKey = NotificationMessageEntity.sha256(cleanConv.lowercase())
                found = findAvatarFileForKey(dir, titleOnlyKey)
            }
            found
        }

        avatarCache[cacheKey] = resolved ?: NO_AVATAR_SENTINEL
        return resolved
    }

    /**
     * Deletes any saved contact avatar file associated with a generic or orphaned title.
     */
    fun cleanupAvatarForTitle(context: Context, conversationTitle: String, packageName: String? = null) {
        try {
            val cleanConv = NotificationMessageEntity.normalizeTitle(conversationTitle) ?: conversationTitle.trim()
            if (cleanConv.isBlank()) return
            val dir = getAvatarDir(context)
            val keys = mutableListOf<String>()
            if (!packageName.isNullOrBlank()) {
                keys.add(NotificationMessageEntity.sha256("$packageName|$cleanConv".lowercase()))
            } else {
                listOf(
                    NotificationMessageEntity.PKG_WHATSAPP,
                    NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
                    NotificationMessageEntity.PKG_INSTAGRAM
                ).forEach { pkg ->
                    keys.add(NotificationMessageEntity.sha256("$pkg|$cleanConv".lowercase()))
                }
            }
            keys.add(NotificationMessageEntity.sha256(cleanConv.lowercase()))

            synchronized(fileWriteLock) {
                for (key in keys) {
                    File(dir, "${key}_pfp.png").let { if (it.exists()) it.delete() }
                    File(dir, "${key}_pfp.webp").let { if (it.exists()) it.delete() }
                }
                avatarCache.clear()
                _avatarVersion.value++
            }
        } catch (_: Exception) {}
    }

    /**
     * Extracts contact/group PFP / DP from incoming StatusBarNotification and saves to app-private storage.
     * For group chats, only notification large icons represent the group DP, while individual
     * MessagingStyle person icons are saved strictly to each sender without overwriting the group DP.
     */
    fun extractAndSaveAvatar(
        context: Context,
        sbn: StatusBarNotification,
        conversationTitle: String,
        packageName: String,
        targetSender: String? = null,
        isGroup: Boolean = false
    ): String? {
        val cleanConv = NotificationMessageEntity.normalizeTitle(conversationTitle) ?: conversationTitle.trim()
        if (cleanConv.isBlank() || NotificationMessageEntity.isGenericConversationTitle(cleanConv)) {
            return null
        }

        val notification = sbn.notification ?: return null
        val extras = notification.extras
        val messagingStyle = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        } catch (_: Exception) {
            null
        }
        val resolvedIsGroup = isGroup || messagingStyle?.isGroupConversation == true

        val candidates = mutableListOf<Bitmap>()

        // 1. Notification large icons (primary avatar source for 1-on-1 chats and group icon source for groups)
        if (extras != null) {
            try {
                val largeBigObj = extras.get("android.largeIcon.big")
                if (largeBigObj is Bitmap && largeBigObj.width > 32 && largeBigObj.height > 32) {
                    candidates.add(largeBigObj)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && largeBigObj is Icon && !isResourceIcon(largeBigObj)) {
                    extractBitmapFromIcon(context, largeBigObj)?.let { candidates.add(it) }
                }
            } catch (e: Exception) {
                Log.d(TAG, "android.largeIcon.big extraction skipped: ${e.message}")
            }

            try {
                @Suppress("DEPRECATION")
                val largeObj = extras.get(Notification.EXTRA_LARGE_ICON)
                if (largeObj is Bitmap && largeObj.width > 32 && largeObj.height > 32) {
                    candidates.add(largeObj)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && largeObj is Icon && !isResourceIcon(largeObj)) {
                    extractBitmapFromIcon(context, largeObj)?.let { candidates.add(it) }
                }
            } catch (e: Exception) {
                Log.d(TAG, "EXTRA_LARGE_ICON extraction skipped: ${e.message}")
            }
        }

        try {
            @Suppress("DEPRECATION")
            val directBmp = notification.largeIcon
            if (directBmp != null && directBmp.width > 32 && directBmp.height > 32) {
                candidates.add(directBmp)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val icon = notification.getLargeIcon()
                if (icon != null && !isResourceIcon(icon)) {
                    extractBitmapFromIcon(context, icon)?.let { candidates.add(it) }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "largeIcon extraction skipped: ${e.message}")
        }

        // 2. MessagingStyle person icons
        val selfUserName = messagingStyle?.user?.name?.toString()?.trim()
        try {
            messagingStyle?.messages?.forEach { msg ->
                val person = msg.person ?: return@forEach
                val personName = person.name?.toString()?.trim()
                if (NotificationParser.isSelfName(personName, selfUserName)) return@forEach
                val personIcon = person.icon ?: return@forEach
                if (personIcon.type == androidx.core.graphics.drawable.IconCompat.TYPE_RESOURCE) return@forEach

                val drawable = personIcon.loadDrawable(context) ?: return@forEach
                val bmp = if (drawable is android.graphics.drawable.BitmapDrawable) {
                    drawable.bitmap
                } else {
                    val w = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 256
                    val h = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 256
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { canvasBmp ->
                        val canvas = android.graphics.Canvas(canvasBmp)
                        drawable.setBounds(0, 0, canvas.width, canvas.height)
                        drawable.draw(canvas)
                    }
                }
                if (bmp.width > 32 && bmp.height > 32 && !isLikelyPlaceholderIcon(bmp)) {
                    if (!resolvedIsGroup) {
                        // In a 1-on-1 chat, a non-self sender icon belongs directly to the contact
                        if (personName.isNullOrBlank() ||
                            NotificationMessageEntity.normalizeTitle(personName).equals(cleanConv, ignoreCase = true)
                        ) {
                            candidates.add(bmp)
                        }
                    } else if (!personName.isNullOrBlank()) {
                        // In a group chat, save each member's personal DP to their own DM key without polluting the group key
                        val cleanMember = NotificationMessageEntity.normalizeTitle(personName) ?: personName
                        if (!cleanMember.equals(cleanConv, ignoreCase = true) &&
                            !NotificationMessageEntity.isGenericConversationTitle(cleanMember)
                        ) {
                            val enhancedMember = enhanceAvatarBitmap(bmp, targetSize = 384)
                            saveAvatarBitmap(context, enhancedMember, cleanMember, packageName)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "MessagingStyle extraction skipped: ${e.message}")
        }

        // Reject default grey/monochrome placeholder silhouette bitmaps and tiny icons
        val bestCandidate = candidates
            .filter { it.width > 32 && it.height > 32 && !isLikelyPlaceholderIcon(it) }
            .maxByOrNull { it.width * it.height }
            ?: return null

        val enhanced = enhanceAvatarBitmap(bestCandidate, targetSize = 384)
        // Only associate targetSender if it is NOT a group chat (prevents group DPs from overwriting personal DPs)
        val safeTargetSender = if (!resolvedIsGroup) targetSender else null
        return saveAvatarBitmap(context, enhanced, cleanConv, packageName, safeTargetSender)
    }

    /**
     * Detects flat 2-tone monochrome silhouette/placeholder bitmaps (such as WhatsApp or Instagram's
     * default grey contact/group icons) so they are not archived over WAMemory's clean UI fallbacks.
     */
    internal fun isLikelyPlaceholderIcon(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return true

        return try {
            val sampleSize = 24
            val scaled = if (w != sampleSize || h != sampleSize) {
                Bitmap.createScaledBitmap(bitmap, sampleSize, sampleSize, true)
            } else {
                bitmap
            }
            val lumaBuckets = IntArray(32)
            var opaqueCount = 0
            var totalChroma = 0L
            val distinctColors = HashSet<Int>(32)

            val center = (sampleSize - 1) / 2.0
            val maxRadiusSq = (sampleSize * 0.35) * (sampleSize * 0.35)

            for (y in 0 until sampleSize) {
                val dy = y - center
                for (x in 0 until sampleSize) {
                    val dx = x - center
                    if (dx * dx + dy * dy > maxRadiusSq) continue

                    val px = scaled.getPixel(x, y)
                    val a = (px ushr 24) and 0xFF
                    if (a < 200) continue

                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    val chroma = maxOf(r, g, b) - minOf(r, g, b)
                    totalChroma += chroma

                    val luma = (77 * r + 150 * g + 29 * b) shr 8
                    lumaBuckets[(luma shr 3).coerceIn(0, 31)]++
                    distinctColors.add(((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4))
                    opaqueCount++
                }
            }

            if (scaled !== bitmap) scaled.recycle()
            if (opaqueCount < 20) return true

            val avgChroma = totalChroma.toFloat() / opaqueCount
            val sortedBuckets = lumaBuckets.sortedDescending()
            val topTwoCount = sortedBuckets[0] + sortedBuckets[1]
            val topTwoShare = topTwoCount.toFloat() / opaqueCount

            // Pure achromatic/neutral placeholder icons have nearly zero saturation and <= 2 dominant shades
            avgChroma < 8f && (topTwoShare >= 0.90f || distinctColors.size <= 16)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Upscales and sharpens low-res avatars so they appear crisp and sharp on modern high-DPI displays.
     */
    fun enhanceAvatarBitmap(source: Bitmap, targetSize: Int = 384): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source

        val maxDim = maxOf(w, h)
        val scale = if (maxDim < targetSize) targetSize.toFloat() / maxDim else 1f
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)

        val scaledBmp = if (scale > 1.05f) {
            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                isDither = true
            }
            canvas.drawBitmap(source, null, android.graphics.Rect(0, 0, targetW, targetH), paint)
            bmp
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true) ?: source
        }

        return applyEdgeSharpening(scaledBmp) ?: scaledBmp
    }

    /**
     * Applies a subtle 3x3 unsharp mask / edge-sharpening convolution kernel
     * to counteract upscaling softness while preserving transparency.
     */
    private fun applyEdgeSharpening(bitmap: Bitmap): Bitmap? {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 3 || height < 3) return bitmap

        return try {
            val inPixels = IntArray(width * height)
            val outPixels = IntArray(width * height)
            bitmap.getPixels(inPixels, 0, width, 0, 0, width, height)

            val centerWeight = 1.45f
            val neighborWeight = 0.1125f // 4 * 0.1125 = 0.45; 1.45 - 0.45 = 1.0

            for (y in 0 until height) {
                val yOffset = y * width
                val yPrev = if (y > 0) (y - 1) * width else yOffset
                val yNext = if (y < height - 1) (y + 1) * width else yOffset

                for (x in 0 until width) {
                    val idx = yOffset + x
                    val center = inPixels[idx]
                    val a = (center ushr 24) and 0xFF

                    // Preserve transparent or near-transparent pixels (corners)
                    if (a < 15) {
                        outPixels[idx] = center
                        continue
                    }

                    val xPrev = if (x > 0) x - 1 else x
                    val xNext = if (x < width - 1) x + 1 else x

                    val up = inPixels[yPrev + x]
                    val down = inPixels[yNext + x]
                    val left = inPixels[yOffset + xPrev]
                    val right = inPixels[yOffset + xNext]

                    val rC = (center ushr 16) and 0xFF
                    val gC = (center ushr 8) and 0xFF
                    val bC = center and 0xFF

                    val rNeighbors = ((up ushr 16) and 0xFF) + ((down ushr 16) and 0xFF) +
                            ((left ushr 16) and 0xFF) + ((right ushr 16) and 0xFF)
                    val gNeighbors = ((up ushr 8) and 0xFF) + ((down ushr 8) and 0xFF) +
                            ((left ushr 8) and 0xFF) + ((right ushr 8) and 0xFF)
                    val bNeighbors = (up and 0xFF) + (down and 0xFF) +
                            (left and 0xFF) + (right and 0xFF)

                    val rOut = (rC * centerWeight - rNeighbors * neighborWeight).toInt().coerceIn(0, 255)
                    val gOut = (gC * centerWeight - gNeighbors * neighborWeight).toInt().coerceIn(0, 255)
                    val bOut = (bC * centerWeight - bNeighbors * neighborWeight).toInt().coerceIn(0, 255)

                    outPixels[idx] = (a shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
                }
            }

            val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            result.setPixels(outPixels, 0, width, 0, 0, width, height)
            result
        } catch (_: Throwable) {
            bitmap
        }
    }

    private fun isResourceIcon(icon: Icon): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            icon.type == Icon.TYPE_RESOURCE
        } else false
    }

    private fun extractBitmapFromIcon(context: Context, icon: Icon): Bitmap? {
        return NotificationMediaExtractor.extractBitmapFromIcon(context, icon)
    }

    private fun writeBitmapAtomically(bitmap: Bitmap, targetFile: File, format: Bitmap.CompressFormat): Boolean {
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.${System.nanoTime()}.tmp")
        return try {
            FileOutputStream(tempFile).use { fos ->
                val ok = bitmap.compress(format, 100, fos)
                fos.flush()
                if (!ok) {
                    tempFile.delete()
                    return false
                }
            }
            if (tempFile.length() <= 0L) {
                tempFile.delete()
                return false
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }
            tempFile.renameTo(targetFile)
        } catch (e: Exception) {
            tempFile.delete()
            Log.w(TAG, "Atomic avatar write failed for ${targetFile.name}: ${e.message}")
            false
        }
    }

    private fun saveAvatarBitmap(
        context: Context,
        bitmap: Bitmap,
        cleanConv: String,
        packageName: String,
        targetSender: String? = null
    ): String? {
        val dir = getAvatarDir(context)
        val key = NotificationMessageEntity.sha256("$packageName|$cleanConv".lowercase())
        val pngFile = File(dir, "${key}_pfp.png")
        val webpFile = File(dir, "${key}_pfp.webp")

        return synchronized(fileWriteLock) {
            // Guard: Never downgrade valid higher-resolution existing avatar with lower-resolution bitmap
            if (isValidImageFile(pngFile)) {
                try {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(pngFile.absolutePath, opts)
                    if (opts.outWidth * opts.outHeight > bitmap.width * bitmap.height) {
                        return@synchronized pngFile.absolutePath
                    }
                } catch (_: Exception) {}
            }

            try {
                // 1. Atomic lossless PNG write
                val pngSaved = writeBitmapAtomically(bitmap, pngFile, Bitmap.CompressFormat.PNG)
                if (!pngSaved) return@synchronized null

                // 2. Atomic lossless WebP write
                val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSLESS
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                writeBitmapAtomically(bitmap, webpFile, webpFormat)

                // Mirror strictly within same package to 1-on-1 targetSender only when distinct and not a group
                if (!targetSender.isNullOrBlank() &&
                    !NotificationParser.isSelfName(targetSender) &&
                    !targetSender.equals(cleanConv, ignoreCase = true)
                ) {
                    val cleanSender = NotificationMessageEntity.normalizeTitle(targetSender) ?: targetSender.trim()
                    val senderKey = NotificationMessageEntity.sha256("$packageName|$cleanSender".lowercase())
                    val senderPng = File(dir, "${senderKey}_pfp.png")
                    val senderWebp = File(dir, "${senderKey}_pfp.webp")
                    try {
                        pngFile.copyTo(senderPng, overwrite = true)
                        if (webpFile.exists()) {
                            webpFile.copyTo(senderWebp, overwrite = true)
                        }
                        avatarCache["$packageName|${cleanSender.lowercase()}"] = senderPng
                    } catch (_: Exception) {}
                }

                avatarCache["$packageName|${cleanConv.lowercase()}"] = pngFile
                avatarCache["|${cleanConv.lowercase()}"] = pngFile
                _avatarVersion.value++

                Log.i(TAG, "Saved high-res contact avatar for $cleanConv ($packageName) [${bitmap.width}x${bitmap.height}] -> ${pngFile.absolutePath}")
                pngFile.absolutePath
            } catch (e: IOException) {
                Log.e(TAG, "Failed to save avatar bitmap: ${e.message}")
                null
            }
        }
    }

    /**
     * Background hygiene & upgrade pass:
     * 1. Deletes 0-byte, truncated/corrupt, or leftover .tmp files that cause Coil errors.
     * 2. Removes cached grey default silhouette placeholders so UI fallbacks show cleanly.
     * 3. Atomically enhances any remaining low-res avatars to crisp 384px lossless PNG/WebP.
     */
    fun enhanceExistingAvatars(context: Context) {
        try {
            val dir = getAvatarDir(context)
            val files = dir.listFiles() ?: return
            var changed = false

            for (file in files) {
                if (!file.isFile) continue
                val name = file.name
                if (name.endsWith(".tmp")) {
                    file.delete()
                    continue
                }
                if (!name.endsWith("_pfp.webp") && !name.endsWith("_pfp.png")) continue

                if (!isValidImageFile(file)) {
                    synchronized(fileWriteLock) {
                        file.delete()
                    }
                    changed = true
                    continue
                }

                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                    synchronized(fileWriteLock) {
                        file.delete()
                    }
                    changed = true
                    continue
                }

                val decoded = BitmapFactory.decodeFile(file.absolutePath)
                if (decoded == null) {
                    synchronized(fileWriteLock) {
                        file.delete()
                    }
                    changed = true
                    continue
                }

                if (isLikelyPlaceholderIcon(decoded)) {
                    synchronized(fileWriteLock) {
                        val baseName = name.substringBeforeLast(".")
                        File(dir, "$baseName.png").delete()
                        File(dir, "$baseName.webp").delete()
                    }
                    decoded.recycle()
                    changed = true
                    continue
                }

                if (opts.outWidth in 1..256 || opts.outHeight in 1..256) {
                    val enhanced = enhanceAvatarBitmap(decoded, targetSize = 384)
                    val baseName = name.substringBeforeLast(".")
                    val targetPng = File(dir, "$baseName.png")
                    val targetWebp = File(dir, "$baseName.webp")
                    synchronized(fileWriteLock) {
                        writeBitmapAtomically(enhanced, targetPng, Bitmap.CompressFormat.PNG)
                        val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            Bitmap.CompressFormat.WEBP_LOSSLESS
                        } else {
                            @Suppress("DEPRECATION")
                            Bitmap.CompressFormat.WEBP
                        }
                        writeBitmapAtomically(enhanced, targetWebp, fmt)
                    }
                    if (enhanced !== decoded) enhanced.recycle()
                    changed = true
                }
                decoded.recycle()
            }

            if (changed) {
                avatarCache.clear()
                _avatarVersion.value++
            }
            Log.i(TAG, "Finished avatar integrity audit & enhancement (changed=$changed)")
        } catch (e: Exception) {
            Log.w(TAG, "Error enhancing existing avatars: ${e.message}")
        }
    }

    /**
     * Finds an existing saved contact avatar in [candidateTitles] that closely matches the saved
     * avatar of [sourceTitle] (e.g., matching a duplicated self-handle thread to the real contact).
     */
    fun findMatchingContactByAvatar(
        context: Context,
        sourceTitle: String,
        packageName: String,
        candidateTitles: Collection<String>
    ): String? {
        val srcFile = getAvatarFile(context, sourceTitle, packageName) ?: return null
        val srcBmp = BitmapFactory.decodeFile(srcFile.absolutePath) ?: return null
        val srcSample = try {
            Bitmap.createScaledBitmap(srcBmp, 16, 16, true)
        } finally {
            srcBmp.recycle()
        }
        val srcPixels = IntArray(16 * 16)
        srcSample.getPixels(srcPixels, 0, 16, 0, 0, 16, 16)
        srcSample.recycle()

        var bestMatch: String? = null
        var bestDiff = Double.MAX_VALUE
        val candPixels = IntArray(16 * 16)

        for (candidate in candidateTitles) {
            if (candidate.equals(sourceTitle, ignoreCase = true)) continue
            val candFile = getAvatarFile(context, candidate, packageName) ?: continue
            val candBmp = BitmapFactory.decodeFile(candFile.absolutePath) ?: continue
            val candSample = try {
                Bitmap.createScaledBitmap(candBmp, 16, 16, true)
            } finally {
                candBmp.recycle()
            }
            candSample.getPixels(candPixels, 0, 16, 0, 0, 16, 16)
            candSample.recycle()

            var diffSum = 0L
            for (i in srcPixels.indices) {
                val p1 = srcPixels[i]
                val p2 = candPixels[i]
                diffSum += abs(((p1 shr 16) and 0xFF) - ((p2 shr 16) and 0xFF))
                diffSum += abs(((p1 shr 8) and 0xFF) - ((p2 shr 8) and 0xFF))
                diffSum += abs((p1 and 0xFF) - (p2 and 0xFF))
            }
            val meanDiff = diffSum.toDouble() / (srcPixels.size * 3.0)
            if (meanDiff < bestDiff) {
                bestDiff = meanDiff
                bestMatch = candidate
            }
        }
        return if (bestDiff <= 10.0) bestMatch else null
    }
}
