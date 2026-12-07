package com.wamemory.app.data.repository

import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.util.MediaHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaHelperTest {

    @Test
    fun isSupportedMedia_supportsWhatsAppMediaExtensions() {
        // Images
        assertTrue(MediaHelper.isSupportedMedia("IMG-20261013-WA0001.jpg", null))
        assertTrue(MediaHelper.isSupportedMedia("photo.jpeg", null))
        assertTrue(MediaHelper.isSupportedMedia("screenshot.png", null))
        assertTrue(MediaHelper.isSupportedMedia("sticker.webp", null))
        assertTrue(MediaHelper.isSupportedMedia("animation.gif", null))
        assertTrue(MediaHelper.isSupportedMedia("camera.heic", null))

        // Videos
        assertTrue(MediaHelper.isSupportedMedia("VID-20261013-WA0002.mp4", null))
        assertTrue(MediaHelper.isSupportedMedia("video.3gp", null))
        assertTrue(MediaHelper.isSupportedMedia("clip.mkv", null))
        assertTrue(MediaHelper.isSupportedMedia("recording.mov", null))
        assertTrue(MediaHelper.isSupportedMedia("movie.webm", null))

        // Audio & Voice Notes
        assertTrue(MediaHelper.isSupportedMedia("PTT-20261013-WA0003.opus", null))
        assertTrue(MediaHelper.isSupportedMedia("audio.ogg", null))
        assertTrue(MediaHelper.isSupportedMedia("song.mp3", null))
        assertTrue(MediaHelper.isSupportedMedia("voice.m4a", null))
        assertTrue(MediaHelper.isSupportedMedia("note.aac", null))

        // Documents
        assertTrue(MediaHelper.isSupportedMedia("contract.pdf", null))
        assertTrue(MediaHelper.isSupportedMedia("notes.docx", null))
    }

    @Test
    fun isSupportedMedia_rejectsTemporaryInFlightAndHiddenFiles() {
        // WhatsApp incomplete / encrypted in-flight downloads
        assertFalse(MediaHelper.isSupportedMedia("VID-20261013-WA0002.mp4.enc", null))
        assertFalse(MediaHelper.isSupportedMedia("IMG-20261013-WA0001.jpg.tmp", null))
        assertFalse(MediaHelper.isSupportedMedia("file.download", null))
        assertFalse(MediaHelper.isSupportedMedia("download.crdownload", null))
        assertFalse(MediaHelper.isSupportedMedia("file.part", null))

        // Hidden files and media markers
        assertFalse(MediaHelper.isSupportedMedia(".nomedia", null))
        assertFalse(MediaHelper.isSupportedMedia(".thumb_123", null))
        assertFalse(MediaHelper.isSupportedMedia(".probe_file", null))

        // Unsupported executables / internal databases
        assertFalse(MediaHelper.isSupportedMedia("msgstore.db.crypt14", null))
        assertFalse(MediaHelper.isSupportedMedia("malicious.apk", null))
        assertFalse(MediaHelper.isSupportedMedia("script.sh", null))
        assertFalse(MediaHelper.isSupportedMedia(null, null))
        assertFalse(MediaHelper.isSupportedMedia("", null))
        assertFalse(MediaHelper.isSupportedMedia("   ", null))
    }

    @Test
    fun isSupportedMedia_resolvesByMimeTypeWhenExtensionMissing() {
        assertTrue(MediaHelper.isSupportedMedia("unnamed_media", "image/jpeg"))
        assertTrue(MediaHelper.isSupportedMedia("stream_dump", "video/mp4"))
        assertTrue(MediaHelper.isSupportedMedia("voice_blob", "audio/ogg"))
        assertTrue(MediaHelper.isSupportedMedia("doc_payload", "application/pdf"))

        // Even with valid MIME type, in-flight/temp files must be rejected
        assertFalse(MediaHelper.isSupportedMedia("file.tmp", "image/jpeg"))
        assertFalse(MediaHelper.isSupportedMedia("file.enc", "video/mp4"))
    }

    @Test
    fun determineMediaType_correctlyCategorizesMediaTypes() {
        assertEquals(MediaFileEntity.TYPE_IMAGE, MediaHelper.determineMediaType("image/jpeg", "photo.jpg"))
        assertEquals(MediaFileEntity.TYPE_IMAGE, MediaHelper.determineMediaType(null, "sticker.webp"))
        assertEquals(MediaFileEntity.TYPE_VIDEO, MediaHelper.determineMediaType("video/mp4", "video.mp4"))
        assertEquals(MediaFileEntity.TYPE_VIDEO, MediaHelper.determineMediaType(null, "recording.mov"))
        assertEquals(MediaFileEntity.TYPE_AUDIO, MediaHelper.determineMediaType("audio/ogg", "voice.opus"))
        assertEquals(MediaFileEntity.TYPE_DOCUMENT, MediaHelper.determineMediaType("application/pdf", "file.pdf"))
        assertEquals(MediaFileEntity.TYPE_DOCUMENT, MediaHelper.determineMediaType(null, "archive.zip"))
    }

    @Test
    fun getMimeType_mapsKnownExtensions() {
        assertEquals("image/jpeg", MediaHelper.getMimeType("photo.jpg"))
        assertEquals("image/png", MediaHelper.getMimeType("photo.png"))
        assertEquals("video/mp4", MediaHelper.getMimeType("video.mp4"))
        assertEquals("audio/opus", MediaHelper.getMimeType("note.opus"))
        assertEquals("application/pdf", MediaHelper.getMimeType("doc.pdf"))
    }

    @Test
    fun sanitizeFileName_removesDangerousPathCharacters() {
        val sanitized = MediaHelper.sanitizeFileName("../../etc/passwd/image.jpg")
        assertFalse(sanitized.contains("/"))
        assertFalse(sanitized.contains("\\"))
        assertFalse(sanitized.contains(".."))
        assertTrue(sanitized.endsWith("image.jpg"))
    }

    @Test
    fun resolveAudioMimeHint_mapsWhatsAppOpusAndOggToAudioOgg() {
        assertEquals("audio/ogg", com.wamemory.app.ui.components.resolveAudioMimeHint("PTT-20261207-WA0001.opus", "audio/opus"))
        assertEquals("audio/ogg", com.wamemory.app.ui.components.resolveAudioMimeHint("voice_note.oga", "audio/*"))
        assertEquals("audio/mp4", com.wamemory.app.ui.components.resolveAudioMimeHint("AUD-20261207-WA0002.m4a", "audio/*"))
        assertEquals("audio/ogg", MediaHelper.getMimeType("voice_note.oga"))
        assertTrue(MediaHelper.isSupportedMedia("voice_note.oga", null))
    }
}
