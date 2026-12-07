package com.wamemory.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.wamemory.app.data.local.dao.FolderSubscriptionDao
import com.wamemory.app.data.local.dao.BookmarkDao
import com.wamemory.app.data.local.dao.EmbeddingDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.dao.SmartVaultDao
import com.wamemory.app.data.local.entity.ExtractedEntity
import com.wamemory.app.data.local.entity.FolderSubscriptionEntity
import com.wamemory.app.data.local.entity.BookmarkEntity
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.MediaFileFtsEntity
import com.wamemory.app.data.local.entity.MessageEmbeddingEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.data.local.entity.NotificationMessageFtsEntity

@Database(
    entities = [
        NotificationMessageEntity::class,
        NotificationMessageFtsEntity::class,
        MediaFileEntity::class,
        MediaFileFtsEntity::class,
        FolderSubscriptionEntity::class,
        BookmarkEntity::class,
        MessageEmbeddingEntity::class,
        ExtractedEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class WAMemoryDatabase : RoomDatabase() {

    abstract fun notificationDao(): NotificationDao
    abstract fun mediaDao(): MediaDao
    abstract fun folderSubscriptionDao(): FolderSubscriptionDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun embeddingDao(): EmbeddingDao
    abstract fun smartVaultDao(): SmartVaultDao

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
                    .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)
                    .fallbackToDestructiveMigrationOnDowngrade()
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

        val MIGRATION_6_7 = object : Migration(6, 7) {
            private fun hasColumn(db: SupportSQLiteDatabase, tableName: String, columnName: String): Boolean {
                val cursor = db.query("PRAGMA table_info($tableName)")
                try {
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0 && cursor.getString(nameIdx) == columnName) {
                            return true
                        }
                    }
                } finally {
                    cursor.close()
                }
                return false
            }

            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "notification_messages", "conversationId")) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN conversationId TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "notification_messages", "isViewOnce")) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN isViewOnce INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "media_files", "conversationId")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN conversationId TEXT DEFAULT NULL")
                }

                // Backfill deterministic conversationId and View Once flag for existing rows without losing any messages
                val cursor = db.query(
                    "SELECT id, packageName, isGroup, conversationTitle, messageText FROM notification_messages"
                )
                val convUpdates = mutableListOf<Triple<Long, String, Int>>()
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val pkg = cursor.getString(1).orEmpty()
                    val isGroup = cursor.getInt(2) == 1
                    val title = cursor.getString(3).orEmpty()
                    val text = cursor.getString(4).orEmpty()
                    val convId = NotificationMessageEntity.generateConversationId(pkg, isGroup, title)
                    val viewOnce = if (text.contains("①") || text.contains("1️⃣") || text.contains("view once", ignoreCase = true)) 1 else 0
                    convUpdates += Triple(id, convId, viewOnce)
                }
                cursor.close()

                for ((id, convId, viewOnce) in convUpdates) {
                    db.execSQL(
                        "UPDATE notification_messages SET conversationId = ?, isViewOnce = CASE WHEN isViewOnce = 1 OR ? = 1 THEN 1 ELSE 0 END WHERE id = ?",
                        arrayOf(convId, viewOnce, id)
                    )
                }

                // Create indexes matching Room @Index definitions
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notification_messages_conversationId ON notification_messages(conversationId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notification_messages_conversationId_timestamp ON notification_messages(conversationId, timestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_files_uriString ON media_files(uriString)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_files_uriString_dateAddedMillis_fileSizeBytes ON media_files(uriString, dateAddedMillis, fileSizeBytes)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_files_fileName_fileSizeBytes_dateAddedMillis ON media_files(fileName, fileSizeBytes, dateAddedMillis)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_files_mediaType_dateAddedMillis ON media_files(mediaType, dateAddedMillis)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_media_files_conversationId ON media_files(conversationId)")

                // Create and populate FTS4 virtual table + sync triggers matching Room @Fts4(contentEntity = NotificationMessageEntity::class)
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `notification_messages_fts` USING FTS4(" +
                        "`conversationTitle` TEXT NOT NULL, `senderName` TEXT NOT NULL, `messageText` TEXT NOT NULL, " +
                        "content=`notification_messages`)"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notification_messages_fts_BEFORE_UPDATE " +
                        "BEFORE UPDATE ON `notification_messages` BEGIN DELETE FROM `notification_messages_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notification_messages_fts_BEFORE_DELETE " +
                        "BEFORE DELETE ON `notification_messages` BEGIN DELETE FROM `notification_messages_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notification_messages_fts_AFTER_UPDATE " +
                        "AFTER UPDATE ON `notification_messages` BEGIN INSERT INTO `notification_messages_fts`(`docid`, `conversationTitle`, `senderName`, `messageText`) " +
                        "VALUES (NEW.`rowid`, NEW.`conversationTitle`, NEW.`senderName`, NEW.`messageText`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notification_messages_fts_AFTER_INSERT " +
                        "AFTER INSERT ON `notification_messages` BEGIN INSERT INTO `notification_messages_fts`(`docid`, `conversationTitle`, `senderName`, `messageText`) " +
                        "VALUES (NEW.`rowid`, NEW.`conversationTitle`, NEW.`senderName`, NEW.`messageText`); END"
                )
                db.execSQL("INSERT INTO `notification_messages_fts`(`notification_messages_fts`) VALUES('rebuild')")
            }
        }

        private data class Migration78RowSnapshot(
            val id: Long,
            val packageName: String,
            val conversationTitle: String,
            val senderName: String,
            val isGroup: Boolean,
            val groupTitle: String?,
            val notificationTag: String?
        )

        private data class Migration78ResolvedRow(
            val orig: Migration78RowSnapshot,
            var title: String,
            var sender: String,
            var isGroup: Boolean,
            var groupTitle: String?
        )

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val rows = mutableListOf<Migration78RowSnapshot>()
                val cursor = db.query(
                    "SELECT id, packageName, conversationTitle, senderName, isGroup, groupTitle, notificationTag FROM notification_messages"
                )
                try {
                    while (cursor.moveToNext()) {
                        rows += Migration78RowSnapshot(
                            id = cursor.getLong(0),
                            packageName = cursor.getString(1).orEmpty(),
                            conversationTitle = cursor.getString(2).orEmpty(),
                            senderName = cursor.getString(3).orEmpty(),
                            isGroup = cursor.getInt(4) == 1,
                            groupTitle = if (cursor.isNull(5)) null else cursor.getString(5),
                            notificationTag = if (cursor.isNull(6)) null else cursor.getString(6)
                        )
                    }
                } finally {
                    cursor.close()
                }

                if (rows.isEmpty()) return

                // Pass 1: Normalize titles (strip IG prefixes & invisible marks) and repair reaction-corrupted senders
                val resolved = rows.map { row ->
                    val normTitle = NotificationMessageEntity.normalizeTitle(row.conversationTitle)
                        .orEmpty()
                        .ifBlank { row.conversationTitle.trim() }
                    val normGroupTitle = row.groupTitle
                        ?.let { NotificationMessageEntity.normalizeTitle(it) }
                        ?.takeIf { it.isNotBlank() }

                    val isReactionCorrupted = NotificationMessageEntity.isReactionSenderCorruption(row.senderName)
                    if (isReactionCorrupted && normTitle.isNotBlank() && !NotificationMessageEntity.isGenericConversationTitle(normTitle)) {
                        Migration78ResolvedRow(
                            orig = row,
                            title = normTitle,
                            sender = normTitle,
                            isGroup = false,
                            groupTitle = null
                        )
                    } else {
                        Migration78ResolvedRow(
                            orig = row,
                            title = normTitle,
                            sender = row.senderName,
                            isGroup = row.isGroup,
                            groupTitle = if (row.isGroup) (normGroupTitle ?: normTitle) else null
                        )
                    }
                }

                // Pass 2a: Unify rows sharing the same non-blank (packageName, notificationTag) ONLY when compatible
                // Never merge Instagram threads by notificationTag (tags can be reused across chats),
                // and never merge distinct DM or distinct Group titles into each other.
                resolved
                    .filter {
                        it.orig.packageName != NotificationMessageEntity.PKG_INSTAGRAM &&
                            !it.orig.notificationTag.isNullOrBlank() &&
                            !NotificationMessageEntity.isGenericConversationTitle(it.title)
                    }
                    .groupBy { "${it.orig.packageName}|${it.orig.notificationTag!!.trim()}" }
                    .values
                    .forEach { taggedRows ->
                        if (taggedRows.size > 1) {
                            val distinctLowerTitles = taggedRows.map { it.title.lowercase() }.distinct()
                            val hasGroupRows = taggedRows.any { it.isGroup }
                            val canonicalGroupTitle = taggedRows
                                .filter { it.isGroup }
                                .groupingBy { it.title }
                                .eachCount()
                                .maxByOrNull { it.value }
                                ?.key
                            if (distinctLowerTitles.size == 1) {
                                val canonicalTitle = taggedRows
                                    .groupingBy { it.title }
                                    .eachCount()
                                    .maxByOrNull { it.value }
                                    ?.key ?: taggedRows.first().title
                                val hasExplicitDmRow = taggedRows.any {
                                    !it.isGroup && it.sender.equals(canonicalTitle, ignoreCase = true)
                                }
                                val canonicalIsGroup = if (hasExplicitDmRow) {
                                    false
                                } else {
                                    taggedRows.count { it.isGroup } > taggedRows.count { !it.isGroup }
                                }
                                for (item in taggedRows) {
                                    item.title = canonicalTitle
                                    item.isGroup = canonicalIsGroup
                                    item.groupTitle = if (canonicalIsGroup) canonicalTitle else null
                                }
                            } else if (hasGroupRows && canonicalGroupTitle != null && taggedRows.count { it.isGroup } > 0 && taggedRows.filter { it.isGroup }.map { it.title.lowercase() }.distinct().size == 1) {
                                // Only attach unheaded child rows belonging to the exact single tagged group thread
                                for (item in taggedRows) {
                                    if (!item.isGroup && item.sender.equals(item.title, ignoreCase = true)) {
                                        item.title = canonicalGroupTitle
                                        item.isGroup = true
                                        item.groupTitle = canonicalGroupTitle
                                    }
                                }
                            }
                        }
                    }

                // Pass 2b: Merge false-group splits (1-on-1 DMs polluted by "text: ..." colon splitting)
                resolved
                    .filter { it.title.isNotBlank() && !NotificationMessageEntity.isGenericConversationTitle(it.title) }
                    .groupBy { "${it.orig.packageName}|${it.title.lowercase()}" }
                    .values
                    .forEach { sameTitleRows ->
                        val canonicalTitle = sameTitleRows
                            .groupingBy { it.title }
                            .eachCount()
                            .maxByOrNull { it.value }
                            ?.key ?: sameTitleRows.first().title
                        val hasGenuineDmRow = sameTitleRows.any {
                            !it.isGroup && it.sender.equals(canonicalTitle, ignoreCase = true)
                        }
                        if (hasGenuineDmRow) {
                            for (item in sameTitleRows) {
                                item.title = canonicalTitle
                                if (item.isGroup) {
                                    item.isGroup = false
                                    item.groupTitle = null
                                }
                            }
                        } else if (sameTitleRows.any { it.title != canonicalTitle }) {
                            for (item in sameTitleRows) {
                                item.title = canonicalTitle
                                if (item.isGroup) {
                                    item.groupTitle = canonicalTitle
                                }
                            }
                        }
                    }

                // Pass 3: Persist changed rows with recomputed conversationId (never deleting any message)
                for (item in resolved) {
                    val newConvId = NotificationMessageEntity.generateConversationId(
                        packageName = item.orig.packageName,
                        isGroup = item.isGroup,
                        conversationTitle = item.title
                    )
                    db.execSQL(
                        "UPDATE notification_messages SET conversationTitle = ?, senderName = ?, isGroup = ?, groupTitle = ?, conversationId = ? WHERE id = ?",
                        arrayOf(
                            item.title,
                            item.sender,
                            if (item.isGroup) 1 else 0,
                            item.groupTitle,
                            newConvId,
                            item.orig.id
                        )
                    )
                }

                db.execSQL("INSERT INTO `notification_messages_fts`(`notification_messages_fts`) VALUES('rebuild')")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
                val cursor = db.query("PRAGMA table_info(`$table`)")
                return try {
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0 && cursor.getString(nameIdx) == column) return true
                    }
                    false
                } finally {
                    cursor.close()
                }
            }

            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Add AI OCR & auto-tagging columns to media_files non-destructively
                if (!hasColumn(db, "media_files", "ocrText")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN ocrText TEXT DEFAULT NULL")
                }
                if (!hasColumn(db, "media_files", "aiTags")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN aiTags TEXT DEFAULT NULL")
                }
                if (!hasColumn(db, "media_files", "aiAnalyzedAtMillis")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN aiAnalyzedAtMillis INTEGER DEFAULT NULL")
                }
                if (!hasColumn(db, "media_files", "perceptualHash")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN perceptualHash INTEGER DEFAULT NULL")
                }
                if (!hasColumn(db, "media_files", "blurScore")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN blurScore REAL DEFAULT NULL")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_files_aiAnalyzedAtMillis` ON `media_files` (`aiAnalyzedAtMillis`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_files_perceptualHash` ON `media_files` (`perceptualHash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_files_blurScore` ON `media_files` (`blurScore`)")

                // 2. Create FTS4 virtual table + sync triggers for media_files_fts
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `media_files_fts` USING FTS4(" +
                        "`fileName` TEXT NOT NULL, `relativePath` TEXT NOT NULL, `ocrText` TEXT, `aiTags` TEXT, `associatedConversation` TEXT, " +
                        "content=`media_files`)"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_media_files_fts_BEFORE_UPDATE " +
                        "BEFORE UPDATE ON `media_files` BEGIN DELETE FROM `media_files_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_media_files_fts_BEFORE_DELETE " +
                        "BEFORE DELETE ON `media_files` BEGIN DELETE FROM `media_files_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_media_files_fts_AFTER_UPDATE " +
                        "AFTER UPDATE ON `media_files` BEGIN INSERT INTO `media_files_fts`(`docid`, `fileName`, `relativePath`, `ocrText`, `aiTags`, `associatedConversation`) " +
                        "VALUES (NEW.`rowid`, NEW.`fileName`, NEW.`relativePath`, NEW.`ocrText`, NEW.`aiTags`, NEW.`associatedConversation`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_media_files_fts_AFTER_INSERT " +
                        "AFTER INSERT ON `media_files` BEGIN INSERT INTO `media_files_fts`(`docid`, `fileName`, `relativePath`, `ocrText`, `aiTags`, `associatedConversation`) " +
                        "VALUES (NEW.`rowid`, NEW.`fileName`, NEW.`relativePath`, NEW.`ocrText`, NEW.`aiTags`, NEW.`associatedConversation`); END"
                )
                db.execSQL("INSERT INTO `media_files_fts`(`media_files_fts`) VALUES('rebuild')")

                // 3. Create message_embeddings table (Int8 quantized) + indices for on-device vector search
                if (hasColumn(db, "message_embeddings", "embeddingBlob") && !hasColumn(db, "message_embeddings", "embeddingInt8")) {
                    db.execSQL("DROP TABLE IF EXISTS `message_embeddings`")
                }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `message_embeddings` (" +
                        "`messageId` INTEGER NOT NULL, " +
                        "`conversationId` TEXT NOT NULL, " +
                        "`embeddingInt8` BLOB NOT NULL, " +
                        "`quantScale` REAL NOT NULL, " +
                        "`modelVersion` INTEGER NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`messageId`), " +
                        "FOREIGN KEY(`messageId`) REFERENCES `notification_messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_embeddings_conversationId` ON `message_embeddings` (`conversationId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_embeddings_modelVersion` ON `message_embeddings` (`modelVersion`)")

                // 4. Create extracted_entities table for Smart Vault structured extraction
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `extracted_entities` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`entityType` TEXT NOT NULL, " +
                        "`rawValue` TEXT NOT NULL, " +
                        "`normalizedValue` TEXT NOT NULL, " +
                        "`contextSnippet` TEXT NOT NULL, " +
                        "`conversationId` TEXT NOT NULL, " +
                        "`sourceMessageId` INTEGER, " +
                        "`sourceMediaId` INTEGER, " +
                        "`eventTimestampMillis` INTEGER, " +
                        "`createdAtMillis` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`sourceMessageId`) REFERENCES `notification_messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`sourceMediaId`) REFERENCES `media_files`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_extracted_entities_entityType` ON `extracted_entities` (`entityType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_extracted_entities_conversationId` ON `extracted_entities` (`conversationId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_extracted_entities_sourceMessageId` ON `extracted_entities` (`sourceMessageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_extracted_entities_sourceMediaId` ON `extracted_entities` (`sourceMediaId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_extracted_entities_eventTimestampMillis` ON `extracted_entities` (`eventTimestampMillis`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_extracted_entities_entityType_normalizedValue_conversationId` ON `extracted_entities` (`entityType`, `normalizedValue`, `conversationId`)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
                val cursor = db.query("PRAGMA table_info(`$table`)")
                return try {
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0 && cursor.getString(nameIdx) == column) return true
                    }
                    false
                } finally {
                    cursor.close()
                }
            }

            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "notification_messages", "isProtected")) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN isProtected INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "notification_messages", "protectedAt")) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN protectedAt INTEGER DEFAULT NULL")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notification_messages_isProtected` ON `notification_messages` (`isProtected`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notification_messages_isProtected_protectedAt` ON `notification_messages` (`isProtected`, `protectedAt`)")

                if (!hasColumn(db, "media_files", "isProtected")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN isProtected INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "media_files", "protectedAt")) {
                    db.execSQL("ALTER TABLE media_files ADD COLUMN protectedAt INTEGER DEFAULT NULL")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_files_isProtected` ON `media_files` (`isProtected`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_files_isProtected_protectedAt` ON `media_files` (`isProtected`, `protectedAt`)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
                val cursor = db.query("PRAGMA table_info(`$table`)")
                return try {
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0 && cursor.getString(nameIdx) == column) return true
                    }
                    false
                } finally {
                    cursor.close()
                }
            }

            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "notification_messages", "isViewOnce")) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN isViewOnce INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "notification_messages", "viewOnceLocalPath")) {
                    db.execSQL("ALTER TABLE notification_messages ADD COLUMN viewOnceLocalPath TEXT DEFAULT NULL")
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notification_messages_isViewOnce` ON `notification_messages` (`isViewOnce`)")
            }
        }
    }
}
