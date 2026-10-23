package com.wamemory.app.data.repository

import com.wamemory.app.data.local.entity.NotificationMessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationOrderingTest {

    @Test
    fun newerNotification_appearsBeforeOlderNotification() {
        val older = NotificationMessageEntity(
            id = 1L,
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Good morning!",
            timestamp = 1700000000000L,
            postTimeMillis = 1700000000000L
        )

        val newer = NotificationMessageEntity(
            id = 2L,
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Good afternoon!",
            timestamp = 1700000010000L, // 10 seconds later
            postTimeMillis = 1700000010000L
        )

        val list = listOf(older, newer).sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR)

        // Newest should be at index 0 (top of the list)
        assertEquals(newer.id, list[0].id)
        assertEquals("Good afternoon!", list[0].messageText)
        assertEquals(older.id, list[1].id)
        assertEquals("Good morning!", list[1].messageText)
    }

    @Test
    fun equalTimestamps_higherIdAppearsBeforeLowerId() {
        // Two notifications with identical timestamp (e.g. multi-message burst)
        val firstInserted = NotificationMessageEntity(
            id = 10L,
            packageName = "com.whatsapp",
            conversationTitle = "Project Group",
            senderName = "Bob",
            messageText = "Burst message 1",
            timestamp = 1700000000000L,
            postTimeMillis = 1700000000000L
        )

        val secondInserted = NotificationMessageEntity(
            id = 11L,
            packageName = "com.whatsapp",
            conversationTitle = "Project Group",
            senderName = "Bob",
            messageText = "Burst message 2",
            timestamp = 1700000000000L, // Identical timestamp
            postTimeMillis = 1700000000000L
        )

        val list = listOf(firstInserted, secondInserted).sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR)

        // Higher record ID should break tie and appear first
        assertEquals(11L, list[0].id)
        assertEquals("Burst message 2", list[0].messageText)
        assertEquals(10L, list[1].id)
        assertEquals("Burst message 1", list[1].messageText)
    }

    @Test
    fun multipleNotifications_strictlyOrderedNewestFirst() {
        val msg1 = NotificationMessageEntity(id = 1L, packageName = "com.whatsapp", conversationTitle = "Alice", senderName = "Alice", messageText = "1", timestamp = 100L, postTimeMillis = 100L)
        val msg2 = NotificationMessageEntity(id = 2L, packageName = "com.whatsapp", conversationTitle = "Alice", senderName = "Alice", messageText = "2", timestamp = 300L, postTimeMillis = 300L)
        val msg3 = NotificationMessageEntity(id = 3L, packageName = "com.whatsapp", conversationTitle = "Alice", senderName = "Alice", messageText = "3", timestamp = 200L, postTimeMillis = 200L)
        val msg4 = NotificationMessageEntity(id = 4L, packageName = "com.whatsapp", conversationTitle = "Alice", senderName = "Alice", messageText = "4", timestamp = 300L, postTimeMillis = 300L) // Same timestamp as msg2, higher id

        val sorted = listOf(msg1, msg2, msg3, msg4).sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR)

        // Expected order: msg4 (300L, id 4), msg2 (300L, id 2), msg3 (200L, id 3), msg1 (100L, id 1)
        assertEquals(listOf(4L, 2L, 3L, 1L), sorted.map { it.id })
    }

    @Test
    fun newlyCapturedNotification_appearsAtTopAutomatically() {
        val existingHistory = mutableListOf(
            NotificationMessageEntity(id = 5L, packageName = "com.whatsapp", conversationTitle = "Alice", senderName = "Alice", messageText = "Older message", timestamp = 1000L, postTimeMillis = 1000L)
        )

        // Incoming notification captured now
        val newNotification = NotificationMessageEntity(
            id = 6L,
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            senderName = "Alice",
            messageText = "Brand new message",
            timestamp = 2000L,
            postTimeMillis = 2000L
        )

        existingHistory.add(newNotification)
        val updatedFeed = existingHistory.sortedWith(NotificationMessageEntity.NEWEST_FIRST_COMPARATOR)

        // New message is at index 0 (top of the timeline)
        assertEquals(newNotification.id, updatedFeed[0].id)
        assertEquals("Brand new message", updatedFeed[0].messageText)
    }
}
