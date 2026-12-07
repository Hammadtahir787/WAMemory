package com.wamemory.app.util

import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class NotificationMediaExtractorViewOnceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun isSupportedImageBytes_acceptsImageFormatsAndRejectsVideoOrGarbage() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)
        val gif89 = "GIF89a\u0001\u0000".toByteArray(Charsets.US_ASCII)
        val bmp = byteArrayOf('B'.code.toByte(), 'M'.code.toByte(), 0x10, 0x00, 0x00, 0x00)
        val heic = byteArrayOf(0, 0, 0, 0x18) + "ftypheic".toByteArray(Charsets.US_ASCII)
        val avif = byteArrayOf(0, 0, 0, 0x18) + "ftypavif".toByteArray(Charsets.US_ASCII)

        assertTrue(NotificationMediaExtractor.isSupportedImageBytes(jpeg))
        assertTrue(NotificationMediaExtractor.isSupportedImageBytes(png))
        assertTrue(NotificationMediaExtractor.isSupportedImageBytes(webp))
        assertTrue(NotificationMediaExtractor.isSupportedImageBytes(gif89))
        assertTrue(NotificationMediaExtractor.isSupportedImageBytes(bmp))
        assertTrue(NotificationMediaExtractor.isSupportedImageBytes(heic))
        assertTrue(NotificationMediaExtractor.isSupportedImageBytes(avif))

        val mp4 = byteArrayOf(0, 0, 0, 0x18) + "ftypmp42".toByteArray(Charsets.US_ASCII)
        val isom = byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray(Charsets.US_ASCII)
        val ogg = "OggS\u0000\u0002\u0000\u0000".toByteArray(Charsets.US_ASCII)
        val pdf = "%PDF-1.7".toByteArray(Charsets.US_ASCII)

        assertFalse(NotificationMediaExtractor.isSupportedImageBytes(mp4))
        assertFalse(NotificationMediaExtractor.isSupportedImageBytes(isom))
        assertFalse(NotificationMediaExtractor.isSupportedImageBytes(ogg))
        assertFalse(NotificationMediaExtractor.isSupportedImageBytes(pdf))
        assertFalse(NotificationMediaExtractor.isSupportedImageBytes(ByteArray(0)))
        assertFalse(NotificationMediaExtractor.isSupportedImageBytes(byteArrayOf(1, 2)))
    }

    @Test
    fun isAvatarLikePixelGrid_detectsCircularDpAndAllowsGenuinePhotos() {
        val transparentCircularDp = buildCircularMaskGrid(size = 64, transparentCorners = true)
        val blackCornerCircularDp = buildCircularMaskGrid(size = 64, transparentCorners = false)
        assertTrue(NotificationMediaExtractor.isAvatarLikePixelGrid(transparentCircularDp, 64, 64))
        assertTrue(NotificationMediaExtractor.isAvatarLikePixelGrid(blackCornerCircularDp, 64, 64))

        // Full opaque square photo (no dark/transparent corners)
        val normalSquarePhoto = IntArray(64 * 64) { argb(255, 120, 160, 200) }
        assertFalse(NotificationMediaExtractor.isAvatarLikePixelGrid(normalSquarePhoto, 64, 64))

        // Rectangular photo (> 1:1) is never a circular DP
        val rectPhoto = IntArray(64 * 48) { argb(255, 10, 10, 10) }
        assertFalse(NotificationMediaExtractor.isAvatarLikePixelGrid(rectPhoto, 64, 48))

        // Square photo with dark frame/vignette around all edges and bright center (edges dark too -> NOT circular DP)
        val darkFramedSquarePhoto = IntArray(64 * 64) { idx ->
            val x = idx % 64
            val y = idx / 64
            if (x in 16..48 && y in 16..48) argb(255, 220, 190, 150) else argb(255, 5, 5, 5)
        }
        assertFalse(NotificationMediaExtractor.isAvatarLikePixelGrid(darkFramedSquarePhoto, 64, 64))
    }

    @Test
    fun areRgbGridsSimilar_catchesUncroppedVsCircularAndCenter70CroppedDp() {
        val uncroppedDp = buildPortraitGrid16x16()
        val circularCroppedDp = IntArray(256) { idx ->
            val x = idx % 16
            val y = idx / 16
            val dx = x - 7.5
            val dy = y - 7.5
            if (dx * dx + dy * dy <= 7.2 * 7.2) uncroppedDp[idx] else 0x00000000
        }

        assertTrue(
            "Circular-cropped largeIcon must match uncropped contact DP",
            NotificationMediaExtractor.areRgbGridsSimilar(uncroppedDp, circularCroppedDp)
        )

        val zoomedCenter70Dp = buildZoomedCenter70Grid16x16(uncroppedDp)
        assertTrue(
            "Center-70%-cropped DP must match uncropped DP",
            NotificationMediaExtractor.areRgbGridsSimilar(uncroppedDp, zoomedCenter70Dp)
        )

        val distinctViewOncePhoto = IntArray(256) { idx ->
            val x = idx % 16
            val y = idx / 16
            argb(255, 20 + x * 12, 230 - y * 10, 40)
        }
        assertFalse(
            "Genuine distinct photo must not match sender DP",
            NotificationMediaExtractor.areRgbGridsSimilar(distinctViewOncePhoto, uncroppedDp)
        )
    }

    @Test
    fun extractViewOnceFromCandidates_enforcesPrecedenceAndRejectsDpsAcrossAllSources() {
        val validJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val dpGrid = buildPortraitGrid16x16()
        val circularDpGrid = buildCircularMaskGrid(size = 16, transparentCorners = true)
        val photoGrid = IntArray(256) { idx -> argb(255, 10 + (idx % 16) * 14, 210, 60) }

        val blocklist = NotificationMediaExtractor.ViewOnceAvatarBlocklist(
            hashes = setOf("avatar_sha256"),
            rgbGrids = listOf(dpGrid)
        )

        // 1. MessagingStyle dataUri is rejected if it matches DP (hash or grid), falling through to EXTRA_PICTURE
        val candidates1 = listOf(
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.MESSAGING_STYLE_DATA_URI,
                bytes = validJpeg,
                width = 192,
                height = 192,
                pixelGrid = dpGrid,
                contentHash = "other_hash"
            ),
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.RAW_ANDROID_MESSAGES_URI,
                bytes = byteArrayOf(0, 0, 0, 0x18) + "ftypmp42".toByteArray(Charsets.US_ASCII) // non-image ignored
            ),
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.EXTRA_PICTURE,
                bytes = validJpeg,
                width = 16,
                height = 16,
                pixelGrid = circularDpGrid,
                contentHash = "circular_hash"
            ),
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.EXTRA_PICTURE_ICON,
                bytes = validJpeg,
                width = 1080,
                height = 1440,
                pixelGrid = photoGrid,
                contentHash = "real_photo_hash"
            ),
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.WEARABLE_EXTENDER_PAGE,
                bytes = validJpeg,
                width = 1080,
                height = 1440,
                pixelGrid = photoGrid,
                contentHash = "wear_photo_hash"
            )
        )

        val result1 = NotificationMediaExtractor.extractViewOnceFromCandidates(
            candidates = candidates1,
            avatarBlocklist = blocklist
        ) { candidate ->
            "/data/user/0/com.wamemory.app/files/view_once/vo_att_test_${candidate.source.name}.jpg"
        }

        assertEquals(NotificationMediaExtractor.ViewOnceCaptureSource.EXTRA_PICTURE_ICON, result1.source)
        assertEquals(2, result1.rejectedAsAvatarCount)
        assertNotNull(result1.localPath)

        // 2. When MessagingStyle dataUri is a genuine photo, it wins precedence over EXTRA_PICTURE and WearableExtender
        val candidates2 = listOf(
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.MESSAGING_STYLE_DATA_URI,
                bytes = validJpeg,
                width = 1080,
                height = 1440,
                pixelGrid = photoGrid,
                contentHash = "real_vo_hash"
            ),
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.EXTRA_PICTURE,
                bytes = validJpeg,
                width = 1080,
                height = 1440,
                pixelGrid = photoGrid,
                contentHash = "pic_hash"
            )
        )
        val result2 = NotificationMediaExtractor.extractViewOnceFromCandidates(candidates2, blocklist) {
            "/files/view_once/vo_att_primary.jpg"
        }
        assertEquals(NotificationMediaExtractor.ViewOnceCaptureSource.MESSAGING_STYLE_DATA_URI, result2.source)
        assertEquals(0, result2.rejectedAsAvatarCount)

        // 3. Clean fallback when WhatsApp omits image or exposes only DP
        val onlyDpCandidates = listOf(
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.EXTRA_PICTURE,
                bytes = validJpeg,
                width = 96,
                height = 96,
                pixelGrid = dpGrid,
                contentHash = "avatar_sha256"
            ),
            NotificationMediaExtractor.ViewOnceImageCandidate(
                source = NotificationMediaExtractor.ViewOnceCaptureSource.WEARABLE_EXTENDER_PAGE,
                bytes = validJpeg,
                width = 96,
                height = 96,
                pixelGrid = circularDpGrid
            )
        )
        var saveInvoked = false
        val fallbackResult = NotificationMediaExtractor.extractViewOnceFromCandidates(onlyDpCandidates, blocklist) {
            saveInvoked = true
            "/files/view_once/should_not_save.jpg"
        }
        assertFalse("onSave must never be called when only avatars exist", saveInvoked)
        assertNull(fallbackResult.localPath)
        assertEquals(NotificationMediaExtractor.ViewOnceCaptureSource.NONE, fallbackResult.source)
        assertEquals(2, fallbackResult.rejectedAsAvatarCount)
    }

    @Test
    fun saveViewOnceStreamAsJpeg_savesDistinctValidImagesAndRejectsVideoOrEmpty() {
        val intRoot = tempFolder.newFolder("vo_stream_int")
        val fakeContext = object : ContextWrapper(null) {
            override fun getFilesDir(): File = intRoot
        }
        val jpeg1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val jpeg2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 5, 6, 7, 8)
        val ts = 1_760_600_000_000L

        val path1 = NotificationMediaExtractor.saveViewOnceStreamAsJpeg(
            context = fakeContext,
            inputStream = ByteArrayInputStream(jpeg1),
            packageName = "com.whatsapp",
            timestampMillis = ts
        )
        val path2 = NotificationMediaExtractor.saveViewOnceStreamAsJpeg(
            context = fakeContext,
            inputStream = ByteArrayInputStream(jpeg2),
            packageName = "com.whatsapp",
            timestampMillis = ts
        )

        assertNotNull(path1)
        assertNotNull(path2)
        assertNotEquals("Distinct image bytes at same timestamp must not collide", path1, path2)
        assertTrue(File(path1!!).exists() && File(path1).length() == jpeg1.size.toLong())
        assertTrue(NotificationMediaExtractor.isViewOnceArchivePath(path1))
        assertFalse(NotificationMediaExtractor.isInvalidViewOncePreviewPath(path1))

        val mp4 = byteArrayOf(0, 0, 0, 0x18) + "ftypmp42".toByteArray(Charsets.US_ASCII)
        val videoRejected = NotificationMediaExtractor.saveViewOnceStreamAsJpeg(
            context = fakeContext,
            inputStream = ByteArrayInputStream(mp4),
            packageName = "com.whatsapp",
            timestampMillis = ts
        )
        val emptyRejected = NotificationMediaExtractor.saveViewOnceStreamAsJpeg(
            context = fakeContext,
            inputStream = ByteArrayInputStream(ByteArray(0)),
            packageName = "com.whatsapp",
            timestampMillis = ts
        )
        assertNull("Video stream must not be written as View Once JPEG", videoRejected)
        assertNull("Empty stream must return null", emptyRejected)
    }

    @Test
    fun avatarAndInvalidPathChecks_coverContactAvatarsAndPreserveVerifiedVoAtt() {
        assertTrue(NotificationMediaExtractor.isAvatarOrDpPath("/data/user/0/com.wamemory.app/files/contact_avatars/abc_pfp.png"))
        assertTrue(NotificationMediaExtractor.isAvatarOrDpPath("C:\\files\\contact_avatars\\abc_pfp.webp"))
        assertTrue(NotificationMediaExtractor.isAvatarOrDpPath("/tmp/hash_pfp.png"))
        assertTrue(NotificationMediaExtractor.isAvatarOrDpPath("/tmp/hash_pfp.webp"))
        assertTrue(NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_icon.webp"))
        assertTrue(NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_large_icon_big.webp"))
        assertTrue(NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_large_preview.webp"))
        assertFalse(NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_picture_icon.webp"))
        assertFalse(NotificationMediaExtractor.isAvatarOrDpPath("/tmp/wa_123_pic_icon.webp"))
        assertFalse(NotificationMediaExtractor.isAvatarOrDpPath("/files/view_once/vo_att_com_whatsapp_123_abc.jpg"))

        val voDir = tempFolder.newFolder("view_once")
        val legacyVo = File(voDir, "vo_com_whatsapp_123_legacy.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val verifiedVo = File(voDir, "vo_att_com_whatsapp_123_valid.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 8, 7))
        }

        assertTrue(NotificationMediaExtractor.isInvalidViewOncePreviewPath(null))
        assertTrue(NotificationMediaExtractor.isInvalidViewOncePreviewPath(""))
        assertTrue(NotificationMediaExtractor.isInvalidViewOncePreviewPath(legacyVo.absolutePath))
        assertTrue(NotificationMediaExtractor.isInvalidViewOncePreviewPath("/files/contact_avatars/x_pfp.png"))
        assertFalse(NotificationMediaExtractor.isInvalidViewOncePreviewPath(verifiedVo.absolutePath))
    }

    @Test
    fun isPictureExtraEligibleForBatch_preventsMultiMessageBleedBeyond1sWindow() {
        val batch = listOf(
            NotificationMediaExtractor.PictureExtraMessageMeta(timestamp = 1_000L, text = "① Photo"),
            NotificationMediaExtractor.PictureExtraMessageMeta(timestamp = 3_000L, text = "Photo")
        )

        // Older message (2s earlier) must NOT steal newest message's EXTRA_PICTURE
        assertFalse(
            NotificationMediaExtractor.isPictureExtraEligibleForBatch(
                messages = batch,
                fallbackText = "Photo",
                messageTimestamp = 1_000L,
                postTimeMillis = 3_100L
            )
        )
        // Newest message matches exactly and within 1s rounding jitter
        assertTrue(
            NotificationMediaExtractor.isPictureExtraEligibleForBatch(
                messages = batch,
                fallbackText = "Photo",
                messageTimestamp = 3_000L,
                postTimeMillis = 3_100L
            )
        )
        assertTrue(
            NotificationMediaExtractor.isPictureExtraEligibleForBatch(
                messages = batch,
                fallbackText = "Photo",
                messageTimestamp = 3_800L,
                postTimeMillis = 3_900L
            )
        )
        // >1s away from newest message is rejected
        assertFalse(
            NotificationMediaExtractor.isPictureExtraEligibleForBatch(
                messages = batch,
                fallbackText = "Photo",
                messageTimestamp = 4_500L,
                postTimeMillis = 4_500L
            )
        )

        // Deleted newest message is rejected; prior non-deleted message remains eligible only for its own timestamp
        val batchWithDeletedNewest = listOf(
            NotificationMediaExtractor.PictureExtraMessageMeta(timestamp = 1_000L, text = "① Photo"),
            NotificationMediaExtractor.PictureExtraMessageMeta(timestamp = 3_000L, text = "This message was deleted")
        )
        assertFalse(
            NotificationMediaExtractor.isPictureExtraEligibleForBatch(
                messages = batchWithDeletedNewest,
                fallbackText = "This message was deleted",
                messageTimestamp = 3_000L,
                postTimeMillis = 3_100L
            )
        )
        assertTrue(
            NotificationMediaExtractor.isPictureExtraEligibleForBatch(
                messages = batchWithDeletedNewest,
                fallbackText = "① Photo",
                messageTimestamp = 1_000L,
                postTimeMillis = 3_100L
            )
        )
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int {
        return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    private fun buildCircularMaskGrid(size: Int, transparentCorners: Boolean): IntArray {
        val pixels = IntArray(size * size)
        val center = (size - 1) / 2.0
        val radius = size / 2.0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x - center
                val dy = y - center
                val inside = dx * dx + dy * dy <= radius * radius * 0.92
                pixels[y * size + x] = if (inside) {
                    argb(255, 190, 140, 110)
                } else if (transparentCorners) {
                    argb(0, 0, 0, 0)
                } else {
                    argb(255, 0, 0, 0)
                }
            }
        }
        return pixels
    }

    private fun buildPortraitGrid16x16(): IntArray {
        return IntArray(256) { idx ->
            val x = idx % 16
            val y = idx / 16
            argb(255, (40 + x * 12).coerceIn(0, 255), (60 + y * 11).coerceIn(0, 255), 180)
        }
    }

    private fun buildZoomedCenter70Grid16x16(src: IntArray): IntArray {
        val out = IntArray(256)
        val start = 0.15 * 15.0
        val span = 0.70 * 15.0
        for (y in 0 until 16) {
            val sy = (start + (y / 15.0) * span).toInt().coerceIn(0, 15)
            for (x in 0 until 16) {
                val sx = (start + (x / 15.0) * span).toInt().coerceIn(0, 15)
                out[y * 16 + x] = src[sy * 16 + sx]
            }
        }
        return out
    }
}
