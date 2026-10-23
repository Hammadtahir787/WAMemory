package com.wamemory.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.wamemory.app.data.local.dao.FolderSubscriptionDao
import com.wamemory.app.data.local.dao.BookmarkDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import com.wamemory.app.data.local.entity.BookmarkEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity

@Database(
    entities = [
        NotificationMessageEntity::class,
        MediaFileEntity::class,
        FolderSubscriptionEntity::class,
        BookmarkEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class WAMemoryDatabase : RoomDatabase() {

    abstract fun notificationDao(): NotificationDao
    abstract fun mediaDao(): MediaDao
    abstract fun folderSubscriptionDao(): FolderSubscriptionDao
    abstract fun bookmarkDao(): BookmarkDao

    companion object {
        private const val DATABASE_NAME = "wamemory_db"

        @Volatile
        private var INSTANCE: WAMemoryDatabase? = null

        fun getInstance(context: Context): WAMemoryDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    WAMemoryDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Check if column fingerprint already exists
                var hasFingerprintColumn = false
                val pragmaCursor = db.query("PRAGMA table_info(notification_messages)")
                while (pragmaCursor.moveToNext()) {
                    val nameIdx = pragmaCursor.getColumnIndex("name")
                    if (nameIdx >= 0 && pragmaCursor.getString(nameIdx) == "fingerprint") {
                        hasFingerprintColumn = true
                        break
                    }
                }
                pragmaCursor.close()

                if (!hasFingerprintColumn) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN fingerprint TEXT NOT NULL DEFAULT ''")
                }

                // 2. Query all existing records to compute unique fingerprints
                val cursor = db.query(
                    "SELECT id, packageName, conversationTitle, senderName, messageText, timestamp, notificationKey, postTimeMillis FROM notification_messages"
                )
                val updates = mutableListOf<Pair<Long, String>>()
                val seenFingerprints = mutableSetOf<String>()

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val pkg = cursor.getString(1) ?: ""
                    val conv = cursor.getString(2) ?: ""
                    val sender = cursor.getString(3) ?: ""
                    val text = cursor.getString(4) ?: ""
                    val timestamp = cursor.getLong(5)
                    val notifKey = cursor.getString(6) ?: ""
                    val postTime = cursor.getLong(7)

                    var fp = NotificationMessageEntity.generateFingerprint(
                        packageName = pkg,
                        conversationTitle = conv,
                        senderName = sender,
                        messageText = text,
                        timestamp = timestamp,
                        notificationKey = notifKey,
                        postTimeMillis = postTime,
                        isMessagingStyle = true
                    )

                    // If duplicate rows already exist in v1, disambiguate with id so unique index never fails
                    if (seenFingerprints.contains(fp)) {
                        fp = "${fp}_dup_$id"
                    }
                    seenFingerprints.add(fp)
                    updates.add(Pair(id, fp))
                }
                cursor.close()

                // 3. Update existing rows with valid, unique fingerprints
                for ((id, fp) in updates) {
                    db.execSQL("UPDATE notification_messages SET fingerprint = ? WHERE id = ?", arrayOf(fp, id))
                }

                // 4. Create unique index now that all rows have distinct fingerprints
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_notification_messages_fingerprint ON notification_messages(fingerprint)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Add nullable thumbnailPath column for notification media previews
                var hasThumbnailColumn = false
                val pragmaCursor = db.query("PRAGMA table_info(notification_messages)")
                while (pragmaCursor.moveToNext()) {
                    val nameIdx = pragmaCursor.getColumnIndex("name")
                    if (nameIdx >= 0 && pragmaCursor.getString(nameIdx) == "thumbnailPath") {
                        hasThumbnailColumn = true
                        break
                    }
                }
                pragmaCursor.close()

                if (!hasThumbnailColumn) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN thumbnailPath TEXT DEFAULT NULL")
                }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notification_messages ADD COLUMN captureFingerprint TEXT NOT NULL DEFAULT ''"
                )

                // Do not rewrite or remove archived records. Legacy records cannot be
                // assigned an exact callback identity retrospectively, so give each a
                // stable, unique migration identity before creating the unique index.
                val cursor = db.query("SELECT id, fingerprint FROM notification_messages")
                val updates = mutableListOf<Pair<Long, String>>()
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val fingerprint = cursor.getString(1).orEmpty()
                    updates += id to NotificationMessageEntity.sha256("LEGACY_EVENT|$fingerprint|$id")
                }
                cursor.close()
                for ((id, captureFingerprint) in updates) {
                    db.execSQL(
                        "UPDATE notification_messages SET captureFingerprint = ? WHERE id = ?",
                        arrayOf(captureFingerprint, id)
                    )
                }
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_notification_messages_captureFingerprint " +
                        "ON notification_messages(captureFingerprint)"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS bookmarks (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "itemType TEXT NOT NULL, itemId INTEGER NOT NULL, createdAtMillis INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_bookmarks_itemType_itemId " +
                        "ON bookmarks(itemType, itemId)"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Step 1: Remove garbage/non-message notifications (upload progress, call events, sync, backups)
                val cursor = db.query("SELECT id, conversationTitle, senderName, messageText FROM notification_messages")
                val idsToDelete = mutableListOf<Long>()

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val conv = cursor.getString(1).orEmpty()
                    val text = cursor.getString(3).orEmpty()

                    if (com.wamemory.app.service.NotificationParser.isNonMessageContent(conv, text) ||
                        com.wamemory.app.service.NotificationParser.isSummaryText(text) ||
                        text.matches(Regex("^\\d{1,3}\\s?%$"))
                    ) {
                        idsToDelete.add(id)
                    }
                }
                cursor.close()

                for (id in idsToDelete) {
                    db.execSQL("DELETE FROM notification_messages WHERE id = ?", arrayOf(id))
                    db.execSQL("DELETE FROM bookmarks WHERE itemType = 'MESSAGE' AND itemId = ?", arrayOf(id))
                }

                // Step 2: Fix false edits on media/documents
                db.execSQL("""
                    UPDATE notification_messages 
                    SET isEdited = 0, originalText = NULL, status = 'CAPTURED' 
                    WHERE isEdited = 1 
                      AND (
                        originalText LIKE '%.apk' 
                        OR originalText LIKE '%.pdf'
                        OR originalText LIKE 'Sent a %' 
                        OR messageText LIKE 'Sent a %'
                        OR originalText = 'base.apk'
                        OR (mediaTypeHint IS NOT NULL AND mediaTypeHint != 'NONE')
                      )
                """)

                // Step 3: Repair conversations fractured by Instagram subText (e.g. '_hammad_tahir')
                val igCursor = db.query("""
                    SELECT id, senderName 
                    FROM notification_messages 
                    WHERE (conversationTitle LIKE '_%' OR conversationTitle = 'hammad_tahir')
                      AND senderName != '' 
                      AND senderName NOT LIKE '_%'
                      AND senderName NOT IN ('You', 'Me')
                """)
                while (igCursor.moveToNext()) {
                    val id = igCursor.getLong(0)
                    val realSender = igCursor.getString(1)
                    if (!realSender.isNullOrBlank()) {
                        db.execSQL(
                            "UPDATE notification_messages SET conversationTitle = ? WHERE id = ?",
                            arrayOf(realSender, id)
                        )
                    }
                }
                igCursor.close()

                // Step 4: Repair conversations titled 'You' or 'Me'
                val youCursor = db.query("""
                    SELECT DISTINCT senderName 
                    FROM notification_messages 
                    WHERE conversationTitle IN ('You', 'Me')
                      AND senderName NOT IN ('You', 'Me', '')
                """)
                val realContactsForYou = mutableSetOf<String>()
                while (youCursor.moveToNext()) {
                    val realSender = youCursor.getString(0)
                    if (!realSender.isNullOrBlank()) {
                        realContactsForYou.add(realSender)
                    }
                }
                youCursor.close()

                if (realContactsForYou.size == 1) {
                    val targetConv = realContactsForYou.first()
                    db.execSQL(
                        "UPDATE notification_messages SET conversationTitle = ? WHERE conversationTitle IN ('You', 'Me')",
                        arrayOf(targetConv)
                    )
                } else {
                    db.execSQL("""
                        UPDATE notification_messages 
                        SET conversationTitle = senderName 
                        WHERE conversationTitle IN ('You', 'Me')
                          AND senderName NOT IN ('You', 'Me', '')
                    """)
                }

                // Step 5: Clean up duplicate messages resulting from merges
                db.execSQL("""
                    DELETE FROM notification_messages 
                    WHERE id NOT IN (
                        SELECT MIN(id) 
                        FROM notification_messages 
                        GROUP BY packageName, conversationTitle, senderName, messageText, timestamp
                    )
                """)

                // Step 6: Clear stale or invalid thumbnail paths
                val thumbCursor = db.query("SELECT id, thumbnailPath FROM notification_messages WHERE thumbnailPath IS NOT NULL")
                val idsToClearThumb = mutableListOf<Long>()
                while (thumbCursor.moveToNext()) {
                    val id = thumbCursor.getLong(0)
                    val path = thumbCursor.getString(1)
                    if (path.isNullOrBlank()) continue
                    val f = java.io.File(path)
                    if (!f.exists() || f.length() == 0L || path.endsWith("_icon.webp") || path.endsWith("_large_icon_big.webp")) {
                        idsToClearThumb.add(id)
                    }
                }
                thumbCursor.close()
                for (id in idsToClearThumb) {
                    db.execSQL("UPDATE notification_messages SET thumbnailPath = NULL WHERE id = ?", arrayOf(id))
                }
            }
        }
    }
}
