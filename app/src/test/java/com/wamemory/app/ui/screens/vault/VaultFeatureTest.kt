package com.wamemory.app.ui.screens.vault

import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

class VaultFeatureTest {

    private fun createMedia(
        id: Long = 0L,
        fileName: String,
        mediaType: String,
        uriString: String = "content://media/$id",
        relativePath: String = "WhatsApp/$fileName",
        mimeType: String = "image/jpeg",
        fileSizeBytes: Long = 1024L,
        dateAddedMillis: Long = System.currentTimeMillis(),
        privateStoragePath: String? = null,
        checksumSha256: String = "sha_$id"
    ) = MediaFileEntity(
        id = id,
        uriString = uriString,
        fileName = fileName,
        relativePath = relativePath,
        mimeType = mimeType,
        fileSizeBytes = fileSizeBytes,
        dateAddedMillis = dateAddedMillis,
        mediaType = mediaType,
        isArchivedToPrivate = privateStoragePath != null,
        privateStoragePath = privateStoragePath,
        checksumSha256 = checksumSha256
    )

    private fun createMessage(
        id: Long = 0L,
        notificationKey: String = "key_$id",
        packageName: String = NotificationMessageEntity.PKG_WHATSAPP,
        conversationTitle: String = "Chat",
        senderName: String = "Sender",
        messageText: String = "Text",
        timestamp: Long = System.currentTimeMillis(),
        mediaTypeHint: String? = null,
        thumbnailPath: String? = null,
        status: String = NotificationMessageEntity.STATUS_CAPTURED
    ) = NotificationMessageEntity(
        id = id,
        notificationKey = notificationKey,
        packageName = packageName,
        conversationTitle = conversationTitle,
        senderName = senderName,
        messageText = messageText,
        timestamp = timestamp,
        postTimeMillis = timestamp,
        mediaTypeHint = mediaTypeHint,
        thumbnailPath = thumbnailPath,
        status = status
    )

    // ── 1. Tab & Media Type Filtering Tests ───────────────────────────────────

    @Test
    fun testVaultItemOrdering_newestFirst() {
        val oldMedia = createMedia(
            id = 1L,
            fileName = "old_photo.jpg",
            mediaType = MediaFileEntity.TYPE_IMAGE,
            dateAddedMillis = 1000L
        )

        val newMsg = createMessage(
            id = 2L,
            senderName = "Alice",
            messageText = "Hello world",
            timestamp = 5000L
        )

        val newestMedia = createMedia(
            id = 3L,
            fileName = "voice_note.opus",
            mediaType = MediaFileEntity.TYPE_AUDIO,
            dateAddedMillis = 10000L
        )

        val items = listOf(
            VaultItem.MediaItem(oldMedia),
            VaultItem.MessageItem(newMsg),
            VaultItem.MediaItem(newestMedia)
        ).sorted()

        assertEquals(3, items.size)
        // Newest item should be first (timestamp 10000L)
        assertTrue(items[0] is VaultItem.MediaItem)
        assertEquals(3L, (items[0] as VaultItem.MediaItem).media.id)

        // Middle item (timestamp 5000L)
        assertTrue(items[1] is VaultItem.MessageItem)
        assertEquals(2L, (items[1] as VaultItem.MessageItem).message.id)

        // Oldest item (timestamp 1000L)
        assertTrue(items[2] is VaultItem.MediaItem)
        assertEquals(1L, (items[2] as VaultItem.MediaItem).media.id)
    }

    @Test
    fun testTabCategorization_correctlySeparatesPhotosVideosAndVoiceNotes() {
        val mediaList = listOf(
            createMedia(id = 1L, fileName = "pic1.jpg", mediaType = MediaFileEntity.TYPE_IMAGE),
            createMedia(id = 2L, fileName = "clip1.mp4", mediaType = MediaFileEntity.TYPE_VIDEO),
            createMedia(id = 3L, fileName = "note1.opus", mediaType = MediaFileEntity.TYPE_AUDIO),
            createMedia(id = 4L, fileName = "pic2.png", mediaType = MediaFileEntity.TYPE_IMAGE)
        )

        val photos = mediaList.filter { it.mediaType == MediaFileEntity.TYPE_IMAGE }
        val videos = mediaList.filter { it.mediaType == MediaFileEntity.TYPE_VIDEO }
        val voiceNotes = mediaList.filter { it.mediaType == MediaFileEntity.TYPE_AUDIO }

        assertEquals(2, photos.size)
        assertEquals(1, videos.size)
        assertEquals(1, voiceNotes.size)

        assertTrue(photos.all { it.mediaType == MediaFileEntity.TYPE_IMAGE })
        assertTrue(videos.all { it.mediaType == MediaFileEntity.TYPE_VIDEO })
        assertTrue(voiceNotes.all { it.mediaType == MediaFileEntity.TYPE_AUDIO })
    }

    // ── 2. Message Search, Source, and Date Filtering Tests ───────────────────

    @Test
    fun testMessageFiltering_queryMatchesSenderConversationOrText() {
        val messages = listOf(
            createMessage(
                id = 1L, senderName = "Bob Smith",
                messageText = "Are we meeting tomorrow?", conversationTitle = "Project Alpha"
            ),
            createMessage(
                id = 2L, senderName = "Charlie",
                messageText = "Check the shared drive", conversationTitle = "Alpha Team"
            ),
            createMessage(
                id = 3L, packageName = NotificationMessageEntity.PKG_INSTAGRAM,
                senderName = "David", messageText = "Photo looks great!", conversationTitle = "David Direct"
            )
        )

        // Query by sender name
        val bobResults = messages.filter { msg ->
            msg.messageText.contains("Bob", ignoreCase = true) ||
            msg.senderName.contains("Bob", ignoreCase = true) ||
            msg.conversationTitle.contains("Bob", ignoreCase = true)
        }
        assertEquals(1, bobResults.size)
        assertEquals("Bob Smith", bobResults[0].senderName)

        // Query by conversation title
        val alphaResults = messages.filter { msg ->
            msg.messageText.contains("Alpha", ignoreCase = true) ||
            msg.senderName.contains("Alpha", ignoreCase = true) ||
            msg.conversationTitle.contains("Alpha", ignoreCase = true)
        }
        assertEquals(2, alphaResults.size)

        // Query by message body text
        val driveResults = messages.filter { msg ->
            msg.messageText.contains("drive", ignoreCase = true) ||
            msg.senderName.contains("drive", ignoreCase = true) ||
            msg.conversationTitle.contains("drive", ignoreCase = true)
        }
        assertEquals(1, driveResults.size)
        assertEquals("Charlie", driveResults[0].senderName)
    }

    @Test
    fun testMessageFiltering_sourceDisambiguation() {
        val messages = listOf(
            createMessage(
                id = 1L, packageName = NotificationMessageEntity.PKG_WHATSAPP,
                senderName = "WA User", messageText = "WhatsApp msg"
            ),
            createMessage(
                id = 2L, packageName = NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
                senderName = "WA Business", messageText = "Order confirmed"
            ),
            createMessage(
                id = 3L, packageName = NotificationMessageEntity.PKG_INSTAGRAM,
                senderName = "IG User", messageText = "Instagram DM"
            )
        )

        val waOnly = messages.filter {
            it.packageName == NotificationMessageEntity.PKG_WHATSAPP ||
            it.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
        }
        assertEquals(2, waOnly.size)

        val igOnly = messages.filter {
            it.packageName == NotificationMessageEntity.PKG_INSTAGRAM
        }
        assertEquals(1, igOnly.size)
        assertEquals("IG User", igOnly[0].senderName)
    }

    @Test
    fun testMessageFiltering_datePresets() {
        val now = System.currentTimeMillis()
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfToday = calendar.timeInMillis

        val messages = listOf(
            createMessage(id = 1L, senderName = "Today User", messageText = "Today msg", timestamp = now),
            createMessage(id = 2L, senderName = "3 Days Ago User", messageText = "3 days msg", timestamp = now - 3L * 24 * 60 * 60 * 1000L),
            createMessage(id = 3L, senderName = "20 Days Ago User", messageText = "20 days msg", timestamp = now - 20L * 24 * 60 * 60 * 1000L),
            createMessage(id = 4L, senderName = "60 Days Ago User", messageText = "60 days msg", timestamp = now - 60L * 24 * 60 * 60 * 1000L)
        )

        // Filter Today
        val todayFiltered = messages.filter { it.timestamp >= startOfToday }
        assertTrue(todayFiltered.any { it.id == 1L })

        // Filter Week (past 7 days)
        val weekCutoff = now - 7L * 24 * 60 * 60 * 1000L
        val weekFiltered = messages.filter { it.timestamp >= weekCutoff }
        assertEquals(2, weekFiltered.size)

        // Filter Month (past 30 days)
        val monthCutoff = now - 30L * 24 * 60 * 60 * 1000L
        val monthFiltered = messages.filter { it.timestamp >= monthCutoff }
        assertEquals(3, monthFiltered.size)
    }

    // ── 3. File Availability & Honest Representation Tests ───────────────────

    @Test
    fun testFileAvailability_differentiatesGenuineStorageFromMissingFiles() {
        val tempDir = File.createTempFile("test_vault", "dir")
        tempDir.delete()
        tempDir.mkdirs()

        try {
            val realFile = File(tempDir, "real_voice_note.opus")
            realFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5))

            val existingMedia = createMedia(
                id = 1L,
                fileName = "real_voice_note.opus",
                mediaType = MediaFileEntity.TYPE_AUDIO,
                fileSizeBytes = realFile.length(),
                privateStoragePath = realFile.absolutePath
            )

            val missingMedia = createMedia(
                id = 2L,
                fileName = "ghost_photo.jpg",
                mediaType = MediaFileEntity.TYPE_IMAGE,
                fileSizeBytes = 5000L,
                privateStoragePath = File(tempDir, "non_existent.jpg").absolutePath
            )

            // Availability check
            fun isAvailable(media: MediaFileEntity): Boolean {
                val path = media.privateStoragePath
                return !path.isNullOrBlank() && File(path).exists() && File(path).canRead()
            }

            assertTrue("Existing file on disk must be recognized as available", isAvailable(existingMedia))
            assertFalse("Missing file on disk must be recognized as unavailable", isAvailable(missingMedia))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testDistinguishesNotificationHintFromGenuinelyArchivedMedia() {
        val tempDir = File.createTempFile("test_hints", "dir")
        tempDir.delete()
        tempDir.mkdirs()

        try {
            val savedThumb = File(tempDir, "thumb_001.webp")
            savedThumb.writeBytes(byteArrayOf(10, 20, 30))

            // A notification message that only has a text hint ("Photo") without saved media
            val hintOnlyMessage = createMessage(
                id = 10L,
                senderName = "Friend",
                messageText = "Sent a photo",
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
                thumbnailPath = null
            )

            // A notification message where a preview bitmap thumbnail was actually captured
            val thumbnailCapturedMessage = createMessage(
                id = 11L,
                senderName = "Friend",
                messageText = "Photo",
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
                thumbnailPath = savedThumb.absolutePath
            )

            // Hint only has no thumbnail
            assertNull(hintOnlyMessage.thumbnailPath)

            // Thumbnail captured has genuine non-null file on disk
            assertNotNull(thumbnailCapturedMessage.thumbnailPath)
            assertTrue(File(thumbnailCapturedMessage.thumbnailPath!!).exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ── 4. Media Playback & Duration Formatting Tests ─────────────────────────

    @Test
    fun testDurationFormatting() {
        fun formatDuration(ms: Long): String {
            val totalSeconds = (ms / 1000).coerceAtLeast(0)
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            return String.format(java.util.Locale.US, "%d:%02d", minutes, seconds)
        }

        assertEquals("0:00", formatDuration(0L))
        assertEquals("0:05", formatDuration(5000L))
        assertEquals("0:45", formatDuration(45000L))
        assertEquals("1:00", formatDuration(60000L))
        assertEquals("2:34", formatDuration(154000L))
        assertEquals("10:00", formatDuration(600000L))
    }

    // ── 5. Unified All / WhatsApp / Instagram Source Filtering Tests ───────────

    @Test
    fun testVaultAllTab_sourceFiltering_separatesWhatsAppAndInstagram() {
        val waMedia = createMedia(id = 1L, fileName = "photo.jpg", mediaType = MediaFileEntity.TYPE_IMAGE, dateAddedMillis = 1000L)
        val waMessage = createMessage(id = 2L, packageName = NotificationMessageEntity.PKG_WHATSAPP, messageText = "WA text", timestamp = 2000L)
        val waBusinessMessage = createMessage(id = 3L, packageName = NotificationMessageEntity.PKG_WHATSAPP_BUSINESS, messageText = "WAB text", timestamp = 3000L)
        val igMessage = createMessage(id = 4L, packageName = NotificationMessageEntity.PKG_INSTAGRAM, messageText = "IG direct", timestamp = 4000L)

        val allItems: List<VaultItem> = listOf(
            VaultItem.MediaItem(waMedia),
            VaultItem.MessageItem(waMessage),
            VaultItem.MessageItem(waBusinessMessage),
            VaultItem.MessageItem(igMessage)
        )

        // Filter: ALL
        val filterAll = allItems
        assertEquals(4, filterAll.size)

        // Filter: WHATSAPP
        val filterWhatsApp = allItems.filter { item ->
            when (item) {
                is VaultItem.MediaItem -> true
                is VaultItem.MessageItem -> item.message.packageName == NotificationMessageEntity.PKG_WHATSAPP ||
                        item.message.packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
            }
        }
        assertEquals(3, filterWhatsApp.size)
        assertTrue(filterWhatsApp.all { item ->
            when (item) {
                is VaultItem.MediaItem -> true
                is VaultItem.MessageItem -> item.message.packageName != NotificationMessageEntity.PKG_INSTAGRAM
            }
        })

        // Filter: INSTAGRAM
        val filterInstagram = allItems.filter { item ->
            when (item) {
                is VaultItem.MediaItem -> false
                is VaultItem.MessageItem -> item.message.packageName == NotificationMessageEntity.PKG_INSTAGRAM
            }
        }
        assertEquals(1, filterInstagram.size)
        assertEquals("IG direct", (filterInstagram[0] as VaultItem.MessageItem).message.messageText)
    }

    @Test
    fun testInstagramMessageWithThumbnail_displayedCorrectlyInVault() {
        val igMessage = createMessage(
            id = 5L,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            senderName = "art_creator",
            messageText = "Shared a reel.",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_VIDEO,
            thumbnailPath = "/data/user/0/com.wamemory.app/files/notification_thumbnails/ig_thumb.webp",
            timestamp = 5000L
        )

        val vaultItem = VaultItem.MessageItem(igMessage)
        assertEquals("msg_5", vaultItem.id)
        assertEquals(5000L, vaultItem.timestampMillis)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_VIDEO, vaultItem.message.mediaTypeHint)
        assertEquals("/data/user/0/com.wamemory.app/files/notification_thumbnails/ig_thumb.webp", vaultItem.message.thumbnailPath)
        assertEquals(NotificationMessageEntity.PKG_INSTAGRAM, vaultItem.message.packageName)
    }
}
