package com.wamemory.app.service

import com.wamemory.app.data.local.entity.NotificationMessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationParserTest {

    @Test
    fun isSupportedPackage_acceptsWhatsAppAndInstagram() {
        assertTrue(NotificationParser.isSupportedPackage("com.whatsapp"))
        assertTrue(NotificationParser.isSupportedPackage("com.whatsapp.w4b"))
        assertTrue(NotificationParser.isSupportedPackage("com.instagram.android"))
        assertFalse(NotificationParser.isSupportedPackage("com.facebook.orca"))
    }

    @Test
    fun isPreviewHidden_detectsHiddenPreviewTexts() {
        assertTrue(NotificationParser.isPreviewHidden("New message"))
        assertTrue(NotificationParser.isPreviewHidden("NEW MESSAGE"))
        assertTrue(NotificationParser.isPreviewHidden("3 new messages"))
        assertTrue(NotificationParser.isPreviewHidden(""))
        assertTrue(NotificationParser.isPreviewHidden("   "))
        assertFalse(NotificationParser.isPreviewHidden("Hey, are you free today?"))
    }

    @Test
    fun determineStatus_detectsTruthfulStatuses() {
        assertEquals(
            NotificationMessageEntity.STATUS_PREVIEW_HIDDEN,
            NotificationParser.determineStatus("New message", isHidden = true)
        )
        assertEquals(
            NotificationMessageEntity.STATUS_DELETED_NOTICE,
            NotificationParser.determineStatus("This message was deleted", isHidden = false)
        )
        assertEquals(
            NotificationMessageEntity.STATUS_DELETED_NOTICE,
            NotificationParser.determineStatus("You deleted this message", isHidden = false)
        )
        assertEquals(
            NotificationMessageEntity.STATUS_DELETED_NOTICE,
            NotificationParser.determineStatus("unsent a message", isHidden = false)
        )
        assertEquals(
            NotificationMessageEntity.STATUS_CAPTURED,
            NotificationParser.determineStatus("Meeting at 3 PM", isHidden = false)
        )
    }

    @Test
    fun detectMediaTypeHint_detectsEmojisAndKeywords() {
        assertEquals(
            NotificationMessageEntity.MEDIA_HINT_PHOTO,
            NotificationParser.detectMediaTypeHint("📷 Photo")
        )
        assertEquals(
            NotificationMessageEntity.MEDIA_HINT_VIDEO,
            NotificationParser.detectMediaTypeHint("🎥 Video (0:45)")
        )
        assertEquals(
            NotificationMessageEntity.MEDIA_HINT_VOICE,
            NotificationParser.detectMediaTypeHint("🎤 Voice message (0:12)")
        )
        assertEquals(
            NotificationMessageEntity.MEDIA_HINT_STICKER,
            NotificationParser.detectMediaTypeHint("GIF")
        )
        assertEquals(
            NotificationMessageEntity.MEDIA_HINT_DOCUMENT,
            NotificationParser.detectMediaTypeHint("📄 project_specs.pdf")
        )
        assertEquals(
            NotificationMessageEntity.MEDIA_HINT_NONE,
            NotificationParser.detectMediaTypeHint("Regular text message without attachments")
        )
    }

    @Test
    fun parseRawData_oneOnOneChat_parsesCorrectly() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|1234|null|1000",
            notificationId = 1234,
            notificationTag = null,
            postTime = 1700000000000L,
            title = "Alice Smith",
            text = "Are we having lunch together?",
            subText = null,
            summaryText = null,
            bigText = "Are we having lunch together?",
            conversationTitle = null,
            isGroupSummary = false
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("Alice Smith", entity.conversationTitle)
        assertEquals("Alice Smith", entity.senderName)
        assertEquals("Are we having lunch together?", entity.messageText)
        assertFalse(entity.isGroup)
        assertNull(entity.groupTitle)
        assertEquals(NotificationMessageEntity.STATUS_CAPTURED, entity.status)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_NONE, entity.mediaTypeHint)
    }

    @Test
    fun parseRawData_groupChat_parsesSenderAndGroup() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|5678|null|1000",
            notificationId = 5678,
            notificationTag = null,
            postTime = 1700000001000L,
            title = "Bob",
            text = "Bob: Please review the Android pull request",
            subText = "Android Devs Group",
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("Android Devs Group", entity.conversationTitle)
        assertEquals("Bob", entity.senderName)
        assertTrue(entity.isGroup)
        assertEquals("Android Devs Group", entity.groupTitle)
    }

    @Test
    fun parseRawData_groupSummary_ignoresGenericSummaryLines() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|9999|null|1000",
            notificationId = 9999,
            notificationTag = null,
            postTime = 1700000002000L,
            title = "WhatsApp",
            text = "5 new messages from 2 chats",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true
        )

        val results = NotificationParser.parseRawData(raw)
        assertTrue(results.isEmpty())
    }

    @Test
    fun explicitGroupSummaryWithoutMessagingStyle_isIgnoredEvenWhenItHasTextLines() {
        assertTrue(
            NotificationParser.shouldIgnoreExplicitGroupSummary(
                isExplicitSummary = true,
                messagingMessages = emptyList()
            )
        )
        assertFalse(
            NotificationParser.shouldIgnoreExplicitGroupSummary(
                isExplicitSummary = true,
                messagingMessages = listOf(ParsedMessagingMessage("Alice", "Hello", 1700000000000L))
            )
        )
    }

    @Test
    fun parseRawData_messagingStyleMessages_extractsMultipleMessages() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp.w4b",
            notificationKey = "0|com.whatsapp.w4b|777|null|1000",
            notificationId = 777,
            notificationTag = null,
            postTime = 1700000003000L,
            title = "Client Support",
            text = "Here is the invoice",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Client Support",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Support Agent", "Hello! Here is your requested quote.", 1700000002500L),
                ParsedMessagingMessage("Support Agent", "Let us know if you need any edits.", 1700000002800L)
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Hello! Here is your requested quote.", results[0].messageText)
        assertEquals("Let us know if you need any edits.", results[1].messageText)
        assertEquals("Client Support", results[0].conversationTitle)
    }

    @Test
    fun parseRawData_groupSummaryWithMessagingStyle_extractsMessages() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 1700000003000L,
            title = "WhatsApp",
            text = "2 new messages",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "Hello", 1700000002500L),
                ParsedMessagingMessage("Bob", "Hi", 1700000002800L)
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Hello", results[0].messageText)
        assertEquals("Hi", results[1].messageText)
    }

    @Test
    fun parseRawData_pureGroupSummaryWithoutMessages_isIgnored() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 1700000003000L,
            title = "WhatsApp",
            text = "2 new messages",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true,
            messagingStyleMessages = emptyList(),
            textLines = emptyList()
        )

        val results = NotificationParser.parseRawData(raw)
        assertTrue(results.isEmpty())
    }

    @Test
    fun parseRawData_instagramDirectMessage_parsesCorrectly() {
        val raw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|101|null|1000",
            notificationId = 101,
            notificationTag = null,
            postTime = 1700000010000L,
            title = "alex_photography",
            text = "Loved your latest post!",
            subText = null,
            summaryText = null,
            bigText = "Loved your latest post!",
            conversationTitle = null,
            isGroupSummary = false
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("com.instagram.android", entity.packageName)
        assertEquals("alex_photography", entity.conversationTitle)
        assertEquals("alex_photography", entity.senderName)
        assertEquals("Loved your latest post!", entity.messageText)
        assertEquals(NotificationMessageEntity.STATUS_CAPTURED, entity.status)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_NONE, entity.mediaTypeHint)
        assertFalse(entity.isGroup)
    }

    @Test
    fun parseRawData_instagramMessagingStyle_extractsMessages() {
        val raw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|202|null|1000",
            notificationId = 202,
            notificationTag = null,
            postTime = 1700000020000L,
            title = "design_squad",
            text = "Check the new logo",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Design Squad",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("sarah_ui", "Check the new logo", 1700000019000L),
                ParsedMessagingMessage("mike_dev", "Looks great!", 1700000019500L)
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("com.instagram.android", results[0].packageName)
        assertEquals("Design Squad", results[0].conversationTitle)
        assertEquals("sarah_ui", results[0].senderName)
        assertEquals("Check the new logo", results[0].messageText)
        assertTrue(results[0].isGroup)

        assertEquals("com.instagram.android", results[1].packageName)
        assertEquals("mike_dev", results[1].senderName)
        assertEquals("Looks great!", results[1].messageText)
    }

    @Test
    fun parseRawData_instagramMediaHint_detectsReelsAndPhotos() {
        val reelRaw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|303|null|1000",
            notificationId = 303,
            notificationTag = null,
            postTime = 1700000030000L,
            title = "johndoe",
            text = "Sent a reel.",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val reelResults = NotificationParser.parseRawData(reelRaw)
        assertEquals(1, reelResults.size)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_VIDEO, reelResults[0].mediaTypeHint)

        val photoRaw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|304|null|1000",
            notificationId = 304,
            notificationTag = null,
            postTime = 1700000031000L,
            title = "johndoe",
            text = "Sent a photo.",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val photoResults = NotificationParser.parseRawData(photoRaw)
        assertEquals(1, photoResults.size)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, photoResults[0].mediaTypeHint)
    }

    @Test
    fun parseRawData_instagramSummary_isIgnored() {
        val summaryRaw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 1700000040000L,
            title = "Instagram",
            text = "3 new notifications",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true
        )
        val results = NotificationParser.parseRawData(summaryRaw)
        assertTrue("Instagram summary notifications must be ignored", results.isEmpty())
    }

    @Test
    fun parseRawData_instagramDirectMessage_singleUser_parsesCorrectly() {
        val raw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|401|null|1000",
            notificationId = 401,
            notificationTag = null,
            postTime = 1700000050000L,
            title = "emily_clark",
            text = "Are you available for a quick call?",
            subText = null,
            summaryText = null,
            bigText = "Are you available for a quick call?",
            conversationTitle = null,
            isGroupSummary = false
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals(NotificationMessageEntity.PKG_INSTAGRAM, entity.packageName)
        assertEquals("emily_clark", entity.conversationTitle)
        assertEquals("emily_clark", entity.senderName)
        assertEquals("Are you available for a quick call?", entity.messageText)
        assertEquals(NotificationMessageEntity.STATUS_CAPTURED, entity.status)
        assertFalse(entity.isGroup)
    }

    @Test
    fun parseRawData_instagramGroupColonFormat_parsesSenderAndGroup() {
        val raw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|402|null|1000",
            notificationId = 402,
            notificationTag = null,
            postTime = 1700000060000L,
            title = "Weekend Trip Group",
            text = "david_w: I booked the tickets!",
            subText = null,
            summaryText = null,
            bigText = "david_w: I booked the tickets!",
            conversationTitle = null,
            isGroupSummary = false
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("Weekend Trip Group", entity.conversationTitle)
        assertEquals("david_w", entity.senderName)
        assertEquals("I booked the tickets!", entity.messageText)
        assertTrue(entity.isGroup)
    }

    @Test
    fun parseRawData_instagramReaction_withUserHandleTitle_resolvesReactorAsSenderAndConversation() {
        val raw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|406|null|1000",
            notificationId = 406,
            notificationTag = null,
            postTime = 1700000100000L,
            title = "_hammad_tahir",
            text = "Muhammad Suleman: Reacted 😂 to your message.",
            subText = "_hammad_tahir",
            summaryText = null,
            bigText = "Muhammad Suleman: Reacted 😂 to your message.",
            conversationTitle = "_hammad_tahir",
            isGroupSummary = false
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("Muhammad Suleman", entity.conversationTitle)
        assertEquals("Muhammad Suleman", entity.senderName)
        assertEquals("Reacted 😂 to your message.", entity.messageText)
        assertFalse(entity.isGroup)
    }

    @Test
    fun parseRawData_instagramUnsentMessage_markedAsDeletedNotice() {
        val raw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|403|null|1000",
            notificationId = 403,
            notificationTag = null,
            postTime = 1700000070000L,
            title = "alex_99",
            text = "alex_99 unsent a message",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        assertEquals(NotificationMessageEntity.STATUS_DELETED_NOTICE, results[0].status)
    }

    @Test
    fun parseRawData_instagramMediaHints_sharedPostAndVoiceNote() {
        val postRaw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|404|null|1000",
            notificationId = 404,
            notificationTag = null,
            postTime = 1700000080000L,
            title = "photography_hub",
            text = "Shared a post.",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val postResults = NotificationParser.parseRawData(postRaw)
        assertEquals(1, postResults.size)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, postResults[0].mediaTypeHint)

        val voiceRaw = RawNotificationData(
            packageName = "com.instagram.android",
            notificationKey = "0|com.instagram.android|405|null|1000",
            notificationId = 405,
            notificationTag = null,
            postTime = 1700000090000L,
            title = "friend_user",
            text = "Sent a voice message (0:15)",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val voiceResults = NotificationParser.parseRawData(voiceRaw)
        assertEquals(1, voiceResults.size)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_VOICE, voiceResults[0].mediaTypeHint)
    }

    @Test
    fun parseRawData_whatsAppGenericTitle_withColonFormat_extractsSenderAndText() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|501|null|1000",
            notificationId = 501,
            notificationTag = null,
            postTime = 1700000100000L,
            title = "WhatsApp",
            text = "Alice: Hello there!",
            subText = null,
            summaryText = null,
            bigText = "Alice: Hello there!",
            conversationTitle = null,
            isGroupSummary = false
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("Alice", entity.conversationTitle)
        assertEquals("Alice", entity.senderName)
        assertEquals("Hello there!", entity.messageText)
        assertFalse(entity.isGroup)
    }

    @Test
    fun parseRawData_whatsAppNullTitle_withConversationTitle_extractsProperly() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|502|null|1000",
            notificationId = 502,
            notificationTag = null,
            postTime = 1700000110000L,
            title = null,
            text = "Meeting at 5 PM",
            subText = null,
            summaryText = null,
            bigText = "Meeting at 5 PM",
            conversationTitle = "Bob",
            isGroupSummary = false
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("Bob", entity.conversationTitle)
        assertEquals("Meeting at 5 PM", entity.messageText)
    }

    @Test
    fun parseRawData_whatsAppMessagingStyle_withGenericAppTitle_usesSenderAsConversationTitle() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|503|null|1000",
            notificationId = 503,
            notificationTag = null,
            postTime = 1700000120000L,
            title = "WhatsApp",
            text = "Hey, are you free?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Charlie", "Hey, are you free?", 1700000119000L)
            )
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        val entity = results[0]
        assertEquals("Charlie", entity.conversationTitle)
        assertEquals("Charlie", entity.senderName)
        assertEquals("Hey, are you free?", entity.messageText)
    }

    @Test
    fun parseRawData_whatsAppTitleWithCountSuffix_normalizesTitle() {
        val raw1 = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|601|null|1000",
            notificationId = 601,
            notificationTag = null,
            postTime = 1700000200000L,
            title = "Alice (2 messages)",
            text = "Kal lunch ka kya karna he?",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val res1 = NotificationParser.parseRawData(raw1)
        assertEquals(1, res1.size)
        assertEquals("Alice", res1[0].conversationTitle)
        assertEquals("Alice", res1[0].senderName)
        assertEquals("Kal lunch ka kya karna he?", res1[0].messageText)

        val raw2 = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|602|null|1000",
            notificationId = 602,
            notificationTag = null,
            postTime = 1700000210000L,
            title = "Bob (3 new messages)",
            text = "See you soon",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val res2 = NotificationParser.parseRawData(raw2)
        assertEquals(1, res2.size)
        assertEquals("Bob", res2[0].conversationTitle)

        val raw3 = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|603|null|1000",
            notificationId = 603,
            notificationTag = null,
            postTime = 1700000220000L,
            title = "Charlie (4)",
            text = "Done!",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )
        val res3 = NotificationParser.parseRawData(raw3)
        assertEquals(1, res3.size)
        assertEquals("Charlie", res3[0].conversationTitle)
    }

    @Test
    fun parseRawData_whatsAppMessagingStyle_withReactionInRawText_extractsBothHistoryAndReaction() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|604|null|1000",
            notificationId = 604,
            notificationTag = null,
            postTime = 1700000300000L,
            title = "Alice",
            text = "❤️",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "Kal lunch ka kya karna he?", 1700000290000L)
            )
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Kal lunch ka kya karna he?", results[0].messageText)
        assertEquals("❤️", results[1].messageText)
        assertEquals("Alice", results[1].conversationTitle)
        assertEquals("Alice", results[1].senderName)
    }

    @Test
    fun parseRawData_whatsAppTextLines_multiMessageGroupSummary_extractsAllMessages() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|605|null|1000",
            notificationId = 605,
            notificationTag = null,
            postTime = 1700000400000L,
            title = "Alice",
            text = "2 new messages",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true,
            textLines = listOf(
                "Alice: Time milega aaun?",
                "Alice: Kal lunch ka kya karna he?"
            )
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Alice", results[0].conversationTitle)
        assertEquals("Time milega aaun?", results[0].messageText)
        assertEquals("Alice", results[1].conversationTitle)
        assertEquals("Kal lunch ka kya karna he?", results[1].messageText)
    }

    @Test
    fun parseRawData_emojiOnlyMessage_preservedCorrectly() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|606|null|1000",
            notificationId = 606,
            notificationTag = null,
            postTime = 1700000500000L,
            title = "Alice",
            text = "❤️",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice",
            isGroupSummary = false
        )
        val results = NotificationParser.parseRawData(raw)
        assertEquals(1, results.size)
        assertEquals("❤️", results[0].messageText)
        assertEquals("Alice", results[0].conversationTitle)
    }

    @Test
    fun parseRawData_messagingStyle_skipsOutgoingSelfMessages() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|701|null|1000",
            notificationId = 701,
            notificationTag = null,
            postTime = 1700000600000L,
            title = "Alice Smith",
            text = "2 messages",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Alice Smith",
            isGroupSummary = false,
            selfName = "Hammad",
            messagingStyleMessages = listOf(
                ParsedMessagingMessage(sender = "Alice Smith", text = "Are you coming?", timestamp = 1700000590000L),
                ParsedMessagingMessage(sender = "You", text = "Yes, on my way", timestamp = 1700000595000L),
                ParsedMessagingMessage(sender = "Hammad", text = "Leaving now", timestamp = 1700000598000L),
                ParsedMessagingMessage(sender = "Alice Smith", text = "Awesome!", timestamp = 1700000600000L)
            )
        )

        val results = NotificationParser.parseRawData(raw)
        // Must only preserve messages from Alice Smith, completely skipping "You" and selfName ("Hammad")
        assertEquals(2, results.size)
        assertEquals("Alice Smith", results[0].senderName)
        assertEquals("Are you coming?", results[0].messageText)
        assertEquals("Alice Smith", results[1].senderName)
        assertEquals("Awesome!", results[1].messageText)
    }

    @Test
    fun parseRawData_outgoingSelfMessageOnly_returnsEmpty() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|702|null|1000",
            notificationId = 702,
            notificationTag = null,
            postTime = 1700000700000L,
            title = "You",
            text = "You: Hello there",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "You",
            isGroupSummary = false
        )

        val results = NotificationParser.parseRawData(raw)
        assertTrue("Self notification must be dropped and return emptyList", results.isEmpty())
    }

    @Test
    fun parseRawData_textLines_dropsSelfMessages() {
        val raw = RawNotificationData(
            packageName = "com.whatsapp",
            notificationKey = "0|com.whatsapp|703|null|1000",
            notificationId = 703,
            notificationTag = null,
            postTime = 1700000800000L,
            title = "Mama",
            text = "3 new messages",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Mama",
            isGroupSummary = false,
            textLines = listOf(
                "Mama: Ghar kab aao ge?",
                "You: 10 baje tak",
                "Mama: Theek ha khana garam kr doon gi"
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Ghar kab aao ge?", results[0].messageText)
        assertEquals("Mama", results[0].senderName)
        assertEquals("Theek ha khana garam kr doon gi", results[1].messageText)
        assertEquals("Mama", results[1].senderName)
    }

    @Test
    fun parseRawData_sameContactWhatsAppVsBusiness_producesSeparateConversationIds() {
        val waRaw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|null|1000",
            notificationId = 1,
            notificationTag = null,
            postTime = 1700001000000L,
            title = "Ali",
            text = "Hello from personal WA",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Ali",
            isGroupSummary = false,
            isGroupConversation = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Ali", "Hello from personal WA", 1700001000000L))
        )
        val wabRaw = waRaw.copy(
            packageName = NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
            notificationKey = "0|com.whatsapp.w4b|2|null|1000",
            notificationId = 2
        )

        val waMsg = NotificationParser.parseRawData(waRaw).single()
        val wabMsg = NotificationParser.parseRawData(wabRaw).single()

        assertFalse(waMsg.isGroup)
        assertFalse(wabMsg.isGroup)
        assertTrue(waMsg.conversationId.isNotBlank())
        assertTrue(wabMsg.conversationId.isNotBlank())
        assertTrue("Personal WA and Business chats must never share conversationId", waMsg.conversationId != wabMsg.conversationId)
    }

    @Test
    fun parseRawData_groupChatAndNormalizedTitle_preservesThreadMapping() {
        val groupRaw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|10|null|1000",
            notificationId = 10,
            notificationTag = null,
            postTime = 1700002000000L,
            title = "Weekend Trip (4 messages)",
            text = "Bob: Bringing snacks",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Weekend Trip (4 messages)",
            isGroupSummary = false,
            isGroupConversation = true,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Alice", "On my way", 1700001995000L),
                ParsedMessagingMessage("Bob", "Bringing snacks", 1700002000000L)
            )
        )

        val results = NotificationParser.parseRawData(groupRaw)
        assertEquals(2, results.size)
        assertTrue(results.all { it.isGroup })
        assertTrue(results.all { it.conversationTitle == "Weekend Trip" })
        assertEquals("Alice", results[0].senderName)
        assertEquals("Bob", results[1].senderName)
        assertEquals(results[0].conversationId, results[1].conversationId)
    }

    @Test
    fun parseRawData_oneOnOneSameTitleAsGroup_producesDifferentConversationId() {
        val oneOnOneId = NotificationMessageEntity.generateConversationId(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            isGroup = false,
            conversationTitle = "Family"
        )
        val groupId = NotificationMessageEntity.generateConversationId(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            isGroup = true,
            conversationTitle = "Family"
        )
        assertTrue("1-on-1 and group chats with same name must map to distinct threads", oneOnOneId != groupId)
    }

    @Test
    fun parseRawData_summaryWithMixedSendersAndNoConversationTitle_separatesThreadsPerSender() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 1700003000000L,
            title = "WhatsApp",
            text = "2 new messages",
            subText = null,
            summaryText = "2 messages from 2 chats",
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true,
            textLines = listOf(
                "Alice: Secret message for Alice chat",
                "Bob: Separate message for Bob chat"
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Alice", results[0].conversationTitle)
        assertEquals("Alice", results[0].senderName)
        assertFalse(results[0].isGroup)
        assertEquals("Bob", results[1].conversationTitle)
        assertEquals("Bob", results[1].senderName)
        assertFalse(results[1].isGroup)
        assertTrue(
            "Mixed-sender inbox lines must map to distinct conversationIds",
            results[0].conversationId != results[1].conversationId
        )
    }

    @Test
    fun parseRawData_viewOncePhotoAndVideo_setsIsViewOnceWithoutDropping() {
        val rawPhoto = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|55|null|1000",
            notificationId = 55,
            notificationTag = null,
            postTime = 1700004000000L,
            title = "Zara",
            text = "① Photo",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Zara",
            isGroupSummary = false,
            isGroupConversation = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Zara", "① Photo", 1700004000000L))
        )
        val rawVideo = rawPhoto.copy(
            notificationId = 56,
            text = "View once video",
            messagingStyleMessages = listOf(ParsedMessagingMessage("Zara", "View once video", 1700004005000L))
        )

        val photoMsg = NotificationParser.parseRawData(rawPhoto).single()
        val videoMsg = NotificationParser.parseRawData(rawVideo).single()

        assertTrue(photoMsg.isViewOnce)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, photoMsg.mediaTypeHint)
        assertEquals("Zara", photoMsg.conversationTitle)

        assertTrue(videoMsg.isViewOnce)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_VIDEO, videoMsg.mediaTypeHint)

        // Normal photos/videos ("📷 Photo", "Photo", "🎥 Video") must NOT be misclassified as View Once
        val normalPhoto = NotificationParser.parseRawData(
            rawPhoto.copy(
                notificationId = 57,
                text = "📷 Photo",
                messagingStyleMessages = listOf(ParsedMessagingMessage("Zara", "📷 Photo", 1700004010000L))
            )
        ).single()
        val normalVideo = NotificationParser.parseRawData(
            rawPhoto.copy(
                notificationId = 58,
                text = "🎥 Video",
                messagingStyleMessages = listOf(ParsedMessagingMessage("Zara", "🎥 Video", 1700004015000L))
            )
        ).single()
        assertFalse(normalPhoto.isViewOnce)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, normalPhoto.mediaTypeHint)
        assertFalse(normalVideo.isViewOnce)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_VIDEO, normalVideo.mediaTypeHint)
    }

    @Test
    fun parseRawData_instagramReactionInDm_doesNotSplitChatOrCorruptSender() {
        val normalDm = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|101|ig_thread_hania|1000",
            notificationId = 101,
            notificationTag = "ig_thread_hania",
            postTime = 1700005000000L,
            title = "(_hammad_tahir) hania",
            text = "Ok done",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "(_hammad_tahir) hania",
            isGroupSummary = false,
            isGroupConversation = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("hania", "Ok done", 1700005000000L)
            )
        )
        val reactionDm = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|102|ig_thread_hania|1000",
            notificationId = 102,
            notificationTag = "ig_thread_hania",
            postTime = 1700005005000L,
            title = "(_hammad_tahir) hania",
            text = "Reacted 😂 to your message: Ok done",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "hania",
            isGroupSummary = false,
            isGroupConversation = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("hania", "Reacted 😂 to your message: Ok done", 1700005005000L)
            )
        )

        val first = NotificationParser.parseRawData(normalDm).single()
        val second = NotificationParser.parseRawData(reactionDm).single()

        assertEquals("hania", first.conversationTitle)
        assertEquals("hania", first.senderName)
        assertFalse(first.isGroup)

        assertEquals("hania", second.conversationTitle)
        assertEquals("hania", second.senderName)
        assertFalse(second.isGroup)
        assertEquals(first.conversationId, second.conversationId)
    }

    @Test
    fun parseRawData_oneOnOneMessageContainingColon_keepsDmThreadIntact() {
        val plain = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|chat_suleman|1000",
            notificationId = 1,
            notificationTag = "chat_suleman",
            postTime = 1700006000000L,
            title = "Muhammad Suleman",
            text = "Salam",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Muhammad Suleman",
            isGroupSummary = false,
            isGroupConversation = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Muhammad Suleman", "Salam", 1700006000000L)
            )
        )
        val withColon = plain.copy(
            postTime = 1700006010000L,
            text = "Assignment: submit today before 10:30 PM",
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Muhammad Suleman", "Assignment: submit today before 10:30 PM", 1700006010000L)
            )
        )

        val m1 = NotificationParser.parseRawData(plain).single()
        val m2 = NotificationParser.parseRawData(withColon).single()

        assertFalse(m1.isGroup)
        assertFalse(m2.isGroup)
        assertEquals("Muhammad Suleman", m2.conversationTitle)
        assertEquals("Muhammad Suleman", m2.senderName)
        assertEquals(m1.conversationId, m2.conversationId)
    }

    @Test
    fun parseRawData_invisibleDirectionalMarksInTitle_normalizesToSameConversationId() {
        val groupWithBidi = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|1|grp_3idiots|1000",
            notificationId = 1,
            notificationTag = "grp_3idiots",
            postTime = 1700007000000L,
            title = "\u200E3 idiots",
            text = "Ali: Hello",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "\u200E3 idiots",
            isGroupSummary = false,
            isGroupConversation = true,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Ali", "Hello", 1700007000000L)
            )
        )
        val cleanGroup = groupWithBidi.copy(
            title = "3 idiots",
            conversationTitle = "3 idiots"
        )

        val p1 = NotificationParser.parseRawData(groupWithBidi).single()
        val p2 = NotificationParser.parseRawData(cleanGroup).single()

        assertEquals("3 idiots", p1.conversationTitle)
        assertEquals(p2.conversationId, p1.conversationId)
    }

    @Test
    fun parseRawData_ambiguousSummaryWithoutSenderLines_dropsInsteadOfCrossMerging() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 1700008000000L,
            title = "WhatsApp",
            text = "2 messages from 2 chats",
            subText = null,
            summaryText = "2 messages from 2 chats",
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true,
            textLines = emptyList()
        )

        val results = NotificationParser.parseRawData(raw)
        assertTrue(results.isEmpty())
    }

    @Test
    fun parseCallNotification_whatsappIncomingAndOngoingCall_matchesChatConversationId() {
        val textMsg = NotificationParser.parseRawData(
            RawNotificationData(
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                notificationKey = "0|com.whatsapp|1|ali_tag|1000",
                notificationId = 1,
                notificationTag = "ali_tag",
                postTime = 1700009000000L,
                title = "Ali",
                text = "Call me",
                subText = null,
                summaryText = null,
                bigText = null,
                conversationTitle = "Ali",
                isGroupSummary = false,
                isGroupConversation = false,
                messagingStyleMessages = listOf(ParsedMessagingMessage("Ali", "Call me", 1700009000000L))
            )
        ).single()

        val incomingCall = NotificationParser.parseCallNotification(
            RawNotificationData(
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                notificationKey = "0|com.whatsapp|99|call_ali|1000",
                notificationId = 99,
                notificationTag = "call_ali",
                postTime = 1700009005000L,
                title = "Ali",
                text = "Incoming voice call",
                subText = null,
                summaryText = null,
                bigText = null,
                conversationTitle = null,
                isGroupSummary = false,
                category = android.app.Notification.CATEGORY_CALL,
                isOngoing = true
            )
        ).single()

        assertTrue(incomingCall.isLiveCall)
        assertFalse(incomingCall.isAnsweredOngoing)
        assertEquals("Voice call", incomingCall.callTypeLabel)
        assertEquals(NotificationMessageEntity.STATUS_CALL_LOG, incomingCall.entity.status)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_NONE, incomingCall.entity.mediaTypeHint)
        assertEquals(textMsg.conversationId, incomingCall.entity.conversationId)

        val ongoingCall = NotificationParser.parseCallNotification(
            RawNotificationData(
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                notificationKey = "0|com.whatsapp|99|call_ali|1000",
                notificationId = 99,
                notificationTag = "call_ali",
                postTime = 1700009010000L,
                title = "Ali",
                text = "Ongoing voice call • 00:05",
                subText = null,
                summaryText = null,
                bigText = null,
                conversationTitle = null,
                isGroupSummary = false,
                category = android.app.Notification.CATEGORY_CALL,
                isOngoing = true
            )
        ).single()

        assertTrue(ongoingCall.isLiveCall)
        assertTrue(ongoingCall.isAnsweredOngoing)
        assertEquals(textMsg.conversationId, ongoingCall.entity.conversationId)
    }

    @Test
    fun parseCallNotification_swappedMissedCallAndBundledLines_isolatesIntoProperChats() {
        val swappedMissed = NotificationParser.parseCallNotification(
            RawNotificationData(
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                notificationKey = "0|com.whatsapp|200|missed|1000",
                notificationId = 200,
                notificationTag = null,
                postTime = 1700009100000L,
                title = "Missed voice call",
                text = "Ali",
                subText = null,
                summaryText = null,
                bigText = null,
                conversationTitle = null,
                isGroupSummary = false
            )
        ).single()

        assertTrue(swappedMissed.isMissed)
        assertFalse(swappedMissed.isLiveCall)
        assertEquals("Ali", swappedMissed.entity.conversationTitle)
        assertEquals("Missed voice call", swappedMissed.entity.messageText)
        assertFalse(swappedMissed.entity.isRead)

        val igVideoMissed = NotificationParser.parseCallNotification(
            RawNotificationData(
                packageName = NotificationMessageEntity.PKG_INSTAGRAM,
                notificationKey = "0|com.instagram.android|201|ig_hania|1000",
                notificationId = 201,
                notificationTag = "ig_hania",
                postTime = 1700009110000L,
                title = "(_hammad_tahir) hania",
                text = "Missed video call",
                subText = "_hammad_tahir",
                summaryText = null,
                bigText = null,
                conversationTitle = "(_hammad_tahir) hania",
                isGroupSummary = false
            )
        ).single()

        assertEquals("hania", igVideoMissed.entity.conversationTitle)
        assertFalse(igVideoMissed.entity.isGroup)
        assertEquals("Missed video call", igVideoMissed.entity.messageText)

        val bundled = NotificationParser.parseCallNotification(
            RawNotificationData(
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                notificationKey = "0|com.whatsapp|202|null|1000",
                notificationId = 202,
                notificationTag = null,
                postTime = 1700009120000L,
                title = "2 missed calls",
                text = "2 missed calls from 2 chats",
                subText = null,
                summaryText = null,
                bigText = null,
                conversationTitle = null,
                isGroupSummary = false,
                textLines = listOf(
                    "Ali: Missed voice call",
                    "Sara: Missed video call"
                )
            )
        )
        assertEquals(2, bundled.size)
        assertEquals("Ali", bundled[0].entity.conversationTitle)
        assertEquals("Sara", bundled[1].entity.conversationTitle)
        assertTrue(bundled[0].entity.conversationId != bundled[1].entity.conversationId)
    }

    @Test
    fun parseCallNotification_genericUntaggedCallingWithoutContact_returnsEmpty() {
        val unknownCalling = NotificationParser.parseCallNotification(
            RawNotificationData(
                packageName = NotificationMessageEntity.PKG_WHATSAPP,
                notificationKey = "0|com.whatsapp|203|null|1000",
                notificationId = 203,
                notificationTag = null,
                postTime = 1700009200000L,
                title = "WhatsApp",
                text = "Calling...",
                subText = null,
                summaryText = null,
                bigText = null,
                conversationTitle = null,
                isGroupSummary = false,
                category = android.app.Notification.CATEGORY_CALL,
                isOngoing = true
            )
        )
        assertTrue(unknownCalling.isEmpty())
    }

    @Test
    fun parseCallNotification_normalChatMessagesWithMissedOrCallingWords_areNotHijacked() {
        val missedBusMsg = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|301|ali|1000",
            notificationId = 301,
            notificationTag = "ali",
            postTime = 1700009300000L,
            title = "Ali",
            text = "I missed the class today",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "Ali",
            isGroupSummary = false,
            messagingStyleMessages = listOf(ParsedMessagingMessage("Ali", "I missed the class today", 1700009300000L))
        )
        val callingMsg = missedBusMsg.copy(
            notificationId = 302,
            text = "Calling you in 5 mins, join video chat",
            messagingStyleMessages = listOf(ParsedMessagingMessage("Ali", "Calling you in 5 mins, join video chat", 1700009310000L))
        )

        assertTrue(NotificationParser.parseCallNotification(missedBusMsg).isEmpty())
        assertTrue(NotificationParser.parseCallNotification(callingMsg).isEmpty())
        assertEquals("I missed the class today", NotificationParser.parseRawData(missedBusMsg).single().messageText)
        assertEquals("Calling you in 5 mins, join video chat", NotificationParser.parseRawData(callingMsg).single().messageText)
    }

    @Test
    fun parseRawData_instagramFriendWithUnderscoreHandle_isNotDroppedAsSelf() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|401|ig_zain|1000",
            notificationId = 401,
            notificationTag = "ig_zain",
            postTime = 1700009400000L,
            title = "_zain_",
            text = "Bro kahan ho?",
            subText = "_hammad_tahir",
            summaryText = null,
            bigText = null,
            conversationTitle = "_zain_",
            isGroupSummary = false,
            isGroupConversation = false,
            selfName = "_hammad_tahir",
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("_zain_", "Bro kahan ho?", 1700009400000L)
            )
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("_zain_", parsed.conversationTitle)
        assertEquals("_zain_", parsed.senderName)
        assertEquals("Bro kahan ho?", parsed.messageText)
        assertFalse(parsed.isGroup)
    }

    @Test
    fun parseRawData_instagramGroupChatWithIdenticalTitleAndConversationTitle_preservesGroupName() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|501|ig_direct|1000",
            notificationId = 501,
            notificationTag = "ig_direct",
            postTime = 1700009500000L,
            title = "College Squad",
            text = "Check this",
            subText = "_hammad_tahir",
            summaryText = null,
            bigText = null,
            conversationTitle = "College Squad",
            isGroupSummary = false,
            isGroupConversation = true,
            selfName = "_hammad_tahir",
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("ali_k", "Notes share kr do", 1700009500000L),
                ParsedMessagingMessage("bilal_r", "Done", 1700009502000L)
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertTrue(results.all { it.conversationTitle == "College Squad" && it.isGroup && it.groupTitle == "College Squad" })
    }

    @Test
    fun parseRawData_multiChatSummaryWithChatCountSubText_keepsSendersSeparateNotGroup() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 1700009600000L,
            title = "WhatsApp",
            text = "2 messages from 2 chats",
            subText = "2 chats",
            summaryText = "2 messages from 2 chats",
            bigText = null,
            conversationTitle = "WhatsApp",
            isGroupSummary = true,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Dani", "Hello", 1700009590000L),
                ParsedMessagingMessage("Hamza", "Kaise ho", 1700009595000L)
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Dani", results[0].conversationTitle)
        assertFalse(results[0].isGroup)
        assertEquals("Hamza", results[1].conversationTitle)
        assertFalse(results[1].isGroup)
    }

    @Test
    fun parseRawData_inboxSummaryWithGroupAtSyntax_routesGroupAndDmSeparately() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|0|null|1000",
            notificationId = 0,
            notificationTag = null,
            postTime = 1700009700000L,
            title = "WhatsApp",
            text = "2 messages from 2 chats",
            subText = "2 chats",
            summaryText = "2 messages from 2 chats",
            bigText = null,
            conversationTitle = null,
            isGroupSummary = true,
            textLines = listOf(
                "Dani: Normal DM",
                "Ali @ Work Group: Check deploy"
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("Dani", results[0].conversationTitle)
        assertFalse(results[0].isGroup)
        assertEquals("Work Group", results[1].conversationTitle)
        assertEquals("Ali", results[1].senderName)
        assertTrue(results[1].isGroup)
        assertEquals("Work Group", results[1].groupTitle)
    }

    @Test
    fun parseRawData_singleNotificationWithGenericConvTitle_usesSenderInsteadOfFakeGroup() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|10|chat|1000",
            notificationId = 10,
            notificationTag = null,
            postTime = 1700009800000L,
            title = "Dani",
            text = "Meeting: 5pm sharp",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "WhatsApp",
            isGroupSummary = false,
            isGroupConversation = false
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("Dani", parsed.conversationTitle)
        assertEquals("Dani", parsed.senderName)
        assertEquals("Meeting: 5pm sharp", parsed.messageText)
        assertFalse(parsed.isGroup)
    }

    @Test
    fun parseRawData_whatsAppGroupAtFormatInTitle_routesToGroupWithoutSplittingMember() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|11|grp|1000",
            notificationId = 11,
            notificationTag = "grp",
            postTime = 1700009900000L,
            title = "Fawad FDC @ Fdc batch 25-29",
            text = "ajao yar karachi for real yar",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("Fdc batch 25-29", parsed.conversationTitle)
        assertEquals("Fawad FDC", parsed.senderName)
        assertTrue(parsed.isGroup)
        assertEquals("Fdc batch 25-29", parsed.groupTitle)
        assertEquals("ajao yar karachi for real yar", parsed.messageText)
    }

    @Test
    fun parseRawData_whatsAppGroupMessagingStyleSenderWithAtGroup_stripsGroupSuffixFromSender() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|12|grp3|1000",
            notificationId = 12,
            notificationTag = "grp3",
            postTime = 1700009910000L,
            title = "3 idiots 🌚 except Hammad",
            text = "Ok bro",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "3 idiots 🌚 except Hammad",
            isGroupSummary = false,
            isGroupConversation = true,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Aoun Abbas DSU 2 @ 3 idiots 🌚 except Hammad", "Ok bro", 1700009910000L)
            )
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("3 idiots 🌚 except Hammad", parsed.conversationTitle)
        assertEquals("Aoun Abbas DSU 2", parsed.senderName)
        assertTrue(parsed.isGroup)
    }

    @Test
    fun parseRawData_instagramKnownSelfHandleWithoutSubText_routesToPeerInsteadOfDuplicateSelfChat() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|13|ig|1000",
            notificationId = 13,
            notificationTag = "ig",
            postTime = 1700009920000L,
            title = "_hammad_tahir",
            text = "Sent a voice message.",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "_hammad_tahir",
            isGroupSummary = false,
            isGroupConversation = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("hania", "Sent a voice message.", 1700009920000L)
            ),
            extraSelfNames = setOf("_hammad_tahir")
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("hania", parsed.conversationTitle)
        assertEquals("hania", parsed.senderName)
        assertEquals("Sent a voice message.", parsed.messageText)
        assertFalse(parsed.isGroup)
    }

    @Test
    fun parseRawData_instagramNonSummaryMultiSenderMessagingStyle_separatesChatsInsteadOfMerging() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|14|ig|1000",
            notificationId = 14,
            notificationTag = "ig",
            postTime = 1700009930000L,
            title = "Instagram",
            text = "2 new messages",
            subText = "_hammad_tahir",
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("hania", "Hi", 1700009925000L),
                ParsedMessagingMessage("sara_k", "Hello", 1700009930000L)
            )
        )

        val results = NotificationParser.parseRawData(raw)
        assertEquals(2, results.size)
        assertEquals("hania", results[0].conversationTitle)
        assertFalse(results[0].isGroup)
        assertEquals("sara_k", results[1].conversationTitle)
        assertFalse(results[1].isGroup)
        assertTrue(results[0].conversationId != results[1].conversationId)
    }

    @Test
    fun parseRawData_instagramSpaceActionWithoutColonUnderSelfHandle_extractsPeer() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|15|ig|1000",
            notificationId = 15,
            notificationTag = "ig",
            postTime = 1700009940000L,
            title = "_hammad_tahir",
            text = "sara_k sent a voice message.",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = null,
            isGroupSummary = false,
            extraSelfNames = setOf("_hammad_tahir")
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("sara_k", parsed.conversationTitle)
        assertEquals("sara_k", parsed.senderName)
        assertEquals("Sent a voice message.", parsed.messageText)
        assertFalse(parsed.isGroup)
    }

    @Test
    fun parseRawData_instagramReelUnderSelfHandleWithPeopleListAndNoSubText_routesToReelSender() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|16|ig|1000",
            notificationId = 16,
            notificationTag = "ig",
            postTime = 1700009950000L,
            title = "_hammad_tahir",
            text = "Sent you a reel",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "_hammad_tahir",
            isGroupSummary = false,
            isGroupConversation = false,
            extraSelfNames = setOf("_hammad_tahir"),
            extraPeopleNames = listOf("zain_k")
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("zain_k", parsed.conversationTitle)
        assertEquals("zain_k", parsed.senderName)
        assertEquals("Sent you a reel", parsed.messageText)
        assertFalse(parsed.isGroup)
    }

    @Test
    fun parseRawData_instagramMessagingStyleReelWithUnderscoreSelfConvTitleAndNoSubText_usesSenderName() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_INSTAGRAM,
            notificationKey = "0|com.instagram.android|17|ig|1000",
            notificationId = 17,
            notificationTag = "ig",
            postTime = 1700009960000L,
            title = "_hammad_tahir",
            text = "Sent you a reel",
            subText = null,
            summaryText = null,
            bigText = null,
            conversationTitle = "_hammad_tahir",
            isGroupSummary = false,
            isGroupConversation = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("bilal_r", "Sent you a reel", 1700009960000L)
            )
        )

        val parsed = NotificationParser.parseRawData(raw).single()
        assertEquals("bilal_r", parsed.conversationTitle)
        assertEquals("bilal_r", parsed.senderName)
        assertEquals("Sent you a reel", parsed.messageText)
        assertFalse(parsed.isGroup)
    }

    @Test
    fun isExplicitViewOnceMarker_matchesAllSupportedMarkersAndRejectsNormalMedia() {
        val positiveMarkers = listOf(
            "①",
            "\u2460",
            "① Photo",
            "1️⃣",
            "1️⃣ Photo",
            "View once",
            "view-once",
            "Disappearing photo",
            "Disappearing video",
            "Opened a photo",
            "Opened a video",
            "Sent a view once",
            "Photo (view once)",
            "Video (view once)"
        )
        for (marker in positiveMarkers) {
            assertTrue("Expected View Once match for '$marker'", NotificationParser.isExplicitViewOnceMarker(marker))
        }

        val negativeTexts = listOf(
            "📷 Photo",
            "Photo",
            "🎥 Video",
            "1 photo",
            "Hey, look at this",
            "",
            "   "
        )
        for (nonMarker in negativeTexts) {
            assertFalse("Expected non-View-Once for '$nonMarker'", NotificationParser.isExplicitViewOnceMarker(nonMarker))
        }
    }

    @Test
    fun parseRawData_singleMessageWithViewOnceInExtras_propagatesIsViewOnce() {
        val singleMessagingStyle = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|801|null|1000",
            notificationId = 801,
            notificationTag = null,
            postTime = 1700010000000L,
            title = "Zara",
            text = "Photo",
            subText = "①",
            summaryText = null,
            bigText = null,
            conversationTitle = "Zara",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Zara", "Photo", 1700010000000L)
            ),
            hasImageAttachment = true,
            attachmentMimeType = "image/jpeg"
        )
        val singleEntity = NotificationParser.parseRawData(singleMessagingStyle).single()
        assertTrue(singleEntity.isViewOnce)
        assertEquals(NotificationMessageEntity.MEDIA_HINT_PHOTO, singleEntity.mediaTypeHint)

        val viaBigText = singleMessagingStyle.copy(
            notificationId = 802,
            subText = null,
            bigText = "Photo (view once)"
        )
        assertTrue(NotificationParser.parseRawData(viaBigText).single().isViewOnce)

        val viaSummary = singleMessagingStyle.copy(
            notificationId = 803,
            subText = null,
            summaryText = "Sent a view once"
        )
        assertTrue(NotificationParser.parseRawData(viaSummary).single().isViewOnce)

        val viaInfoText = singleMessagingStyle.copy(
            notificationId = 804,
            subText = null,
            infoText = "Disappearing photo"
        )
        assertTrue(NotificationParser.parseRawData(viaInfoText).single().isViewOnce)

        val standardSingle = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
            notificationKey = "0|com.whatsapp.w4b|805|null|1000",
            notificationId = 805,
            notificationTag = null,
            postTime = 1700010005000L,
            title = "Zara",
            text = "Photo",
            subText = "1️⃣",
            summaryText = null,
            bigText = null,
            conversationTitle = "Zara",
            isGroupSummary = false
        )
        assertTrue(NotificationParser.parseRawData(standardSingle).single().isViewOnce)
    }

    @Test
    fun parseRawData_deletedNoticeWithViewOnceExtras_doesNotPropagateIsViewOnce() {
        val raw = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|806|null|1000",
            notificationId = 806,
            notificationTag = null,
            postTime = 1700010010000L,
            title = "Zara",
            text = "This message was deleted",
            subText = "①",
            summaryText = null,
            bigText = null,
            conversationTitle = "Zara",
            isGroupSummary = false
        )
        val entity = NotificationParser.parseRawData(raw).single()
        assertEquals(NotificationMessageEntity.STATUS_DELETED_NOTICE, entity.status)
        assertFalse(entity.isViewOnce)
    }

    @Test
    fun parseRawData_multiMessageBatch_propagatesViewOnceOnlyToLatestMediaPlaceholderOrAttachment() {
        val batchWithLatestMedia = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|807|null|1000",
            notificationId = 807,
            notificationTag = null,
            postTime = 1700010020000L,
            title = "Zara",
            text = "① Photo",
            subText = "①",
            summaryText = null,
            bigText = null,
            conversationTitle = "Zara",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Zara", "Hey there", 1700010015000L),
                ParsedMessagingMessage("Zara", "📷 Photo", 1700010020000L)
            )
        )
        val mediaBatchResults = NotificationParser.parseRawData(batchWithLatestMedia)
        assertEquals(2, mediaBatchResults.size)
        assertFalse("Earlier plain text must not be marked View Once", mediaBatchResults[0].isViewOnce)
        assertTrue("Latest media placeholder must inherit View Once", mediaBatchResults[1].isViewOnce)

        val batchWithLatestPlainText = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|808|null|1000",
            notificationId = 808,
            notificationTag = null,
            postTime = 1700010030000L,
            title = "Zara",
            text = "See you at 5pm",
            subText = "①",
            summaryText = null,
            bigText = null,
            conversationTitle = "Zara",
            isGroupSummary = false,
            messagingStyleMessages = listOf(
                ParsedMessagingMessage("Zara", "Photo", 1700010025000L),
                ParsedMessagingMessage("Zara", "See you at 5pm", 1700010030000L)
            ),
            hasImageAttachment = false
        )
        val plainTextBatchResults = NotificationParser.parseRawData(batchWithLatestPlainText)
        assertEquals(2, plainTextBatchResults.size)
        assertFalse(plainTextBatchResults[0].isViewOnce)
        assertFalse("Latest plain text without attachment must NOT be misclassified as View Once", plainTextBatchResults[1].isViewOnce)

        val batchWithImageAttachment = batchWithLatestPlainText.copy(
            notificationId = 809,
            hasImageAttachment = true,
            attachmentMimeType = "image/jpeg"
        )
        val attachedResults = NotificationParser.parseRawData(batchWithImageAttachment)
        assertEquals(2, attachedResults.size)
        assertFalse(attachedResults[0].isViewOnce)
        assertTrue("Latest entity with hasImageAttachment=true should inherit View Once", attachedResults[1].isViewOnce)

        val textLinesBatch = RawNotificationData(
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            notificationKey = "0|com.whatsapp|810|null|1000",
            notificationId = 810,
            notificationTag = null,
            postTime = 1700010040000L,
            title = "Zara",
            text = "2 new messages",
            subText = null,
            summaryText = "View once",
            bigText = null,
            conversationTitle = "Zara",
            isGroupSummary = false,
            textLines = listOf(
                "Zara: Hello",
                "Zara: Sent a photo"
            )
        )
        val textLinesResults = NotificationParser.parseRawData(textLinesBatch)
        assertEquals(2, textLinesResults.size)
        assertFalse(textLinesResults[0].isViewOnce)
        assertTrue(textLinesResults[1].isViewOnce)
    }
}
