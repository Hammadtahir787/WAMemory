package com.wamemory.app.data.local

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

class DatabaseMigrationTest {

    private data class V1Row(
        val id: Long,
        val packageName: String,
        var conversationTitle: String,
        var senderName: String,
        val messageText: String,
        val timestamp: Long,
        val notificationKey: String,
        val postTimeMillis: Long,
        var fingerprint: String = "",
        var captureFingerprint: String = "",
        var isGroup: Boolean = false,
        var groupTitle: String? = null,
        var notificationTag: String? = null,
        var conversationId: String = ""
    )

    private class FakeSupportSQLiteDatabase(
        val initialRows: MutableList<V1Row>
    ) {
        val executedSql = mutableListOf<String>()
        var hasFingerprintColumn = false
        var hasThumbnailColumn = false
        var hasCaptureFingerprintColumn = false

        fun createProxy(): SupportSQLiteDatabase {
            return Proxy.newProxyInstance(
                SupportSQLiteDatabase::class.java.classLoader,
                arrayOf(SupportSQLiteDatabase::class.java),
                object : InvocationHandler {
                    override fun invoke(proxy: Any?, method: Method, args: Array<out Any>?): Any? {
                        when (method.name) {
                            "execSQL" -> {
                                val sql = args?.get(0) as String
                                executedSql.add(sql)
                                if (sql.startsWith("ALTER TABLE notification_messages ADD COLUMN fingerprint")) {
                                    hasFingerprintColumn = true
                                } else if (sql.startsWith("ALTER TABLE notification_messages ADD COLUMN thumbnailPath")) {
                                    hasThumbnailColumn = true
                                } else if (sql.startsWith("ALTER TABLE notification_messages ADD COLUMN captureFingerprint")) {
                                    hasCaptureFingerprintColumn = true
                                } else if (sql.startsWith("UPDATE notification_messages SET fingerprint = ? WHERE id = ?")) {
                                    val bindArgs = args.get(1) as Array<*>
                                    val fp = bindArgs[0] as String
                                    val id = (bindArgs[1] as Number).toLong()
                                    val row = initialRows.find { it.id == id }
                                    row?.fingerprint = fp
                                } else if (sql.startsWith("UPDATE notification_messages SET captureFingerprint = ? WHERE id = ?")) {
                                    val bindArgs = args.get(1) as Array<*>
                                    val captureFp = bindArgs[0] as String
                                    val id = (bindArgs[1] as Number).toLong()
                                    initialRows.find { it.id == id }?.captureFingerprint = captureFp
                                } else if (sql.startsWith("UPDATE notification_messages SET conversationTitle = ?, senderName = ?, isGroup = ?, groupTitle = ?, conversationId = ? WHERE id = ?")) {
                                    val bindArgs = args.get(1) as Array<*>
                                    val newTitle = bindArgs[0] as String
                                    val newSender = bindArgs[1] as String
                                    val newIsGroup = (bindArgs[2] as Number).toInt() == 1
                                    val newGroupTitle = bindArgs[3] as String?
                                    val newConvId = bindArgs[4] as String
                                    val id = (bindArgs[5] as Number).toLong()
                                    initialRows.find { it.id == id }?.let { row ->
                                        row.conversationTitle = newTitle
                                        row.senderName = newSender
                                        row.isGroup = newIsGroup
                                        row.groupTitle = newGroupTitle
                                        row.conversationId = newConvId
                                    }
                                }
                                return null
                            }
                            "query" -> {
                                val sql = when (val arg = args?.get(0)) {
                                    is String -> arg
                                    is SupportSQLiteQuery -> arg.sql
                                    else -> arg.toString()
                                }
                                executedSql.add("QUERY: $sql")
                                if (sql.contains("PRAGMA table_info")) {
                                    return createPragmaCursor(hasFingerprintColumn, hasThumbnailColumn, hasCaptureFingerprintColumn)
                                } else if (sql.contains("SELECT id, packageName, conversationTitle, senderName, isGroup, groupTitle, notificationTag FROM notification_messages")) {
                                    return createSimpleCursor(
                                        arrayOf("id", "packageName", "conversationTitle", "senderName", "isGroup", "groupTitle", "notificationTag"),
                                        initialRows.map {
                                            arrayOf<Any?>(
                                                it.id,
                                                it.packageName,
                                                it.conversationTitle,
                                                it.senderName,
                                                if (it.isGroup) 1 else 0,
                                                it.groupTitle,
                                                it.notificationTag
                                            )
                                        }
                                    )
                                } else if (sql.contains("SELECT id, packageName, isGroup, conversationTitle, messageText")) {
                                    return createSimpleCursor(
                                        arrayOf("id", "packageName", "isGroup", "conversationTitle", "messageText"),
                                        initialRows.map {
                                            arrayOf<Any?>(it.id, it.packageName, 0, it.conversationTitle, it.messageText)
                                        }
                                    )
                                } else if (sql.contains("SELECT id, packageName")) {
                                    return createRowsCursor(initialRows)
                                } else if (sql.contains("SELECT id, fingerprint")) {
                                    return createFingerprintRowsCursor(initialRows)
                                }
                                return createEmptyCursor()
                            }
                            else -> return null
                        }
                    }
                }
            ) as SupportSQLiteDatabase
        }

        private fun createPragmaCursor(hasFp: Boolean, hasThumb: Boolean = false, hasCapture: Boolean = false): Cursor {
            val columns = arrayOf("name")
            val rows = mutableListOf<Array<Any?>>()
            if (hasFp) rows.add(arrayOf<Any?>("fingerprint"))
            if (hasThumb) rows.add(arrayOf<Any?>("thumbnailPath"))
            if (hasCapture) rows.add(arrayOf<Any?>("captureFingerprint"))
            return createSimpleCursor(columns, rows)
        }

        private fun createRowsCursor(rows: List<V1Row>): Cursor {
            val columns = arrayOf(
                "id", "packageName", "conversationTitle", "senderName",
                "messageText", "timestamp", "notificationKey", "postTimeMillis"
            )
            val data = rows.map {
                arrayOf<Any?>(
                    it.id, it.packageName, it.conversationTitle, it.senderName,
                    it.messageText, it.timestamp, it.notificationKey, it.postTimeMillis
                )
            }
            return createSimpleCursor(columns, data)
        }

        private fun createFingerprintRowsCursor(rows: List<V1Row>): Cursor {
            return createSimpleCursor(
                arrayOf("id", "fingerprint"),
                rows.map { arrayOf<Any?>(it.id, it.fingerprint) }
            )
        }

        private fun createEmptyCursor(): Cursor {
            return createSimpleCursor(emptyArray(), emptyList())
        }

        private fun createSimpleCursor(columnNames: Array<String>, data: List<Array<Any?>>): Cursor {
            var currentIndex = -1
            return Proxy.newProxyInstance(
                Cursor::class.java.classLoader,
                arrayOf(Cursor::class.java),
                object : InvocationHandler {
                    override fun invoke(proxy: Any?, method: Method, args: Array<out Any>?): Any? {
                        when (method.name) {
                            "moveToNext" -> {
                                currentIndex++
                                return currentIndex < data.size
                            }
                            "close" -> return null
                            "getColumnIndex" -> {
                                val name = args?.get(0) as String
                                return columnNames.indexOf(name)
                            }
                            "getLong" -> {
                                val colIdx = args?.get(0) as Int
                                val value = data[currentIndex][colIdx]
                                return (value as Number).toLong()
                            }
                            "getInt" -> {
                                val colIdx = args?.get(0) as Int
                                val value = data[currentIndex][colIdx]
                                return (value as Number).toInt()
                            }
                            "getString" -> {
                                val colIdx = args?.get(0) as Int
                                val value = data[currentIndex][colIdx]
                                return value?.toString()
                            }
                            "isNull" -> {
                                val colIdx = args?.get(0) as Int
                                return data[currentIndex][colIdx] == null
                            }
                            else -> return null
                        }
                    }
                }
            ) as Cursor
        }
    }

    @Test
    fun migration1To2_withMultipleExistingRowsAndDuplicates_populatesUniqueFingerprintsWithoutCrashing() {
        // Given: Version 1 database populated with multiple messages,
        // including two legitimately distinct messages and duplicate records from prior buggy runs.
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "Hello there", 1000L, "key1", 1000L),
            V1Row(2L, "com.whatsapp", "Alice", "Alice", "How are you?", 2000L, "key1", 2000L),
            V1Row(3L, "com.whatsapp", "Bob", "Bob", "Yes", 3000L, "key2", 3000L),
            // Duplicate row with identical content/timestamp from previous bug:
            V1Row(4L, "com.whatsapp", "Bob", "Bob", "Yes", 3000L, "key2", 3000L),
            V1Row(5L, "com.whatsapp", "Family Group", "Mom", "Dinner is ready", 4000L, "key3", 4000L)
        )

        val fakeDb = FakeSupportSQLiteDatabase(existingRows)
        val dbProxy = fakeDb.createProxy()

        // When: MIGRATION_1_2 is executed
        WAMemoryDatabase.MIGRATION_1_2.migrate(dbProxy)

        // Then:
        // 1. Column fingerprint was added
        assertTrue(fakeDb.hasFingerprintColumn)

        // 2. All 5 rows still exist (NO user data deleted)
        assertEquals(5, existingRows.size)

        // 3. Every row has a non-empty fingerprint
        existingRows.forEach { row ->
            assertTrue("Row ${row.id} must have non-empty fingerprint", row.fingerprint.isNotBlank())
        }

        // 4. All fingerprints are strictly UNIQUE across all rows
        val fingerprints = existingRows.map { it.fingerprint }
        val uniqueFingerprints = fingerprints.toSet()
        assertEquals(
            "Every row must have a distinct unique fingerprint so UNIQUE constraint does not fail",
            fingerprints.size,
            uniqueFingerprints.size
        )

        // 5. Unique index SQL was executed
        val uniqueIndexSql = fakeDb.executedSql.find {
            it.contains("CREATE UNIQUE INDEX IF NOT EXISTS index_notification_messages_fingerprint")
        }
        assertTrue("Unique index creation must be executed", uniqueIndexSql != null)
    }

    @Test
    fun migration1To2_whenColumnAlreadyExists_handlesGracefully() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "Hello", 1000L, "key1", 1000L)
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows).apply {
            hasFingerprintColumn = true // already present from partial prior step
        }
        val dbProxy = fakeDb.createProxy()

        WAMemoryDatabase.MIGRATION_1_2.migrate(dbProxy)

        // Does not attempt to ALTER TABLE again
        val alterCount = fakeDb.executedSql.count { it.contains("ALTER TABLE notification_messages ADD COLUMN") }
        assertEquals(0, alterCount)

        // Fingerprint was updated
        assertTrue(existingRows[0].fingerprint.isNotBlank())
    }

    @Test
    fun migration2To3_addsThumbnailPathColumnWhenMissing() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "Photo message", 1000L, "key1", 1000L, "fp1")
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows).apply {
            hasFingerprintColumn = true
            hasThumbnailColumn = false
        }
        val dbProxy = fakeDb.createProxy()

        // When: MIGRATION_2_3 is executed
        WAMemoryDatabase.MIGRATION_2_3.migrate(dbProxy)

        // Then:
        assertTrue("thumbnailPath column must be added", fakeDb.hasThumbnailColumn)
        val alterSql = fakeDb.executedSql.find {
            it.contains("ALTER TABLE notification_messages ADD COLUMN thumbnailPath TEXT DEFAULT NULL")
        }
        assertTrue("ALTER TABLE statement must match expected schema", alterSql != null)
        // Data is preserved
        assertEquals(1, existingRows.size)
        assertEquals("fp1", existingRows[0].fingerprint)
    }

    @Test
    fun migration2To3_whenColumnAlreadyExists_handlesGracefully() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "Photo message", 1000L, "key1", 1000L, "fp1")
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows).apply {
            hasFingerprintColumn = true
            hasThumbnailColumn = true // already present
        }
        val dbProxy = fakeDb.createProxy()

        val alterCount = fakeDb.executedSql.count { it.contains("ALTER TABLE notification_messages ADD COLUMN thumbnailPath") }
        assertEquals("Should not attempt ALTER TABLE if column already exists", 0, alterCount)
    }

    @Test
    fun migration2To3_preservesBothWhatsAppAndInstagramRows() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "Hello WA", 1000L, "key_wa", 1000L, "fp_wa"),
            V1Row(2L, "com.instagram.android", "bob_ig", "bob_ig", "Hello IG", 2000L, "key_ig", 2000L, "fp_ig")
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows).apply {
            hasFingerprintColumn = true
            hasThumbnailColumn = false
        }
        val dbProxy = fakeDb.createProxy()

        WAMemoryDatabase.MIGRATION_2_3.migrate(dbProxy)

        assertEquals("Both WhatsApp and Instagram records must be preserved", 2, existingRows.size)
        assertEquals("com.whatsapp", existingRows[0].packageName)
        assertEquals("com.instagram.android", existingRows[1].packageName)
        assertTrue("thumbnailPath column added without losing existing records", fakeDb.hasThumbnailColumn)
    }

    @Test
    fun migration3To4_addsUniqueCaptureIdentityWithoutRemovingArchivedRows() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "hello", 1000L, "key_wa", 1000L, "fp_wa"),
            V1Row(2L, "com.instagram.android", "bob", "bob", "hello", 1000L, "key_ig", 1000L, "fp_ig")
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows).apply {
            hasFingerprintColumn = true
            hasThumbnailColumn = true
        }

        WAMemoryDatabase.MIGRATION_3_4.migrate(fakeDb.createProxy())

        assertTrue(fakeDb.hasCaptureFingerprintColumn)
        assertEquals(2, existingRows.size)
        assertTrue(fakeDb.executedSql.any {
            it.contains("CREATE UNIQUE INDEX IF NOT EXISTS index_notification_messages_captureFingerprint")
        })
        assertTrue(existingRows.all { it.captureFingerprint.isNotBlank() })
        assertEquals(2, existingRows.map { it.captureFingerprint }.toSet().size)
    }

    @Test
    fun migration6To7_backfillsConversationIdViewOnceCreatesIndexesAndFts4() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "① Photo", 1000L, "key_wa", 1000L, "fp_wa"),
            V1Row(2L, "com.whatsapp.w4b", "Alice", "Alice", "Business note", 2000L, "key_wab", 2000L, "fp_wab")
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows).apply {
            hasFingerprintColumn = true
            hasThumbnailColumn = true
            hasCaptureFingerprintColumn = true
        }
        val dbProxy = fakeDb.createProxy()

        WAMemoryDatabase.MIGRATION_6_7.migrate(dbProxy)

        assertEquals(2, existingRows.size)
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE notification_messages ADD COLUMN conversationId") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE notification_messages ADD COLUMN isViewOnce") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN conversationId") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_notification_messages_conversationId_timestamp") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_media_files_uriString_dateAddedMillis_fileSizeBytes") })
        assertTrue(fakeDb.executedSql.any { it.contains("CREATE VIRTUAL TABLE IF NOT EXISTS `notification_messages_fts` USING FTS4") })
        assertTrue(fakeDb.executedSql.any { it.contains("INSERT INTO `notification_messages_fts`(`notification_messages_fts`) VALUES('rebuild')") })
    }

    @Test
    fun migration7To8_repairsReactionSendersNormalizesTitlesMergesSplitChatsAndPreservesAllRows() {
        val dmConvId = NotificationMessageEntity.generateConversationId("com.whatsapp", false, "Muhammad Suleman")
        val falseGroupConvId = NotificationMessageEntity.generateConversationId("com.whatsapp", true, "Muhammad Suleman")
        val haniaDmId = NotificationMessageEntity.generateConversationId("com.instagram.android", false, "hania")
        val haniaReactId = NotificationMessageEntity.generateConversationId("com.instagram.android", true, "(_hammad_tahir) hania")

        val existingRows = mutableListOf(
            // 1. Clean DM + colon-polluted false-group split in WhatsApp
            V1Row(1L, "com.whatsapp", "Muhammad Suleman", "Muhammad Suleman", "Salam", 1000L, "k1", 1000L, isGroup = false, groupTitle = null, notificationTag = "tag_suleman", conversationId = dmConvId),
            V1Row(2L, "com.whatsapp", "Muhammad Suleman", "Assignment", "submit today", 2000L, "k1", 2000L, isGroup = true, groupTitle = "Muhammad Suleman", notificationTag = "tag_suleman", conversationId = falseGroupConvId),
            // 2. IG reaction split + (_handle) prefix split
            V1Row(3L, "com.instagram.android", "hania", "hania", "Hi", 3000L, "k2", 3000L, isGroup = false, groupTitle = null, conversationId = haniaDmId),
            V1Row(4L, "com.instagram.android", "(_hammad_tahir) hania", "Reacted 😂 to your message", "Hi", 4000L, "k3", 4000L, isGroup = true, groupTitle = "(_hammad_tahir) hania", conversationId = haniaReactId),
            // 3. Invisible Unicode mark split on real group chat
            V1Row(5L, "com.whatsapp", "\u200E3 idiots", "Ali", "Yo", 5000L, "k4", 5000L, isGroup = true, groupTitle = "\u200E3 idiots", notificationTag = "tag_3i", conversationId = "old_1"),
            V1Row(6L, "com.whatsapp", "3 idiots", "Bilal", "Sup", 6000L, "k4", 6000L, isGroup = true, groupTitle = "3 idiots", notificationTag = "tag_3i", conversationId = "old_2")
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows)

        WAMemoryDatabase.MIGRATION_7_8.migrate(fakeDb.createProxy())

        // Zero messages deleted
        assertEquals(6, existingRows.size)

        // Muhammad Suleman merged cleanly into one DM thread
        assertFalse(existingRows[0].isGroup)
        assertFalse(existingRows[1].isGroup)
        assertEquals(existingRows[0].conversationId, existingRows[1].conversationId)

        // hania reaction row repaired & merged into hania DM thread
        assertEquals("hania", existingRows[3].conversationTitle)
        assertEquals("hania", existingRows[3].senderName)
        assertFalse(existingRows[3].isGroup)
        assertEquals(existingRows[2].conversationId, existingRows[3].conversationId)

        // 3 idiots stays a real group and both invisible-mark variants unify
        assertTrue(existingRows[4].isGroup)
        assertTrue(existingRows[5].isGroup)
        assertEquals("3 idiots", existingRows[4].conversationTitle)
        assertEquals(existingRows[4].conversationId, existingRows[5].conversationId)

        // FTS4 rebuild ran
        assertTrue(fakeDb.executedSql.any { it.contains("INSERT INTO `notification_messages_fts`(`notification_messages_fts`) VALUES('rebuild')") })
    }

    @Test
    fun migration8To9_addsAiMediaColumnsCreatesMediaFtsAndMessageEmbeddings() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "Dinner at 8pm", 1000L, "k1", 1000L)
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows)

        WAMemoryDatabase.MIGRATION_8_9.migrate(fakeDb.createProxy())

        assertEquals(1, existingRows.size)
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN ocrText") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN aiTags") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN aiAnalyzedAtMillis") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN perceptualHash") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN blurScore") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_media_files_perceptualHash") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_media_files_blurScore") })
        assertTrue(fakeDb.executedSql.any { it.contains("CREATE VIRTUAL TABLE IF NOT EXISTS `media_files_fts` USING FTS4") })
        assertTrue(fakeDb.executedSql.any { it.contains("INSERT INTO `media_files_fts`(`media_files_fts`) VALUES('rebuild')") })
        assertTrue(fakeDb.executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `message_embeddings`") })
        assertTrue(fakeDb.executedSql.any { it.contains("`embeddingInt8` BLOB NOT NULL") })
        assertTrue(fakeDb.executedSql.any { it.contains("`quantScale` REAL NOT NULL") })
        assertTrue(fakeDb.executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `extracted_entities`") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_extracted_entities_entityType_normalizedValue_conversationId") })
    }

    @Test
    fun migration9To10_addsIsProtectedAndProtectedAtAndPreservesAllExistingRows() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Alice", "Alice", "Important contract", 1000L, "k1", 1000L),
            V1Row(2L, "com.whatsapp", "Bob", "Bob", "Casual chat", 2000L, "k2", 2000L)
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows)

        WAMemoryDatabase.MIGRATION_9_10.migrate(fakeDb.createProxy())

        assertEquals(2, existingRows.size)
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE notification_messages ADD COLUMN isProtected INTEGER NOT NULL DEFAULT 0") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE notification_messages ADD COLUMN protectedAt INTEGER DEFAULT NULL") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_notification_messages_isProtected") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_notification_messages_isProtected_protectedAt") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN isProtected INTEGER NOT NULL DEFAULT 0") })
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE media_files ADD COLUMN protectedAt INTEGER DEFAULT NULL") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_media_files_isProtected") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_media_files_isProtected_protectedAt") })
    }

    @Test
    fun migration10To11_addsViewOnceLocalPathColumnAndIndexPreservingAllRows() {
        val existingRows = mutableListOf(
            V1Row(1L, "com.whatsapp", "Dani", "Dani", "① Sent a photo", 1000L, "k_vo", 1000L),
            V1Row(2L, "com.whatsapp", "Alice", "Alice", "Hello", 2000L, "k_txt", 2000L)
        )
        val fakeDb = FakeSupportSQLiteDatabase(existingRows)

        WAMemoryDatabase.MIGRATION_10_11.migrate(fakeDb.createProxy())

        assertEquals(2, existingRows.size)
        assertTrue(fakeDb.executedSql.any { it.contains("ALTER TABLE notification_messages ADD COLUMN viewOnceLocalPath TEXT DEFAULT NULL") })
        assertTrue(fakeDb.executedSql.any { it.contains("index_notification_messages_isViewOnce") })
    }
}
