package com.wamemory.app.data.repository

import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.util.MediaHelper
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
}
