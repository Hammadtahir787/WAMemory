package com.wamemory.app.data.security

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets

class KeystoreAndBackupTest {

    @Test
    fun encryptAndDecryptWithPassword_roundtripSuccess() {
        val testData = "Confidential WhatsApp Notification Archived Locally".toByteArray(StandardCharsets.UTF_8)
        val password = "SuperSecretPassphrase123!"

        val encrypted = KeystoreHelper.encryptWithPassword(testData, password)
        assertTrue(encrypted.size > testData.size)
        // Salt (16) + IV (12) + Ciphertext + GCM Tag (16) = at least 44 bytes larger
        assertTrue(encrypted.size >= testData.size + 44)

        val decrypted = KeystoreHelper.decryptWithPassword(encrypted, password)
        assertArrayEquals(testData, decrypted)
        assertEquals("Confidential WhatsApp Notification Archived Locally", String(decrypted, StandardCharsets.UTF_8))
    }

    @Test
    fun decryptWithWrongPassword_fails() {
        val testData = "Important Message".toByteArray(StandardCharsets.UTF_8)
        val correctPassword = "CorrectPassword123"
        val wrongPassword = "WrongPassword456"

        val encrypted = KeystoreHelper.encryptWithPassword(testData, correctPassword)

        try {
            KeystoreHelper.decryptWithPassword(encrypted, wrongPassword)
            fail("Decryption with wrong password must throw an Exception")
        } catch (e: Exception) {
            // Expected AEADBadTagException or similar
            assertTrue(true)
        }
    }

    @Test
    fun backupJsonFormat_serializesAndParsesExpectedStructure() {
        val root = JSONObject().apply {
            put("version", 1)
            put("timestamp", 1700000000000L)
            val messages = JSONArray().apply {
                put(JSONObject().apply {
                    put("packageName", "com.whatsapp")
                    put("conversationTitle", "Test Chat")
                    put("senderName", "Tester")
                    put("messageText", "Hello world")
                    put("timestamp", 1700000000000L)
                    put("postTimeMillis", 1700000000000L)
                    put("isGroup", false)
                    put("status", "CAPTURED")
                    put("isEdited", false)
                })
            }
            put("messages", messages)
            put("media", JSONArray())
        }

        val jsonString = root.toString()
        val parsed = JSONObject(jsonString)
        assertEquals(1, parsed.getInt("version"))
        assertEquals(1700000000000L, parsed.getLong("timestamp"))
        val parsedMessages = parsed.getJSONArray("messages")
        assertEquals(1, parsedMessages.length())
        val msg = parsedMessages.getJSONObject(0)
        assertEquals("com.whatsapp", msg.getString("packageName"))
        assertEquals("Hello world", msg.getString("messageText"))
    }
}
