package com.wamemory.app.util

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object AvatarHelper {

    private const val TAG = "AvatarHelper"
    private const val AVATAR_DIR = "contact_avatars"

    fun getAvatarDir(context: Context): File {
        val dir = File(context.filesDir, AVATAR_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun findAvatarFileForKey(dir: File, key: String): File? {
        val png = File(dir, "${key}_pfp.png")
        if (png.exists() && png.length() > 0L) return png
        val webp = File(dir, "${key}_pfp.webp")
        if (webp.exists() && webp.length() > 0L) return webp
        return null
    }

    /**
     * Retrieves the saved contact PFP / DP file for a given conversation.
     * Prefers high-resolution lossless PNG if available, falling back to WebP.
     */
    fun getAvatarFile(context: Context, conversationTitle: String, packageName: String? = null): File? {
        val cleanConv = NotificationMessageEntity.normalizeTitle(conversationTitle) ?: conversationTitle.trim()
        if (cleanConv.isBlank()) return null
        val dir = getAvatarDir(context)

        // 1. Check with specific package if known
        if (!packageName.isNullOrBlank()) {
            val key = NotificationMessageEntity.sha256("$packageName|$cleanConv".lowercase())
            findAvatarFileForKey(dir, key)?.let { return it }
        }

        // 2. Check known packages
        val pkgs = listOf(
            NotificationMessageEntity.PKG_WHATSAPP,
            NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
            NotificationMessageEntity.PKG_INSTAGRAM
        )
        for (pkg in pkgs) {
            val key = NotificationMessageEntity.sha256("$pkg|$cleanConv".lowercase())
            findAvatarFileForKey(dir, key)?.let { return it }
        }

        // 3. Check title-only key
        val titleOnlyKey = NotificationMessageEntity.sha256(cleanConv.lowercase())
        findAvatarFileForKey(dir, titleOnlyKey)?.let { return it }

        return null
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
            }
            keys.add(NotificationMessageEntity.sha256(cleanConv.lowercase()))

            for (key in keys) {
                File(dir, "${key}_pfp.png").let { if (it.exists()) it.delete() }
                File(dir, "${key}_pfp.webp").let { if (it.exists()) it.delete() }
            }
        } catch (_: Exception) {}
    }

    /**
     * Extracts contact PFP / DP from incoming StatusBarNotification and saves to app-private storage.
     * Inspects ALL available notification icon sources and selects the highest resolution bitmap.
     * Low-resolution thumbnails are upscaled and edge-sharpened for maximum clarity.
     */
    fun extractAndSaveAvatar(
        context: Context,
        sbn: StatusBarNotification,
        conversationTitle: String,
        packageName: String,
        targetSender: String? = null
    ): String? {
        val cleanConv = NotificationMessageEntity.normalizeTitle(conversationTitle) ?: conversationTitle.trim()
        if (cleanConv.isBlank() || NotificationMessageEntity.isGenericConversationTitle(cleanConv)) {
            return null
        }

        val notification = sbn.notification ?: return null
        val extras = notification.extras

        val candidates = mutableListOf<Bitmap>()

        // 1. Try EXTRA_LARGE_ICON_BIG ("android.largeIcon.big") - often high-res when notification is expanded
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
        }

        // 2. Try EXTRA_LARGE_ICON
        if (extras != null) {
            try {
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

        // 3. Try notification.largeIcon directly, or getLargeIcon() on API 23+
        try {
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

        // 4. Try MessagingStyle person icons across all messages
        try {
            val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            messagingStyle?.messages?.forEach { msg ->
                val personIcon = msg.person?.icon
                if (personIcon != null && personIcon.type != androidx.core.graphics.drawable.IconCompat.TYPE_RESOURCE) {
                    val drawable = personIcon.loadDrawable(context)
                    if (drawable is android.graphics.drawable.BitmapDrawable) {
                        candidates.add(drawable.bitmap)
                    } else if (drawable != null) {
                        val w = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 256
                        val h = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 256
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        val canvas = android.graphics.Canvas(bmp)
                        drawable.setBounds(0, 0, canvas.width, canvas.height)
                        drawable.draw(canvas)
                        candidates.add(bmp)
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "MessagingStyle extraction skipped: ${e.message}")
        }

        // Pick candidate with highest total resolution (width * height)
        val bestCandidate = candidates
            .filter { it.width > 32 && it.height > 32 }
            .maxByOrNull { it.width * it.height }
            ?: return null

        val enhanced = enhanceAvatarBitmap(bestCandidate, targetSize = 384)
        return saveAvatarBitmap(context, enhanced, cleanConv, packageName, targetSender)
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
        val titleOnlyKey = NotificationMessageEntity.sha256(cleanConv.lowercase())
        val titlePngFile = File(dir, "${titleOnlyKey}_pfp.png")
        val titleWebpFile = File(dir, "${titleOnlyKey}_pfp.webp")

        // Guard: Never downgrade higher-resolution existing avatar with lower-resolution bitmap
        if (pngFile.exists() && pngFile.length() > 0L) {
            try {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(pngFile.absolutePath, opts)
                if (opts.outWidth * opts.outHeight > bitmap.width * bitmap.height) {
                    return pngFile.absolutePath
                }
            } catch (_: Exception) {}
        }

        return try {
            // 1. Write Lossless PNG
            FileOutputStream(pngFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                fos.flush()
            }

            // 2. Write Lossless WebP for compatibility
            try {
                FileOutputStream(webpFile).use { fos ->
                    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    bitmap.compress(format, 100, fos)
                    fos.flush()
                }
            } catch (_: Exception) {}

            try {
                pngFile.copyTo(titlePngFile, overwrite = true)
                if (webpFile.exists()) webpFile.copyTo(titleWebpFile, overwrite = true)
            } catch (_: Exception) {}

            if (!targetSender.isNullOrBlank() && 
                !targetSender.equals("You", ignoreCase = true) && 
                !targetSender.equals("Me", ignoreCase = true) && 
                !targetSender.equals(cleanConv, ignoreCase = true)
            ) {
                val cleanSender = NotificationMessageEntity.normalizeTitle(targetSender) ?: targetSender.trim()
                val senderKey = NotificationMessageEntity.sha256("$packageName|$cleanSender".lowercase())
                val senderPng = File(dir, "${senderKey}_pfp.png")
                val senderWebp = File(dir, "${senderKey}_pfp.webp")
                val senderTitleKey = NotificationMessageEntity.sha256(cleanSender.lowercase())
                val senderTitlePng = File(dir, "${senderTitleKey}_pfp.png")
                val senderTitleWebp = File(dir, "${senderTitleKey}_pfp.webp")
                try {
                    pngFile.copyTo(senderPng, overwrite = true)
                    pngFile.copyTo(senderTitlePng, overwrite = true)
                    if (webpFile.exists()) {
                        webpFile.copyTo(senderWebp, overwrite = true)
                        webpFile.copyTo(senderTitleWebp, overwrite = true)
                    }
                } catch (_: Exception) {}
            }

            Log.i(TAG, "Saved high-res contact avatar for $cleanConv ($packageName) [${bitmap.width}x${bitmap.height}] -> ${pngFile.absolutePath}")
            pngFile.absolutePath
        } catch (e: IOException) {
            Log.e(TAG, "Failed to save avatar bitmap: ${e.message}")
            null
        }
    }

    /**
     * One-time background upgrade: Iterates any existing avatar files on disk,
     * enhancing any low-res or lossy files to crisp lossless PNGs.
     */
    fun enhanceExistingAvatars(context: Context) {
        try {
            val dir = getAvatarDir(context)
            val files = dir.listFiles() ?: return
            for (file in files) {
                if (!file.isFile || file.length() <= 0L) continue
                val name = file.name
                if (!name.endsWith("_pfp.webp") && !name.endsWith("_pfp.png")) continue

                // Check resolution
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                if (opts.outWidth in 1..256 || opts.outHeight in 1..256) {
                    val decoded = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: continue
                    val enhanced = enhanceAvatarBitmap(decoded, targetSize = 384)
                    val baseName = name.substringBeforeLast(".")
                    val targetPng = File(dir, "$baseName.png")
                    val targetWebp = File(dir, "$baseName.webp")
                    try {
                        FileOutputStream(targetPng).use { fos ->
                            enhanced.compress(Bitmap.CompressFormat.PNG, 100, fos)
                            fos.flush()
                        }
                        FileOutputStream(targetWebp).use { fos ->
                            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                Bitmap.CompressFormat.WEBP_LOSSLESS
                            } else {
                                @Suppress("DEPRECATION")
                                Bitmap.CompressFormat.WEBP
                            }
                            enhanced.compress(fmt, 100, fos)
                            fos.flush()
                        }
                    } catch (_: Exception) {}
                }
            }
            Log.i(TAG, "Finished enhancing existing avatars in background")
        } catch (e: Exception) {
            Log.w(TAG, "Error enhancing existing avatars: ${e.message}")
        }
    }
}
