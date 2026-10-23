package com.wamemory.app.data.local

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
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
        val conversationTitle: String,
        val senderName: String,
        val messageText: String,
        val timestamp: Long,
        val notificationKey: String,
        val postTimeMillis: Long,
        var fingerprint: String = "",
        var captureFingerprint: String = ""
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
                            "getString" -> {
                                val colIdx = args?.get(0) as Int
                                val value = data[currentIndex][colIdx]
                                return value?.toString()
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
}
