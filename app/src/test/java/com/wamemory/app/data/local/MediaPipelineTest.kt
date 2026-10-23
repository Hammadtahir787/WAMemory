package com.wamemory.app.data.local

import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.util.MediaHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for media archiving pipeline, thumbnail handling, and entity media hint detection.
 */
class MediaPipelineTest {

    // ── MediaHelper tests ────────────────────────────────────────────────────

    @Test
    fun `isSupportedMedia accepts image extensions`() {
        assertTrue(MediaHelper.isSupportedMedia("photo.jpg", null))
        assertTrue(MediaHelper.isSupportedMedia("IMG_20231001_123456.jpeg", null))
        assertTrue(MediaHelper.isSupportedMedia("sticker.webp", null))
        assertTrue(MediaHelper.isSupportedMedia("animated.gif", null))
    }

    @Test
    fun `isSupportedMedia accepts video extensions`() {
        assertTrue(MediaHelper.isSupportedMedia("video.mp4", null))
        assertTrue(MediaHelper.isSupportedMedia("clip.3gp", null))
        assertTrue(MediaHelper.isSupportedMedia("movie.mkv", null))
    }

    @Test
    fun `isSupportedMedia accepts audio extensions`() {
        assertTrue(MediaHelper.isSupportedMedia("voice.opus", null))
        assertTrue(MediaHelper.isSupportedMedia("recording.mp3", null))
        assertTrue(MediaHelper.isSupportedMedia("note.ogg", null))
    }

    @Test
    fun `isSupportedMedia rejects temporary files`() {
        assertFalse(MediaHelper.isSupportedMedia("download.tmp", null))
        assertFalse(MediaHelper.isSupportedMedia("file.enc", null))
        assertFalse(MediaHelper.isSupportedMedia("media.part", null))
    }

    @Test
    fun `isSupportedMedia rejects hidden and nomedia files`() {
        assertFalse(MediaHelper.isSupportedMedia(".nomedia", null))
        assertFalse(MediaHelper.isSupportedMedia(".hidden_file.jpg", null))
    }

    @Test
    fun `isSupportedMedia accepts by MIME type fallback`() {
        assertTrue(MediaHelper.isSupportedMedia("unknown_ext", "image/jpeg"))
        assertTrue(MediaHelper.isSupportedMedia("no_ext", "video/mp4"))
    }

    @Test
    fun `isSupportedMedia rejects null and blank names`() {
        assertFalse(MediaHelper.isSupportedMedia(null, null))
        assertFalse(MediaHelper.isSupportedMedia("", null))
        assertFalse(MediaHelper.isSupportedMedia("   ", null))
    }

    // ── Media type determination ─────────────────────────────────────────────

    @Test
    fun `determineMediaType correctly classifies images`() {
        assertEquals("IMAGE", MediaHelper.determineMediaType("image/jpeg", "photo.jpg"))
        assertEquals("IMAGE", MediaHelper.determineMediaType(null, "photo.png"))
        assertEquals("IMAGE", MediaHelper.determineMediaType("image/webp", "sticker.webp"))
    }

    @Test
    fun `determineMediaType correctly classifies videos`() {
        assertEquals("VIDEO", MediaHelper.determineMediaType("video/mp4", "clip.mp4"))
        assertEquals("VIDEO", MediaHelper.determineMediaType(null, "movie.3gp"))
    }

    @Test
    fun `determineMediaType correctly classifies audio`() {
        assertEquals("AUDIO", MediaHelper.determineMediaType("audio/ogg", "voice.opus"))
        assertEquals("AUDIO", MediaHelper.determineMediaType(null, "note.ogg"))
    }

    // ── Notification media hint detection ────────────────────────────────────

    @Test
    fun `detectMediaTypeHint finds photo hints`() {
        assertEquals("PHOTO", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("📷 Photo"))
        assertEquals("PHOTO", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("Sent a photo"))
    }

    @Test
    fun `detectMediaTypeHint finds video hints`() {
        assertEquals("VIDEO", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("🎥 Video"))
        assertEquals("VIDEO", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("Sent a video"))
    }

    @Test
    fun `detectMediaTypeHint finds voice hints`() {
        assertEquals("VOICE", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("🎤 Voice message"))
    }

    @Test
    fun `detectMediaTypeHint finds sticker hints`() {
        assertEquals("STICKER", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("Sticker"))
        assertEquals("STICKER", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("GIF"))
    }

    @Test
    fun `detectMediaTypeHint returns NONE for regular text`() {
        assertEquals("NONE", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("Hello world"))
        assertEquals("NONE", com.wamemory.app.service.NotificationParser.detectMediaTypeHint("How are you?"))
    }

    // ── Entity thumbnailPath field ───────────────────────────────────────────

    @Test
    fun `entity defaults thumbnailPath to null`() {
        val entity = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Test",
            senderName = "User",
            messageText = "📷 Photo",
            timestamp = System.currentTimeMillis(),
            postTimeMillis = System.currentTimeMillis()
        )
        assertNull(entity.thumbnailPath)
    }

    @Test
    fun `entity with thumbnailPath set retains value`() {
        val entity = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Test",
            senderName = "User",
            messageText = "📷 Photo",
            timestamp = System.currentTimeMillis(),
            postTimeMillis = System.currentTimeMillis(),
            thumbnailPath = "/data/user/0/com.wamemory.app/files/notification_thumbnails/test.webp"
        )
        assertNotNull(entity.thumbnailPath)
        assertTrue(entity.thumbnailPath!!.endsWith(".webp"))
    }

    @Test
    fun `entity copy preserves thumbnailPath`() {
        val original = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Test",
            senderName = "User",
            messageText = "test",
            timestamp = 1000L,
            postTimeMillis = 1000L,
            thumbnailPath = "/path/to/thumb.webp"
        )
        val copy = original.copy(messageText = "edited")
        assertEquals("/path/to/thumb.webp", copy.thumbnailPath)
    }

    @Test
    fun `entity copy can override thumbnailPath`() {
        val original = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Test",
            senderName = "User",
            messageText = "test",
            timestamp = 1000L,
            postTimeMillis = 1000L,
            thumbnailPath = null
        )
        val withThumb = original.copy(thumbnailPath = "/new/thumb.webp")
        assertNull(original.thumbnailPath)
        assertEquals("/new/thumb.webp", withThumb.thumbnailPath)
    }

    // ── File name sanitization ───────────────────────────────────────────────

    @Test
    fun `sanitizeFileName removes special characters`() {
        val result = MediaHelper.sanitizeFileName("photo (1).jpg")
        assertFalse(result.contains("("))
        assertFalse(result.contains(")"))
        assertTrue(result.endsWith(".jpg"))
    }

    @Test
    fun `sanitizeFileName handles path separators`() {
        val result = MediaHelper.sanitizeFileName("/storage/emulated/0/photo.jpg")
        assertEquals("photo.jpg", result)
    }

    @Test
    fun `sanitizeFileName generates name for blank input`() {
        val result = MediaHelper.sanitizeFileName("")
        assertTrue(result.startsWith("media_"))
    }

    // ── MIME type resolution ─────────────────────────────────────────────────

    @Test
    fun `getMimeType resolves common types`() {
        assertEquals("image/jpeg", MediaHelper.getMimeType("photo.jpg"))
        assertEquals("image/png", MediaHelper.getMimeType("image.png"))
        assertEquals("video/mp4", MediaHelper.getMimeType("clip.mp4"))
        assertEquals("audio/opus", MediaHelper.getMimeType("voice.opus"))
    }

    @Test
    fun `getMimeType uses fallback for unknown extension`() {
        assertEquals("application/octet-stream", MediaHelper.getMimeType("unknown.xyz"))
        assertEquals("custom/type", MediaHelper.getMimeType("unknown.xyz", "custom/type"))
    }

    @Test
    fun `getMimeType prefers provided MIME over extension for octet-stream`() {
        // When provided MIME is not octet-stream, use it
        assertEquals("video/webm", MediaHelper.getMimeType("file.xyz", "video/webm"))
    }
}
