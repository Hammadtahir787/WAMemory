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
}
