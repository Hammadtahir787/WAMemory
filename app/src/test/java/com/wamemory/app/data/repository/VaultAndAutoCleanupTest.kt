package com.wamemory.app.data.repository

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.wamemory.app.data.local.dao.FolderSubscriptionDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.MediaFileEntity
import kotlinx.coroutines.flow.flowOf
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

class VaultAndAutoCleanupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakePrefs(): SharedPreferences {
        val store = HashMap<String, Any?>()
        val editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "putLong", "putInt", "putBoolean", "putString" -> {
                    store[args[0] as String] = args[1]
                    proxy
                }
                "apply", "commit" -> if (method.name == "commit") true else null
                "clear" -> {
                    store.clear()
                    proxy
                }
                else -> proxy
            }
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getLong" -> (store[args[0] as String] as? Long) ?: (args[1] as Long)
                "getInt" -> (store[args[0] as String] as? Int) ?: (args[1] as Int)
                "getBoolean" -> (store[args[0] as String] as? Boolean) ?: (args[1] as Boolean)
                "getString" -> (store[args[0] as String] as? String) ?: (args[1] as? String)
                "edit" -> editor
                else -> null
            }
        } as SharedPreferences
    }

    @Test
    fun vaultManager_protectMediaMovesFileToFilesDirVaultAndUnprotectRestoresEligibility() = runTest {
        val intRoot = tempFolder.newFolder("internal")
        val extRoot = tempFolder.newFolder("external")
        val prefs = fakePrefs()
        val fakeContext = object : ContextWrapper(null) {
            override fun getFilesDir(): File = intRoot
            override fun getExternalFilesDir(type: String?): File = extRoot
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }

        val regularDir = File(extRoot, "archived_media/IMAGE").apply { mkdirs() }
        val originalArchived = File(regularDir, "contract.jpg").apply {
            writeBytes(byteArrayOf(10, 20, 30, 40))
        }

        val mediaStore = mutableListOf(
            MediaFileEntity(
                id = 7L,
                uriString = "content://media/7",
                fileName = "contract.jpg",
                relativePath = "WhatsApp Images",
                mimeType = "image/jpeg",
                fileSizeBytes = 4L,
                dateAddedMillis = 1_000_000L,
                mediaType = MediaFileEntity.TYPE_IMAGE,
                isArchivedToPrivate = true,
                privateStoragePath = originalArchived.absolutePath,
                checksumSha256 = "sha_7"
            )
        )

        val mediaDao = Proxy.newProxyInstance(
            MediaDao::class.java.classLoader,
            arrayOf(MediaDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getById" -> mediaStore.firstOrNull { it.id == args[0] as Long }
                "updateProtectionWithPath" -> {
                    val id = args[0] as Long
                    val prot = args[1] as Boolean
                    val ts = args[2] as Long?
                    val path = args[3] as String?
                    val arch = args[4] as Boolean
                    val idx = mediaStore.indexOfFirst { it.id == id }
                    if (idx >= 0) {
                        mediaStore[idx] = mediaStore[idx].copy(
                            isProtected = prot,
                            protectedAt = ts,
                            privateStoragePath = path,
                            isArchivedToPrivate = arch
                        )
                        1
                    } else 0
                }
                "toggleProtection" -> {
                    val id = args[0] as Long
                    val prot = args[1] as Boolean
                    val ts = args[2] as Long?
                    val idx = mediaStore.indexOfFirst { it.id == id }
                    if (idx >= 0) {
                        mediaStore[idx] = mediaStore[idx].copy(isProtected = prot, protectedAt = ts)
                        1
                    } else 0
                }
                "getAllMediaList" -> mediaStore.toList()
                "deleteUnprotectedMedia" -> {
                    val count = mediaStore.count { !it.isProtected }
                    mediaStore.removeAll { !it.isProtected }
                    count
                }
                else -> null
            }
        } as MediaDao

        val notifDao = Proxy.newProxyInstance(
            NotificationDao::class.java.classLoader,
            arrayOf(NotificationDao::class.java)
        ) { _, method, _ ->
            if (method.name == "clearAllMediaThumbnailLinks") 0 else null
        } as NotificationDao

        val folderDao = Proxy.newProxyInstance(
            FolderSubscriptionDao::class.java.classLoader,
            arrayOf(FolderSubscriptionDao::class.java)
        ) { _, method, _ ->
            if (method.name == "getAllFolders") flowOf(emptyList<Any>()) else null
        } as FolderSubscriptionDao

        val vaultManager = VaultManager(fakeContext, notifDao, mediaDao)

        // 1. Protect media -> moves into filesDir/vault/
        val protectedMedia = vaultManager.protectMedia(7L, nowMillis = 5_000_000L)
        assertNotNull(protectedMedia)
        assertTrue(protectedMedia!!.isProtected)
        assertEquals(5_000_000L, protectedMedia.protectedAt)
        val vaultedFile = File(protectedMedia.privateStoragePath!!)
        assertTrue("Vaulted file must exist inside filesDir/vault/", vaultedFile.exists())
        assertTrue(vaultManager.isInsideVault(vaultedFile))
        assertFalse("Old redundant archive copy should be cleaned up", originalArchived.exists())

        // 2. clearAllMedia() MUST skip protected vault files & DB records!
        val repo = MediaRepository(fakeContext, mediaDao, folderDao, notifDao)
        repo.clearAllMedia()
        assertTrue("Protected vault file must survive clearAllMedia()", vaultedFile.exists())
        assertEquals(1, mediaStore.size)

        // 3. Unprotect media -> moves back out of vault/ & clears protectedAt so cleanup can purge it
        val unprotectedMedia = vaultManager.unprotectMedia(7L)
        assertNotNull(unprotectedMedia)
        assertFalse(unprotectedMedia!!.isProtected)
        assertNull(unprotectedMedia.protectedAt)
        assertFalse("Vault file should be removed when unprotected", vaultedFile.exists())
        assertFalse(vaultManager.isInsideVaultPath(unprotectedMedia.privateStoragePath))
        assertTrue("File restored to regular archive remains readable", File(unprotectedMedia.privateStoragePath!!).exists())

        // 4. Now unprotected -> cleanup purges it!
        val purged = repo.clearAllMedia()
        assertEquals(1, purged)
        assertTrue(mediaStore.isEmpty())
    }
}
