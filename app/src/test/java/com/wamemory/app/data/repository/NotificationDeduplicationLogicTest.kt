package com.wamemory.app.data.repository

import com.wamemory.app.data.local.dao.ConversationSummary
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.dao.NotificationStats
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.service.NotificationParser
import com.wamemory.app.service.ParsedMessagingMessage
import com.wamemory.app.service.RawNotificationData
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationDeduplicationLogicTest {

    private class FakeNotificationDao : NotificationDao {
        val messages = mutableListOf<NotificationMessageEntity>()
        private var nextId = 1L

        override suspend fun insert(entity: NotificationMessageEntity): Long {
            // Simulate both SQLite UNIQUE constraints used by the production schema.
            if ((entity.fingerprint.isNotBlank() && messages.any { it.fingerprint == entity.fingerprint }) ||
                (entity.captureFingerprint.isNotBlank() && messages.any { it.captureFingerprint == entity.captureFingerprint })
            ) {
                return -1L // SQLite OnConflictStrategy.IGNORE returns -1L on conflict
            }
            val assignedId = if (entity.id == 0L) nextId++ else entity.id
            val stored = entity.copy(id = assignedId)
            messages.add(stored)
            return assignedId
        }

        override suspend fun insertAll(entities: List<NotificationMessageEntity>): List<Long> {
            return entities.map { insert(it) }
        }

        override suspend fun update(entity: NotificationMessageEntity) {
            val idx = messages.indexOfFirst { it.id == entity.id }
            if (idx >= 0) {
                messages[idx] = entity
            }
        }

        override suspend fun getById(id: Long): NotificationMessageEntity? {
            return messages.find { it.id == id }
        }

        override suspend fun findByFingerprint(fingerprint: String): NotificationMessageEntity? {
            return messages.find { it.fingerprint == fingerprint }
        }

        override suspend fun findByCaptureFingerprint(captureFingerprint: String): NotificationMessageEntity? {
            return messages.find { it.captureFingerprint == captureFingerprint }
        }

        override suspend fun findByKey(key: String): NotificationMessageEntity? {
            return messages.filter { it.notificationKey == key }
                .maxByOrNull { it.timestamp }
        }

        override suspend fun findExactMatch(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String,
            timestamp: Long
        ): NotificationMessageEntity? {
            return messages.find {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.senderName == senderName &&
                it.messageText == messageText &&
                it.timestamp == timestamp
            }
        }

        override suspend fun findEditedOriginal(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            timestamp: Long,
            messageText: String
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.senderName == senderName &&
                it.timestamp == timestamp &&
                it.messageText != messageText
            }.maxByOrNull { it.id }
        }

        override suspend fun findRecentSameContent(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String,
            minTime: Long,
            maxTime: Long
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.senderName == senderName &&
                it.messageText == messageText &&
                it.timestamp in minTime..maxTime
            }.maxByOrNull { it.timestamp }
        }

        override suspend fun findExistingMessageInRange(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String,
            minTime: Long,
            maxTime: Long,
            targetTime: Long
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.senderName == senderName &&
                it.messageText == messageText &&
                it.timestamp in minTime..maxTime
            }.minByOrNull { Math.abs(it.timestamp - targetTime) }
        }

        override suspend fun findLatestMatchingMessage(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.senderName == senderName &&
                it.messageText == messageText
            }.maxByOrNull { it.timestamp }
        }

        override suspend fun findPotentialDuplicate(
            packageName: String,
            conversationTitle: String,
            messageText: String,
            minTime: Long,
            maxTime: Long
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.messageText == messageText &&
                it.timestamp in minTime..maxTime
            }.maxByOrNull { it.timestamp }
        }

        override fun getAllNotifications(): Flow<List<NotificationMessageEntity>> =
            flowOf(messages.sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR))

        override fun getMessagesByConversation(
            conversationTitle: String,
            packageName: String?
        ): Flow<List<NotificationMessageEntity>> =
            flowOf(
                messages.filter {
                    it.conversationTitle.equals(conversationTitle, ignoreCase = true) &&
                    (packageName == null || it.packageName == packageName || (packageName in listOf("com.whatsapp", "com.whatsapp.w4b") && it.packageName in listOf("com.whatsapp", "com.whatsapp.w4b")))
                }.sortedWith(NotificationMessageEntity.OLDEST_FIRST_COMPARATOR)
            )

        override suspend fun getMessagesListByConversation(
            conversationTitle: String,
            packageName: String?
        ): List<NotificationMessageEntity> =
            messages.filter {
                it.conversationTitle.equals(conversationTitle, ignoreCase = true) &&
                (packageName == null || it.packageName == packageName || (packageName in listOf("com.whatsapp", "com.whatsapp.w4b") && it.packageName in listOf("com.whatsapp", "com.whatsapp.w4b")))
            }.sortedWith(NotificationMessageEntity.OLDEST_FIRST_COMPARATOR)

        override suspend fun findMatchingMediaNotification(
            mediaType: String,
            mediaTime: Long,
            minTime: Long,
            maxTime: Long
        ): NotificationMessageEntity? {
            return messages.filter {
                (it.mediaTypeHint == "PHOTO" && mediaType == "IMAGE" ||
                 it.mediaTypeHint == "VIDEO" && mediaType == "VIDEO" ||
                 it.mediaTypeHint in listOf("VOICE", "AUDIO") && mediaType == "AUDIO") &&
                (it.thumbnailPath == null || it.thumbnailPath.endsWith("_icon.webp") || it.thumbnailPath.endsWith("_large_icon_big.webp")) &&
                it.timestamp in minTime..maxTime
            }.minByOrNull { Math.abs(it.timestamp - mediaTime) }
        }

        override fun getConversationSummaries(): Flow<List<ConversationSummary>> = flowOf(emptyList())

        override fun searchNotifications(
            query: String,
            packageName: String?,
            senderName: String?,
            startTime: Long?,
            endTime: Long?
        ): Flow<List<NotificationMessageEntity>> = flowOf(emptyList())

        override fun getStats(startOfTodayMillis: Long): Flow<NotificationStats> =
            flowOf(NotificationStats(messages.size, 0, 1, 0))

        override suspend fun markConversationAsRead(conversationTitle: String, packageName: String?) {}

        override suspend fun markAllAsRead(): Int = 0

        override suspend fun deleteById(id: Long): Int {
            val removed = messages.removeAll { it.id == id }
            return if (removed) 1 else 0
        }

        override suspend fun deleteConversation(conversationTitle: String, packageName: String?): Int {
            val count = messages.count {
                it.conversationTitle.equals(conversationTitle, ignoreCase = true) &&
                (packageName == null || it.packageName == packageName || (packageName in listOf("com.whatsapp", "com.whatsapp.w4b") && it.packageName in listOf("com.whatsapp", "com.whatsapp.w4b")))
            }
            messages.removeAll {
                it.conversationTitle.equals(conversationTitle, ignoreCase = true) &&
                (packageName == null || it.packageName == packageName || (packageName in listOf("com.whatsapp", "com.whatsapp.w4b") && it.packageName in listOf("com.whatsapp", "com.whatsapp.w4b")))
            }
            return count
        }

        override suspend fun deleteOlderThan(cutoffMillis: Long): Int {
            val count = messages.count { it.timestamp < cutoffMillis }
            messages.removeAll { it.timestamp < cutoffMillis }
            return count
        }

        override suspend fun deleteAll(): Int {
            val count = messages.size
            messages.clear()
            return count
        }

        override suspend fun deleteSelfMessages(): Int {
            val count = messages.count {
                it.senderName.equals("You", ignoreCase = true) ||
                it.senderName.equals("Me", ignoreCase = true) ||
                it.conversationTitle.equals("You", ignoreCase = true) ||
                it.conversationTitle.equals("Me", ignoreCase = true)
            }
            messages.removeAll {
                it.senderName.equals("You", ignoreCase = true) ||
                it.senderName.equals("Me", ignoreCase = true) ||
                it.conversationTitle.equals("You", ignoreCase = true) ||
                it.conversationTitle.equals("Me", ignoreCase = true)
            }
            return count
        }

        override suspend fun getAllNotificationsList(): List<NotificationMessageEntity> =
            messages.sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR)

        override suspend fun findRecentSimilarMessage(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String,
            timestamp: Long,
            postTime: Long,
            notificationKey: String,
            notificationId: Int
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.senderName == senderName &&
                it.messageText == messageText &&
                (it.timestamp == timestamp ||
                 (it.timestamp == it.postTimeMillis && it.postTimeMillis == postTime && it.postTimeMillis > 0 && it.notificationKey == notificationKey && it.notificationId == notificationId))
            }.maxByOrNull { it.timestamp }
        }

        override suspend fun findRecentMatchingCandidates(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String,
            timestamp: Long,
            minTime: Long,
            maxTime: Long,
            minPostTime: Long,
            maxPostTime: Long
        ): List<NotificationMessageEntity> {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.senderName == senderName &&
                it.messageText == messageText &&
                (it.timestamp == timestamp ||
                 it.timestamp in minTime..maxTime ||
                 it.postTimeMillis in minPostTime..maxPostTime)
            }.sortedWith(
                compareBy<NotificationMessageEntity> { if (!it.notificationTag.isNullOrBlank()) 0 else 1 }
                    .thenBy { Math.abs(it.timestamp - timestamp) }
                    .thenByDescending { it.id }
            ).take(5)
        }

        override suspend fun findRecentMessageForDeletionNotice(
            packageName: String,
            conversationTitle: String,
            maxTime: Long
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.status != NotificationMessageEntity.STATUS_DELETED_NOTICE &&
                it.timestamp <= maxTime
            }.maxByOrNull { it.timestamp }
        }

        override suspend fun findLatestMessageInConversation(
            packageName: String,
            conversationTitle: String
        ): NotificationMessageEntity? {
            return messages.filter {
                it.packageName == packageName &&
                it.conversationTitle == conversationTitle &&
                it.status != NotificationMessageEntity.STATUS_DELETED_NOTICE
            }.maxByOrNull { it.timestamp }
        }

        override suspend fun getAllMessagesForDeduplication(): List<NotificationMessageEntity> =
            messages.sortedWith(compareBy({ it.conversationTitle }, { it.timestamp }, { it.id }))

        override suspend fun getAllForBackup(): List<NotificationMessageEntity> = messages.toList()

        override suspend fun findNonGenericConversationByTag(packageName: String, notificationTag: String): String? {
            return messages.filter {
                it.packageName == packageName &&
                it.notificationTag == notificationTag &&
                !NotificationMessageEntity.isGenericConversationTitle(it.conversationTitle)
            }.maxByOrNull { it.timestamp }?.conversationTitle
        }

        override suspend fun findNonGenericConversationByKey(packageName: String, notificationKey: String): String? {
            return messages.filter {
                it.packageName == packageName &&
                it.notificationKey == notificationKey &&
                !NotificationMessageEntity.isGenericConversationTitle(it.conversationTitle)
            }.maxByOrNull { it.timestamp }?.conversationTitle
        }

        override suspend fun findRecentActiveConversation(packageName: String, minTime: Long, maxTime: Long): String? {
            return messages.filter {
                it.packageName == packageName &&
                !NotificationMessageEntity.isGenericConversationTitle(it.conversationTitle) &&
                it.timestamp in minTime..maxTime
            }.maxByOrNull { it.timestamp }?.conversationTitle
        }

        override suspend fun getMessagesWithGenericTitle(): List<NotificationMessageEntity> {
            return messages.filter {
                NotificationMessageEntity.isGenericConversationTitle(it.conversationTitle)
            }.sortedWith(compareBy({ it.timestamp }, { it.id }))
        }

        override suspend fun updateConversationTitle(id: Long, newConversationTitle: String, newGroupTitle: String?, isGroup: Boolean) {
            val idx = messages.indexOfFirst { it.id == id }
            if (idx >= 0) {
                messages[idx] = messages[idx].copy(
                    conversationTitle = newConversationTitle,
                    groupTitle = newGroupTitle,
                    isGroup = isGroup
                )
            }
        }
    }

    private lateinit var fakeDao: FakeNotificationDao
    private lateinit var repository: NotificationRepository

    @Before
    fun setUp() {
        fakeDao = FakeNotificationDao()
        repository = NotificationRepository(fakeDao)
    }

    @Test
    fun test1_sameNotification_deliveredTwice_deduplicated() = runTest {
        val fp = NotificationMessageEntity.generateFingerprint(
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hello there!",
            timestamp = 10000L,
            notificationKey = "0|com.whatsapp|1|null|1000",
            postTimeMillis = 10000L,
            isMessagingStyle = true
        )

        val message = NotificationMessageEntity(
            id = 0,
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hello there!",
            timestamp = 10000L,
            postTimeMillis = 10000L,
            notificationKey = "0|com.whatsapp|1|null|1000",
            fingerprint = fp
        )

        val firstId = repository.saveNotification(message)
        assertEquals(1, fakeDao.messages.size)
        assertEquals(1L, firstId)

        // Same notification delivered second time
        val secondId = repository.saveNotification(message)
        assertEquals(firstId, secondId)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun test2_sameNotification_updatedMultipleTimes_treatedAsUpdateNotNewArchivedMessage() = runTest {
        val baseTimestamp = 10000L
        val fp = NotificationMessageEntity.generateFingerprint(
            packageName = "com.whatsapp",
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "See you soon",
            timestamp = baseTimestamp,
            notificationKey = "0|com.whatsapp|2|null|1000",
            postTimeMillis = baseTimestamp,
            isMessagingStyle = false
        )

        val initial = NotificationMessageEntity(
            id = 0,
            packageName = "com.whatsapp",
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "See you soon",
            timestamp = baseTimestamp,
            postTimeMillis = baseTimestamp,
            notificationKey = "0|com.whatsapp|2|null|1000",
            fingerprint = fp
        )
        val initialId = repository.saveNotification(initial)
        assertEquals(1, fakeDao.messages.size)

        // Notification updated 4 times with slightly newer postTimes (e.g. sound, avatar, actions)
        for (i in 1..4) {
            val updatePostTime = baseTimestamp + (i * 200L)
            val updated = initial.copy(
                postTimeMillis = updatePostTime,
                timestamp = updatePostTime
            )
            val returnedId = repository.saveNotification(updated)
            assertEquals(initialId, returnedId)
        }

        // Must still have only 1 archived record
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun test3_duplicateCallbacks_arrivingConcurrently_onlySingleMessageArchived() = runTest {
        val fp = NotificationMessageEntity.generateFingerprint(
            packageName = "com.whatsapp",
            conversationTitle = "Charlie",
            senderName = "Charlie",
            messageText = "Rapid message",
            timestamp = 20000L,
            notificationKey = "0|com.whatsapp|3|null|1000",
            postTimeMillis = 20000L,
            isMessagingStyle = true
        )

        val message = NotificationMessageEntity(
            id = 0,
            packageName = "com.whatsapp",
            conversationTitle = "Charlie",
            senderName = "Charlie",
            messageText = "Rapid message",
            timestamp = 20000L,
            postTimeMillis = 20000L,
            notificationKey = "0|com.whatsapp|3|null|1000",
            fingerprint = fp
        )

        // Launch 10 concurrent saves simulating parallel callbacks from Dispatchers.IO
        val jobs = (1..10).map {
            async {
                repository.saveNotification(message)
            }
        }
        val ids = jobs.awaitAll()

        // All should resolve to the same ID
        val expectedId = ids.first()
        assertTrue(expectedId > 0)
        ids.forEach { assertEquals(expectedId, it) }

        // Only 1 record in database
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun test4_twoLegitimateIdenticalMessages_sentSeparately_bothPreserved() = runTest {
        // Alice sends "Yes" at 10:00:00
        val fp1 = NotificationMessageEntity.generateFingerprint(
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Yes",
            timestamp = 10000L,
            notificationKey = "0|com.whatsapp|1|null|1000",
            postTimeMillis = 10000L,
            isMessagingStyle = true
        )
        val msg1 = NotificationMessageEntity(
            id = 0,
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Yes",
            timestamp = 10000L,
            postTimeMillis = 10000L,
            notificationKey = "0|com.whatsapp|1|null|1000",
            fingerprint = fp1
        )
        val id1 = repository.saveNotification(msg1)

        // Alice sends "Yes" again at 10:05:00 (separate legitimate message with identical text)
        val fp2 = NotificationMessageEntity.generateFingerprint(
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Yes",
            timestamp = 310000L,
            notificationKey = "0|com.whatsapp|1|null|1000",
            postTimeMillis = 310000L,
            isMessagingStyle = true
        )
        val msg2 = NotificationMessageEntity(
            id = 0,
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Yes",
            timestamp = 310000L,
            postTimeMillis = 310000L,
            notificationKey = "0|com.whatsapp|1|null|1000",
            fingerprint = fp2
        )
        val id2 = repository.saveNotification(msg2)

        assertEquals(2, fakeDao.messages.size)
        assertTrue(id2 > id1)
        assertEquals("Yes", fakeDao.messages[0].messageText)
        assertEquals("Yes", fakeDao.messages[1].messageText)
        assertFalse(fakeDao.messages[0].isEdited)
        assertFalse(fakeDao.messages[1].isEdited)
    }

    @Test
    fun test5_groupedNotificationAndSummaryNotification_summaryNotArchived() = runTest {
        // Child notification for individual chat
        val childRaw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|1|12345@s.whatsapp.net|1000",
            notificationId = 1,
            notificationTag = "12345@s.whatsapp.net",
            postTime = 10000L,
            title = "Alice",
            text = "Hey, are you home?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "Hey, are you home?", 10000L)
            )
        )
        val childEntities = NotificationParser.parseRawData(childRaw)
        assertEquals(1, childEntities.size)
        val childId = repository.saveNotification(childEntities[0])
        assertEquals(1, fakeDao.messages.size)

        // Group summary notification posted alongside
        val summaryRaw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 10000L,
            title = "WhatsApp",
            text = "1 new message",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true,
            messagingStyleMessages = emptyList()
        )
        val summaryEntities = NotificationParser.parseRawData(summaryRaw)
        assertTrue(summaryEntities.isEmpty())

        // Database remains with only the 1 legitimate message
        assertEquals(1, fakeDao.messages.size)
        assertEquals(childId, fakeDao.messages[0].id)
    }

    @Test
    fun test6_senderDeletion_afterOriginalMessageCaptured_preservesCapturedMessageAndRecordsNotice() = runTest {
        // Step 1: Sender sends message, captured in archive
        val originalRaw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|1|alice|1000",
            notificationId = 1,
            notificationTag = "alice",
            postTime = 10000L,
            title = "Alice",
            text = "Sensitive secret info",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "Sensitive secret info", 10000L)
            )
        )
        val originalEntities = NotificationParser.parseRawData(originalRaw)
        assertEquals(1, originalEntities.size)
        val originalId = repository.saveNotification(originalEntities[0])
        assertEquals(1, fakeDao.messages.size)
        assertEquals("Sensitive secret info", fakeDao.messages[0].messageText)
        assertEquals(NotificationMessageEntity.STATUS_CAPTURED, fakeDao.messages[0].status)

        // Step 2: Sender deletes the message in WhatsApp.
        // WhatsApp posts a notification update stating "This message was deleted"
        val deletedRaw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|1|alice|1000",
            notificationId = 1,
            notificationTag = "alice",
            postTime = 15000L,
            title = "Alice",
            text = "This message was deleted",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice",
            isGroupSummary = false,
            messagingStyleMessages = emptyList()
        )
        val deletedEntities = NotificationParser.parseRawData(deletedRaw)
        assertEquals(1, deletedEntities.size)
        assertEquals(NotificationMessageEntity.STATUS_DELETED_NOTICE, deletedEntities[0].status)
        val noticeId = repository.saveNotification(deletedEntities[0])

        // Step 3: Verification
        // Original captured message must be fully PRESERVED
        assertEquals(2, fakeDao.messages.size)
        val preserved = fakeDao.messages.find { it.id == originalId }
        assertNotNull(preserved)
        assertEquals("Sensitive secret info", preserved!!.messageText)
        assertEquals(NotificationMessageEntity.STATUS_DELETED_NOTICE, preserved.status)

        // Deletion notice is recorded without wiping the captured message
        val notice = fakeDao.messages.find { it.id == noticeId }
        assertNotNull(notice)
        assertEquals("This message was deleted", notice!!.messageText)
        assertEquals(NotificationMessageEntity.STATUS_DELETED_NOTICE, notice.status)

        // Subsequent update callback for deletion notice does not duplicate it
        val repeatNoticeId = repository.saveNotification(deletedEntities[0])
        assertEquals(noticeId, repeatNoticeId)
        assertEquals(2, fakeDao.messages.size)
    }

    @Test
    fun test7_instagramNotification_repeatedCallbacks_deduplicated() = runTest {
        val fp = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "sarah_travels",
            senderName = "sarah_travels",
            messageText = "Check this reel!",
            timestamp = 15000L,
            notificationKey = "0|com.instagram.android|505|null|1000",
            postTimeMillis = 15000L,
            isMessagingStyle = true
        )

        val message = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "sarah_travels",
            senderName = "sarah_travels",
            messageText = "Check this reel!",
            timestamp = 15000L,
            postTimeMillis = 15000L,
            notificationKey = "0|com.instagram.android|505|null|1000",
            fingerprint = fp
        )

        val firstId = repository.saveNotification(message)
        assertEquals(1, fakeDao.messages.size)
        assertEquals(1L, firstId)

        // Same Instagram notification callback delivered again
        val secondId = repository.saveNotification(message)
        assertEquals(firstId, secondId)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun test8_instagramAndWhatsApp_identicalText_noCollision() = runTest {
        // Alice on WhatsApp sends "Hey!"
        val waFp = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hey!",
            timestamp = 20000L,
            notificationKey = "0|com.whatsapp|10|null|1000",
            postTimeMillis = 20000L,
            isMessagingStyle = true
        )
        val waMsg = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hey!",
            timestamp = 20000L,
            postTimeMillis = 20000L,
            notificationKey = "0|com.whatsapp|10|null|1000",
            fingerprint = waFp
        )
        val waId = repository.saveNotification(waMsg)

        // Alice on Instagram also sends "Hey!" with identical timestamp
        val igFp = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hey!",
            timestamp = 20000L,
            notificationKey = "0|com.instagram.android|10|null|1000",
            postTimeMillis = 20000L,
            isMessagingStyle = true
        )
        val igMsg = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hey!",
            timestamp = 20000L,
            postTimeMillis = 20000L,
            notificationKey = "0|com.instagram.android|10|null|1000",
            fingerprint = igFp
        )
        val igId = repository.saveNotification(igMsg)

        // Both must be saved independently with distinct IDs
        assertEquals(2, fakeDao.messages.size)
        assertTrue(igId != waId)
        assertEquals(NotificationMessageEntity.PKG_WHATSAPP, fakeDao.messages[0].packageName)
        assertEquals(NotificationMessageEntity.PKG_INSTAGRAM, fakeDao.messages[1].packageName)
    }

    @Test
    fun test9_instagram_twoLegitimateMessages_bothPreserved() = runTest {
        val fp1 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "bob_insta",
            senderName = "bob_insta",
            messageText = "Cool photo",
            timestamp = 10000L,
            notificationKey = "0|com.instagram.android|20|null|1000",
            postTimeMillis = 10000L,
            isMessagingStyle = true
        )
        val msg1 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "bob_insta",
            senderName = "bob_insta",
            messageText = "Cool photo",
            timestamp = 10000L,
            postTimeMillis = 10000L,
            notificationKey = "0|com.instagram.android|20|null|1000",
            fingerprint = fp1
        )
        val id1 = repository.saveNotification(msg1)

        val fp2 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "bob_insta",
            senderName = "bob_insta",
            messageText = "Cool photo",
            timestamp = 50000L,
            notificationKey = "0|com.instagram.android|20|null|1000",
            postTimeMillis = 50000L,
            isMessagingStyle = true
        )
        val msg2 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "bob_insta",
            senderName = "bob_insta",
            messageText = "Cool photo",
            timestamp = 50000L,
            postTimeMillis = 50000L,
            notificationKey = "0|com.instagram.android|20|null|1000",
            fingerprint = fp2
        )
        val id2 = repository.saveNotification(msg2)

        assertEquals(2, fakeDao.messages.size)
        assertTrue(id2 > id1)
        assertEquals("Cool photo", fakeDao.messages[0].messageText)
        assertEquals("Cool photo", fakeDao.messages[1].messageText)
    }

    @Test
    fun test10_instagram_duplicateCallback_sameFingerprint_returnsExistingId() = runTest {
        val fp = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "charlie",
            senderName = "charlie",
            messageText = "Hello from Instagram",
            timestamp = 10000L,
            notificationKey = "key_ig_1",
            postTimeMillis = 10000L
        )
        val msg = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "charlie",
            senderName = "charlie",
            messageText = "Hello from Instagram",
            timestamp = 10000L,
            postTimeMillis = 10000L,
            notificationKey = "key_ig_1",
            fingerprint = fp
        )
        val firstId = repository.saveNotification(msg)
        val secondId = repository.saveNotification(msg.copy(id = 0))

        assertEquals("Duplicate callback must return original record id", firstId, secondId)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun test11_instagram_identicalMessagesAtDifferentTimes_areBothPreserved() = runTest {
        val fp1 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "diana",
            senderName = "diana",
            messageText = "See you soon!",
            timestamp = 20000L,
            notificationKey = "key_ig_update",
            postTimeMillis = 20000L,
            isMessagingStyle = false
        )
        val msg1 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "diana",
            senderName = "diana",
            messageText = "See you soon!",
            timestamp = 20000L,
            postTimeMillis = 20000L,
            notificationKey = "key_ig_update",
            fingerprint = fp1
        )
        val id1 = repository.saveNotification(msg1)

        // Two seconds later the contact legitimately sends the same text again.
        val fp2 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "diana",
            senderName = "diana",
            messageText = "See you soon!",
            timestamp = 22000L,
            notificationKey = "key_ig_update",
            postTimeMillis = 22000L,
            isMessagingStyle = false
        )
        val msg2 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "diana",
            senderName = "diana",
            messageText = "See you soon!",
            timestamp = 22000L,
            postTimeMillis = 22000L,
            notificationKey = "key_ig_update",
            fingerprint = fp2
        )
        val id2 = repository.saveNotification(msg2)

        assertTrue("A different captured event must not be collapsed by a text/time window", id2 > id1)
        assertEquals(2, fakeDao.messages.size)
    }

    @Test
    fun test12_instagram_and_whatsapp_sameTextAndTimestamp_bothStoredDistinctly() = runTest {
        val waFp = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Shared Contact",
            senderName = "Shared Contact",
            messageText = "Hi!",
            timestamp = 30000L,
            notificationKey = "wa_key_10",
            postTimeMillis = 30000L
        )
        val waMsg = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Shared Contact",
            senderName = "Shared Contact",
            messageText = "Hi!",
            timestamp = 30000L,
            postTimeMillis = 30000L,
            notificationKey = "wa_key_10",
            fingerprint = waFp
        )
        val waId = repository.saveNotification(waMsg)

        val igFp = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "Shared Contact",
            senderName = "Shared Contact",
            messageText = "Hi!",
            timestamp = 30000L,
            notificationKey = "ig_key_10",
            postTimeMillis = 30000L
        )
        val igMsg = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            conversationTitle = "Shared Contact",
            senderName = "Shared Contact",
            messageText = "Hi!",
            timestamp = 30000L,
            postTimeMillis = 30000L,
            notificationKey = "ig_key_10",
            fingerprint = igFp
        )
        val igId = repository.saveNotification(igMsg)

        assertEquals(2, fakeDao.messages.size)
        assertTrue(waId != igId)
        assertEquals(NotificationMessageEntity.PKG_WHATSAPP, fakeDao.messages[0].packageName)
        assertEquals(NotificationMessageEntity.PKG_INSTAGRAM, fakeDao.messages[1].packageName)
    }

    @Test
    fun deduplication_preservesConsecutiveIdenticalMessagesWithDifferentTimestamps() = runTest {
        val fp1 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "Yes",
            timestamp = 10000L,
            notificationKey = "key_bob",
            postTimeMillis = 10500L,
            isMessagingStyle = true
        )
        val msg1 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "Yes",
            timestamp = 10000L,
            postTimeMillis = 10500L,
            notificationKey = "key_bob",
            fingerprint = fp1
        )
        val id1 = repository.saveNotification(msg1)

        val fp2 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "Yes",
            timestamp = 13000L,
            notificationKey = "key_bob",
            postTimeMillis = 13500L,
            isMessagingStyle = true
        )
        val msg2 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "Yes",
            timestamp = 13000L,
            postTimeMillis = 13500L,
            notificationKey = "key_bob",
            fingerprint = fp2
        )
        val id2 = repository.saveNotification(msg2)

        // Both messages must be saved because they have distinct message timestamps
        assertEquals(2, fakeDao.messages.size)
        assertTrue(id1 != id2)
    }

    @Test
    fun saveNotification_consecutiveEmojiMessages_withinSeconds_bothSaved() = runTest {
        // Standard notification (no messagingStyle, timestamp defaults to postTime)
        // Two consecutive emojis sent 2.5 seconds apart
        val fp1 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "❤️",
            timestamp = 10000L,
            notificationKey = "key_alice",
            postTimeMillis = 10000L,
            isMessagingStyle = false
        )
        val msg1 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "❤️",
            timestamp = 10000L,
            postTimeMillis = 10000L,
            notificationKey = "key_alice",
            fingerprint = fp1
        )
        val id1 = repository.saveNotification(msg1)
        assertTrue(id1 > 0)

        val fp2 = NotificationMessageEntity.generateFingerprint(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "❤️",
            timestamp = 12500L,
            notificationKey = "key_alice",
            postTimeMillis = 12500L,
            isMessagingStyle = false
        )
        val msg2 = NotificationMessageEntity(
            id = 0,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "❤️",
            timestamp = 12500L,
            postTimeMillis = 12500L,
            notificationKey = "key_alice",
            fingerprint = fp2
        )
        val id2 = repository.saveNotification(msg2)
        assertTrue(id2 > 0)

        // Both messages must be saved and have different fingerprints
        assertEquals(2, fakeDao.messages.size)
        assertTrue(id1 != id2)
        assertTrue(fp1 != fp2)
    }

    @Test
    fun saveNotification_consecutiveMessagesWithDynamicTitleCounters_savedUnderSameConversation() = runTest {
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|701|null|1000",
            notificationId = 701,
            notificationTag = null,
            postTime = 20000L,
            title = "Alice (2 messages)",
            text = "Time milega aaun?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val entities1 = NotificationParser.parseRawData(raw1)
        assertEquals(1, entities1.size)
        assertEquals("Alice", entities1[0].conversationTitle)
        val id1 = repository.saveNotification(entities1[0])
        assertTrue(id1 > 0)

        val raw2 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|702|null|1000",
            notificationId = 702,
            notificationTag = null,
            postTime = 23000L,
            title = "Alice (3 new messages)",
            text = "Kal lunch ka kya karna he?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val entities2 = NotificationParser.parseRawData(raw2)
        assertEquals(1, entities2.size)
        assertEquals("Alice", entities2[0].conversationTitle)
        val id2 = repository.saveNotification(entities2[0])
        assertTrue(id2 > 0)

        assertEquals(2, fakeDao.messages.size)
        assertEquals("Alice", fakeDao.messages[0].conversationTitle)
        assertEquals("Alice", fakeDao.messages[1].conversationTitle)
    }

    @Test
    fun testSummaryAndMessagingStylePairDeduplicatedWithoutDuplicateRecord() = runTest {
        // Callback 1: Summary notification without tag
        val summaryEntity = NotificationMessageEntity(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Hello",
            timestamp = 1792003704975L,
            postTimeMillis = 1792003704975L,
            notificationKey = "0|com.whatsapp|1|null|10221",
            notificationTag = null,
            fingerprint = "summary_fp"
        )
        val id1 = repository.saveNotification(summaryEntity)
        assertEquals(1, fakeDao.messages.size)
        assertEquals(id1, fakeDao.messages[0].id)

        // Callback 2: MessagingStyle child notification with tag and authoritative timestamp (7ms later)
        val messagingEntity = NotificationMessageEntity(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Hello",
            timestamp = 1792003704000L,
            postTimeMillis = 1792003704954L,
            notificationKey = "0|com.whatsapp|1|3p50Q5hh|10221",
            notificationTag = "3p50Q5hh",
            fingerprint = "messaging_fp"
        )
        val id2 = repository.saveNotification(messagingEntity)

        // Must deduplicate to the same ID without creating a duplicate record
        assertEquals(id1, id2)
        assertEquals(1, fakeDao.messages.size)
        // Authoritative MessagingStyle metadata should be preserved
        assertEquals("3p50Q5hh", fakeDao.messages[0].notificationTag)
        assertEquals(1792003704000L, fakeDao.messages[0].timestamp)
    }

    @Test
    fun testConversationDetailBase64UrlSafeEncodingAndDecoding() {
        val testTitles = listOf(
            "+92 300 1234567",
            "Work / Personal Group",
            "Kal lunch ka kya karna he?",
            "Alice & Bob",
            "Family #1 ❤️"
        )

        for (title in testTitles) {
            val route = com.wamemory.app.ui.navigation.Screen.ConversationDetail.createRoute(title)
            val param = route.removePrefix("conversation_detail/")
            // Ensure no dangerous characters for Navigation Compose route path
            assertFalse("Route param must not contain slash: $param", param.contains("/"))
            assertFalse("Route param must not contain question mark: $param", param.contains("?"))
            assertFalse("Route param must not contain plus: $param", param.contains("+"))

            val decoded = com.wamemory.app.ui.navigation.Screen.ConversationDetail.decodeTitle(param)
            assertEquals("Decoded title must match original title exactly", title, decoded)
        }
    }

    @Test
    fun testRegression_firstNotification_hello_storedOnce() = runTest {
        // At 11:11, WhatsApp sends a notification containing HELLO
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|null|1000",
            notificationId = 1,
            notificationTag = null,
            postTime = 1672531860000L, // 11:11:00
            title = "Alice",
            text = "HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "HELLO", 1672531860000L)
            )
        )
        val entities = NotificationParser.parseRawData(raw1)
        assertEquals(1, entities.size)

        val id = repository.saveNotification(entities[0])
        assertTrue(id > 0)
        assertEquals(1, fakeDao.messages.size)
        assertEquals("HELLO", fakeDao.messages[0].messageText)
        assertEquals("Alice", fakeDao.messages[0].conversationTitle)
        assertEquals("Alice", fakeDao.messages[0].senderName)
    }

    @Test
    fun testRegression_updatedNotification_helloAndHi_onlyHiInserted() = runTest {
        // 1. At 11:11, WhatsApp sends notification containing HELLO
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|alice_tag|1000",
            notificationId = 1,
            notificationTag = "alice_tag",
            postTime = 1672531865000L, // 11:11:05
            title = "Alice",
            text = "HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "HELLO", 1672531860000L) // 11:11:00
            )
        )
        val entities1 = NotificationParser.parseRawData(raw1)
        val firstSaveIds = repository.saveNotifications(entities1)
        assertEquals(1, firstSaveIds.size)
        val helloId = firstSaveIds[0]
        assertEquals(1, fakeDao.messages.size)
        assertEquals("HELLO", fakeDao.messages[0].messageText)

        // 2. At 11:13, WhatsApp sends an updated notification containing both HELLO and hi
        val raw2 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|alice_tag|1000",
            notificationId = 1,
            notificationTag = "alice_tag",
            postTime = 1672531985000L, // 11:13:05
            title = "Alice (2 new messages)",
            text = "hi",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "HELLO", 1672531860000L), // replayed message
                ParsedMessagingMessage("Alice", "hi", 1672531980000L)      // new message
            )
        )
        val entities2 = NotificationParser.parseRawData(raw2)
        assertEquals(2, entities2.size)

        val secondSaveIds = repository.saveNotifications(entities2)
        assertEquals(2, secondSaveIds.size)
        // The replayed HELLO must resolve to the existing ID
        assertEquals("Replayed HELLO must return existing ID", helloId, secondSaveIds[0])
        // The new hi must be assigned a new ID
        assertTrue("New hi must have a new ID", secondSaveIds[1] > helloId)

        // Database must contain exactly 2 rows: HELLO and hi
        assertEquals(2, fakeDao.messages.size)
        assertEquals("HELLO", fakeDao.messages[0].messageText)
        assertEquals("hi", fakeDao.messages[1].messageText)
        assertEquals("Alice", fakeDao.messages[0].conversationTitle)
        assertEquals("Alice", fakeDao.messages[1].conversationTitle)
    }

    @Test
    fun testRegression_sameNotificationDeliveredTwice_noDuplicateRows() = runTest {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|2|null|1000",
            notificationId = 2,
            notificationTag = null,
            postTime = 1672531860000L,
            title = "Bob",
            text = "Are you ready?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Bob", "Are you ready?", 1672531860000L)
            )
        )
        val entities = NotificationParser.parseRawData(raw)
        val id1 = repository.saveNotification(entities[0])
        val id2 = repository.saveNotification(entities[0])

        assertEquals(id1, id2)
        assertEquals(1, fakeDao.messages.size)
        assertEquals("Are you ready?", fakeDao.messages[0].messageText)
    }

    @Test
    fun sameCallbackParsedAsFallbackThenMessagingStyle_storesOnlyOneRecord() = runTest {
        // WhatsApp can update the same StatusBarNotification from a basic payload to
        // MessagingStyle. The message timestamp may be more precise than postTime, so
        // this specifically verifies the event-level database identity.
        val fallback = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|42|alice|1000",
            notificationId = 42,
            notificationTag = "alice",
            postTime = 1672531861000L,
            title = "Alice",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val messagingStyle = fallback.copy(
            messagingStyleMessages = listOf(ParsedMessagingMessage("Alice", "hello", 1672531860000L))
        )

        val fallbackEntity = NotificationParser.parseRawData(fallback).single()
        val messagingEntity = NotificationParser.parseRawData(messagingStyle).single()
        assertFalse("The two parser shapes intentionally have different message timestamps", fallbackEntity.fingerprint == messagingEntity.fingerprint)
        assertEquals("They identify the same captured notification event", fallbackEntity.captureFingerprint, messagingEntity.captureFingerprint)

        val firstId = repository.saveNotification(fallbackEntity)
        val secondId = repository.saveNotification(messagingEntity)

        assertEquals(firstId, secondId)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun sameNotificationWithTwoIdenticalMessages_preservesBothOccurrences() = runTest {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|43|alice|1000",
            notificationId = 43,
            notificationTag = "alice",
            postTime = 1672531865000L,
            title = "Alice",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "hello", 1672531860000L),
                ParsedMessagingMessage("Alice", "hello", 1672531861000L)
            )
        )

        val ids = repository.saveNotifications(NotificationParser.parseRawData(raw))

        assertEquals(2, ids.distinct().size)
        assertEquals(2, fakeDao.messages.size)
        assertTrue(fakeDao.messages[0].captureFingerprint != fakeDao.messages[1].captureFingerprint)
    }

    @Test
    fun testRegression_twoLegitimateHelloMessages_differentTimes_bothPreserved() = runTest {
        // Alice sends HELLO at 11:11
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|null|1000",
            notificationId = 1,
            notificationTag = null,
            postTime = 1672531860000L, // 11:11:00
            title = "Alice",
            text = "HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "HELLO", 1672531860000L)
            )
        )
        val entities1 = NotificationParser.parseRawData(raw1)
        val id1 = repository.saveNotification(entities1[0])

        // Alice sends HELLO again at 11:13 as a legitimate separate message
        val raw2 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|null|1000",
            notificationId = 1,
            notificationTag = null,
            postTime = 1672531980000L, // 11:13:00
            title = "Alice",
            text = "HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "HELLO", 1672531980000L)
            )
        )
        val entities2 = NotificationParser.parseRawData(raw2)
        val id2 = repository.saveNotification(entities2[0])

        assertTrue("Second legitimate message must have a new ID", id2 > id1)
        assertEquals("Both messages must be preserved in the database", 2, fakeDao.messages.size)
        assertEquals("HELLO", fakeDao.messages[0].messageText)
        assertEquals("HELLO", fakeDao.messages[1].messageText)
        assertEquals(1672531860000L, fakeDao.messages[0].timestamp)
        assertEquals(1672531980000L, fakeDao.messages[1].timestamp)
    }

    @Test
    fun testRegression_identicalMessages_differentConversations_bothPreserved() = runTest {
        // Alice sends HELLO at 11:11
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|alice|1000",
            notificationId = 1,
            notificationTag = "alice",
            postTime = 1672531860000L,
            title = "Alice",
            text = "HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "HELLO", 1672531860000L)
            )
        )
        val entities1 = NotificationParser.parseRawData(raw1)
        val id1 = repository.saveNotification(entities1[0])

        // Bob sends HELLO at 11:11 in a different conversation
        val raw2 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|2|bob|1000",
            notificationId = 2,
            notificationTag = "bob",
            postTime = 1672531860000L,
            title = "Bob",
            text = "HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Bob", "HELLO", 1672531860000L)
            )
        )
        val entities2 = NotificationParser.parseRawData(raw2)
        val id2 = repository.saveNotification(entities2[0])

        assertTrue(id2 != id1)
        assertEquals(2, fakeDao.messages.size)
        assertEquals("Alice", fakeDao.messages[0].conversationTitle)
        assertEquals("Bob", fakeDao.messages[1].conversationTitle)
        assertEquals("HELLO", fakeDao.messages[0].messageText)
        assertEquals("HELLO", fakeDao.messages[1].messageText)
    }

    @Test
    fun testRegression_groupMessages_differentSenders_correctSenderRetained() = runTest {
        // Group chat "Project Team"
        // Alice sends "HELLO" at 11:11
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|10|team|1000",
            notificationId = 10,
            notificationTag = "team",
            postTime = 1672531860000L,
            title = "Project Team",
            text = "Alice: HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Project Team",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "HELLO", 1672531860000L)
            )
        )
        val entities1 = NotificationParser.parseRawData(raw1)
        val id1 = repository.saveNotification(entities1[0])

        // In same group chat "Project Team", Charlie sends "HELLO" at 11:12
        val raw2 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|10|team|1000",
            notificationId = 10,
            notificationTag = "team",
            postTime = 1672531920000L,
            title = "Project Team",
            text = "Charlie: HELLO",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Project Team",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Charlie", "HELLO", 1672531920000L)
            )
        )
        val entities2 = NotificationParser.parseRawData(raw2)
        val id2 = repository.saveNotification(entities2[0])

        assertTrue("Different senders in group must both be preserved", id2 != id1)
        assertEquals(2, fakeDao.messages.size)
        assertEquals("Project Team", fakeDao.messages[0].conversationTitle)
        assertEquals("Project Team", fakeDao.messages[1].conversationTitle)
        assertEquals("Alice", fakeDao.messages[0].senderName)
        assertEquals("Charlie", fakeDao.messages[1].senderName)
        assertTrue(fakeDao.messages[0].isGroup)
        assertTrue(fakeDao.messages[1].isGroup)
    }

    // ==========================================
    // Specific Regression Tests Requested
    // ==========================================

    @Test
    fun regression1_oneNotification_processedTwice_onlyOneRecord() = runTest {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|tag_dani|10221",
            notificationId = 1,
            notificationTag = "tag_dani",
            postTime = 1792003450184L,
            title = "Dani",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Dani", "hello", 1792003450000L))
        )
        val entities = NotificationParser.parseRawData(raw)
        val firstSaveIds = repository.saveNotifications(entities)
        assertEquals(1, fakeDao.messages.size)
        val originalId = firstSaveIds[0]

        // Replay/second delivery of identical notification
        val secondSaveIds = repository.saveNotifications(entities)
        assertEquals(1, fakeDao.messages.size)
        assertEquals(originalId, secondSaveIds[0])
    }

    @Test
    fun regression2_updatedNotification_withHistory_storesOnlyNewMessage() = runTest {
        // First delivery: only "hello"
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|tag_dani|10221",
            notificationId = 1,
            notificationTag = "tag_dani",
            postTime = 1792003450184L,
            title = "Dani",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Dani", "hello", 1792003450000L))
        )
        val firstIds = repository.saveNotifications(NotificationParser.parseRawData(raw1))
        assertEquals(1, fakeDao.messages.size)
        assertEquals("hello", fakeDao.messages[0].messageText)

        // Updated notification: contains historical "hello" + new "hi"
        val raw2 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|tag_dani|10221",
            notificationId = 1,
            notificationTag = "tag_dani",
            postTime = 1792003455184L,
            title = "Dani",
            text = "hi",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Dani", "hello", 1792003450000L),
                ParsedMessagingMessage("Dani", "hi", 1792003455000L)
            )
        )
        val secondIds = repository.saveNotifications(NotificationParser.parseRawData(raw2))
        assertEquals(2, fakeDao.messages.size)
        assertEquals(firstIds[0], secondIds[0]) // First message re-used existing ID
        assertEquals("hello", fakeDao.messages[0].messageText)
        assertEquals("hi", fakeDao.messages[1].messageText)
    }

    @Test
    fun regression3_twoLegitimateHelloMessages_sentSeparately_preserveBoth() = runTest {
        // Message 1: "hello" at 2:00:00 PM
        val raw1 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|tag_dani|10221",
            notificationId = 1,
            notificationTag = "tag_dani",
            postTime = 1792003450180L,
            title = "Dani",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Dani", "hello", 1792003450000L))
        )
        val id1 = repository.saveNotifications(NotificationParser.parseRawData(raw1))[0]
        assertEquals(1, fakeDao.messages.size)

        // Message 2: legitimate second "hello" sent separately at 2:00:05 PM
        val raw2 = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|tag_dani|10221",
            notificationId = 1,
            notificationTag = "tag_dani",
            postTime = 1792003455180L,
            title = "Dani",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Dani", "hello", 1792003450000L),
                ParsedMessagingMessage("Dani", "hello", 1792003455000L)
            )
        )
        val id2List = repository.saveNotifications(NotificationParser.parseRawData(raw2))
        assertEquals(2, fakeDao.messages.size)
        assertEquals(id1, id2List[0])
        val id2 = id2List[1]
        assertTrue("Legitimate separate message must be assigned a new record ID", id2 != id1)
        assertEquals("hello", fakeDao.messages[0].messageText)
        assertEquals("hello", fakeDao.messages[1].messageText)
        assertEquals(1792003450000L, fakeDao.messages[0].timestamp)
        assertEquals(1792003455000L, fakeDao.messages[1].timestamp)
    }

    @Test
    fun regression4_twoContacts_sendIdenticalText_preserveBoth() = runTest {
        // Dani sends "hello"
        val rawDani = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|tag_dani|10221",
            notificationId = 1,
            notificationTag = "tag_dani",
            postTime = 1792003450000L,
            title = "Dani",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Dani", "hello", 1792003450000L))
        )
        val idDani = repository.saveNotifications(NotificationParser.parseRawData(rawDani))[0]

        // Alice also sends "hello" at the same time
        val rawAlice = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|2|tag_alice|10221",
            notificationId = 2,
            notificationTag = "tag_alice",
            postTime = 1792003450000L,
            title = "Alice",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Alice", "hello", 1792003450000L))
        )
        val idAlice = repository.saveNotifications(NotificationParser.parseRawData(rawAlice))[0]

        assertTrue("Different contacts sending same text must have separate record IDs", idDani != idAlice)
        assertEquals(2, fakeDao.messages.size)
        assertEquals("Dani", fakeDao.messages[0].conversationTitle)
        assertEquals("Alice", fakeDao.messages[1].conversationTitle)
        assertEquals("hello", fakeDao.messages[0].messageText)
        assertEquals("hello", fakeDao.messages[1].messageText)
    }

    @Test
    fun regression5_concurrentProcessing_ofSameEvent_noDuplicateInsertion() = runTest {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|tag_dani|10221",
            notificationId = 1,
            notificationTag = "tag_dani",
            postTime = 1792003450184L,
            title = "Dani",
            text = "hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Dani", "hello", 1792003450000L))
        )
        val entity = NotificationParser.parseRawData(raw)[0]

        // Run 10 concurrent saves of the exact same event
        val jobs = (1..10).map {
            async {
                repository.saveNotification(entity)
            }
        }
        val results = jobs.awaitAll()

        assertEquals(1, fakeDao.messages.size)
        val expectedId = fakeDao.messages[0].id
        for (resId in results) {
            assertEquals(expectedId, resId)
        }
    }

    @Test
    fun regression6_groupSummary_andChildNotification_doNotCreateDuplicates() = runTest {
        // Subcase A: Tagged child notification arrives first, untagged summary arrives 38ms later
        val taggedChildA = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n|10221",
            notificationId = 1,
            notificationTag = "3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n",
            postTime = 1792003450184L,
            title = "Dani",
            text = "Hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Dani", "Hello", 1792003450000L))
        )
        val untaggedSummaryA = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|null|10221",
            notificationId = 1,
            notificationTag = null,
            postTime = 1792003450222L,
            title = "Dani",
            text = "Hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = emptyList()
        )

        val idTaggedA = repository.saveNotifications(NotificationParser.parseRawData(taggedChildA))[0]
        assertEquals(1, fakeDao.messages.size)

        val idSummaryA = repository.saveNotifications(NotificationParser.parseRawData(untaggedSummaryA))[0]
        assertEquals("Untagged summary must be deduplicated into existing tagged child", 1, fakeDao.messages.size)
        assertEquals(idTaggedA, idSummaryA)

        // Subcase B: Untagged summary arrives first, tagged child arrives 21ms later
        val untaggedSummaryB = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|null|10221",
            notificationId = 1,
            notificationTag = null,
            postTime = 1792003704975L,
            title = "Dani",
            text = "How are you?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = emptyList()
        )
        val taggedChildB = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n|10221",
            notificationId = 1,
            notificationTag = "3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n",
            postTime = 1792003704954L,
            title = "Dani",
            text = "How are you?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Dani",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Dani", "How are you?", 1792003704000L))
        )

        val idSummaryB = repository.saveNotifications(NotificationParser.parseRawData(untaggedSummaryB))[0]
        assertEquals(2, fakeDao.messages.size)

        val idTaggedB = repository.saveNotifications(NotificationParser.parseRawData(taggedChildB))[0]
        assertEquals("Tagged child must upgrade untagged summary and not create duplicate", 2, fakeDao.messages.size)
        assertEquals(idSummaryB, idTaggedB)
        // Verify authoritative metadata was upgraded onto the existing record
        val upgradedMsg = fakeDao.messages.find { it.id == idSummaryB }
        assertNotNull(upgradedMsg)
        assertEquals("3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n", upgradedMsg?.notificationTag)
        assertEquals(1792003704000L, upgradedMsg?.timestamp)
    }

    @Test
    fun regression7_databaseCleanup_mergesExistingDuplicates_andPreservesHistory() = runTest {
        // Manually populate FakeNotificationDao with the exact 4 duplicate Hello records from wamemory_db
        fakeDao.messages.clear()
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 15,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "Hello",
                timestamp = 1792003450000L,
                postTimeMillis = 1792003450184L,
                notificationTag = "3p50Q5hh+\n",
                notificationKey = "0|com.whatsapp|1|3p50Q5hh+\n|10221"
            )
        )
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 16,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "Hello",
                timestamp = 1792003450222L,
                postTimeMillis = 1792003450222L,
                notificationTag = null,
                notificationKey = "0|com.whatsapp|1|null|10221"
            )
        )
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 17,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "Hello",
                timestamp = 1792003704975L,
                postTimeMillis = 1792003704975L,
                notificationTag = null,
                notificationKey = "0|com.whatsapp|1|null|10221"
            )
        )
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 18,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "Hello",
                timestamp = 1792003704000L,
                postTimeMillis = 1792003704954L,
                notificationTag = "3p50Q5hh+\n",
                notificationKey = "0|com.whatsapp|1|3p50Q5hh+\n|10221"
            )
        )
        assertEquals(4, fakeDao.messages.size)

        val report = repository.cleanupExistingDuplicatesAndNoise()
        assertEquals("Two duplicates must be cleaned up", 2, report.duplicatePairs.size)
        assertEquals("Exactly the two legitimate messages must remain", 2, fakeDao.messages.size)
        // Verify the tagged records were retained
        assertTrue(fakeDao.messages.any { it.id == 15L && it.notificationTag == "3p50Q5hh+\n" })
        assertTrue(fakeDao.messages.any { it.id == 18L && it.notificationTag == "3p50Q5hh+\n" })
    }

    @Test
    fun saveNotification_withGenericFallbackTitle_resolvesToRealContactViaNotificationTag() = runTest {
        // Existing message in DB from Muhammad Suleman with tag
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 100,
                packageName = "com.whatsapp",
                conversationTitle = "Muhammad Suleman",
                senderName = "Muhammad Suleman",
                messageText = "Hello",
                timestamp = 1792000000000L,
                postTimeMillis = 1792000000000L,
                notificationTag = "UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n",
                notificationKey = "0|com.whatsapp|1|UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n|10221"
            )
        )

        // Outgoing reply arrives with fallback title "WhatsApp Chat" and sender "You"
        val replyEntity = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "WhatsApp Chat",
            senderName = "You",
            messageText = "Kl centre jaana ha... kl isko chk krunga",
            timestamp = 1792000060000L,
            postTimeMillis = 1792000060000L,
            notificationTag = "UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n",
            notificationKey = "0|com.whatsapp|1|UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n|10221"
        )

        val insertedId = repository.saveNotification(replyEntity)
        val saved = fakeDao.messages.find { it.id == insertedId }
        assertNotNull(saved)
        assertEquals(
            "Generic 'WhatsApp Chat' must be resolved to 'Muhammad Suleman' via notificationTag",
            "Muhammad Suleman",
            saved?.conversationTitle
        )
    }

    @Test
    fun cleanupExistingDuplicatesAndNoise_migratesOrphanedGenericWhatsAppChatToRealContact() = runTest {
        // Contact's earlier message
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 200,
                packageName = "com.whatsapp",
                conversationTitle = "Muhammad Suleman",
                senderName = "Muhammad Suleman",
                messageText = "Ache se inhe",
                timestamp = 1792000000000L,
                postTimeMillis = 1792000000000L,
                notificationTag = "UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n",
                notificationKey = "0|com.whatsapp|1|UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n|10221"
            )
        )

        // Orphaned message sitting in DB under "WhatsApp Chat"
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 201,
                packageName = "com.whatsapp",
                conversationTitle = "WhatsApp Chat",
                senderName = "You",
                messageText = "Kl centre jaana ha... kl isko chk krunga",
                timestamp = 1792000030000L,
                postTimeMillis = 1792000030000L,
                notificationTag = "UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n",
                notificationKey = "0|com.whatsapp|1|UDGgPoxEb/4hfeMrYBvNzVm1YaCsMop2GXHSSijewPw=\n|10221"
            )
        )

        assertEquals("WhatsApp Chat", fakeDao.messages.find { it.id == 201L }?.conversationTitle)

        // Run cleanup
        repository.cleanupExistingDuplicatesAndNoise()

        // Verify message 201 was updated to "Muhammad Suleman"
        val migrated = fakeDao.messages.find { it.id == 201L }
        assertNotNull(migrated)
        assertEquals(
            "Orphaned message must be migrated from 'WhatsApp Chat' to 'Muhammad Suleman'",
            "Muhammad Suleman",
            migrated?.conversationTitle
        )
        // Verify no messages remain under "WhatsApp Chat"
        assertFalse(fakeDao.messages.any { it.conversationTitle == "WhatsApp Chat" })
    }

    @Test
    fun twoLegitimateIdenticalMessages_500msApart_distinctAuthoritativeTimestamps_preserveBoth() = runTest {
        // Two separate "Hi" messages sent 500 ms apart, both with authoritative WhatsApp server timestamps
        val msg1 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hi",
            timestamp = 1792000000100L,
            postTimeMillis = 1792000000200L,
            notificationTag = "alice_tag\n",
            notificationKey = "0|com.whatsapp|1|alice_tag\n|10221"
        )
        val msg2 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Hi",
            timestamp = 1792000000600L, // 500 ms later
            postTimeMillis = 1792000000700L,
            notificationTag = "alice_tag\n",
            notificationKey = "0|com.whatsapp|1|alice_tag\n|10221"
        )

        val id1 = repository.saveNotification(msg1)
        val id2 = repository.saveNotification(msg2)

        assertTrue(id1 > 0)
        assertTrue(id2 > 0)
        assertFalse("Two legitimate messages with distinct authoritative timestamps must not be merged", id1 == id2)
        assertEquals("Both messages must be preserved in database", 2, fakeDao.messages.size)
    }

    @Test
    fun childAndSummaryCallbacks_crossingOneSecondBoundary_areDeduplicated() = runTest {
        // Child notification arrived at postTime 1000 with authoritative server timestamp 950
        val child = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "See you tomorrow",
            timestamp = 1792000000950L,
            postTimeMillis = 1792000001000L,
            notificationTag = "bob_tag\n",
            notificationKey = "0|com.whatsapp|1|bob_tag\n|10221"
        )
        // Group summary notification arrives 1.5 seconds later (crossing 1-second boundary) with fallback timestamp
        val summary = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "See you tomorrow",
            timestamp = 1792000002500L, // fallback postTime
            postTimeMillis = 1792000002500L,
            notificationTag = null, // summary is untagged
            notificationKey = "0|com.whatsapp|0|null|10221"
        )

        val childId = repository.saveNotification(child)
        val summaryId = repository.saveNotification(summary)

        assertEquals("Child and summary crossing 1s boundary must deduplicate to single record", childId, summaryId)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun fallbackArrivingBeforeAuthoritative_upgradesRecordWithAuthoritativeMetadata() = runTest {
        // Untagged fallback record arrives first
        val fallback = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Charlie",
            senderName = "Charlie",
            messageText = "Testing upgrade",
            timestamp = 1792000001000L,
            postTimeMillis = 1792000001000L,
            notificationTag = null,
            notificationKey = "0|com.whatsapp|0|null|10221"
        )
        val id1 = repository.saveNotification(fallback)

        // Tagged authoritative child arrives second
        val authoritative = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Charlie",
            senderName = "Charlie",
            messageText = "Testing upgrade",
            timestamp = 1792000000800L, // authoritative server timestamp
            postTimeMillis = 1792000001200L,
            notificationTag = "charlie_tag\n",
            notificationKey = "0|com.whatsapp|1|charlie_tag\n|10221"
        )
        val id2 = repository.saveNotification(authoritative)

        assertEquals("Authoritative arrival must match existing record", id1, id2)
        assertEquals("Only one record must exist in DB", 1, fakeDao.messages.size)

        val stored = fakeDao.messages.first()
        assertEquals("Stored record must be upgraded to authoritative timestamp", 1792000000800L, stored.timestamp)
        assertEquals("Stored record must be upgraded with tag", "charlie_tag\n", stored.notificationTag)
    }

    @Test
    fun authoritativeArrivingBeforeFallback_preservesAuthoritativeAndIgnoresFallback() = runTest {
        // Tagged authoritative child arrives first
        val authoritative = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "David",
            senderName = "David",
            messageText = "Meeting now",
            timestamp = 1792000000800L,
            postTimeMillis = 1792000001000L,
            notificationTag = "david_tag\n",
            notificationKey = "0|com.whatsapp|1|david_tag\n|10221"
        )
        val id1 = repository.saveNotification(authoritative)

        // Untagged summary arrives second
        val summary = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "David",
            senderName = "David",
            messageText = "Meeting now",
            timestamp = 1792000001500L,
            postTimeMillis = 1792000001500L,
            notificationTag = null,
            notificationKey = "0|com.whatsapp|0|null|10221"
        )
        val id2 = repository.saveNotification(summary)

        assertEquals("Summary must return authoritative record id", id1, id2)
        assertEquals(1, fakeDao.messages.size)

        val stored = fakeDao.messages.first()
        assertEquals(1792000000800L, stored.timestamp)
        assertEquals("david_tag\n", stored.notificationTag)
    }

    @Test
    fun differentContacts_sendingIdenticalMessage_bothPreserved() = runTest {
        val msgAlice = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Happy Birthday!",
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L,
            notificationTag = "alice_tag\n",
            notificationKey = "0|com.whatsapp|1|alice_tag\n|10221"
        )
        val msgBob = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "Happy Birthday!",
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L,
            notificationTag = "bob_tag\n",
            notificationKey = "0|com.whatsapp|1|bob_tag\n|10221"
        )

        val id1 = repository.saveNotification(msgAlice)
        val id2 = repository.saveNotification(msgBob)

        assertFalse("Messages from different contacts must never be merged", id1 == id2)
        assertEquals(2, fakeDao.messages.size)
    }

    @Test
    fun missingOrMalformedMetadata_doesNotMergeUnrelatedMessages() = runTest {
        val valid = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Emma",
            senderName = "Emma",
            messageText = "Hello",
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L
        )
        val missingConv = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "", // missing conversation title
            senderName = "Emma",
            messageText = "Hello",
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L
        )
        val missingText = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Emma",
            senderName = "Emma",
            messageText = "", // missing text
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L
        )

        assertFalse(NotificationRepository.isCorrelatedDuplicate(valid, missingConv))
        assertFalse(NotificationRepository.isCorrelatedDuplicate(valid, missingText))
    }

    @Test
    fun cleanupDryRun_reportsProposalsWithoutDeleting_andRepeatedCleanupIsIdempotent() = runTest {
        // Seed 1 authoritative and 1 duplicate summary
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 501,
                packageName = "com.whatsapp",
                conversationTitle = "Frank",
                senderName = "Frank",
                messageText = "Good morning",
                timestamp = 1792000000800L,
                postTimeMillis = 1792000001000L,
                notificationTag = "frank_tag\n",
                notificationKey = "0|com.whatsapp|1|frank_tag\n|10221"
            )
        )
        fakeDao.messages.add(
            NotificationMessageEntity(
                id = 502,
                packageName = "com.whatsapp",
                conversationTitle = "Frank",
                senderName = "Frank",
                messageText = "Good morning",
                timestamp = 1792000001500L,
                postTimeMillis = 1792000001500L,
                notificationTag = null,
                notificationKey = "0|com.whatsapp|0|null|10221"
            )
        )
        assertEquals(2, fakeDao.messages.size)

        // 1. Dry run
        val dryRunReport = repository.cleanupExistingDuplicatesAndNoise(dryRun = true)
        assertTrue(dryRunReport.isDryRun)
        assertEquals("Dry run must report 1 duplicate proposal", 1, dryRunReport.duplicatePairs.size)
        assertEquals("Frank", dryRunReport.duplicatePairs.first().conversationTitle)
        assertEquals(502L, dryRunReport.duplicatePairs.first().duplicateId)
        assertEquals(501L, dryRunReport.duplicatePairs.first().retainedId)
        assertEquals("Database must not be altered during dry run", 2, fakeDao.messages.size)

        // 2. Real cleanup
        val realReport = repository.cleanupExistingDuplicatesAndNoise(dryRun = false)
        assertFalse(realReport.isDryRun)
        assertEquals(1, realReport.duplicatePairs.size)
        assertEquals("Duplicate must be deleted", 1, fakeDao.messages.size)
        assertEquals("Retained message must be id 501", 501L, fakeDao.messages.first().id)

        // 3. Repeated cleanup must be idempotent (0 duplicate deletions)
        val repeatedReport = repository.cleanupExistingDuplicatesAndNoise(dryRun = false)
        assertEquals("Repeated cleanup must find 0 duplicates", 0, repeatedReport.duplicatePairs.size)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun concurrentCoroutines_attemptingToInsertSameEvent_insertsExactlyOnce() = runTest {
        val event = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Grace",
            senderName = "Grace",
            messageText = "Are you ready?",
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L,
            notificationTag = "grace_tag\n",
            notificationKey = "0|com.whatsapp|1|grace_tag\n|10221"
        )

        // Launch concurrent calls
        val results = (1..5).map {
            async {
                repository.saveNotification(event)
            }
        }.awaitAll()

        assertEquals(5, results.size)
        val firstId = results.first()
        assertTrue(results.all { it == firstId })
        assertEquals("Only one record must exist in DB despite concurrent calls", 1, fakeDao.messages.size)
    }

    @Test
    fun staleOrConflictingFingerprints_handledSafelyViaUniqueConflict() = runTest {
        val entity1 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Henry",
            senderName = "Henry",
            messageText = "Checking in",
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L,
            fingerprint = "fp_henry_1",
            captureFingerprint = "cap_henry_1"
        )
        val id1 = repository.saveNotification(entity1)

        // Second entity has identical captureFingerprint (simulating callback replay after crash)
        val entityReplay = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Henry",
            senderName = "Henry",
            messageText = "Checking in",
            timestamp = 1792000000000L,
            postTimeMillis = 1792000000000L,
            fingerprint = "fp_henry_1",
            captureFingerprint = "cap_henry_1"
        )
        val id2 = repository.saveNotification(entityReplay)

        assertEquals("Replayed event must match existing ID without conflicting insert", id1, id2)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun oldMessageAt636Pm_followedByHelloAt643Pm_bothPreservedInHistory() = runTest {
        // Reproduces Dani scenario: "M aa jao ga" sent at 6:36 PM, "Hello" sent at 6:43 PM
        val oldMsg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "M aa jao ga",
            timestamp = 1792492568000L, // 6:36 PM
            postTimeMillis = 1792503825327L, // bundled in 6:43 PM unread notification
            notificationTag = "3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n",
            notificationKey = "0|com.whatsapp|1|3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n|10221"
        )
        val newMsg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Hello",
            timestamp = 1792503826000L, // 6:43 PM
            postTimeMillis = 1792503825327L, // 6:43 PM
            notificationTag = "3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n",
            notificationKey = "0|com.whatsapp|1|3p50Q5hh+GPFQa9z3xNmBHGTlJFGaxwj6+yqUlqXiHQ=\n|10221"
        )

        val idOld = repository.saveNotification(oldMsg)
        val idNew = repository.saveNotification(newMsg)

        assertFalse("Old message and new message must have distinct IDs", idOld == idNew)
        assertEquals("Both messages must be preserved in Dani's conversation", 2, fakeDao.messages.size)
        val sorted = fakeDao.messages.sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR)
        assertEquals("Hello", sorted[0].messageText)
        assertEquals("M aa jao ga", sorted[1].messageText)
    }

    @Test
    fun twoDifferentMessagesFromSameContact_arrivingRapidly_bothPreserved() = runTest {
        val msg1 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Where are you?",
            timestamp = 1792503800000L,
            postTimeMillis = 1792503800200L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )
        val msg2 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Call me",
            timestamp = 1792503800400L, // 400ms later
            postTimeMillis = 1792503800600L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )

        val id1 = repository.saveNotification(msg1)
        val id2 = repository.saveNotification(msg2)

        assertFalse(id1 == id2)
        assertEquals(2, fakeDao.messages.size)
    }

    @Test
    fun identicalTextSentByTwoDifferentContacts_bothPreserved() = runTest {
        val aliceMsg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Good morning",
            timestamp = 1792503800000L,
            postTimeMillis = 1792503800000L,
            notificationTag = "alice_tag",
            notificationKey = "0|com.whatsapp|1|alice_tag|10221"
        )
        val bobMsg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Bob",
            senderName = "Bob",
            messageText = "Good morning",
            timestamp = 1792503800000L,
            postTimeMillis = 1792503800000L,
            notificationTag = "bob_tag",
            notificationKey = "0|com.whatsapp|1|bob_tag|10221"
        )

        val idAlice = repository.saveNotification(aliceMsg)
        val idBob = repository.saveNotification(bobMsg)

        assertFalse(idAlice == idBob)
        assertEquals(2, fakeDao.messages.size)
    }

    @Test
    fun sameNotificationDeliveredRepeatedly_storesOnlyOneRecord() = runTest {
        val event = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Ping",
            timestamp = 1792503800000L,
            postTimeMillis = 1792503800000L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )

        val id1 = repository.saveNotification(event)
        val id2 = repository.saveNotification(event)
        val id3 = repository.saveNotification(event)

        assertEquals(id1, id2)
        assertEquals(id1, id3)
        assertEquals(1, fakeDao.messages.size)
    }

    @Test
    fun groupSummaryArrivingBeforeChild_upgradesRecordWithChildMetadata() = runTest {
        val summary = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Need your help",
            timestamp = 1792503801000L, // fallback postTime
            postTimeMillis = 1792503801000L,
            notificationTag = null, // summary untagged
            notificationKey = "0|com.whatsapp|0|null|10221"
        )
        val child = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Need your help",
            timestamp = 1792503800500L, // authoritative server timestamp
            postTimeMillis = 1792503801100L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )

        val id1 = repository.saveNotification(summary)
        val id2 = repository.saveNotification(child)

        assertEquals("Child must upgrade summary record", id1, id2)
        assertEquals(1, fakeDao.messages.size)
        val stored = fakeDao.messages.first()
        assertEquals("dani_tag", stored.notificationTag)
        assertEquals(1792503800500L, stored.timestamp)
    }

    @Test
    fun genericConversationTitle_followedByReliableContactName_migratesProperly() = runTest {
        val genericMsg = NotificationMessageEntity(
            id = 100L,
            packageName = "com.whatsapp",
            conversationTitle = "WhatsApp Chat",
            senderName = "Dani",
            messageText = "I will come",
            timestamp = 1792503800000L,
            postTimeMillis = 1792503800000L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )
        fakeDao.messages.add(genericMsg)

        repository.migrateOrphanedGenericConversations()

        val migrated = fakeDao.messages.find { it.id == 100L }
        assertNotNull(migrated)
        assertEquals("Dani", migrated?.conversationTitle)
    }

    @Test
    fun olderNotificationRepostedAfterNewerMessage_doesNotOverwriteNewerMessage() = runTest {
        val newMsg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Newer message",
            timestamp = 1792503900000L,
            postTimeMillis = 1792503900000L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )
        val idNew = repository.saveNotification(newMsg)

        // Stale repost of an older message arriving after newMsg
        val staleOldMsg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Older message",
            timestamp = 1792503700000L,
            postTimeMillis = 1792503905000L, // reposted now
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )
        val idOld = repository.saveNotification(staleOldMsg)

        assertFalse(idNew == idOld)
        assertEquals(2, fakeDao.messages.size)
        // Verify newer message is intact and unchanged
        val storedNew = fakeDao.messages.find { it.id == idNew }
        assertEquals("Newer message", storedNew?.messageText)
        assertEquals(1792503900000L, storedNew?.timestamp)
    }

    @Test
    fun missingAuthoritativeTimestamps_treatedConservativelyWithoutMerging() = runTest {
        // Two messages from Dani without server timestamps (timestamp == postTime) 10 seconds apart
        val msg1 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Hello",
            timestamp = 1792503800000L,
            postTimeMillis = 1792503800000L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )
        val msg2 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Hello",
            timestamp = 1792503810000L, // 10s later
            postTimeMillis = 1792503810000L,
            notificationTag = "dani_tag",
            notificationKey = "0|com.whatsapp|1|dani_tag|10221"
        )

        val id1 = repository.saveNotification(msg1)
        val id2 = repository.saveNotification(msg2)

        assertFalse("Messages 10 seconds apart must not be merged", id1 == id2)
        assertEquals(2, fakeDao.messages.size)
    }

    @Test
    fun databaseUpsertAndMigration_preservesValidMessageHistory() = runTest {
        val history1 = NotificationMessageEntity(
            id = 1L,
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "M aa jao ga",
            timestamp = 1792492568000L,
            postTimeMillis = 1792492568000L
        )
        val history2 = NotificationMessageEntity(
            id = 2L,
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Hello",
            timestamp = 1792503826000L,
            postTimeMillis = 1792503825327L
        )
        fakeDao.messages.add(history1)
        fakeDao.messages.add(history2)

        // Non-destructive migration runs
        val migrated = repository.migrateOrphanedGenericConversations()
        assertEquals(0, migrated)
        assertEquals(2, fakeDao.messages.size)

        // Dry-run cleanup runs
        val report = repository.cleanupExistingDuplicatesAndNoise(dryRun = true)
        assertEquals(0, report.duplicatePairs.size)
        assertEquals(2, fakeDao.messages.size)
    }

    // -------------------------------------------------------------
    // Device Regression Suite: Media & Notification Duplication
    // -------------------------------------------------------------

    @Test
    fun regression1_twoDifferentPhotosFromSameContact_withinOneSecond_preservedSeparately() = runTest {
        // Contact sends two distinct photos within 500ms
        val photo1 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503975000L,
            postTimeMillis = 1792503975000L,
            notificationTag = "mama_tag",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|mama_tag|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/thumb_1.webp"
        )
        val photo2 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503975500L, // 500ms later
            postTimeMillis = 1792503975500L,
            notificationTag = "mama_tag",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|mama_tag|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/thumb_2.webp"
        )

        val id1 = repository.saveNotification(photo1)
        val id2 = repository.saveNotification(photo2)

        assertFalse("Two photos with distinct thumbnails must not be merged", id1 == id2)
        assertEquals(2, fakeDao.messages.size)
        assertEquals("/data/thumb_1.webp", fakeDao.messages[0].thumbnailPath)
        assertEquals("/data/thumb_2.webp", fakeDao.messages[1].thumbnailPath)
    }

    @Test
    fun regression2_notificationUpdate_forExistingPhotoMessage_upgradesThumbnailWithoutDuplication() = runTest {
        // 1. Initial notification arrives while thumbnail is still downloading (thumbnailPath is null)
        val initialNotif = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503975000L,
            postTimeMillis = 1792503975000L,
            notificationTag = "mama_tag",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|mama_tag|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = null
        )
        val initialId = repository.saveNotification(initialNotif)
        assertEquals(1, fakeDao.messages.size)
        assertEquals(null, fakeDao.messages[0].thumbnailPath)

        // 2. Notification update arrives ~1.5s later with the downloaded thumbnail
        val updateNotif = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503976500L, // WhatsApp updated postTime
            postTimeMillis = 1792503976500L,
            notificationTag = "mama_tag",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|mama_tag|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/thumb_mama_photo.webp"
        )
        val updateId = repository.saveNotification(updateNotif)

        // Must upgrade existing record without creating a duplicate row!
        assertEquals("Update must correlate to existing record", initialId, updateId)
        assertEquals(1, fakeDao.messages.size)
        assertEquals("/data/thumb_mama_photo.webp", fakeDao.messages[0].thumbnailPath)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, fakeDao.messages[0].mediaTypeHint)
    }

    @Test
    fun regression3_groupSummaryAndChildNotification_forSamePhotoMessage_deduplicates() = runTest {
        // Child notification (tagged)
        val child = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503975000L,
            postTimeMillis = 1792503975000L,
            notificationTag = "mama_tag",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|mama_tag|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/thumb_child.webp"
        )
        // Group summary notification (untagged)
        val summary = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503975500L,
            postTimeMillis = 1792503975500L,
            notificationTag = null,
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|null|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = null
        )

        val idChild = repository.saveNotification(child)
        val idSummary = repository.saveNotification(summary)

        assertEquals("Group summary must deduplicate against child", idChild, idSummary)
        assertEquals(1, fakeDao.messages.size)
        assertEquals("/data/thumb_child.webp", fakeDao.messages[0].thumbnailPath)
    }

    @Test
    fun regression4_twoSeparatePhotoMessages_withIdenticalSentAPhotoText_preservedSeparately() = runTest {
        // Photo 1 sent at 6:40 PM
        val photo1 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503600000L,
            postTimeMillis = 1792503600000L,
            notificationTag = "mama_tag",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|mama_tag|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/thumb_photo_640.webp"
        )
        // Photo 2 sent at 6:47 PM (7 minutes later)
        val photo2 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792504020000L,
            postTimeMillis = 1792504020000L,
            notificationTag = "mama_tag",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|mama_tag|10221",
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/thumb_photo_647.webp"
        )

        val id1 = repository.saveNotification(photo1)
        val id2 = repository.saveNotification(photo2)

        assertFalse("Separate photos at different times must both be preserved", id1 == id2)
        assertEquals(2, fakeDao.messages.size)
        assertEquals("/data/thumb_photo_640.webp", fakeDao.messages[0].thumbnailPath)
        assertEquals("/data/thumb_photo_647.webp", fakeDao.messages[1].thumbnailPath)
    }

    @Test
    fun regression5_newPhotoArriving_afterOlderImageCached_hasDistinctUniqueThumbnailPath() = runTest {
        // Ensure deterministic fingerprints and filenames differ for new photo
        val fpOld = NotificationMessageEntity.generateFingerprint(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503600000L
        )
        val fpNew = NotificationMessageEntity.generateFingerprint(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792504020000L
        )
        assertFalse("Fingerprint for new photo must be distinct from old cached photo", fpOld == fpNew)

        val photoOld = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503600000L,
            postTimeMillis = 1792503600000L,
            fingerprint = fpOld,
            thumbnailPath = "/data/thumb_old.webp"
        )
        val photoNew = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792504020000L,
            postTimeMillis = 1792504020000L,
            fingerprint = fpNew,
            thumbnailPath = "/data/thumb_new.webp"
        )

        val idOld = repository.saveNotification(photoOld)
        val idNew = repository.saveNotification(photoNew)

        assertFalse(idOld == idNew)
        val storedNew = fakeDao.messages.find { it.id == idNew }
        assertEquals("/data/thumb_new.webp", storedNew?.thumbnailPath)
        assertFalse("Stored new photo must not point to old photo", storedNew?.thumbnailPath == "/data/thumb_old.webp")
    }

    @Test
    fun regression6_expiredOrInaccessibleImageUri_handledGracefullyWithoutCrashingOrReusingStale() = runTest {
        // Message with expired/inaccessible media URI has null thumbnailPath and preserves status
        val msg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503975000L,
            postTimeMillis = 1792503975000L,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = null
        )
        val id = repository.saveNotification(msg)
        val stored = fakeDao.messages.find { it.id == id }
        assertNotNull(stored)
        assertEquals(null, stored?.thumbnailPath)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, stored?.mediaTypeHint)
        assertEquals(NotificationMessageEntity.STATUS_CAPTURED, stored?.status)
    }

    @Test
    fun regression7_missingMediaAttachment_withValidTextNotification_preservesTextHonestStatus() = runTest {
        val msg = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = 1792503975000L,
            postTimeMillis = 1792503975000L,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = null
        )
        val id = repository.saveNotification(msg)
        val stored = fakeDao.messages.find { it.id == id }
        assertEquals("Sent a photo", stored?.messageText)
        assertEquals(null, stored?.thumbnailPath)
    }

    @Test
    fun regression8_failedImageExtraction_doesNotReuseOldImage() = runTest {
        // Previous image was saved for row 1
        val previousPhoto = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "First photo",
            timestamp = 1792503000000L,
            postTimeMillis = 1792503000000L,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/first_photo.webp"
        )
        repository.saveNotification(previousPhoto)

        // New photo arrives where media extraction failed (null thumbnail)
        val failedExtractPhoto = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Second photo",
            timestamp = 1792503900000L,
            postTimeMillis = 1792503900000L,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = null
        )
        val id2 = repository.saveNotification(failedExtractPhoto)

        val stored2 = fakeDao.messages.find { it.id == id2 }
        assertEquals("Second photo must have null thumbnail and not reuse first_photo.webp", null, stored2?.thumbnailPath)
    }

    @Test
    fun regression9_twoDifferentContacts_sendingPhotosSimultaneously_savedSeparately() = runTest {
        val sameTime = 1792503978000L
        val mamaPhoto = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Sent a photo",
            timestamp = sameTime,
            postTimeMillis = sameTime,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/mama_simultaneous.webp"
        )
        val daniPhoto = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Dani",
            senderName = "Dani",
            messageText = "Sent a photo",
            timestamp = sameTime,
            postTimeMillis = sameTime,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
            thumbnailPath = "/data/dani_simultaneous.webp"
        )

        val idMama = repository.saveNotification(mamaPhoto)
        val idDani = repository.saveNotification(daniPhoto)

        assertFalse("Simultaneous photos from different contacts must be separate", idMama == idDani)
        assertEquals(2, fakeDao.messages.size)
        assertEquals("Mama", fakeDao.messages.find { it.id == idMama }?.conversationTitle)
        assertEquals("Dani", fakeDao.messages.find { it.id == idDani }?.conversationTitle)
    }

    @Test
    fun regression10_existingMessageHistory_survivesMigrationsAndAppRestarts() = runTest {
        val legitimateHistory = listOf(
            NotificationMessageEntity(
                id = 1L,
                packageName = "com.whatsapp",
                conversationTitle = "Mama",
                senderName = "Mama",
                messageText = "Hello beta",
                timestamp = 1792490000000L,
                postTimeMillis = 1792490000000L
            ),
            NotificationMessageEntity(
                id = 2L,
                packageName = "com.whatsapp",
                conversationTitle = "Mama",
                senderName = "Mama",
                messageText = "Sent a photo",
                timestamp = 1792503600000L,
                postTimeMillis = 1792503600000L,
                mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_PHOTO,
                thumbnailPath = "/data/mama_old.webp"
            ),
            NotificationMessageEntity(
                id = 3L,
                packageName = "com.whatsapp",
                conversationTitle = "Dani",
                senderName = "Dani",
                messageText = "M aa jao ga",
                timestamp = 1792492568000L,
                postTimeMillis = 1792492568000L
            )
        )
        fakeDao.messages.addAll(legitimateHistory)

        // Run non-destructive migration
        val migrated = repository.migrateOrphanedGenericConversations()
        assertEquals(0, migrated)
        assertEquals(3, fakeDao.messages.size)

        // Run duplicate and noise cleanup (with dryRun = false)
        val report = repository.cleanupExistingDuplicatesAndNoise(dryRun = false)
        assertEquals(0, report.totalProposedDeletions)
        assertEquals("All legitimate historical messages must survive intact", 3, fakeDao.messages.size)
        assertEquals("/data/mama_old.webp", fakeDao.messages.find { it.id == 2L }?.thumbnailPath)
    }

    @Test
    fun regression_whatsappSecondRoundingClockJitter_sameNotificationSlot_deduplicated() = runTest {
        // Callback 1: Mama sends 'Hlo' at postTime 1792503798871 with timestamp 1792503800000
        val notif1 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Hlo",
            timestamp = 1792503800000L,
            postTimeMillis = 1792503798871L,
            notificationTag = "QUVBbYnSqKU4LBGhghsI78Mx0e1Q+27hi4uyIrk9Wcc=\n",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|QUVBbYnSqKU4LBGhghsI78Mx0e1Q+27hi4uyIrk9Wcc=\n|10221"
        )
        val id1 = repository.saveNotification(notif1)

        // Callback 2: WhatsApp updates notification 1.25s later, timestamp rounded by 1s (1792503801000)
        val notif2 = NotificationMessageEntity(
            packageName = "com.whatsapp",
            conversationTitle = "Mama",
            senderName = "Mama",
            messageText = "Hlo",
            timestamp = 1792503801000L,
            postTimeMillis = 1792503800125L,
            notificationTag = "QUVBbYnSqKU4LBGhghsI78Mx0e1Q+27hi4uyIrk9Wcc=\n",
            notificationId = 1,
            notificationKey = "0|com.whatsapp|1|QUVBbYnSqKU4LBGhghsI78Mx0e1Q+27hi4uyIrk9Wcc=\n|10221"
        )
        val id2 = repository.saveNotification(notif2)

        assertEquals("Second callback with 1s clock jitter must be deduplicated to the existing record ID", id1, id2)
        assertEquals("Database must contain exactly 1 message, no duplicate 'Hlo'", 1, fakeDao.messages.size)
    }
}
