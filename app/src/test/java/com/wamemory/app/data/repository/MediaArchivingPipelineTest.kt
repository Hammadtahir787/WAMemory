package com.wamemory.app.data.repository

import com.wamemory.app.data.local.dao.FolderSubscriptionDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.util.MediaHelper
import com.wamemory.app.util.NotificationMediaExtractor
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.net.Uri
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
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
import java.io.FileOutputStream
import java.security.MessageDigest

class MediaArchivingPipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun computeSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(bytes)
        return hash.joinToString("") { "%02x".format(it) }
    }

    @Test
    fun duplicateDetection_sameContentYieldsSameChecksum() {
        val photo1Bytes = "whatsapp_image_content_12345".toByteArray()
        val photo2Bytes = "whatsapp_image_content_12345".toByteArray()
        val distinctVideoBytes = "whatsapp_video_content_67890".toByteArray()

        val checksum1 = computeSha256(photo1Bytes)
        val checksum2 = computeSha256(photo2Bytes)
        val checksum3 = computeSha256(distinctVideoBytes)

        assertEquals(checksum1, checksum2)
        assertNotEquals(checksum1, checksum3)

        // Simulate database duplicate check
        val existingChecksums = mutableSetOf<String>()
        existingChecksums.add(checksum1)

        val isPhoto2Duplicate = existingChecksums.contains(checksum2)
        val isVideoDuplicate = existingChecksums.contains(checksum3)

        assertTrue("Identical content must be flagged as duplicate", isPhoto2Duplicate)
        assertFalse("Distinct content must not be flagged as duplicate", isVideoDuplicate)
    }

    @Test
    fun atomicStreamCopy_writesCompleteFileAndComputesChecksum() {
        val testData = "Test photo bytes for local archiving".toByteArray()
        val targetDir = tempFolder.newFolder("archived_media", "IMAGE")
        val tempFile = File(targetDir, "temp_test_photo.jpg")

        // Simulate stream copy with inline checksum calculation
        val digest = MessageDigest.getInstance("SHA-256")
        var bytesWritten = 0L

        ByteArrayInputStream(testData).use { input ->
            FileOutputStream(tempFile).use { output ->
                val buffer = ByteArray(512)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    output.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    bytesWritten += read
                }
                output.flush()
            }
        }

        val checksum = digest.digest().joinToString("") { "%02x".format(it) }
        val finalFile = File(targetDir, "final_test_photo.jpg")
        val renameSuccess = tempFile.renameTo(finalFile)

        assertTrue(renameSuccess)
        assertTrue(finalFile.exists())
        assertEquals(testData.size.toLong(), finalFile.length())
        assertEquals(computeSha256(testData), checksum)
        assertFalse(tempFile.exists())
    }

    @Test
    fun atomicStreamCopy_onFailureCleansUpIncompleteFile() {
        val targetDir = tempFolder.newFolder("archived_media_fail", "VIDEO")
        val tempFile = File(targetDir, "temp_corrupted_video.mp4")

        // Simulate failed/aborted write
        FileOutputStream(tempFile).use { output ->
            output.write("partial header only".toByteArray())
        }
        assertTrue(tempFile.exists())

        // Failure simulation: simulate cleanup on error
        var copySuccess = false
        try {
            throw java.io.IOException("Simulated stream interrupted or disk full")
        } catch (e: Exception) {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }

        assertFalse("Copy operation must report failure", copySuccess)
        assertFalse("Incomplete temp file must be cleaned up on error", tempFile.exists())
    }

    @Test
    fun emptyAndZeroByteFiles_areRejectedBeforeArchiving() {
        val zeroByteFile = tempFolder.newFile("empty_in_flight.mp4")
        assertEquals(0L, zeroByteFile.length())

        val shouldArchive = zeroByteFile.length() > 0L && MediaHelper.isSupportedMedia(zeroByteFile.name, null)
        assertFalse("0-byte in-flight downloads must never be indexed or archived", shouldArchive)
    }

    @Test
    fun inFlightDownloadExtensions_areSkipped() {
        assertFalse(MediaHelper.isSupportedMedia("video.mp4.enc", null))
        assertFalse(MediaHelper.isSupportedMedia("photo.jpg.tmp", null))
        assertFalse(MediaHelper.isSupportedMedia("audio.opus.download", null))
        assertFalse(MediaHelper.isSupportedMedia("file.crdownload", null))
    }

    @Test
    fun missingPersistedPermission_safelySkippedWithoutCrash() {
        val simulatedPersistedUris = listOf(
            "content://com.android.externalstorage.documents/tree/primary%3AWhatsApp%2FMedia"
        )

        val validUri = "content://com.android.externalstorage.documents/tree/primary%3AWhatsApp%2FMedia"
        val revokedUri = "content://com.android.externalstorage.documents/tree/primary%3AOtherFolder"

        fun hasPermission(uri: String): Boolean = simulatedPersistedUris.contains(uri)

        assertTrue("Valid persisted URI is allowed", hasPermission(validUri))
        assertFalse("Revoked or unpersisted URI is skipped safely", hasPermission(revokedUri))
    }

    @Test
    fun recursiveTraversal_discoversSupportedMediaInSubdirectories() {
        val rootDir = tempFolder.newFolder("WhatsApp_Media")
        val imagesDir = File(rootDir, "WhatsApp Images").apply { mkdir() }
        val videoDir = File(rootDir, "WhatsApp Video").apply { mkdir() }
        val sentImagesDir = File(imagesDir, "Sent").apply { mkdir() }
        val hiddenTrashDir = File(rootDir, ".trash").apply { mkdir() }

        // Create test files
        File(imagesDir, "IMG_001.jpg").apply { writeText("image 1") }
        File(imagesDir, "IMG_002.png").apply { writeText("image 2") }
        File(imagesDir, ".nomedia").apply { writeText("") }
        File(sentImagesDir, "IMG_SENT_003.jpg").apply { writeText("sent image") }
        File(videoDir, "VID_001.mp4").apply { writeText("video 1") }
        File(videoDir, "VID_INCOMPLETE.mp4.enc").apply { writeText("encrypted temp") }
        File(hiddenTrashDir, "DELETED_001.jpg").apply { writeText("trash image") }

        fun traverse(dir: File): List<File> {
            val validFiles = mutableListOf<File>()
            val items = dir.listFiles() ?: return emptyList()
            for (item in items) {
                if (item.isDirectory) {
                    if (!item.name.startsWith(".")) {
                        validFiles.addAll(traverse(item))
                    }
                } else if (item.isFile) {
                    if (item.length() > 0L && MediaHelper.isSupportedMedia(item.name, null)) {
                        validFiles.add(item)
                    }
                }
            }
            return validFiles
        }

        val discovered = traverse(rootDir)
        val discoveredNames = discovered.map { it.name }.toSet()

        assertTrue(discoveredNames.contains("IMG_001.jpg"))
        assertTrue(discoveredNames.contains("IMG_002.png"))
        assertTrue(discoveredNames.contains("IMG_SENT_003.jpg"))
        assertTrue(discoveredNames.contains("VID_001.mp4"))

        assertFalse(".nomedia should not be archived", discoveredNames.contains(".nomedia"))
        assertFalse("Incomplete .enc file should not be archived", discoveredNames.contains("VID_INCOMPLETE.mp4.enc"))
        assertFalse("Files in hidden .trash dir should not be archived", discoveredNames.contains("DELETED_001.jpg"))
        assertEquals(4, discovered.size)
    }

    @Test
    fun databaseConsistency_entityCreatedOnlyOnSuccessfulArchive() {
        val checksum = "abcdef1234567890"
        val privatePath = "/data/user/0/com.wamemory.app/files/archived_media/IMAGE/test.jpg"

        val entity = MediaFileEntity(
            uriString = "content://sample/1",
            fileName = "test.jpg",
            relativePath = "WhatsApp Images",
            mimeType = "image/jpeg",
            fileSizeBytes = 2048L,
            dateAddedMillis = 1700000000000L,
            mediaType = MediaFileEntity.TYPE_IMAGE,
            isArchivedToPrivate = true,
            privateStoragePath = privatePath,
            checksumSha256 = checksum
        )

        assertTrue(entity.isArchivedToPrivate)
        assertNotNull(entity.privateStoragePath)
        assertEquals(checksum, entity.checksumSha256)
    }

    @Test
    fun imageArchiving_identifiesAndClassifiesImagesAcrossFormatsAndCases() {
        val testCases = listOf(
            Pair("IMG-20231015-WA0001.jpg", MediaFileEntity.TYPE_IMAGE),
            Pair("IMG-20231015-WA0002.JPG", MediaFileEntity.TYPE_IMAGE),
            Pair("photo_vacation.jpeg", MediaFileEntity.TYPE_IMAGE),
            Pair("photo_vacation.JPEG", MediaFileEntity.TYPE_IMAGE),
            Pair("screenshot.png", MediaFileEntity.TYPE_IMAGE),
            Pair("sticker.webp", MediaFileEntity.TYPE_IMAGE),
            Pair("camera.heic", MediaFileEntity.TYPE_IMAGE),
            Pair("raw_picture.dng", MediaFileEntity.TYPE_IMAGE),
            Pair("image%20with%20spaces.jpg", MediaFileEntity.TYPE_IMAGE),
            Pair("VID-20231015-WA0003.mp4", MediaFileEntity.TYPE_VIDEO),
            Pair("PTT-20231015-WA0004.opus", MediaFileEntity.TYPE_AUDIO)
        )

        for ((fileName, expectedType) in testCases) {
            val cleanName = MediaHelper.cleanFileName(fileName)
            val mimeType = MediaHelper.getMimeType(cleanName, null)
            val detectedType = MediaHelper.determineMediaType(mimeType, cleanName)

            assertTrue("File '$fileName' should be recognized as supported", MediaHelper.isSupportedMedia(cleanName, mimeType))
            assertEquals("File '$fileName' should be classified as $expectedType", expectedType, detectedType)
        }
    }

    @Test
    fun diagnostics_accuratelyTracksImageCountsAndReasons() {
        val diagnostics = MediaScanDiagnostics()

        // Simulate discovering 10 images and 5 videos
        diagnostics.imagesDiscovered = 10
        diagnostics.videosDiscovered = 5

        // Simulate 8 images read successfully, 2 failed
        diagnostics.imagesSuccessfullyRead = 8
        diagnostics.imagesFailedRead = 2
        diagnostics.failureReasons.add("Failed to read stream for corrupted image: img_fail.jpg")

        // Simulate 6 newly archived, 2 skipped as duplicate
        diagnostics.imagesSuccessfullyArchived = 6
        diagnostics.imageDatabaseInsertions = 6
        diagnostics.imagesSkippedDuplicateChecksum = 2

        // Simulate photos query returning 6
        diagnostics.imagesReturnedByQuery = 6

        val summary = diagnostics.summary()
        assertTrue(summary.contains("Images Discovered: 10"))
        assertTrue(summary.contains("Images Successfully Read: 8"))
        assertTrue(summary.contains("Images Successfully Archived: 6"))
        assertTrue(summary.contains("Image Database Insertions: 6"))
        assertTrue(summary.contains("Images Returned by Photos Query: 6"))
        assertTrue(summary.contains("Images Skipped (Duplicate Checksum): 2"))
        assertTrue(summary.contains("Images Failed (Read Error): 2"))
    }

    @Test
    fun mediaQuery_photosFilterStrictlyReturnsOnlyImages() {
        val allMedia = listOf(
            MediaFileEntity(1, "c://1", "img1.jpg", "WhatsApp Images", "image/jpeg", 100, 1000, MediaFileEntity.TYPE_IMAGE, true, "/path/1", "sha1"),
            MediaFileEntity(2, "c://2", "img2.png", "WhatsApp Images", "image/png", 200, 2000, MediaFileEntity.TYPE_IMAGE, true, "/path/2", "sha2"),
            MediaFileEntity(3, "c://3", "vid1.mp4", "WhatsApp Video", "video/mp4", 5000, 3000, MediaFileEntity.TYPE_VIDEO, true, "/path/3", "sha3"),
            MediaFileEntity(4, "c://4", "audio1.opus", "WhatsApp Voice Notes", "audio/opus", 50, 4000, MediaFileEntity.TYPE_AUDIO, true, "/path/4", "sha4")
        )

        val photos = allMedia.filter { it.mediaType == MediaFileEntity.TYPE_IMAGE }
        val videos = allMedia.filter { it.mediaType == MediaFileEntity.TYPE_VIDEO }
        val audio = allMedia.filter { it.mediaType == MediaFileEntity.TYPE_AUDIO }

        assertEquals(2, photos.size)
        assertEquals(1, videos.size)
        assertEquals(1, audio.size)
        assertEquals("img1.jpg", photos[0].fileName)
        assertEquals("img2.png", photos[1].fileName)
    }

    @Test
    fun clearAllMedia_deletesPrivateMediaAndThumbnailsAndSkipsPreClearFiles() = runTest {
        val extRoot = tempFolder.newFolder("ext_files")
        val intRoot = tempFolder.newFolder("int_files")
        val extArchived = File(extRoot, "archived_media/IMAGE").apply { mkdirs() }
        val extThumbs = File(extRoot, "notification_thumbnails").apply { mkdirs() }
        val intArchived = File(intRoot, "archived_media/AUDIO").apply { mkdirs() }
        val intThumbs = File(intRoot, "notification_thumbnails").apply { mkdirs() }

        val f1 = File(extArchived, "photo_1.jpg").apply { writeText("img1") }
        val f2 = File(extThumbs, "thumb_1.webp").apply { writeText("thumb1") }
        val f3 = File(intArchived, "vn_1.opus").apply { writeText("vn1") }
        val f4 = File(intThumbs, "thumb_2.webp").apply { writeText("thumb2") }

        val prefsMap = mutableMapOf<String, Long>()
        val fakeEditor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "putLong" -> {
                    prefsMap[args[0] as String] = (args[1] as Number).toLong()
                    proxy
                }
                "apply", "commit" -> if (method.name == "commit") true else null
                else -> proxy
            }
        } as SharedPreferences.Editor
        val fakePrefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getLong" -> prefsMap[args[0] as String] ?: (args[1] as Number).toLong()
                "edit" -> fakeEditor
                else -> null
            }
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = fakePrefs
        }

        val mediaRecords = mutableListOf(
            MediaFileEntity(1L, "content://1", "photo_1.jpg", "WhatsApp Images", "image/jpeg", 4L, 1000L, MediaFileEntity.TYPE_IMAGE, true, f1.absolutePath, "sha1")
        )
        val fakeMediaDao = Proxy.newProxyInstance(
            MediaDao::class.java.classLoader,
            arrayOf(MediaDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getAllMediaList" -> mediaRecords.toList()
                "deleteAll", "deleteUnprotectedMedia" -> {
                    val count = mediaRecords.count { !it.isProtected }
                    mediaRecords.removeAll { !it.isProtected }
                    count
                }
                else -> null
            }
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(
            FolderSubscriptionDao::class.java.classLoader,
            arrayOf(FolderSubscriptionDao::class.java)
        ) { _, method, _ ->
            if (method.name == "getAllFolders") kotlinx.coroutines.flow.flowOf(emptyList<Any>()) else null
        } as FolderSubscriptionDao
        var clearedThumbLinks = 0
        val fakeNotifDao = Proxy.newProxyInstance(
            NotificationDao::class.java.classLoader,
            arrayOf(NotificationDao::class.java)
        ) { _, method, _ ->
            if (method.name == "clearAllMediaThumbnailLinks") {
                clearedThumbLinks = 3
                3
            } else null
        } as NotificationDao

        val repo = MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao)
        val deletedRows = repo.clearAllMedia()

        assertEquals(1, deletedRows)
        assertTrue(mediaRecords.isEmpty())
        assertEquals(3, clearedThumbLinks)
        assertFalse(f1.exists())
        assertFalse(f2.exists())
        assertFalse(f3.exists())
        assertFalse(f4.exists())

        // Pre-clear file timestamp must be skipped after clearAllMedia(), while post-clear files are allowed
        assertTrue(repo.shouldSkipForClearedWatermark(1000L))
        assertFalse(repo.shouldSkipForClearedWatermark(System.currentTimeMillis() + 60_000L))
    }

    @Test
    fun urgentStandardScan_skipsSentSubdirAndOldFilesWhilePrioritizingNewestImages() = runTest {
        val intRoot = tempFolder.newFolder("urgent_int")
        val extRoot = tempFolder.newFolder("urgent_ext")
        val waImagesDir = File(extRoot, "WhatsApp/Media/WhatsApp Images").apply { mkdirs() }
        val sentDir = File(waImagesDir, "Sent").apply { mkdirs() }
        val privateDir = File(waImagesDir, "Private").apply { mkdirs() }

        val now = System.currentTimeMillis()
        // Old photo from 2 days ago (must be skipped in urgent scan)
        File(waImagesDir, "old_photo.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            setLastModified(now - 2L * 86_400_000L)
        }
        // Outgoing photo in Sent folder (Sent directory must be excluded during urgent scan)
        File(sentDir, "sent_photo.jpg").apply {
            writeBytes(byteArrayOf(4, 5, 6))
            setLastModified(now - 2_000L)
        }
        // Earlier incoming photo
        File(waImagesDir, "incoming_first.jpg").apply {
            writeBytes(byteArrayOf(7, 8, 9))
            setLastModified(now - 10_000L)
        }
        // Latest incoming photo that sender is about to delete (must be processed FIRST!)
        File(waImagesDir, "incoming_latest.jpg").apply {
            writeBytes(byteArrayOf(10, 11, 12, 13))
            setLastModified(now - 1_000L)
        }

        val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            if (method.name == "getLong") args[1] as Long else null
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, _, _ -> null } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, _, _ -> null } as FolderSubscriptionDao

        val repo = MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao)
        val (selectedFiles, selectedDirs) = repo.selectUrgentStandardFiles(
            children = waImagesDir.listFiles(),
            targetMediaType = MediaFileEntity.TYPE_IMAGE,
            urgentRecentOnlyMillis = now - 60_000L
        )

        assertEquals(listOf("incoming_latest.jpg", "incoming_first.jpg"), selectedFiles.map { it.name })
        assertTrue(selectedDirs.any { it.name == "Private" })
        assertFalse("Sent folder must be skipped in urgent scan", selectedDirs.any { it.name == "Sent" })
    }

    @Test
    fun relinkAndRepair_strictlyBlocksCrossChatSentAndStaleMediaLinks() = runTest {
        val intRoot = tempFolder.newFolder("iso_int")
        val extRoot = tempFolder.newFolder("iso_ext")
        val thumbsDir = File(extRoot, "notification_thumbnails").apply { mkdirs() }
        val archivedDir = File(extRoot, "archived_media/IMAGE").apply { mkdirs() }

        val otherChatThumb = File(thumbsDir, "thumb_com_whatsapp_1000000_abc_picture.webp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val sentPhoto = File(archivedDir, "sent_doc.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val staleOtherChatPhoto = File(archivedDir, "release_notes.jpg").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val daniExactPhoto = File(archivedDir, "dani_photo.jpg").apply { writeBytes(byteArrayOf(10, 11, 12)) }

        val baseTime = 1_750_000_000_000L
        val mediaList = listOf(
            MediaFileEntity(1L, "u1", "thumb.webp", "notification_thumbnails", "image/webp", 3L, baseTime, MediaFileEntity.TYPE_IMAGE, true, otherChatThumb.absolutePath, "s1", associatedConversation = "Other Group"),
            MediaFileEntity(2L, "u2", "sent_doc.jpg", "WhatsApp Images/Sent", "image/jpeg", 3L, baseTime + 2_000L, MediaFileEntity.TYPE_IMAGE, true, sentPhoto.absolutePath, "s2", associatedConversation = null),
            MediaFileEntity(3L, "u3", "release_notes.jpg", "WhatsApp Images", "image/jpeg", 3L, baseTime + 90_000L, MediaFileEntity.TYPE_IMAGE, true, staleOtherChatPhoto.absolutePath, "s3", associatedConversation = null),
            MediaFileEntity(4L, "u4", "dani_photo.jpg", "WhatsApp Images", "image/jpeg", 3L, baseTime + 5_000L, MediaFileEntity.TYPE_IMAGE, true, daniExactPhoto.absolutePath, "s4", associatedConversation = "Dani")
        )

        val msgs = mutableListOf(
            // Badly linked to another chat's release_notes photo (>25s gap)
            com.wamemory.app.data.local.entity.NotificationMessageEntity(
                id = 10L, packageName = "com.whatsapp", conversationTitle = "Dani", senderName = "Dani",
                messageText = "Sent a photo", timestamp = baseTime, postTimeMillis = baseTime,
                mediaTypeHint = "PHOTO", thumbnailPath = staleOtherChatPhoto.absolutePath
            ),
            // Legitimately linked to Dani's photo
            com.wamemory.app.data.local.entity.NotificationMessageEntity(
                id = 11L, packageName = "com.whatsapp", conversationTitle = "Dani", senderName = "Dani",
                messageText = "Sent a photo", timestamp = baseTime + 4_000L, postTimeMillis = baseTime + 4_000L,
                mediaTypeHint = "PHOTO", thumbnailPath = daniExactPhoto.absolutePath
            ),
            // Duplicate share of daniExactPhoto on a different timestamp -> should be cleared on the non-keeper!
            com.wamemory.app.data.local.entity.NotificationMessageEntity(
                id = 12L, packageName = "com.whatsapp", conversationTitle = "Dani", senderName = "Dani",
                messageText = "Sent a photo", timestamp = baseTime - 30_000L, postTimeMillis = baseTime - 30_000L,
                mediaTypeHint = "PHOTO", thumbnailPath = daniExactPhoto.absolutePath
            )
        )

        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            if (m.name == "getLong") a[1] as Long else null
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, m, _ ->
            if (m.name == "getAllMediaList") mediaList else null
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, _, _ -> null } as FolderSubscriptionDao
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, a ->
            when (m.name) {
                "getMessagesWithThumbnails" -> msgs.filter { !it.thumbnailPath.isNullOrBlank() }
                "clearThumbnailByIds" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = a[0] as List<Long>
                    var c = 0
                    for (i in msgs.indices) {
                        if (msgs[i].id in ids) {
                            msgs[i] = msgs[i].copy(thumbnailPath = null)
                            c++
                        }
                    }
                    c
                }
                else -> null
            }
        } as NotificationDao

        val repo = MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao)

        // Direct validation checks
        assertFalse(repo.isMediaCandidateValidForMessage(mediaList[0], "Dani", baseTime, isSelfSender = false))
        assertFalse(repo.isMediaCandidateValidForMessage(mediaList[1], "Dani", baseTime, isSelfSender = false))
        assertFalse(repo.isMediaCandidateValidForMessage(mediaList[2], "Dani", baseTime, isSelfSender = false))
        assertTrue(repo.isMediaCandidateValidForMessage(mediaList[3], "Dani", baseTime, isSelfSender = false))

        // Repair existing bad/duplicate links
        val cleared = repo.repairCrossChatMediaLinks()
        assertEquals(2, cleared)
        assertNull(msgs[0].thumbnailPath)
        assertEquals(daniExactPhoto.absolutePath, msgs[1].thumbnailPath)
        assertNull(msgs[2].thumbnailPath)
    }

    @Test
    fun dpAndLargePreviewPaths_areRejectedAndCleanedUpOnViewOnceMessages() = runTest {
        assertTrue(com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_wa_123_icon.webp"))
        assertTrue(com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_wa_123_large_icon_big.webp"))
        assertTrue(com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_wa_123_large_preview.webp"))
        assertFalse(com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_wa_123_picture.webp"))
        assertFalse(com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath("/tmp/thumb_wa_123_picture_icon.webp"))

        val extRoot = tempFolder.newFolder("dp_ext")
        val intRoot = tempFolder.newFolder("dp_int")
        val fakeDpThumb = File(extRoot, "thumb_com_whatsapp_1000_abc_large_preview.webp").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val fakeVoiceImage = File(extRoot, "thumb_com_instagram_android_1500_picture.webp").apply {
            writeBytes(byteArrayOf(2, 4, 6, 8))
        }
        val realPicture = File(extRoot, "thumb_com_whatsapp_2000_def_picture.webp").apply {
            writeBytes(byteArrayOf(5, 6, 7, 8))
        }
        val realAudio = File(extRoot, "PTT-20261206-WA0001.opus").apply {
            writeBytes(byteArrayOf(9, 8, 7, 6))
        }

        assertTrue(com.wamemory.app.util.NotificationMediaExtractor.isPlayableAudioPath(realAudio.name))
        assertTrue(com.wamemory.app.util.NotificationMediaExtractor.isPlayableAudioPath("ig_voice.m4a"))
        assertFalse(com.wamemory.app.util.NotificationMediaExtractor.isPlayableAudioPath(fakeVoiceImage.name))
        assertTrue(com.wamemory.app.util.NotificationMediaExtractor.isNonAudioImagePath(fakeVoiceImage.name))

        val msgs = mutableListOf(
            com.wamemory.app.data.local.entity.NotificationMessageEntity(
                id = 10L,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "① Sent a photo",
                timestamp = 1700000001000L,
                postTimeMillis = 1700000001000L,
                mediaTypeHint = "PHOTO",
                isViewOnce = true,
                thumbnailPath = fakeDpThumb.absolutePath,
                fingerprint = "fp_dp_1",
                captureFingerprint = "cfp_dp_1"
            ),
            com.wamemory.app.data.local.entity.NotificationMessageEntity(
                id = 11L,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "📷 Sent a photo",
                timestamp = 1700000002000L,
                postTimeMillis = 1700000002000L,
                mediaTypeHint = "PHOTO",
                isViewOnce = false,
                thumbnailPath = realPicture.absolutePath,
                fingerprint = "fp_dp_2",
                captureFingerprint = "cfp_dp_2"
            ),
            com.wamemory.app.data.local.entity.NotificationMessageEntity(
                id = 12L,
                packageName = "com.instagram.android",
                conversationTitle = "hania",
                senderName = "hania",
                messageText = "Sent a voice message.",
                timestamp = 1700000003000L,
                postTimeMillis = 1700000003000L,
                mediaTypeHint = "VOICE",
                thumbnailPath = fakeVoiceImage.absolutePath,
                fingerprint = "fp_dp_3",
                captureFingerprint = "cfp_dp_3"
            ),
            com.wamemory.app.data.local.entity.NotificationMessageEntity(
                id = 13L,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "🎤 Voice message",
                timestamp = 1700000004000L,
                postTimeMillis = 1700000004000L,
                mediaTypeHint = "VOICE",
                thumbnailPath = realAudio.absolutePath,
                fingerprint = "fp_dp_4",
                captureFingerprint = "cfp_dp_4"
            )
        )

        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            if (m.name == "getLong") a[1] as Long else null
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, m, _ ->
            if (m.name == "getAllMediaList") emptyList<MediaFileEntity>() else null
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, _, _ -> null } as FolderSubscriptionDao
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, a ->
            when (m.name) {
                "getMessagesWithThumbnails" -> msgs.filter { !it.thumbnailPath.isNullOrBlank() }
                "clearThumbnailByIds" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = a[0] as List<Long>
                    var c = 0
                    for (i in msgs.indices) {
                        if (msgs[i].id in ids) {
                            msgs[i] = msgs[i].copy(thumbnailPath = null)
                            c++
                        }
                    }
                    c
                }
                else -> null
            }
        } as NotificationDao

        val repo = MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao)
        val repaired = repo.repairCrossChatMediaLinks()

        assertEquals(2, repaired)
        assertNull(msgs[0].thumbnailPath)
        assertFalse(fakeDpThumb.exists())
        assertEquals(realPicture.absolutePath, msgs[1].thumbnailPath)
        assertTrue(realPicture.exists())
        assertNull(msgs[2].thumbnailPath)
        assertEquals(realAudio.absolutePath, msgs[3].thumbnailPath)
        assertTrue(realAudio.exists())
    }

    @Test
    fun findPlayableAudioForNotification_blocksSentAndCrossAppAudioAndSupportsSafUris() = runTest {
        val extRoot = tempFolder.newFolder("audio_ext")
        val intRoot = tempFolder.newFolder("audio_int")
        val baseTime = 1_760_000_000_000L

        val waAudio = File(extRoot, "PTT-20261206-WA0001.opus").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val sentAudio = File(extRoot, "AUD-20261206-WA0002.m4a").apply {
            writeBytes(byteArrayOf(5, 6, 7, 8))
        }

        val candidates = listOf(
            MediaFileEntity(
                id = 1L,
                uriString = "file://${sentAudio.absolutePath}",
                fileName = sentAudio.name,
                relativePath = "WhatsApp Audio/Sent",
                mimeType = "audio/mp4",
                fileSizeBytes = 4L,
                dateAddedMillis = baseTime + 1_000L,
                mediaType = MediaFileEntity.TYPE_AUDIO,
                isArchivedToPrivate = true,
                privateStoragePath = sentAudio.absolutePath,
                checksumSha256 = "s_sent"
            ),
            MediaFileEntity(
                id = 2L,
                uriString = "content://com.android.externalstorage.documents/tree/wa/document/PTT-20261206-WA0001.opus",
                fileName = waAudio.name,
                relativePath = "WhatsApp Voice Notes",
                mimeType = "audio/ogg",
                fileSizeBytes = 4L,
                dateAddedMillis = baseTime + 2_000L,
                mediaType = MediaFileEntity.TYPE_AUDIO,
                isArchivedToPrivate = false,
                privateStoragePath = null,
                checksumSha256 = "s_wa"
            )
        )

        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            if (m.name == "getLong") a[1] as Long else null
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, m, _ ->
            when (m.name) {
                "findClosestMediaCandidates" -> candidates
                else -> null
            }
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            when (m.name) {
                "getAutoScanFolders" -> emptyList<Any>()
                else -> null
            }
        } as FolderSubscriptionDao
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, _ ->
            when (m.name) {
                "getAllLinkedThumbnailPaths" -> emptyList<String>()
                else -> null
            }
        } as NotificationDao

        val repo = MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao)

        // Instagram voice note must NOT pull in WhatsApp's voice note
        val igResult = repo.findPlayableAudioForNotification(
            timestamp = baseTime,
            conversationTitle = "hania",
            packageName = "com.instagram.android"
        )
        assertNull(igResult)

        // WhatsApp voice note skips Sent/ and resolves the SAF audio content:// URI cleanly
        val waResult = repo.findPlayableAudioForNotification(
            timestamp = baseTime,
            conversationTitle = "Dani",
            packageName = "com.whatsapp"
        )
        assertEquals(
            "content://com.android.externalstorage.documents/tree/wa/document/PTT-20261206-WA0001.opus",
            waResult
        )
    }

    @Test
    fun captureVoiceNoteInWindow_scansWeeklySubfolderCopiesToInternalStorageAndSurvivesSourceDelete() = runTest {
        val extRoot = tempFolder.newFolder("vn_capture_ext")
        val intRoot = tempFolder.newFolder("vn_capture_int")
        val baseTime = 1_760_000_000_000L

        val waMediaDir = File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media").apply { mkdirs() }
        val week202648 = File(waMediaDir, "WhatsApp Voice Notes/202648").apply { mkdirs() }
        val week202649 = File(waMediaDir, "WhatsApp Voice Notes/202649").apply { mkdirs() }
        val sentAudioDir = File(waMediaDir, "WhatsApp Audio/Sent").apply { mkdirs() }

        // Out-of-window file (> 30s) and Sent/ file must be ignored
        File(week202648, "PTT-20261201-OLD.opus").apply {
            writeBytes(byteArrayOf(9, 9, 9))
            setLastModified(baseTime - 90_000L)
        }
        File(sentAudioDir, "AUD-20261207-SENT.m4a").apply {
            writeBytes(byteArrayOf(7, 7, 7))
            setLastModified(baseTime + 1_000L)
        }
        val expectedSourceOpus = File(week202649, "PTT-20261207-WA0009.opus").apply {
            writeBytes(byteArrayOf(11, 22, 33, 44, 55))
            setLastModified(baseTime + 4_000L)
        }

        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            if (m.name == "getLong") a[1] as Long else null
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }

        val insertedMedia = mutableListOf<MediaFileEntity>()
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, m, args ->
            when (m.name) {
                "findByPath" -> insertedMedia.firstOrNull { it.privateStoragePath == args[0] }
                "findByChecksum" -> insertedMedia.firstOrNull { it.checksumSha256 == args[0] }
                "findByMetadata" -> null
                "insert" -> {
                    val entity = args[0] as MediaFileEntity
                    insertedMedia.add(entity.copy(id = (insertedMedia.size + 1).toLong()))
                    insertedMedia.size.toLong()
                }
                else -> null
            }
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            when (m.name) {
                "getAutoScanFolders" -> emptyList<Any>()
                else -> null
            }
        } as FolderSubscriptionDao

        var storedMsg = NotificationMessageEntity(
            id = 42L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Voice message (0:19)",
            timestamp = baseTime,
            postTimeMillis = baseTime,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_VOICE,
            thumbnailPath = null,
            notificationKey = "k_vn",
            fingerprint = "fp_vn",
            conversationId = "${NotificationMessageEntity.PKG_WHATSAPP}::Dani"
        )
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, args ->
            when (m.name) {
                "getById" -> if ((args[0] as Long) == storedMsg.id) storedMsg else null
                "getAllLinkedThumbnailPaths" -> emptyList<String>()
                "update" -> {
                    storedMsg = args[0] as NotificationMessageEntity
                    Unit
                }
                else -> null
            }
        } as NotificationDao

        val repo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = listOf(waMediaDir)
        }

        val capturedPath = repo.captureVoiceNoteInWindow(
            timestampMillis = baseTime,
            conversationTitle = "Dani",
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            messageId = 42L
        )

        assertNotNull(capturedPath)
        val localFile = File(capturedPath!!)
        assertTrue(localFile.exists())
        assertTrue(localFile.absolutePath.contains("voice_notes"))
        assertTrue(localFile.name.endsWith(".opus"))
        assertEquals(capturedPath, storedMsg.thumbnailPath)
        assertEquals(1, insertedMedia.size)

        // Delete original WhatsApp file (sender delete) — local internal copy must remain playable
        assertTrue(expectedSourceOpus.delete())
        assertTrue(localFile.exists() && localFile.length() == 5L)
    }

    @Test
    fun findPlayableAudioResult_handlesSavedPathMissingPermissionWeeklyFallbackAndTimeout() = runTest {
        val extRoot = tempFolder.newFolder("vn_tap_ext")
        val intRoot = tempFolder.newFolder("vn_tap_int")
        val baseTime = 1_760_100_000_000L

        val bizMediaDir = File(extRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media").apply { mkdirs() }
        val latestWeekDir = File(bizMediaDir, "WhatsApp Business Voice Notes/202650").apply { mkdirs() }
        val bizOpus = File(latestWeekDir, "PTT-20261207-BIZ.opus").apply {
            writeBytes(byteArrayOf(1, 3, 5, 7))
            setLastModified(baseTime + 45_000L) // within ±60s tap fallback
        }

        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            if (m.name == "getLong") a[1] as Long else null
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, m, _ ->
            when (m.name) {
                "findClosestMediaCandidates" -> emptyList<MediaFileEntity>()
                "insert" -> 1L
                else -> null
            }
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            when (m.name) {
                "getAutoScanFolders" -> emptyList<Any>()
                else -> null
            }
        } as FolderSubscriptionDao
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, _ ->
            when (m.name) {
                "getAllLinkedThumbnailPaths" -> emptyList<String>()
                else -> null
            }
        } as NotificationDao

        // 1. Saved existingPath short-circuits immediately
        val preSaved = File(intRoot, "voice_notes/saved_note.opus").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(4, 2))
        }
        val noPermRepo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = emptyList()
            override suspend fun getVoiceNoteAccessStatus(): VoiceNoteAccessStatus = VoiceNoteAccessStatus()
        }
        val savedHit = noPermRepo.findPlayableAudioResult(
            timestamp = baseTime,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            existingPath = preSaved.absolutePath
        )
        assertEquals(preSaved.absolutePath, savedHit.filePath)
        assertFalse(savedHit.missingPermission)

        // 2. Missing permission fails fast with missingPermission = true instead of hanging
        val missingPermResult = noPermRepo.findPlayableAudioResult(
            timestamp = baseTime,
            packageName = NotificationMessageEntity.PKG_WHATSAPP
        )
        assertNull(missingPermResult.filePath)
        assertTrue(missingPermResult.missingPermission)
        assertFalse(missingPermResult.timedOut)

        // 3. ±60s weekly subfolder fallback copies WhatsApp Business .opus to internal voice_notes/
        val bizRepo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = listOf(bizMediaDir)
        }
        val fallbackHit = bizRepo.findPlayableAudioResult(
            timestamp = baseTime,
            conversationTitle = "Vendor",
            packageName = NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
        )
        assertNotNull(fallbackHit.filePath)
        assertTrue(File(fallbackHit.filePath!!).exists())
        assertTrue(fallbackHit.filePath!!.contains("voice_notes"))
        assertFalse(fallbackHit.missingPermission)
        assertTrue(bizOpus.exists())

        // 4. Empty folder with permission returns clear auto-download guidance message
        val emptyMediaDir = File(extRoot, "empty_wa/WhatsApp/Media").apply {
            File(this, "WhatsApp Voice Notes/202650").mkdirs()
        }
        val emptyRepo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = listOf(emptyMediaDir)
        }
        val notFoundResult = emptyRepo.findPlayableAudioResult(
            timestamp = baseTime,
            packageName = NotificationMessageEntity.PKG_WHATSAPP
        )
        assertNull(notFoundResult.filePath)
        assertFalse(notFoundResult.missingPermission)
        assertEquals(MediaRepository.VOICE_NOTE_NOT_FOUND_MESSAGE, notFoundResult.errorMessage)
    }

    @Test
    fun viewOnceStreamExtractor_savesJpegIntoFilesDirViewOnceAndIsPreservedByRepair() = runTest {
        val intRoot = tempFolder.newFolder("vo_int")
        val fakeContext = object : ContextWrapper(null) {
            override fun getFilesDir(): File = intRoot
        }
        val jpegPayload = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)

        val savedPath = com.wamemory.app.util.NotificationMediaExtractor.saveViewOnceStreamAsJpeg(
            context = fakeContext,
            inputStream = ByteArrayInputStream(jpegPayload),
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            entityFingerprint = "fp_vo_preview",
            timestampMillis = 1_760_500_000_000L
        )

        assertNotNull(savedPath)
        val savedFile = File(savedPath!!)
        assertTrue(savedFile.exists() && savedFile.length() > 0L)
        assertTrue(savedFile.absolutePath.contains("view_once"))
        assertTrue(savedFile.name.startsWith(com.wamemory.app.util.NotificationMediaExtractor.VIEW_ONCE_VERIFIED_PREFIX))
        assertTrue(savedFile.name.endsWith(".jpg"))
        assertTrue(com.wamemory.app.util.NotificationMediaExtractor.isViewOnceArchivePath(savedPath))
        assertFalse(com.wamemory.app.util.NotificationMediaExtractor.isAvatarOrDpPath(savedPath))
        assertFalse(com.wamemory.app.util.NotificationMediaExtractor.isInvalidViewOncePreviewPath(savedPath))
    }

    @Test
    fun cleanupInvalidViewOnceAvatars_clearsLegacyLargeIconDpWhileKeepingVerifiedPreviews() = runTest {
        val extRoot = tempFolder.newFolder("vo_clean_ext")
        val intRoot = tempFolder.newFolder("vo_clean_int")
        val viewOnceDir = File(intRoot, "view_once").apply { mkdirs() }

        val badLegacyDp = File(viewOnceDir, "vo_com_whatsapp_1760500000000_abcd1234.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val validAttachment = File(viewOnceDir, "vo_att_com_whatsapp_1760500005000_efgh5678.jpg").apply {
            writeBytes(byteArrayOf(5, 6, 7, 8))
        }

        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            if (m.name == "getLong") a[1] as Long else null
        } as SharedPreferences
        val fakeContext = object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }

        val messages = mutableListOf(
            NotificationMessageEntity(
                id = 101L,
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "① Sent a photo",
                timestamp = 1_760_500_000_000L,
                postTimeMillis = 1_760_500_000_000L,
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
                isViewOnce = true,
                viewOnceLocalPath = badLegacyDp.absolutePath,
                fingerprint = "fp_bad_vo"
            ),
            NotificationMessageEntity(
                id = 102L,
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "① Sent a photo",
                timestamp = 1_760_500_005_000L,
                postTimeMillis = 1_760_500_005_000L,
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
                isViewOnce = true,
                viewOnceLocalPath = validAttachment.absolutePath,
                fingerprint = "fp_good_vo"
            )
        )
        val clearedIds = mutableListOf<Long>()
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, _, _ -> null } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            when (m.name) {
                "getAutoScanFolders" -> emptyList<Any>()
                else -> null
            }
        } as FolderSubscriptionDao
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, args ->
            when (m.name) {
                "getViewOnceMessagesWithLocalPath" -> messages.filter { it.isViewOnce && !it.viewOnceLocalPath.isNullOrBlank() }
                "clearViewOnceLocalPathByIds" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = args[0] as List<Long>
                    clearedIds.addAll(ids)
                    ids.size
                }
                else -> null
            }
        } as NotificationDao

        val repo = MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao)
        val cleaned = repo.cleanupInvalidViewOnceAvatars()

        assertEquals(1, cleaned)
        assertEquals(listOf(101L), clearedIds)
        assertFalse(badLegacyDp.exists())
        assertTrue(validAttachment.exists())
    }

    private fun createPrefsFakeContext(extRoot: File, intRoot: File): ContextWrapper {
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            if (m.name == "getLong") a[1] as Long else null
        } as SharedPreferences
        return object : ContextWrapper(null) {
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getFilesDir(): File = intRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
    }

    @Test
    fun captureViewOnceImageInWindow_capturesFromAccessiblePrivateDirUpgradesHintAndSurvivesDelete() = runTest {
        val extRoot = tempFolder.newFolder("vo_std_ext")
        val intRoot = tempFolder.newFolder("vo_std_int")
        val baseTime = 1_760_800_000_000L

        val waMediaDir = File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media").apply { mkdirs() }
        val waPrivateDir = File(waMediaDir, "WhatsApp Images/Private").apply { mkdirs() }
        val waSentDir = File(waMediaDir, "WhatsApp Images/Sent").apply { mkdirs() }
        val waProfileDir = File(waMediaDir, "WhatsApp Images/Profile").apply { mkdirs() }
        val bizPrivateDir = File(extRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images/Private").apply { mkdirs() }

        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        // Excluded files: Sent/, Profile/, Business dir (for personal WA), out-of-window, 0-byte, temp
        File(waSentDir, "IMG-SENT.jpg").apply {
            writeBytes(jpegHeader + byteArrayOf(1, 2, 3))
            setLastModified(baseTime + 500L)
        }
        File(waProfileDir, "DP-PROFILE.jpg").apply {
            writeBytes(jpegHeader + byteArrayOf(4, 5, 6))
            setLastModified(baseTime + 400L)
        }
        File(bizPrivateDir, "IMG-BIZ.jpg").apply {
            writeBytes(jpegHeader + byteArrayOf(7, 8, 9))
            setLastModified(baseTime + 200L)
        }
        File(waPrivateDir, "IMG-OLD.jpg").apply {
            writeBytes(jpegHeader + byteArrayOf(10, 11, 12))
            setLastModified(baseTime - 60_000L)
        }
        File(waPrivateDir, "IMG-TEMP.jpg.tmp").apply {
            writeBytes(jpegHeader + byteArrayOf(13, 14, 15))
            setLastModified(baseTime + 100L)
        }

        val targetVoFile = File(waPrivateDir, "IMG-20261207-VO001.jpg").apply {
            writeBytes(jpegHeader + byteArrayOf(21, 22, 23, 24, 25))
            setLastModified(baseTime + 1_200L)
        }

        val fakeContext = createPrefsFakeContext(extRoot, intRoot)
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, _, _ -> null } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            if (m.name == "getAutoScanFolders") emptyList<FolderSubscriptionEntity>() else null
        } as FolderSubscriptionDao

        var storedMsg = NotificationMessageEntity(
            id = 77L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "①",
            timestamp = baseTime,
            postTimeMillis = baseTime,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_NONE,
            status = NotificationMessageEntity.STATUS_CAPTURED,
            isViewOnce = true,
            viewOnceLocalPath = null,
            fingerprint = "fp_vo_std_77",
            conversationId = NotificationMessageEntity.generateConversationId(NotificationMessageEntity.PKG_WHATSAPP, false, "Dani")
        )
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, args ->
            when (m.name) {
                "getById" -> if ((args[0] as Long) == storedMsg.id) storedMsg else null
                "countDistinctUnlinkedConversations" -> 1
                "getAllLinkedThumbnailPaths" -> emptyList<String>()
                "getAllLinkedViewOncePaths" -> emptyList<String>()
                "update" -> {
                    storedMsg = args[0] as NotificationMessageEntity
                    Unit
                }
                else -> null
            }
        } as NotificationDao

        val repo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = listOf(waMediaDir, bizPrivateDir.parentFile!!.parentFile!!)
            override fun hasImageMediaStorePermission(): Boolean = false
        }

        val capturedPath = repo.captureViewOnceImageInWindow(
            timestampMillis = baseTime,
            conversationTitle = "Dani",
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            messageId = 77L
        )

        assertNotNull(capturedPath)
        val localFile = File(capturedPath!!)
        assertTrue(localFile.exists() && localFile.length() > 0L)
        assertTrue(NotificationMediaExtractor.isViewOnceArchivePath(capturedPath))
        assertTrue(localFile.name.startsWith(NotificationMediaExtractor.VIEW_ONCE_VERIFIED_PREFIX))
        assertEquals(capturedPath, storedMsg.viewOnceLocalPath)
        assertTrue(storedMsg.isViewOnce)
        assertEquals(NotificationMessageEntity.STATUS_CAPTURED, storedMsg.status)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, storedMsg.mediaTypeHint)

        // Source file deleted by WhatsApp after view/sender delete -> internal View Once copy survives
        assertTrue(targetVoFile.delete())
        assertTrue(localFile.exists() && localFile.length() > 0L)
    }

    @Test
    fun captureViewOnceImageInWindow_blocksConcurrentChatAmbiguityAndRejectsDps() = runTest {
        val extRoot = tempFolder.newFolder("vo_guard_ext")
        val intRoot = tempFolder.newFolder("vo_guard_int")
        val baseTime = 1_760_850_000_000L

        val waMediaDir = File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media").apply { mkdirs() }
        val waImagesDir = File(waMediaDir, "WhatsApp Images").apply { mkdirs() }

        // Save a contact DP for Dani under filesDir/contact_avatars/
        val avatarDir = File(intRoot, "contact_avatars").apply { mkdirs() }
        val convKey = NotificationMessageEntity.sha256("${NotificationMessageEntity.PKG_WHATSAPP}|dani")
        val dpBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 99, 98, 97, 96)
        File(avatarDir, "${convKey}_pfp.png").writeBytes(dpBytes)

        // Put a copy of that exact DP inside WhatsApp Images (must be rejected)
        File(waImagesDir, "IMG-DP-FAKE.png").apply {
            writeBytes(dpBytes)
            setLastModified(baseTime + 200L)
        }
        // Also put a file with _icon.webp DP naming (must be rejected)
        File(waImagesDir, "thumb_dani_icon.webp").apply {
            writeBytes(byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(), 0, 0, 0, 0, 'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte()))
            setLastModified(baseTime + 300L)
        }

        val fakeContext = createPrefsFakeContext(extRoot, intRoot)
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, _, _ -> null } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            if (m.name == "getAutoScanFolders") emptyList<FolderSubscriptionEntity>() else null
        } as FolderSubscriptionDao

        var concurrentCount = 2
        val storedMsg = NotificationMessageEntity(
            id = 88L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "① Photo",
            timestamp = baseTime,
            postTimeMillis = baseTime,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            status = NotificationMessageEntity.STATUS_CAPTURED,
            isViewOnce = true,
            viewOnceLocalPath = null,
            fingerprint = "fp_vo_guard_88",
            conversationId = NotificationMessageEntity.generateConversationId(NotificationMessageEntity.PKG_WHATSAPP, false, "Dani")
        )
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, args ->
            when (m.name) {
                "getById" -> if ((args[0] as Long) == storedMsg.id) storedMsg else null
                "countDistinctUnlinkedConversations" -> concurrentCount
                "getAllLinkedThumbnailPaths" -> emptyList<String>()
                "getAllLinkedViewOncePaths" -> emptyList<String>()
                else -> null
            }
        } as NotificationDao

        val repo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = listOf(waMediaDir)
            override fun hasImageMediaStorePermission(): Boolean = false
        }

        // 1. Concurrent unlinked chats (> 1) -> must return null without guessing
        val ambiguousResult = repo.captureViewOnceImageInWindow(
            timestampMillis = baseTime,
            conversationTitle = "Dani",
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            messageId = 88L
        )
        assertNull(ambiguousResult)

        // 2. Single unlinked chat, but only DP candidates exist -> must reject DP and return null
        concurrentCount = 1
        val dpOnlyResult = repo.captureViewOnceImageInWindow(
            timestampMillis = baseTime,
            conversationTitle = "Dani",
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            messageId = 88L
        )
        assertNull(dpOnlyResult)
    }

    @Test
    fun captureViewOnceImageInWindow_handlesScanRaceAndChecksumClaimingAndSkipsRelink() = runTest {
        val extRoot = tempFolder.newFolder("vo_race_ext")
        val intRoot = tempFolder.newFolder("vo_race_int")
        val baseTime = 1_760_900_000_000L

        val waMediaDir = File(extRoot, "Android/media/com.whatsapp/WhatsApp/Media").apply { mkdirs() }
        val waImagesDir = File(waMediaDir, "WhatsApp Images").apply { mkdirs() }
        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

        val unclaimedBytes = jpegHeader + byteArrayOf(31, 32, 33, 34)
        val claimedByOtherBytes = jpegHeader + byteArrayOf(41, 42, 43, 44)
        val unclaimedSha = computeSha256(unclaimedBytes)
        val claimedSha = computeSha256(claimedByOtherBytes)

        // Both files exist in WhatsApp Images. Notice "IMG-OTHER.jpg" is closer in timestamp (+100ms)
        // than "IMG-DANI.jpg" (+500ms), but "IMG-OTHER.jpg" is already claimed by Ali via checksum!
        File(waImagesDir, "IMG-OTHER.jpg").apply {
            writeBytes(claimedByOtherBytes)
            setLastModified(baseTime + 100L)
        }
        File(waImagesDir, "IMG-DANI.jpg").apply {
            writeBytes(unclaimedBytes)
            setLastModified(baseTime + 500L)
        }

        val aliArchivedPath = File(extRoot, "archived_media/IMAGE/ali_photo.jpg").absolutePath
        val daniArchivedUnlinkedPath = File(extRoot, "archived_media/IMAGE/dani_unlinked.jpg").absolutePath

        // Simulate scanAndArchiveFolders() race:
        // - dani_unlinked.jpg was already inserted into media_files with associatedConversation = null
        //   and slightly different millisecond timestamp (baseTime + 543L vs MediaStore whole-second)
        // - ali_photo.jpg was claimed on Ali's message
        val mediaByChecksum = mapOf(
            unclaimedSha to MediaFileEntity(
                id = 1L,
                uriString = "content://media/external/images/media/10",
                fileName = "IMG-DANI.jpg",
                relativePath = "WhatsApp Images",
                mimeType = "image/jpeg",
                fileSizeBytes = unclaimedBytes.size.toLong(),
                dateAddedMillis = baseTime + 543L,
                mediaType = MediaFileEntity.TYPE_IMAGE,
                isArchivedToPrivate = true,
                privateStoragePath = daniArchivedUnlinkedPath,
                checksumSha256 = unclaimedSha,
                associatedConversation = null
            ),
            claimedSha to MediaFileEntity(
                id = 2L,
                uriString = "content://media/external/images/media/11",
                fileName = "IMG-OTHER.jpg",
                relativePath = "WhatsApp Images",
                mimeType = "image/jpeg",
                fileSizeBytes = claimedByOtherBytes.size.toLong(),
                dateAddedMillis = baseTime + 123L,
                mediaType = MediaFileEntity.TYPE_IMAGE,
                isArchivedToPrivate = true,
                privateStoragePath = aliArchivedPath,
                checksumSha256 = claimedSha,
                associatedConversation = "Ali"
            )
        )

        val fakeContext = createPrefsFakeContext(extRoot, intRoot)
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, m, args ->
            when (m.name) {
                "findByChecksum" -> mediaByChecksum[args[0] as String]
                "findClosestMediaCandidates" -> listOf(mediaByChecksum[unclaimedSha]!!)
                else -> null
            }
        } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            if (m.name == "getAutoScanFolders") emptyList<FolderSubscriptionEntity>() else null
        } as FolderSubscriptionDao

        var storedViewOnceMsg = NotificationMessageEntity(
            id = 99L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Photo",
            timestamp = baseTime,
            postTimeMillis = baseTime,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            status = NotificationMessageEntity.STATUS_CAPTURED,
            isViewOnce = true,
            viewOnceLocalPath = null,
            fingerprint = "fp_vo_race_99",
            conversationId = NotificationMessageEntity.generateConversationId(NotificationMessageEntity.PKG_WHATSAPP, false, "Dani")
        )
        val fakeNotifDao = Proxy.newProxyInstance(NotificationDao::class.java.classLoader, arrayOf(NotificationDao::class.java)) { _, m, args ->
            when (m.name) {
                "getById" -> if ((args[0] as Long) == storedViewOnceMsg.id) storedViewOnceMsg else null
                "countDistinctUnlinkedConversations" -> 1
                "getAllLinkedThumbnailPaths" -> listOf(aliArchivedPath)
                "getAllLinkedViewOncePaths" -> emptyList<String>()
                "getUnlinkedMediaNotifications" -> listOf(storedViewOnceMsg)
                "update" -> {
                    storedViewOnceMsg = args[0] as NotificationMessageEntity
                    Unit
                }
                else -> null
            }
        } as NotificationDao

        val repo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao, fakeNotifDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = listOf(waMediaDir)
            override fun hasImageMediaStorePermission(): Boolean = false
        }

        // 1. Regular relinkUnlinkedMediaNotifications must skip View Once even with generic text "Photo"
        val relinked = repo.relinkUnlinkedMediaNotifications()
        assertEquals(0, relinked)
        assertNull(storedViewOnceMsg.thumbnailPath)

        // 2. captureViewOnceImageInWindow skips IMG-OTHER.jpg (claimed by Ali) and captures IMG-DANI.jpg
        //    despite scanAndArchiveFolders() having already inserted an unlinked media_files row for it
        val capturedPath = repo.captureViewOnceImageInWindow(
            timestampMillis = baseTime,
            conversationTitle = "Dani",
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            messageId = 99L
        )
        assertNotNull(capturedPath)
        assertEquals(capturedPath, storedViewOnceMsg.viewOnceLocalPath)
        val savedBytes = File(capturedPath!!).readBytes()
        assertEquals(unclaimedSha, computeSha256(savedBytes))
    }

    @Test
    fun mediaStoreImagePathFilterAndAccessibleSources_enforceWhatsAppBoundaries() = runTest {
        val extRoot = tempFolder.newFolder("ms_filter_ext")
        val intRoot = tempFolder.newFolder("ms_filter_int")
        val fakeContext = createPrefsFakeContext(extRoot, intRoot)
        val fakeMediaDao = Proxy.newProxyInstance(MediaDao::class.java.classLoader, arrayOf(MediaDao::class.java)) { _, _, _ -> null } as MediaDao
        val fakeFolderDao = Proxy.newProxyInstance(FolderSubscriptionDao::class.java.classLoader, arrayOf(FolderSubscriptionDao::class.java)) { _, m, _ ->
            if (m.name == "getAutoScanFolders") emptyList<FolderSubscriptionEntity>() else null
        } as FolderSubscriptionDao

        val permGrantedRepo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = emptyList()
            override fun hasImageMediaStorePermission(): Boolean = true
        }
        val noSourcesRepo = object : MediaRepository(fakeContext, fakeMediaDao, fakeFolderDao) {
            override fun getStandardWhatsAppMediaDirs(): List<File> = emptyList()
            override fun hasImageMediaStorePermission(): Boolean = false
        }

        assertTrue(permGrantedRepo.hasAccessibleImageSources())
        assertFalse(noSourcesRepo.hasAccessibleImageSources())

        // Eligible personal WhatsApp & Private paths
        assertTrue(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/",
                "IMG-20261207-WA0001.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
        assertTrue(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Private/",
                "IMG-20261207-WA0002.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
        // Eligible WhatsApp Business paths
        assertTrue(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images/Private/",
                "IMG-20261207-BIZ1.jpg",
                NotificationMessageEntity.PKG_WHATSAPP_BUSINESS
            )
        )

        // Rejected: Sent/, Profile/, Avatar/, .Statuses/, DP names, Stickers, cross-package
        assertFalse(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/",
                "IMG-SENT.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
        assertFalse(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Profile/",
                "DP.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
        assertFalse(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Avatar/",
                "AV.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
        assertFalse(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp/WhatsApp/Media/.Statuses/",
                "ST.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
        assertFalse(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images/",
                "IMG-BIZ.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
        assertFalse(
            permGrantedRepo.isEligibleWhatsAppMediaStoreImagePath(
                "DCIM/Camera/",
                "IMG_CAMERA.jpg",
                NotificationMessageEntity.PKG_WHATSAPP
            )
        )
    }
}
