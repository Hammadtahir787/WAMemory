package com.wamemory.app.ui.components

import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.service.NotificationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ViewOnceDisplayStateTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeViewOnceMessage(
        messageText: String = "① Photo",
        mediaTypeHint: String? = NotificationMessageEntity.MEDIA_HINT_PHOTO,
        viewOnceLocalPath: String? = null,
        thumbnailPath: String? = null,
        isViewOnce: Boolean = true
    ): NotificationMessageEntity = NotificationMessageEntity(
        id = 42L,
        packageName = NotificationMessageEntity.PKG_WHATSAPP,
        conversationTitle = "Alice",
        senderName = "Alice",
        messageText = messageText,
        timestamp = 1_700_000_000_000L,
        postTimeMillis = 1_700_000_000_500L,
        isViewOnce = isViewOnce,
        mediaTypeHint = mediaTypeHint,
        viewOnceLocalPath = viewOnceLocalPath,
        thumbnailPath = thumbnailPath,
        status = NotificationMessageEntity.STATUS_CAPTURED
    )

    @Test
    fun resolveViewOnceDisplayState_validVoAttFile_returnsCaptured() {
        val viewOnceDir = tempFolder.newFolder("view_once")
        val validVoFile = File(viewOnceDir, "vo_att_com_whatsapp_1700000000_abcd1234.jpg")
        validVoFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10))

        val msg = makeViewOnceMessage(viewOnceLocalPath = validVoFile.absolutePath)
        val state = resolveViewOnceDisplayState(msg)

        assertTrue("Expected Captured state for valid vo_att_* file", state is ViewOnceDisplayState.Captured)
        assertEquals(validVoFile.absolutePath, (state as ViewOnceDisplayState.Captured).file.absolutePath)
    }

    @Test
    fun resolveViewOnceDisplayState_nullBlankMissingOrZeroByte_returnsFallback() {
        val nullPathState = resolveViewOnceDisplayState(makeViewOnceMessage(viewOnceLocalPath = null))
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), nullPathState)

        val blankPathState = resolveViewOnceDisplayState(makeViewOnceMessage(viewOnceLocalPath = "   "))
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), blankPathState)

        val missingFile = File(tempFolder.root, "view_once/vo_att_com_whatsapp_1700000000_missing.jpg")
        val missingState = resolveViewOnceDisplayState(makeViewOnceMessage(viewOnceLocalPath = missingFile.absolutePath))
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), missingState)

        val viewOnceDir = tempFolder.newFolder("view_once")
        val zeroByteFile = File(viewOnceDir, "vo_att_com_whatsapp_1700000000_empty.jpg")
        zeroByteFile.createNewFile()
        val zeroByteState = resolveViewOnceDisplayState(makeViewOnceMessage(viewOnceLocalPath = zeroByteFile.absolutePath))
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), zeroByteState)

        val videoHintState = resolveViewOnceDisplayState(
            makeViewOnceMessage(
                messageText = "① Video",
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_VIDEO,
                viewOnceLocalPath = null
            )
        )
        assertEquals(ViewOnceDisplayState.Fallback("View Once video"), videoHintState)

        val videoTextState = resolveViewOnceDisplayState(
            makeViewOnceMessage(
                messageText = "Disappearing video",
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_NONE,
                viewOnceLocalPath = null
            )
        )
        assertEquals(ViewOnceDisplayState.Fallback("View Once video"), videoTextState)

        val overrideMissingState = resolveViewOnceDisplayState(
            message = makeViewOnceMessage(viewOnceLocalPath = File(viewOnceDir, "vo_att_com_whatsapp_1700000000_ok.jpg").absolutePath),
            fileExistsOverride = { false }
        )
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), overrideMissingState)
    }

    @Test
    fun resolveViewOnceDisplayState_neverFallsBackToThumbnailPath() {
        val avatarDir = tempFolder.newFolder("contact_avatars")
        val pfpFile = File(avatarDir, "alice_pfp.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val thumbDir = tempFolder.newFolder("notification_thumbnails")
        val iconFile = File(thumbDir, "thumb_com_whatsapp_1700_icon.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val regularThumb = File(thumbDir, "thumb_com_whatsapp_1700_picture.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val msgWithPfpThumb = makeViewOnceMessage(viewOnceLocalPath = null, thumbnailPath = pfpFile.absolutePath)
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), resolveViewOnceDisplayState(msgWithPfpThumb))

        val msgWithIconThumb = makeViewOnceMessage(viewOnceLocalPath = null, thumbnailPath = iconFile.absolutePath)
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), resolveViewOnceDisplayState(msgWithIconThumb))

        val msgWithRegularThumb = makeViewOnceMessage(viewOnceLocalPath = null, thumbnailPath = regularThumb.absolutePath)
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), resolveViewOnceDisplayState(msgWithRegularThumb))
    }

    @Test
    fun resolveViewOnceDisplayState_invalidDpOrLegacyPath_returnsFallback() {
        val avatarDir = tempFolder.newFolder("contact_avatars")
        val pfpPng = File(avatarDir, "sender_pfp.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val pfpWebp = File(avatarDir, "sender_pfp.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val thumbDir = tempFolder.newFolder("notification_thumbnails")
        val iconWebp = File(thumbDir, "msg_icon.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val largeIconBig = File(thumbDir, "msg_large_icon_big.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val largePreview = File(thumbDir, "msg_large_preview.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val viewOnceDir = tempFolder.newFolder("view_once")
        val legacyVo = File(viewOnceDir, "vo_com_whatsapp_1700000000_legacy.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val invalidPaths = listOf(
            pfpPng.absolutePath,
            pfpWebp.absolutePath,
            iconWebp.absolutePath,
            largeIconBig.absolutePath,
            largePreview.absolutePath,
            legacyVo.absolutePath
        )

        for (invalidPath in invalidPaths) {
            val state = resolveViewOnceDisplayState(
                makeViewOnceMessage(viewOnceLocalPath = invalidPath)
            )
            assertEquals(
                "Invalid path $invalidPath must never be displayed as View Once photo",
                ViewOnceDisplayState.Fallback("View Once photo"),
                state
            )
        }
    }

    @Test
    fun explicitViewOnceMarkers_matchParserContract() {
        val markers = listOf("① Photo", "1️⃣ Photo", "View Once", "view-once", "Disappearing photo", "Opened a photo")
        for (marker in markers) {
            assertTrue("Expected View Once marker for '$marker'", NotificationParser.isExplicitViewOnceMarker(marker))
        }
    }
}
