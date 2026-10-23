package com.wamemory.app.service

import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.util.AppLog

data class RawNotificationData(
    val packageName: String,
    val notificationKey: String,
    val notificationId: Int,
    val notificationTag: String?,
    val postTime: Long,
    val title: String?,
    val text: String?,
    val subText: String?,
    val summaryText: String?,
    val bigText: String?,
    val conversationTitle: String?,
    val isGroupSummary: Boolean,
    val messagingStyleMessages: List<ParsedMessagingMessage> = emptyList(),
    val textLines: List<String> = emptyList(),
    /** Display name of the device owner in MessagingStyle ("You" in most locales). */
    val selfName: String? = null
)

data class ParsedMessagingMessage(
    val sender: String?,
    val text: String?,
    val timestamp: Long
)

object NotificationParser {

    private const val TAG = "NotificationParser"

    private val SUPPORTED_PACKAGES = setOf(
        NotificationMessageEntity.PKG_WHATSAPP,
        NotificationMessageEntity.PKG_WHATSAPP_BUSINESS,
        NotificationMessageEntity.PKG_INSTAGRAM
    )

    fun isSupportedPackage(packageName: String): Boolean {
        return SUPPORTED_PACKAGES.contains(packageName)
    }

    fun parseStatusBarNotification(sbn: StatusBarNotification): List<NotificationMessageEntity> {
        if (!isSupportedPackage(sbn.packageName)) {
            return emptyList()
        }

        val notification = sbn.notification ?: return emptyList()
        val extras = notification.extras ?: Bundle()

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val conversationTitle = extras.getCharSequence(NotificationCompat.EXTRA_CONVERSATION_TITLE)?.toString()
        val hiddenConversationTitle = extras.getCharSequence("android.hiddenConversationTitle")?.toString()
        val bigTitle = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
        val rawTextLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        val category = notification.category
        val isExplicitSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0

        // 0. Drop notifications that are not chat messages: upload/download progress,
        // backups, call screens, "checking for new messages" sync, etc.
        if (isNonMessageNotification(sbn.packageName, notification, title, text ?: bigText)) {
            AppLog.i(TAG, "DIAGNOSTIC: Discarding non-message notification pkg=${sbn.packageName}, id=${sbn.id}, category=$category")
            return emptyList()
        }

        // 1. Extract messaging style messages if available (via AndroidX or raw android.messages parcelables)
        val messagingMessages = mutableListOf<ParsedMessagingMessage>()
        val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val selfName = messagingStyle?.user?.name?.toString()?.takeIf { it.isNotBlank() }
            ?: (if (sbn.packageName == NotificationMessageEntity.PKG_INSTAGRAM) subText?.takeIf { it.isNotBlank() && !it.equals("Instagram", true) } else null)
        if (messagingStyle != null) {
            for (msg in messagingStyle.messages) {
                // A null person means the message was sent by the device owner ("You").
                // User requirement: Do not record or show self-sent ("You") messages, only incoming messages from senders.
                val rawSenderName = msg.person?.name?.toString()
                if (msg.person == null || isSelfName(rawSenderName, selfName)) {
                    AppLog.d(TAG, "DIAGNOSTIC: Skipping outgoing/self message in MessagingStyle: text=${msg.text}")
                    continue
                }
                val senderName = rawSenderName ?: selfName ?: SELF_SENDER
                var msgText = msg.text?.toString()
                if (msgText.isNullOrBlank()) {
                    val rawFallback = text?.takeIf { it.isNotBlank() } ?: bigText?.takeIf { it.isNotBlank() }
                    val cleanFallback = if (rawFallback != null && rawFallback.contains(": ")) {
                        rawFallback.substringAfter(": ").trim().takeIf { it.isNotBlank() }
                    } else rawFallback?.trim()

                    if (!cleanFallback.isNullOrBlank() && !isSummaryText(cleanFallback) && !isPreviewHidden(cleanFallback)) {
                        msgText = cleanFallback
                    } else if (msg.dataUri != null) {
                        val mime = msg.dataMimeType ?: ""
                        msgText = when {
                            mime.startsWith("image/") -> "Photo"
                            mime.startsWith("video/") -> "Video"
                            mime.startsWith("audio/") -> "Voice message"
                            else -> "Attachment"
                        }
                    } else if (extras.containsKey(Notification.EXTRA_PICTURE) || extras.containsKey("android.pictureIcon")) {
                        msgText = if (sbn.packageName == NotificationMessageEntity.PKG_INSTAGRAM) "Sent you a post" else "Photo"
                    }
                }
                if (!msgText.isNullOrBlank()) {
                    messagingMessages.add(
                        ParsedMessagingMessage(
                            sender = senderName,
                            text = msgText,
                            timestamp = msg.timestamp
                        )
                    )
                }
            }
        }

        if (messagingStyle == null && messagingMessages.isEmpty()) {
            val rawMessages = extras.getParcelableArray("android.messages")
            if (rawMessages != null) {
                for (item in rawMessages) {
                    if (item is Bundle) {
                        val senderName = item.getCharSequence("sender")?.toString()
                        if (isSelfName(senderName, selfName)) {
                            continue
                        }
                        var msgText = item.getCharSequence("text")?.toString()
                        val msgTime = item.getLong("time", 0L)
                        if (msgText.isNullOrBlank()) {
                            val rawFallback = text?.takeIf { it.isNotBlank() } ?: bigText?.takeIf { it.isNotBlank() }
                            val cleanFallback = if (rawFallback != null && rawFallback.contains(": ")) {
                                rawFallback.substringAfter(": ").trim().takeIf { it.isNotBlank() }
                            } else rawFallback?.trim()

                            if (!cleanFallback.isNullOrBlank() && !isSummaryText(cleanFallback) && !isPreviewHidden(cleanFallback)) {
                                msgText = cleanFallback
                            } else if (item.containsKey("dataUri") || item.containsKey("uri")) {
                                val mime = item.getString("type") ?: item.getString("dataMimeType") ?: ""
                                msgText = when {
                                    mime.startsWith("image/") -> "Photo"
                                    mime.startsWith("video/") -> "Video"
                                    mime.startsWith("audio/") -> "Voice message"
                                    else -> "Attachment"
                                }
                            } else if (extras.containsKey(Notification.EXTRA_PICTURE) || extras.containsKey("android.pictureIcon")) {
                                msgText = if (sbn.packageName == NotificationMessageEntity.PKG_INSTAGRAM) "Sent you a post" else "Photo"
                            }
                        }
                        if (!msgText.isNullOrBlank()) {
                            messagingMessages.add(
                                ParsedMessagingMessage(
                                    sender = senderName,
                                    text = msgText,
                                    timestamp = msgTime
                                )
                            )
                        }
                    }
                }
            }
        }

        // 2. Extract textLines (InboxStyle or multi-message updates)
        val parsedLines = mutableListOf<String>()
        if (rawTextLines != null) {
            for (line in rawTextLines) {
                val lineStr = line?.toString()?.trim()
                if (!lineStr.isNullOrBlank() && !isSummaryText(lineStr) && !isPreviewHidden(lineStr)) {
                    parsedLines.add(lineStr)
                }
            }
        }

        // 3. Determine if this notification is truly an empty group summary header without actual message payloads
        val hasMessagePayload = messagingMessages.isNotEmpty() ||
                parsedLines.isNotEmpty() ||
                (!text.isNullOrBlank() && !isSummaryText(text) && !isPreviewHidden(text)) ||
                (!bigText.isNullOrBlank() && !isSummaryText(bigText) && !isPreviewHidden(bigText))

        val isGroupSummary = !hasMessagePayload && (
                isSummaryText(text) ||
                (isExplicitSummary && text.isNullOrBlank() && bigText.isNullOrBlank()) ||
                (text.isNullOrBlank() && bigText.isNullOrBlank() && title.isNullOrBlank())
        )

        AppLog.i(
            TAG,
            "DIAGNOSTIC: parseStatusBarNotification pkg=${sbn.packageName}, id=${sbn.id}, category=$category, isExplicitSummary=$isExplicitSummary, isGroupSummary=$isGroupSummary, messagingCount=${messagingMessages.size}, linesCount=${parsedLines.size}, hasText=${!text.isNullOrBlank()}, hasBigText=${!bigText.isNullOrBlank()}, hasTitle=${!title.isNullOrBlank()}, hasConvTitle=${!conversationTitle.isNullOrBlank()}"
        )

        // WhatsApp posts a group-summary notification in addition to the individual
        // conversation notification. Its text lines repeat the same media placeholders
        // (for example, "Sent a photo") but only have the summary post time, so they
        // cannot be safely identified as separate messages. Keep the individual
        // MessagingStyle notification as the authoritative capture.
        if (shouldIgnoreExplicitGroupSummary(isExplicitSummary, messagingMessages, parsedLines)) {
            AppLog.i(TAG, "DIAGNOSTIC: Discarding explicit group summary without MessagingStyle messages or text lines")
            return emptyList()
        }

        if (isGroupSummary) {
            AppLog.i(TAG, "DIAGNOSTIC: Discarding empty group summary without messages")
            return emptyList()
        }

        val effectiveConvTitle = conversationTitle?.takeIf { it.isNotBlank() }
            ?: hiddenConversationTitle?.takeIf { it.isNotBlank() }
            ?: messagingStyle?.conversationTitle?.toString()?.takeIf { it.isNotBlank() }

        val effectiveRawTitle = if (isGenericAppTitle(title) || isSelfName(title, selfName)) {
            bigTitle?.takeUnless { isGenericAppTitle(it) || isSelfName(it, selfName) } ?: title
        } else {
            title
        }

        val raw = RawNotificationData(
            packageName = sbn.packageName,
            notificationKey = sbn.key ?: "",
            notificationId = sbn.id,
            notificationTag = sbn.tag,
            postTime = sbn.postTime,
            title = effectiveRawTitle,
            text = text,
            subText = subText,
            summaryText = summaryText,
            bigText = bigText,
            conversationTitle = effectiveConvTitle,
            isGroupSummary = isGroupSummary,
            messagingStyleMessages = messagingMessages,
            textLines = parsedLines,
            selfName = selfName
        )

        val parsedResults = parseRawData(raw)
        AppLog.i(TAG, "DIAGNOSTIC: parseStatusBarNotification produced ${parsedResults.size} entities")
        return parsedResults
    }

    fun parseRawData(raw: RawNotificationData): List<NotificationMessageEntity> {
        // Group summaries without messagingStyle or textLines have no individual messages to extract
        if (raw.isGroupSummary && raw.messagingStyleMessages.isEmpty() && raw.textLines.isEmpty()) {
            return emptyList()
        }

        val results = mutableListOf<NotificationMessageEntity>()
        val defaultFallbackTitle = if (raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM) "Instagram Direct" else "WhatsApp Chat"

        // Instagram uses subText for the logged-in account name (e.g. "_my_username"),
        // not for a group/conversation name, so it must never become the chat title.
        val usableSubText = if (raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM) null else raw.subText

        // Case 1: MessagingStyle with individual messages
        if (raw.messagingStyleMessages.isNotEmpty()) {
            val isInstaTitleHandle = isInstagramUserHandle(raw.title, raw)
            val isGenericTitle = isGenericAppTitle(raw.title) || isSelfName(raw.title, raw.selfName) || isInstaTitleHandle
            val normalizedTitle = NotificationMessageEntity.normalizeTitle(raw.title)
            val normalizedConv = NotificationMessageEntity.normalizeTitle(raw.conversationTitle)
                ?.takeUnless { isSelfName(it, raw.selfName) || isInstagramUserHandle(it, raw) }
            val normalizedSub = NotificationMessageEntity.normalizeTitle(usableSubText)
                ?.takeUnless { isSelfName(it, raw.selfName) || isInstagramUserHandle(it, raw) }

            val otherSender = raw.messagingStyleMessages
                .mapNotNull { NotificationMessageEntity.normalizeTitle(it.sender) }
                .lastOrNull { !isSelfName(it, raw.selfName) && !isInstagramUserHandle(it, raw) }
                ?: raw.messagingStyleMessages
                    .mapNotNull { NotificationMessageEntity.normalizeTitle(it.sender) }
                    .firstOrNull { !isSelfName(it, raw.selfName) && !isInstagramUserHandle(it, raw) }

            val rawConvTitle = if (raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
                if (!normalizedConv.isNullOrBlank() && normalizedConv != raw.title && normalizedConv != raw.subText) {
                    normalizedConv
                } else {
                    otherSender ?: (if (!isGenericTitle && !isInstaTitleHandle) normalizedTitle else null)
                }
            } else {
                normalizedConv
                    ?: normalizedSub
                    ?: (if (!isGenericTitle && !normalizedTitle.isNullOrBlank()) normalizedTitle else null)
            }

            var convTitle = rawConvTitle
                ?: otherSender
                ?: defaultFallbackTitle

            val isGroup = if (raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
                !raw.conversationTitle.isNullOrBlank() &&
                        !isInstagramUserHandle(raw.conversationTitle, raw) &&
                        raw.conversationTitle != otherSender &&
                        raw.conversationTitle != raw.title &&
                        raw.conversationTitle != raw.subText
            } else {
                raw.conversationTitle != null && normalizedConv != null || !usableSubText.isNullOrBlank()
            }
            val extractedTexts = mutableSetOf<String>()

            for (msg in raw.messagingStyleMessages) {
                val normalizedMsgSender = NotificationMessageEntity.normalizeTitle(msg.sender)
                var sender = normalizedMsgSender
                    ?: (if (!isGenericTitle && !isInstaTitleHandle) normalizedTitle else null)
                    ?: convTitle
                if (isSelfName(sender, raw.selfName)) {
                    continue
                }
                var text = msg.text ?: continue

                // Handle colon format in messaging text (e.g. "Muhammad Suleman: Reacted 😂 to your message.")
                if (text.contains(": ") && (sender == convTitle || isInstagramUserHandle(sender, raw) || isGenericAppTitle(sender))) {
                    val colonSender = text.substringBefore(": ").trim()
                    val colonRest = text.substringAfter(": ").trim()
                    if (colonSender.isNotBlank() && colonRest.isNotBlank() && !isInstagramUserHandle(colonSender, raw)) {
                        if (isSelfName(colonSender, raw.selfName)) {
                            continue
                        }
                        sender = colonSender
                        text = colonRest
                        if (isInstagramUserHandle(convTitle, raw) || convTitle == defaultFallbackTitle) {
                            convTitle = colonSender
                        }
                    }
                }
                extractedTexts.add(text.trim())

                results.add(
                    createEntity(
                        raw = raw,
                        conversationTitle = convTitle,
                        senderName = sender,
                        text = text,
                        timestamp = if (msg.timestamp > 0) msg.timestamp else raw.postTime,
                        isGroup = isGroup,
                        groupTitle = if (isGroup) convTitle else null,
                        isMessagingStyle = true
                    )
                )
            }

            // Check if there is an additional reaction or emoji in text/bigText not present in messagingStyle history
            val effectiveText = raw.bigText ?: raw.text
            if (!effectiveText.isNullOrBlank() &&
                !isSummaryText(effectiveText) &&
                !isPreviewHidden(effectiveText) &&
                !extractedTexts.contains(effectiveText.trim()) &&
                isReactionOrEmoji(effectiveText)
            ) {
                val (extraSender, extraMessage, isGroupMsg) = parseSenderAndText(
                    effectiveText = effectiveText,
                    effectiveTitle = normalizedTitle,
                    defaultFallbackTitle = defaultFallbackTitle,
                    isGenericAppTitle = isGenericTitle
                )
                val finalSender = extraSender
                    ?: (if (!isGenericTitle) normalizedTitle else null)
                    ?: convTitle

                if (!isSelfName(finalSender, raw.selfName)) {
                    results.add(
                        createEntity(
                            raw = raw,
                            conversationTitle = convTitle,
                            senderName = finalSender,
                            text = extraMessage,
                            timestamp = raw.postTime,
                            isGroup = isGroup || isGroupMsg,
                            groupTitle = if (isGroup || isGroupMsg) convTitle else null,
                            isMessagingStyle = false
                        )
                    )
                }
            }

            val filteredResults = results.filterNot { isSelfName(it.senderName, raw.selfName) || isSelfName(it.conversationTitle, raw.selfName) }
            return assignCaptureOccurrences(raw, filteredResults)
        }

        // Case 2: Multi-line inbox updates (EXTRA_TEXT_LINES)
        if (raw.textLines.isNotEmpty()) {
            val isGenericTitle = isGenericAppTitle(raw.title)
            val normalizedTitle = NotificationMessageEntity.normalizeTitle(raw.title)
            val normalizedConv = NotificationMessageEntity.normalizeTitle(raw.conversationTitle)
            val normalizedSub = NotificationMessageEntity.normalizeTitle(usableSubText)

            val rawConvTitle = normalizedConv
                ?: normalizedSub
                ?: (if (!isGenericTitle && !normalizedTitle.isNullOrBlank()) normalizedTitle else null)

            val convTitle = rawConvTitle ?: defaultFallbackTitle
            val isGroup = raw.conversationTitle != null || !usableSubText.isNullOrBlank()

            for ((index, line) in raw.textLines.withIndex()) {
                val (lineSender, lineText, isGroupMsg) = parseSenderAndText(
                    effectiveText = line,
                    effectiveTitle = normalizedTitle,
                    defaultFallbackTitle = defaultFallbackTitle,
                    isGenericAppTitle = isGenericTitle
                )
                val finalSender = lineSender
                    ?: (if (!isGenericTitle) normalizedTitle else null)
                    ?: convTitle
                if (isSelfName(finalSender, raw.selfName)) {
                    continue
                }
                val lineTime = raw.postTime - (raw.textLines.size - 1 - index) * 1000L

                results.add(
                    createEntity(
                        raw = raw,
                        conversationTitle = convTitle,
                        senderName = finalSender,
                        text = lineText,
                        timestamp = lineTime,
                        isGroup = isGroup || isGroupMsg,
                        groupTitle = if (isGroup || isGroupMsg) convTitle else null,
                        isMessagingStyle = false
                    )
                )
            }
            val filteredResults = results.filterNot { isSelfName(it.senderName, raw.selfName) || isSelfName(it.conversationTitle, raw.selfName) }
            return assignCaptureOccurrences(raw, filteredResults)
        }

        // Case 3: Standard single notification
        val effectiveText = raw.bigText ?: raw.text
        if (effectiveText.isNullOrBlank() || isNonMessageContent(raw.title, effectiveText)) {
            return emptyList()
        }

        val isInstaTitle = isInstagramUserHandle(raw.title, raw)
        val normalizedTitle = NotificationMessageEntity.normalizeTitle(raw.title)
        val normalizedConv = NotificationMessageEntity.normalizeTitle(raw.conversationTitle)
            ?.takeUnless { isSelfName(it, raw.selfName) || isInstagramUserHandle(it, raw) }
        val normalizedSub = NotificationMessageEntity.normalizeTitle(usableSubText)
            ?.takeUnless { isSelfName(it, raw.selfName) || isInstagramUserHandle(it, raw) }
        val isGenericApp = isGenericAppTitle(raw.title) || isInstaTitle
        val isSelf = isSelfName(raw.title, raw.selfName)

        if (isSelf && !effectiveText.contains(": ")) {
            return emptyList()
        }

        val nonSelfTitle = if (!isGenericApp && !isSelf && !isInstaTitle) normalizedTitle else null
        val effectiveTitle = normalizedConv ?: normalizedSub ?: nonSelfTitle ?: defaultFallbackTitle

        var senderName = nonSelfTitle ?: defaultFallbackTitle
        var convTitle = effectiveTitle
        var messageContent = effectiveText
        var isGroup = false
        var groupTitle: String? = null

        if (normalizedConv != null && normalizedConv.isNotBlank()) {
            convTitle = normalizedConv
            groupTitle = normalizedConv
            isGroup = true
            senderName = nonSelfTitle ?: "Unknown"
        } else if (normalizedSub != null && normalizedSub.isNotBlank()) {
            convTitle = normalizedSub
            groupTitle = normalizedSub
            isGroup = true
            senderName = nonSelfTitle ?: "Unknown"
        } else if (effectiveText.contains(": ")) {
            val (colonSender, colonText, isGroupMsg) = parseSenderAndText(
                effectiveText = effectiveText,
                effectiveTitle = nonSelfTitle,
                defaultFallbackTitle = defaultFallbackTitle,
                isGenericAppTitle = isGenericApp || isSelf || isInstaTitle
            )
            if (colonSender != null) {
                if (isSelfName(colonSender, raw.selfName)) {
                    return emptyList()
                }
                senderName = colonSender
                messageContent = colonText
                val isInstaHandle = raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                        (isInstagramUserHandle(effectiveTitle, raw) || isInstaTitle)
                convTitle = if (isGenericApp || isSelf || isInstaHandle || isInstaTitle) colonSender else effectiveTitle
                isGroup = if (isInstaHandle || isInstaTitle) false else isGroupMsg
                groupTitle = if (isGroup) effectiveTitle else null
            }
        } else if (isGenericApp || isSelf) {
            convTitle = defaultFallbackTitle
            if (isSelf) {
                return emptyList()
            }
        }

        // Final guard against conversationTitle or senderName becoming "You" or "Me"
        if (isSelfName(convTitle, raw.selfName)) {
            convTitle = if (!isSelfName(senderName, raw.selfName) && senderName.isNotBlank() && senderName != defaultFallbackTitle) {
                senderName
            } else {
                defaultFallbackTitle
            }
        }

        if (isSelfName(senderName, raw.selfName) || isSelfName(convTitle, raw.selfName)) {
            return emptyList()
        }

        results.add(
            createEntity(
                raw = raw,
                conversationTitle = convTitle,
                senderName = senderName,
                text = messageContent,
                timestamp = raw.postTime,
                isGroup = isGroup,
                groupTitle = groupTitle,
                isMessagingStyle = false
            )
        )

        return assignCaptureOccurrences(raw, results)
    }

    private fun parseSenderAndText(
        effectiveText: String,
        effectiveTitle: String?,
        defaultFallbackTitle: String,
        isGenericAppTitle: Boolean
    ): Triple<String?, String, Boolean> {
        if (effectiveText.contains(": ")) {
            val colonIndex = effectiveText.indexOf(": ")
            val potentialSender = NotificationMessageEntity.normalizeTitle(effectiveText.substring(0, colonIndex).trim())
            val potentialText = effectiveText.substring(colonIndex + 2).trim()

            if (potentialSender != null && potentialSender.length in 1..40 && !potentialSender.contains("\n")) {
                val isGroup = !isGenericAppTitle
                return Triple(potentialSender, potentialText, isGroup)
            }
        }
        val fallbackSender = if (isGenericAppTitle) null else effectiveTitle
        return Triple(fallbackSender, effectiveText.trim(), false)
    }

    private fun isGenericAppTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return true
        val trimmed = title.trim()
        return trimmed.equals("WhatsApp", ignoreCase = true) ||
                trimmed.equals("WhatsApp Business", ignoreCase = true) ||
                trimmed.equals("Instagram", ignoreCase = true) ||
                isSummaryText(trimmed)
    }

    const val SELF_SENDER = "You"

    fun isSelfName(name: String?, selfName: String? = null): Boolean {
        if (name.isNullOrBlank()) return false
        val trimmed = name.trim()
        return trimmed.equals(SELF_SENDER, ignoreCase = true) ||
                trimmed.equals("Me", ignoreCase = true) ||
                trimmed.equals("Sent by you", ignoreCase = true) ||
                (!selfName.isNullOrBlank() && trimmed.equals(selfName.trim(), ignoreCase = true))
    }

    fun isInstagramUserHandle(name: String?, raw: RawNotificationData): Boolean {
        if (name.isNullOrBlank() || raw.packageName != NotificationMessageEntity.PKG_INSTAGRAM) return false
        val trimmed = name.trim()
        return isSelfName(trimmed, raw.selfName) ||
                (!raw.subText.isNullOrBlank() && trimmed.equals(raw.subText.trim(), ignoreCase = true)) ||
                (trimmed.startsWith("_") && !trimmed.contains(" "))
    }

    // Titles of Instagram / WhatsApp system notifications that are not chats.
    private val NON_MESSAGE_TITLE_PATTERNS = listOf(
        Regex(".*story\\s+(uploading|uploaded|posting|posted|sharing|shared|processing|failed).*", RegexOption.IGNORE_CASE),
        Regex("^(uploading|posting|sharing|processing|sending)\\b.*", RegexOption.IGNORE_CASE),
        Regex("^(backup|backing up|restoring|restore)\\b.*", RegexOption.IGNORE_CASE),
        Regex(".*couldn.?t (complete|finish) (backup|restore).*", RegexOption.IGNORE_CASE),
        Regex("^(chat )?backup (in progress|paused|failed|complete).*", RegexOption.IGNORE_CASE),
        Regex(".*(whatsapp|whatsapp business|instagram)\\s+web.*", RegexOption.IGNORE_CASE),
        Regex("^(calling|ringing|connecting|reconnecting|linking)\\b.*", RegexOption.IGNORE_CASE),
        Regex(".*(call in progress|incoming call|outgoing call|missed call|ongoing call).*", RegexOption.IGNORE_CASE),
        Regex(".*linked devices?.*", RegexOption.IGNORE_CASE),
        Regex(".*linking (a )?device.*", RegexOption.IGNORE_CASE)
    )

    // Bodies of notifications that describe app/call state rather than a message.
    private val NON_MESSAGE_TEXT_PATTERNS = listOf(
        Regex("^checking for new messages.*", RegexOption.IGNORE_CASE),
        Regex(".*(incoming|ongoing|outgoing) (voice|video|group voice|group video)? ?call.*", RegexOption.IGNORE_CASE),
        Regex(".*story\\s+uploading.*", RegexOption.IGNORE_CASE),
        Regex("^(uploading|downloading|backing up|restoring).*\\b\\d{1,3}\\s?%.*", RegexOption.IGNORE_CASE),
        Regex("^preparing backup.*", RegexOption.IGNORE_CASE),
        Regex(".*your google (storage|account storage) is (out of|almost out of) space.*", RegexOption.IGNORE_CASE),
        Regex(".*whatsapp web is currently active.*", RegexOption.IGNORE_CASE),
        Regex(".*tap to view linked devices.*", RegexOption.IGNORE_CASE)
    )

    /**
     * Returns true for notifications that must never be archived as chat messages:
     * progress bars (uploads/downloads/backups), active call screens, foreground
     * service / sync notifications and other app-state notices.
     */
    internal fun isNonMessageNotification(
        packageName: String,
        notification: Notification,
        title: String?,
        text: String?
    ): Boolean {
        val extras = notification.extras
        val category = notification.category
        if (category == Notification.CATEGORY_PROGRESS ||
            category == Notification.CATEGORY_CALL ||
            category == Notification.CATEGORY_SERVICE ||
            category == Notification.CATEGORY_SYSTEM ||
            category == Notification.CATEGORY_STATUS ||
            category == Notification.CATEGORY_TRANSPORT
        ) return true

        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
                (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        if (isOngoing) return true

        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        val indeterminate = extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) ?: false
        if (progressMax > 0 || indeterminate) return true

        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()

        return isNonMessageContent(title, text) ||
                isNonMessageContent(title, bigText) ||
                isNonMessageContent(title, subText)
    }

    /** Text-only variant used by the parser and by the legacy-data cleanup migration. */
    fun isNonMessageContent(title: String?, text: String?): Boolean {
        val t = title?.trim().orEmpty()
        val body = text?.trim().orEmpty()
        if (t.isNotEmpty() && NON_MESSAGE_TITLE_PATTERNS.any { it.containsMatchIn(t) }) return true
        if (body.isNotEmpty() && NON_MESSAGE_TEXT_PATTERNS.any { it.containsMatchIn(body) }) return true
        return false
    }

    fun isSummaryText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val trimmed = text.trim()
        return trimmed.matches(Regex("\\d+\\s+new messages.*", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("\\d+\\s+messages.*", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("\\d+\\s+new notifications?.*", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("\\d+\\s+notifications?.*", RegexOption.IGNORE_CASE))
    }

    internal fun shouldIgnoreExplicitGroupSummary(
        isExplicitSummary: Boolean,
        messagingMessages: List<ParsedMessagingMessage>,
        parsedLines: List<String> = emptyList()
    ): Boolean = isExplicitSummary && messagingMessages.isEmpty() && parsedLines.isEmpty()

    private fun createEntity(
        raw: RawNotificationData,
        conversationTitle: String,
        senderName: String,
        text: String,
        timestamp: Long,
        isGroup: Boolean,
        groupTitle: String?,
        isMessagingStyle: Boolean = false
    ): NotificationMessageEntity {
        val cleanConv = NotificationMessageEntity.normalizeTitle(conversationTitle) ?: conversationTitle.trim()
        val cleanSender = NotificationMessageEntity.normalizeTitle(senderName) ?: senderName.trim()
        val cleanText = text.trim()

        val isHidden = isPreviewHidden(cleanText)
        val status = determineStatus(cleanText, isHidden)
        val mediaHint = detectMediaTypeHint(cleanText)
        val fingerprint = NotificationMessageEntity.generateFingerprint(
            packageName = raw.packageName,
            conversationTitle = cleanConv,
            senderName = cleanSender,
            messageText = cleanText,
            timestamp = timestamp,
            notificationKey = raw.notificationKey,
            postTimeMillis = raw.postTime,
            isMessagingStyle = isMessagingStyle
        )

        return NotificationMessageEntity(
            packageName = raw.packageName,
            conversationTitle = cleanConv,
            senderName = cleanSender,
            messageText = cleanText,
            timestamp = timestamp,
            postTimeMillis = raw.postTime,
            isGroup = isGroup,
            groupTitle = groupTitle?.let { NotificationMessageEntity.normalizeTitle(it) ?: it.trim() },
            notificationKey = raw.notificationKey,
            notificationId = raw.notificationId,
            notificationTag = raw.notificationTag,
            subText = raw.subText,
            summaryText = raw.summaryText,
            isHiddenPreview = isHidden,
            mediaTypeHint = mediaHint,
            status = status,
            isEdited = false,
            originalText = null,
            isRead = false,
            archivedAtMillis = System.currentTimeMillis(),
            fingerprint = fingerprint,
            captureFingerprint = NotificationMessageEntity.generateCaptureFingerprint(
                packageName = raw.packageName,
                conversationTitle = cleanConv,
                senderName = cleanSender,
                messageText = cleanText,
                notificationKey = raw.notificationKey,
                notificationId = raw.notificationId,
                notificationTag = raw.notificationTag,
                postTimeMillis = raw.postTime
            )
        )
    }

    /**
     * A single notification may legitimately contain repeated, identical messages.
     * Retain their order as an event-local occurrence number so the capture-event
     * unique index deduplicates callbacks without collapsing either message.
     */
    private fun assignCaptureOccurrences(
        raw: RawNotificationData,
        entities: List<NotificationMessageEntity>
    ): List<NotificationMessageEntity> {
        val occurrences = mutableMapOf<String, Int>()
        return entities.map { entity ->
            val occurrenceKey = listOf(
                entity.conversationTitle,
                entity.senderName,
                entity.messageText
            ).joinToString("\u0000")
            val occurrence = occurrences.getOrDefault(occurrenceKey, 0)
            occurrences[occurrenceKey] = occurrence + 1
            entity.copy(
                captureFingerprint = NotificationMessageEntity.generateCaptureFingerprint(
                    packageName = raw.packageName,
                    conversationTitle = entity.conversationTitle,
                    senderName = entity.senderName,
                    messageText = entity.messageText,
                    notificationKey = raw.notificationKey,
                    notificationId = raw.notificationId,
                    notificationTag = raw.notificationTag,
                    postTimeMillis = raw.postTime,
                    occurrence = occurrence
                )
            )
        }
    }

    fun isPreviewHidden(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.isEmpty() ||
                trimmed.equals("New message", ignoreCase = true) ||
                trimmed.equals("New messages", ignoreCase = true) ||
                trimmed.matches(Regex("\\d+\\s+new messages", RegexOption.IGNORE_CASE))
    }

    fun determineStatus(text: String, isHidden: Boolean): String {
        if (isHidden) return NotificationMessageEntity.STATUS_PREVIEW_HIDDEN

        val lower = text.lowercase()
        // WhatsApp deleted message notices and Instagram unsent notices
        if (lower.contains("this message was deleted") ||
            lower.contains("you deleted this message") ||
            lower.contains("message deleted") ||
            lower.contains("unsent a message") ||
            lower.contains("this message was unsent") ||
            lower.contains("unsent an attachment")
        ) {
            return NotificationMessageEntity.STATUS_DELETED_NOTICE
        }

        return NotificationMessageEntity.STATUS_CAPTURED
    }

    fun detectMediaTypeHint(text: String): String {
        val lower = text.lowercase()
        return when {
            text.contains("🎥") || lower.contains("video") || lower.contains("reel") ||
                    lower.contains("sent a video") || lower.contains("sent a reel") ||
                    lower.contains("shared a reel") || lower.contains("shared a video") ||
                    lower.contains("sent you a reel") -> NotificationMessageEntity.MEDIA_HINT_VIDEO
            text.contains("📷") || lower.contains("photo") || lower.contains("sent a photo") ||
                    lower.contains("shared a photo") || lower.contains("shared a post") ||
                    lower.contains("sent you a post") || lower.contains("sent a post") -> NotificationMessageEntity.MEDIA_HINT_PHOTO
            text.contains("🎤") || lower.contains("voice message") || lower.contains("voice note") ||
                    lower.contains("sent a voice message") || lower.contains("sent an audio") -> NotificationMessageEntity.MEDIA_HINT_VOICE
            text.contains("🎵") || lower.contains("audio") -> NotificationMessageEntity.MEDIA_HINT_AUDIO
            text.contains("📄") || lower.contains("document") -> NotificationMessageEntity.MEDIA_HINT_DOCUMENT
            lower.contains("sticker") || lower.contains("gif") -> NotificationMessageEntity.MEDIA_HINT_STICKER
            else -> NotificationMessageEntity.MEDIA_HINT_NONE
        }
    }

    fun isReactionOrEmoji(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("Reacted ", ignoreCase = true) ||
            trimmed.contains(Regex("(?i)\\breacted\\b"))
        ) {
            return true
        }

        var hasAtLeastOneEmoji = false
        var i = 0
        while (i < trimmed.length) {
            val codePoint = trimmed.codePointAt(i)
            val charCount = Character.charCount(codePoint)
            i += charCount

            if (codePoint == 0x200D || (codePoint in 0xFE00..0xFE0F) || (codePoint in 0x1F3FB..0x1F3FF) || Character.isWhitespace(codePoint)) {
                continue
            }

            val isEmoji = (codePoint in 0x1F300..0x1FAFF) ||
                    (codePoint in 0x2600..0x27BF) ||
                    (codePoint in 0x2300..0x23FF) ||
                    (codePoint in 0x1F600..0x1F64F) ||
                    (codePoint in 0x1F680..0x1F6FF) ||
                    (codePoint in 0x1F1E0..0x1F1FF) ||
                    (codePoint == 0x2764) ||
                    (codePoint in 0x2B00..0x2BFF)

            if (isEmoji) {
                hasAtLeastOneEmoji = true
            } else {
                return false
            }
        }
        return hasAtLeastOneEmoji
    }
}
