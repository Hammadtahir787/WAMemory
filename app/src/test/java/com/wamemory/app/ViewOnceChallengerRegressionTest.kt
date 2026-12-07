package com.wamemory.app

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.wamemory.app.data.local.dao.FolderSubscriptionDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.data.repository.MediaRepository
import com.wamemory.app.data.repository.NotificationRepository
import com.wamemory.app.service.NotificationParser
import com.wamemory.app.service.ParsedMessagingMessage
import com.wamemory.app.service.RawNotificationData
import com.wamemory.app.ui.components.ViewOnceDisplayState
import com.wamemory.app.ui.components.resolveViewOnceDisplayState
import com.wamemory.app.util.NotificationMediaExtractor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy
import java.security.MessageDigest

/**
 * Gate 2 empirical challenge & regression tests for View Once capture,
 * DP-vs-photo separation, duplicate/deletion safety, and non-rooted boundaries.
 */
class ViewOnceChallengerRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun createPrefsContext(extRoot: File, intRoot: File): ContextWrapper {
        val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            if (method.name == "getLong") args[1] as Long else null
        } as SharedPreferences
        return object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
    }

    private fun createInMemoryNotificationDao(
        messages: MutableList<NotificationMessageEntity>
    ): NotificationDao {
        var nextId = (messages.maxOfOrNull { it.id } ?: 0L) + 1L
        return Proxy.newProxyInstance(
            NotificationDao::class.java.classLoader,
            arrayOf(NotificationDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "insert" -> {
                    val entity = args[0] as NotificationMessageEntity
                    if ((entity.fingerprint.isNotBlank() && messages.any { it.fingerprint == entity.fingerprint }) ||
                        (entity.captureFingerprint.isNotBlank() && messages.any { it.captureFingerprint == entity.captureFingerprint })
                    ) {
                        -1L
                    } else {
                        val assigned = if (entity.id == 0L) nextId++ else entity.id
                        messages.add(entity.copy(id = assigned))
                        assigned
                    }
                }
                "update" -> {
                    val entity = args[0] as NotificationMessageEntity
                    val idx = messages.indexOfFirst { it.id == entity.id }
                    if (idx >= 0) messages[idx] = entity
                    Unit
                }
                "deleteById" -> {
                    val id = args[0] as Long
                    if (messages.removeAll { it.id == id }) 1 else 0
                }
                "getById" -> messages.find { it.id == args[0] as Long }
                "findByCaptureFingerprint" -> messages.find { it.captureFingerprint == args[0] as String }
                "findByFingerprint" -> messages.find { it.fingerprint == args[0] as String }
                "findExactMatch" -> null
                "findRecentMatchingCandidates" -> emptyList<NotificationMessageEntity>()
                "findRecentMessageForDeletionNotice" -> {
                    val pkg = args[0] as String
                    val conv = args[1] as String
                    val maxTime = args[2] as Long
                    messages.filter {
                        it.packageName == pkg &&
                            it.conversationTitle == conv &&
                            it.status != NotificationMessageEntity.STATUS_DELETED_NOTICE &&
                            it.timestamp <= maxTime
                    }.maxByOrNull { it.timestamp }
                }
                "findLatestMessageInConversation" -> {
                    val pkg = args[0] as String
                    val conv = args[1] as String
                    messages.filter {
                        it.packageName == pkg &&
                            it.conversationTitle == conv &&
                            it.status != NotificationMessageEntity.STATUS_DELETED_NOTICE
                    }.maxByOrNull { it.timestamp }
                }
                "getMessagesWithGenericTitle" -> emptyList<NotificationMessageEntity>()
                "getAllMessagesForDeduplication" ->
                    messages.sortedWith(compareBy({ it.conversationTitle }, { it.timestamp }, { it.id }))
                "getAllLinkedThumbnailPaths" -> messages.mapNotNull { it.thumbnailPath }
                "getAllLinkedViewOncePaths" ->
                    messages.mapNotNull { it.viewOnceLocalPath?.takeIf { p -> p.isNotBlank() } }
                "countDistinctUnlinkedConversations" -> {
                    val mediaType = args[0] as String
                    val minTime = args[1] as Long
                    val maxTime = args[2] as Long
                    messages.filter { msg ->
                        val notSelf = !msg.senderName.equals("You", ignoreCase = true) &&
                            !msg.senderName.equals("Me", ignoreCase = true)
                        val alreadyCapturedVo = msg.isViewOnce && !msg.viewOnceLocalPath.isNullOrBlank()
                        val unlinkedThumb = msg.thumbnailPath.isNullOrBlank() ||
                            msg.thumbnailPath.endsWith("_icon.webp") ||
                            msg.thumbnailPath.endsWith("_large_icon_big.webp")
                        val matchesType = when (mediaType) {
                            "IMAGE" -> (msg.mediaTypeHint == "PHOTO" && unlinkedThumb) ||
                                (msg.isViewOnce && msg.viewOnceLocalPath.isNullOrBlank() &&
                                    (msg.mediaTypeHint == "PHOTO" || msg.mediaTypeHint == null || msg.mediaTypeHint == "NONE"))
                            "VIDEO" -> msg.mediaTypeHint == "VIDEO" && unlinkedThumb
                            "AUDIO" -> msg.mediaTypeHint in listOf("VOICE", "AUDIO") && unlinkedThumb
                            else -> false
                        }
                        notSelf && !alreadyCapturedVo && matchesType && msg.timestamp in minTime..maxTime
                    }.map { it.conversationId }.distinct().size
                }
                "getViewOnceMessagesWithLocalPath" ->
                    messages.filter { it.isViewOnce && !it.viewOnceLocalPath.isNullOrBlank() }
                "clearViewOnceLocalPathByIds" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = args[0] as List<Long>
                    var count = 0
                    for (i in messages.indices) {
                        if (messages[i].id in ids) {
                            messages[i] = messages[i].copy(viewOnceLocalPath = null)
                            count++
                        }
                    }
                    count
                }
                else -> when (method.returnType) {
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Boolean::class.javaPrimitiveType -> false
                    List::class.java -> emptyList<Any>()
                    else -> null
                }
            }
        } as NotificationDao
    }

    /**
     * Finding 1 Regression:
     * When Chat A ("Alice") has already captured an accessible View Once photo (`IMG-ALICE-VO.jpg`),
     * a metadata-only View Once notification in Chat B ("Bob") within ±15s MUST NOT steal
     * Alice's already-captured file.
     */
    @Test
    fun captureViewOnceImageInWindow_doesNotLeakAlreadyCapturedViewOncePhotoToSecondChat() = runTest {
        val extRoot = tempFolder.newFolder("vo_cross_ext")
        val intRoot = tempFolder.newFolder("vo_cross_int")
        val baseTime = 1_761_000_000_000L

        val waMediaDir = File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media").apply { mkdirs() }
        val waImagesDir = File(waMediaDir, "WhatsApp Images").apply { mkdirs() }
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 11, 22, 33, 44)
        File(waImagesDir, "IMG-ALICE-VO.jpg").apply {
            writeBytes(jpegBytes)
            setLastModified(baseTime + 200L)
        }

        // Simulate scanAndArchiveFolders() having indexed an unlinked media_files row too
        val archivedScanFile = File(extRoot, "archived_media/IMAGE/scan_alice_vo.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(jpegBytes)
        }
        val mediaRows = mutableListOf(
            MediaFileEntity(
                id = 1L,
                uriString = "file://${waImagesDir.absolutePath}/IMG-ALICE-VO.jpg",
                fileName = "IMG-ALICE-VO.jpg",
                relativePath = "WhatsApp Images",
                mimeType = "image/jpeg",
                fileSizeBytes = jpegBytes.size.toLong(),
                dateAddedMillis = baseTime + 200L,
                mediaType = MediaFileEntity.TYPE_IMAGE,
                isArchivedToPrivate = true,
                privateStoragePath = archivedScanFile.absolutePath,
                checksumSha256 = sha256(jpegBytes),
                associatedConversation = null
            )
        )

        val aliceConvId = NotificationMessageEntity.generateConversationId(NotificationMessageEntity.PKG_WHATSAPP, false, "Alice")
        val bobConvId = NotificationMessageEntity.generateConversationId(NotificationMessageEntity.PKG_WHATSAPP, false, "Bob")
        val messages = mutableListOf(
            NotificationMessageEntity(
                id = 1L,
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                conversationTitle = "Alice",
                senderName = "Alice",
                messageText = "① Photo",
                timestamp = baseTime,
                postTimeMillis = baseTime,
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
                status = NotificationMessageEntity.STATUS_CAPTURED,
                isViewOnce = true,
                viewOnceLocalPath = null,
                fingerprint = "fp_alice_vo",
                captureFingerprint = "cfp_alice_vo",
                conversationId = aliceConvId
            )
        )

        val fakeContext = createPrefsContext(extRoot, intRoot)
        val fakeMediaDao = Proxy.newProxyInstance(
            MediaDao::class.java.classLoader,
            arrayOf(MediaDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "findByPath" -> mediaRows.find { it.privateStoragePath == args[0] as String }
                "findByUri" -> mediaRows.find { it.uriString == args[0] as String }
                "findByMetadata" -> mediaRows.find {
                    it.fileName == args[0] as String &&
                        it.fileSizeBytes == args[1] as Long &&
                        it.dateAddedMillis == args[2] as Long
                }
                "findByChecksum" -> mediaRows.find { it.checksumSha256 == args[0] as String }
                "update" -> {
                    val updated = args[0] as MediaFileEntity
                    val idx = mediaRows.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) mediaRows[idx] = updated
                    Unit
                }
                else -> null
            }
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(
            FolderSubscriptionDao::class.java.classLoader,
            arrayOf(FolderSubscriptionDao::class.java)
        ) { _, m, _ ->
            if (m.name == "getAutoScanFolders") emptyList<FolderSubscriptionEntity>() else null
        } as FolderSubscriptionDao
        val fakeNotifDao = createInMemoryNotificationDao(messages)

        val repo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = listOf(waMediaDir)
            override fun hasImageMediaStorePermission(): Boolean = false
        }

        // Step 1: Alice legitimately captures IMG-ALICE-VO.jpg
        val alicePath = repo.captureViewOnceImageInWindow(
            timestampMillis = baseTime,
            conversationTitle = "Alice",
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            messageId = 1L
        )
        assertNotNull("Alice should capture her View Once photo", alicePath)

        // Step 2: 4 seconds later, Bob receives a metadata-only View Once notification (no image exposed by WhatsApp)
        messages.add(
            NotificationMessageEntity(
                id = 2L,
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                conversationTitle = "Bob",
                senderName = "Bob",
                messageText = "① Photo",
                timestamp = baseTime + 4_000L,
                postTimeMillis = baseTime + 4_000L,
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
                status = NotificationMessageEntity.STATUS_CAPTURED,
                isViewOnce = true,
                viewOnceLocalPath = null,
                fingerprint = "fp_bob_vo",
                captureFingerprint = "cfp_bob_vo",
                conversationId = bobConvId
            )
        )

        val bobPath = repo.captureViewOnceImageInWindow(
            timestampMillis = baseTime + 4_000L,
            conversationTitle = "Bob",
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            messageId = 2L
        )
        assertNull("Bob must NEVER steal Alice's already-captured View Once photo", bobPath)
        assertNull("Bob's View Once record must remain in clean fallback state", messages[1].viewOnceLocalPath)
    }

    /**
     * Finding 3 Regression:
     * View Once progressive update correlation must be symmetric and cleanupExistingDuplicatesAndNoise
     * must deduplicate when the captured row has an earlier authoritative MessagingStyle timestamp
     * than the fallback-timestamp row.
     */
    @Test
    fun isCorrelatedDuplicate_andCleanup_areSymmetricForViewOnceProgressiveUpdate() = runTest {
        val fallbackRow = NotificationMessageEntity(
            id = 1L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "① Photo",
            timestamp = 100_500L,
            postTimeMillis = 100_500L,
            notificationKey = "0|com.whatsapp|10|alice|1000",
            notificationId = 10,
            notificationTag = "alice",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            isViewOnce = true,
            viewOnceLocalPath = null,
            fingerprint = "fp_fallback",
            captureFingerprint = "cfp_fallback"
        )
        val capturedRow = fallbackRow.copy(
            id = 2L,
            timestamp = 100_000L,
            postTimeMillis = 100_900L,
            viewOnceLocalPath = "/data/user/0/com.wamemory.app/files/view_once/vo_att_alice.jpg",
            fingerprint = "fp_captured",
            captureFingerprint = "cfp_captured"
        )

        assertTrue(
            "Forward progressive update (unlinked -> captured) should correlate",
            NotificationRepository.isCorrelatedDuplicate(fallbackRow, capturedRow)
        )
        assertTrue(
            "Symmetric correlation (captured -> unlinked) must also correlate",
            NotificationRepository.isCorrelatedDuplicate(capturedRow, fallbackRow)
        )

        val messages = mutableListOf(fallbackRow, capturedRow)
        val repo = NotificationRepository(createInMemoryNotificationDao(messages))
        val report = repo.cleanupExistingDuplicatesAndNoise(dryRun = false)

        assertEquals(1, report.duplicatePairs.size)
        assertEquals(1, messages.size)
        assertEquals(capturedRow.viewOnceLocalPath, messages.single().viewOnceLocalPath)
    }

    @Test
    fun parseRawData_multiMessageBatch_olderViewOnceAndNewestPlainText_preservesViewOnceOnlyOnOlder() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|50|alice|1000",
            notificationId = 50,
            notificationTag = "alice",
            postTime = 1_761_000_005_000L,
            title = "Alice",
            text = "Hey, are you free?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "① Photo", 1_761_000_000_000L),
                ParsedMessagingMessage("Alice", "Hey, are you free?", 1_761_000_005_000L)
            ),
            hasImageAttachment = false
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertTrue("Older ① Photo must remain View Once", results[0].isViewOnce)
        assertFalse("Newest plain text must NOT become View Once", results[1].isViewOnce)
    }

    @Test
    fun dpVsPhoto_center70CropAndOpaqueSquareVoAttPreservation() {
        val voDir = tempFolder.newFolder("view_once")
        val opaqueDarkCornerVo = File(voDir, "vo_att_com_whatsapp_1761000000_dark.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4))
        }
        assertFalse(
            "Verified vo_att_* opaque dark-corner JPEG must not be marked invalid",
            NotificationMediaExtractor.isInvalidViewOncePreviewPath(opaqueDarkCornerVo.absolutePath)
        )

        // View Once message with thumbnailPath populated with DP while viewOnceLocalPath is null -> Fallback
        val avatarDir = tempFolder.newFolder("contact_avatars")
        val pfp = File(avatarDir, "alice_pfp.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val msg = NotificationMessageEntity(
            id = 5L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "① Photo",
            timestamp = 1_761_000_000_000L,
            postTimeMillis = 1_761_000_000_000L,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            isViewOnce = true,
            viewOnceLocalPath = null,
            thumbnailPath = pfp.absolutePath
        )
        assertEquals(ViewOnceDisplayState.Fallback("View Once photo"), resolveViewOnceDisplayState(msg))
    }
}
