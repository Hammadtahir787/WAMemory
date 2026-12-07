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
    val selfName: String? = null,
    /** Explicit group flag from MessagingStyle.isGroupConversation or EXTRA_IS_GROUP_CONVERSATION. */
    val isGroupConversation: Boolean? = null,
    /** Android notification category (e.g., Notification.CATEGORY_CALL). */
    val category: String? = null,
    /** Whether the notification carries ongoing/foreground call flags. */
    val isOngoing: Boolean = false,
    /** Caller display name from CallStyle android.callPerson if present. */
    val callPersonName: String? = null,
    /** Learned Instagram account handles belonging to the device owner (for when subText is omitted). */
    val extraSelfNames: Set<String> = emptySet(),
    /** Peer display names extracted from Notification.EXTRA_PEOPLE_LIST (e.g. Android Person shortcuts). */
    val extraPeopleNames: List<String> = emptyList(),
    /** Whether the notification payload contains an image attachment or picture preview. */
    val hasImageAttachment: Boolean = false,
    /** Resolved MIME type of an inline attachment if exposed by MessagingStyle / android.messages. */
    val attachmentMimeType: String? = null,
    /** Notification.EXTRA_INFO_TEXT if present. */
    val infoText: String? = null
)

data class CallParseResult(
    val entity: NotificationMessageEntity,
    val isLiveCall: Boolean,
    val isAnsweredOngoing: Boolean,
    val isMissed: Boolean,
    val isOutgoing: Boolean,
    val callTypeLabel: String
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

    private fun extractCleanFallbackText(rawFallback: String?, senderName: String?): String? {
        if (rawFallback.isNullOrBlank()) return null
        val cleaned = if (rawFallback.contains(": ") &&
            !senderName.isNullOrBlank() &&
            rawFallback.substringBefore(": ").trim().equals(senderName.trim(), ignoreCase = true)
        ) {
            rawFallback.substringAfter(": ").trim().takeIf { it.isNotBlank() }
        } else {
            rawFallback.trim()
        }
        return cleaned?.takeIf { it.isNotBlank() && !isSummaryText(it) && !isPreviewHidden(it) }
    }

    fun isSupportedPackage(packageName: String): Boolean {
        return SUPPORTED_PACKAGES.contains(packageName)
    }

    fun parseStatusBarNotification(
        sbn: StatusBarNotification,
        extraSelfNames: Set<String> = emptySet()
    ): List<NotificationMessageEntity> {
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
        val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()
        val conversationTitle = extras.getCharSequence(NotificationCompat.EXTRA_CONVERSATION_TITLE)?.toString()
        val hiddenConversationTitle = extras.getCharSequence("android.hiddenConversationTitle")?.toString()
        val bigTitle = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
        val rawTextLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        val category = notification.category
        val isExplicitSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0

        var hasImageAttachment = extras.containsKey(Notification.EXTRA_PICTURE) ||
            extras.containsKey("android.pictureIcon")
        var attachmentMimeType: String? = if (hasImageAttachment) "image/*" else null

        // 1. Extract messaging style messages if available (via AndroidX or raw android.messages parcelables)
        val messagingMessages = mutableListOf<ParsedMessagingMessage>()
        val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val explicitIsGroup: Boolean? = when {
            messagingStyle != null -> messagingStyle.isGroupConversation
            extras.containsKey(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION) ->
                extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION)
            else -> null
        }
        val selfFromStyle = messagingStyle?.user?.name?.toString()?.trim()
            ?.takeIf { it.isNotBlank() && !isSelfName(it) && !isGenericAppTitle(it) }
        val selfFromExtra = extras.getCharSequence("android.selfDisplayName")?.toString()?.trim()
            ?.takeIf { it.isNotBlank() && !isSelfName(it) && !isGenericAppTitle(it) }
        val selfFromSub = if (sbn.packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
            subText?.trim()?.removePrefix("(")?.removeSuffix(")")?.trim()
                ?.takeIf { it.isNotBlank() && !isGenericAppTitle(it) && !isSummaryText(it) }
        } else null
        val selfName = selfFromStyle ?: selfFromExtra ?: selfFromSub

        val peopleListNames = mutableListOf<String>()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            try {
                @Suppress("DEPRECATION")
                val people = extras.getParcelableArrayList<android.app.Person>(Notification.EXTRA_PEOPLE_LIST)
                people?.forEach { person ->
                    val pName = NotificationMessageEntity.normalizeTitle(person?.name?.toString())
                    if (!pName.isNullOrBlank() &&
                        !isSelfName(pName, selfName, extraSelfNames) &&
                        !isGenericAppTitle(pName) &&
                        !isSummaryText(pName)
                    ) {
                        peopleListNames.add(pName)
                    }
                }
            } catch (_: Throwable) {}
        }
        if (messagingStyle != null) {
            for (msg in messagingStyle.messages) {
                // A null person means the message was sent by the device owner ("You").
                // User requirement: Do not record or show self-sent ("You") messages, only incoming messages from senders.
                val rawSenderName = msg.person?.name?.toString()
                if (msg.person == null || isSelfName(rawSenderName, selfName, extraSelfNames)) {
                    AppLog.d(TAG, "DIAGNOSTIC: Skipping outgoing/self message in MessagingStyle: text=${msg.text}")
                    continue
                }
                val senderName = rawSenderName ?: selfName ?: SELF_SENDER
                val msgDataMime = msg.dataMimeType?.lowercase()?.trim()
                if (msg.dataUri != null) {
                    val isNonImageMime = msgDataMime != null &&
                        (msgDataMime.startsWith("audio/") || msgDataMime.startsWith("video/"))
                    if (!isNonImageMime && (msgDataMime.isNullOrBlank() || msgDataMime.startsWith("image/") || msgDataMime == "application/octet-stream")) {
                        hasImageAttachment = true
                        if (!msgDataMime.isNullOrBlank()) {
                            attachmentMimeType = msgDataMime
                        }
                    } else if (attachmentMimeType == null && !msgDataMime.isNullOrBlank()) {
                        attachmentMimeType = msgDataMime
                    }
                }
                var msgText = msg.text?.toString()
                if (msgText.isNullOrBlank()) {
                    val cleanFallback = extractCleanFallbackText(text?.takeIf { it.isNotBlank() } ?: bigText?.takeIf { it.isNotBlank() }, senderName)
                    if (cleanFallback != null) {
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
            @Suppress("DEPRECATION")
            val rawMessages = extras.getParcelableArray("android.messages")
            if (rawMessages != null) {
                for (item in rawMessages) {
                    if (item is Bundle) {
                        val senderName = item.getCharSequence("sender")?.toString()
                        if (isSelfName(senderName, selfName, extraSelfNames)) {
                            continue
                        }
                        val nestedExtras = item.getBundle("extras")
                        @Suppress("DEPRECATION")
                        val hasRawUri = item.containsKey("dataUri") ||
                            item.containsKey("uri") ||
                            nestedExtras?.containsKey("dataUri") == true ||
                            nestedExtras?.containsKey("uri") == true
                        val rawMime = (item.getString("type")
                            ?: item.getString("dataMimeType")
                            ?: nestedExtras?.getString("type")
                            ?: nestedExtras?.getString("dataMimeType"))
                            ?.lowercase()?.trim()
                        if (hasRawUri) {
                            val isNonImageMime = rawMime != null &&
                                (rawMime.startsWith("audio/") || rawMime.startsWith("video/"))
                            if (!isNonImageMime && (rawMime.isNullOrBlank() || rawMime.startsWith("image/") || rawMime == "application/octet-stream")) {
                                hasImageAttachment = true
                                if (!rawMime.isNullOrBlank()) {
                                    attachmentMimeType = rawMime
                                }
                            } else if (attachmentMimeType == null && !rawMime.isNullOrBlank()) {
                                attachmentMimeType = rawMime
                            }
                        }
                        var msgText = item.getCharSequence("text")?.toString()
                        val msgTime = item.getLong("time", 0L)
                        if (msgText.isNullOrBlank()) {
                            val cleanFallback = extractCleanFallbackText(text?.takeIf { it.isNotBlank() } ?: bigText?.takeIf { it.isNotBlank() }, senderName)
                            if (cleanFallback != null) {
                                msgText = cleanFallback
                            } else if (hasRawUri) {
                                val mime = rawMime ?: ""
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

        if (!hasImageAttachment) {
            try {
                @Suppress("DEPRECATION")
                val rawMessages = extras.getParcelableArray("android.messages")
                if (rawMessages != null) {
                    for (item in rawMessages) {
                        if (item is Bundle) {
                            val senderName = item.getCharSequence("sender")?.toString()
                            if (isSelfName(senderName, selfName, extraSelfNames)) continue
                            val nestedExtras = item.getBundle("extras")
                            @Suppress("DEPRECATION")
                            val hasRawUri = item.containsKey("dataUri") ||
                                item.containsKey("uri") ||
                                nestedExtras?.containsKey("dataUri") == true ||
                                nestedExtras?.containsKey("uri") == true
                            if (hasRawUri) {
                                val rawMime = (item.getString("type")
                                    ?: item.getString("dataMimeType")
                                    ?: nestedExtras?.getString("type")
                                    ?: nestedExtras?.getString("dataMimeType"))
                                    ?.lowercase()?.trim()
                                val isNonImage = rawMime != null && (rawMime.startsWith("audio/") || rawMime.startsWith("video/"))
                                if (!isNonImage) {
                                    hasImageAttachment = true
                                    if (!rawMime.isNullOrBlank() && attachmentMimeType == null) {
                                        attachmentMimeType = rawMime
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        if (!hasImageAttachment) {
            try {
                val pages = Notification.WearableExtender(notification).pages
                for (page in pages) {
                    val pageExtras = page.extras
                    if (pageExtras != null &&
                        (pageExtras.containsKey(Notification.EXTRA_PICTURE) || pageExtras.containsKey("android.pictureIcon"))
                    ) {
                        hasImageAttachment = true
                        if (attachmentMimeType == null) attachmentMimeType = "image/*"
                        break
                    }
                    val pageStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(page)
                    val pageHasImgUri = pageStyle?.messages?.any { m ->
                        val isSelf = m.person == null || isSelfName(m.person?.name?.toString(), selfName, extraSelfNames)
                        val mime = m.dataMimeType?.lowercase()?.trim()
                        !isSelf && m.dataUri != null && (mime.isNullOrBlank() || mime.startsWith("image/") || mime == "application/octet-stream")
                    } == true
                    if (pageHasImgUri) {
                        hasImageAttachment = true
                        if (attachmentMimeType == null) attachmentMimeType = "image/*"
                        break
                    }
                }
            } catch (_: Throwable) {}
        }

        // 0. Drop notifications that are not chat messages (progress bars, system/call notices),
        // but never drop a real MessagingStyle / android.messages chat batch on loose text heuristics.
        val hasStructuredMessages = messagingMessages.isNotEmpty()
        if (isNonMessageNotification(sbn.packageName, notification, title, text ?: bigText, hasStructuredMessages)) {
            AppLog.i(TAG, "DIAGNOSTIC: Discarding non-message notification pkg=${sbn.packageName}, id=${sbn.id}, category=$category")
            return emptyList()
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
        val hasSingleInstaFallback = sbn.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
            ((!text.isNullOrBlank() && !isSummaryText(text) && !isPreviewHidden(text)) ||
                (!bigText.isNullOrBlank() && !isSummaryText(bigText) && !isPreviewHidden(bigText)))
        if (shouldIgnoreExplicitGroupSummary(isExplicitSummary, messagingMessages, parsedLines, hasSingleInstaFallback)) {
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

        val effectiveRawTitle = if (isGenericAppTitle(title) || isSelfName(title, selfName, extraSelfNames)) {
            bigTitle?.takeUnless { isGenericAppTitle(it) || isSelfName(it, selfName, extraSelfNames) } ?: title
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
            selfName = selfName,
            isGroupConversation = explicitIsGroup,
            extraSelfNames = extraSelfNames,
            extraPeopleNames = peopleListNames,
            hasImageAttachment = hasImageAttachment,
            attachmentMimeType = attachmentMimeType,
            infoText = infoText
        )

        val parsedResults = parseRawData(raw)
        AppLog.i(TAG, "DIAGNOSTIC: parseStatusBarNotification produced ${parsedResults.size} entities")
        return parsedResults
    }

    fun parseCallStatusBarNotification(sbn: StatusBarNotification): List<CallParseResult> {
        if (!isSupportedPackage(sbn.packageName)) return emptyList()
        val notification = sbn.notification ?: return emptyList()
        val extras = notification.extras ?: Bundle()

        // Never hijack a real MessagingStyle / android.messages chat notification as a call log
        // unless Android explicitly tagged it as CATEGORY_CALL.
        val hasChatMessages = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) != null ||
            extras.getParcelableArray("android.messages") != null
        if (hasChatMessages && notification.category != Notification.CATEGORY_CALL) {
            return emptyList()
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val conversationTitle = extras.getCharSequence(NotificationCompat.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: extras.getCharSequence("android.hiddenConversationTitle")?.toString()
        val bigTitle = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
        val rawTextLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotBlank) }
            ?: emptyList()

        val callPersonName = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            extras.getParcelable<android.app.Person>("android.callPerson")?.name?.toString()?.takeIf { it.isNotBlank() }
        } else null

        val isExplicitGroup = if (extras.containsKey(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION)) {
            extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION)
        } else null

        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0

        val effectiveRawTitle = if (isGenericAppTitle(title)) {
            bigTitle?.takeUnless { isGenericAppTitle(it) } ?: title
        } else title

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
            conversationTitle = conversationTitle,
            isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            textLines = rawTextLines,
            isGroupConversation = isExplicitGroup,
            category = notification.category,
            isOngoing = isOngoing,
            callPersonName = callPersonName
        )
        return parseCallNotification(raw)
    }

    private val CALL_MISSED_REGEX = Regex(
        "(?:\\bmissed (?:\\d+\\s+)?(?:group\\s+)?(?:voice|video|audio)?\\s*calls?\\b|\\byou missed a call\\b|\\b\\d+\\s+missed calls?\\b)",
        RegexOption.IGNORE_CASE
    )
    private val CALL_STATUS_PHRASE_REGEX = Regex(
        "^(?:\\d+\\s+)?(?:incoming|ongoing|outgoing|missed|declined|unanswered|ended)?\\s*(?:group\\s+)?(?:voice|video|audio)?\\s*calls?(?:\\s*[·•:-].*)?$",
        RegexOption.IGNORE_CASE
    )
    private val CALL_SIGNAL_REGEX = Regex(
        "(incoming (?:voice|video|audio|group )?call|ongoing (?:voice|video|audio|group )?call|outgoing (?:voice|video|audio|group )?call|whatsapp (?:voice|video) call|instagram (?:audio|video) call|started a video chat|is calling you|tap to return to call|voice call in progress|video call in progress|^(?:calling|ringing)(?:\\u2026|\\.{1,3})?$)",
        RegexOption.IGNORE_CASE
    )
    private val CALL_DURATION_TICK_REGEX = Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$")

    private fun isCallDescriptor(value: String?): Boolean {
        if (value.isNullOrBlank()) return true
        val trimmed = value.trim()
        if (isGenericAppTitle(trimmed) || isSelfName(trimmed)) return true
        if (CALL_DURATION_TICK_REGEX.matches(trimmed)) return true
        if (CALL_STATUS_PHRASE_REGEX.matches(trimmed)) return true
        val lower = trimmed.lowercase()
        return lower.startsWith("calling") ||
            lower.startsWith("ringing") ||
            lower.startsWith("connecting") ||
            lower.startsWith("reconnecting") ||
            lower == "tap to return to call" ||
            lower.startsWith("missed call") ||
            lower.startsWith("missed voice call") ||
            lower.startsWith("missed video call") ||
            lower.startsWith("missed audio call")
    }

    private fun cleanCallContactCandidate(candidate: String?): String? {
        if (candidate.isNullOrBlank()) return null
        var cleaned = candidate.trim()
            .replace(Regex("\\s+(?:is calling you|started a video chat|started a video call|invited you to.*)\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^you missed a call from\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
        if (cleaned.contains(": ") && CALL_SIGNAL_REGEX.containsMatchIn(cleaned.substringAfter(": "))) {
            cleaned = cleaned.substringBefore(": ").trim()
        }
        val normalized = NotificationMessageEntity.normalizeTitle(cleaned) ?: cleaned
        if (normalized.isBlank() || isCallDescriptor(normalized)) return null
        return normalized
    }

    fun parseCallNotification(raw: RawNotificationData): List<CallParseResult> {
        if (!isSupportedPackage(raw.packageName)) return emptyList()
        if (raw.messagingStyleMessages.isNotEmpty() && raw.category != Notification.CATEGORY_CALL) {
            return emptyList()
        }

        val title = raw.title?.trim()
        val text = raw.text?.trim()
        val bigText = raw.bigText?.trim()
        val convTitle = raw.conversationTitle?.trim()
        val combined = listOfNotNull(title, text, bigText, raw.summaryText, raw.subText)
            .joinToString(" ")
            .trim()

        // Guard out non-call system progress/backup/story noise
        if (combined.contains("checking for new messages", ignoreCase = true) ||
            combined.contains("backup", ignoreCase = true) ||
            combined.contains("restor", ignoreCase = true) ||
            combined.contains("story", ignoreCase = true) ||
            combined.contains("linked device", ignoreCase = true)
        ) {
            return emptyList()
        }

        val isMissed = CALL_MISSED_REGEX.containsMatchIn(combined) ||
            raw.textLines.any { CALL_MISSED_REGEX.containsMatchIn(it) }

        val isLiveSignal = !isMissed && (
            raw.category == Notification.CATEGORY_CALL ||
                CALL_SIGNAL_REGEX.containsMatchIn(text.orEmpty()) ||
                CALL_SIGNAL_REGEX.containsMatchIn(bigText.orEmpty())
            )

        if (!isMissed && !isLiveSignal) return emptyList()

        // Bundled multi-contact missed call summary (e.g., "Ali: Missed voice call", "Sara: Missed video call")
        if (isMissed && raw.textLines.size > 1 && raw.textLines.all { it.contains(": ") }) {
            val lineResults = raw.textLines.mapNotNull { line ->
                val senderPart = line.substringBefore(": ").trim()
                val descPart = line.substringAfter(": ").trim()
                val contact = cleanCallContactCandidate(senderPart) ?: return@mapNotNull null
                val isLineVideo = descPart.contains("video", ignoreCase = true)
                val lineCallType = if (isLineVideo) "Video call" else "Voice call"
                val lineText = if (isLineVideo) "Missed video call" else "Missed voice call"
                val isGroup = raw.isGroupConversation == true || descPart.contains("group", ignoreCase = true)
                val entity = buildCallEntity(
                    raw = raw,
                    conversationTitle = contact,
                    senderName = contact,
                    isGroup = isGroup,
                    messageText = lineText,
                    isMissed = true
                )
                CallParseResult(
                    entity = entity,
                    isLiveCall = false,
                    isAnsweredOngoing = false,
                    isMissed = true,
                    isOutgoing = false,
                    callTypeLabel = lineCallType
                )
            }
            if (lineResults.isNotEmpty()) return lineResults
        }

        val isVideo = combined.contains("video", ignoreCase = true)
        val callTypeLabel = if (isVideo) "Video call" else "Voice call"
        val isOutgoing = !isMissed && (
            combined.contains("outgoing", ignoreCase = true) ||
                combined.contains("calling", ignoreCase = true) ||
                combined.contains("ringing", ignoreCase = true)
            )
        val isAnsweredOngoing = !isMissed && !isOutgoing && (
            combined.contains("ongoing", ignoreCase = true) ||
                CALL_DURATION_TICK_REGEX.containsMatchIn(text.orEmpty()) ||
                combined.contains("tap to return to call", ignoreCase = true) ||
                combined.contains("voice call in progress", ignoreCase = true) ||
                combined.contains("video call in progress", ignoreCase = true)
            )

        val normConvTitle = cleanCallContactCandidate(convTitle)
        val normPerson = cleanCallContactCandidate(raw.callPersonName)
        val isGroup = (raw.isGroupConversation == true) ||
            combined.contains("group voice call", ignoreCase = true) ||
            combined.contains("group video call", ignoreCase = true) ||
            combined.contains("group audio call", ignoreCase = true) ||
            (normConvTitle != null && normPerson != null && !normConvTitle.equals(normPerson, ignoreCase = true))

        val resolvedConvTitle = if (isGroup) {
            normConvTitle
                ?: cleanCallContactCandidate(title)
                ?: cleanCallContactCandidate(text)
                ?: normPerson
        } else {
            normPerson
                ?: normConvTitle
                ?: cleanCallContactCandidate(title)
                ?: cleanCallContactCandidate(text)
                ?: cleanCallContactCandidate(bigText)
                ?: raw.textLines.firstNotNullOfOrNull { cleanCallContactCandidate(it) }
        }

        val finalConvTitle = resolvedConvTitle
            ?: if (!raw.notificationTag.isNullOrBlank()) {
                when (raw.packageName) {
                    NotificationMessageEntity.PKG_INSTAGRAM -> "Instagram"
                    else -> "WhatsApp"
                }
            } else {
                // Never guess or pollute unrelated chats when contact identity is absent and untagged
                return emptyList()
            }

        val senderName = if (isGroup && normPerson != null) normPerson else finalConvTitle

        val messageText = when {
            isMissed -> if (isVideo) "Missed video call" else "Missed voice call"
            isAnsweredOngoing -> "Ongoing ${callTypeLabel.lowercase()}"
            isOutgoing -> "Outgoing ${callTypeLabel.lowercase()}"
            else -> "Incoming ${callTypeLabel.lowercase()}"
        }

        val entity = buildCallEntity(
            raw = raw,
            conversationTitle = finalConvTitle,
            senderName = senderName,
            isGroup = isGroup,
            messageText = messageText,
            isMissed = isMissed
        )
        return listOf(
            CallParseResult(
                entity = entity,
                isLiveCall = !isMissed,
                isAnsweredOngoing = isAnsweredOngoing,
                isMissed = isMissed,
                isOutgoing = isOutgoing,
                callTypeLabel = callTypeLabel
            )
        )
    }

    private fun buildCallEntity(
        raw: RawNotificationData,
        conversationTitle: String,
        senderName: String,
        isGroup: Boolean,
        messageText: String,
        isMissed: Boolean
    ): NotificationMessageEntity {
        val ts = raw.postTime.takeIf { it > 0 } ?: System.currentTimeMillis()
        val fp = NotificationMessageEntity.generateFingerprint(
            packageName = raw.packageName,
            conversationTitle = conversationTitle,
            senderName = senderName,
            messageText = messageText,
            timestamp = ts,
            notificationKey = raw.notificationKey,
            postTimeMillis = ts,
            isMessagingStyle = false
        )
        val captureFp = NotificationMessageEntity.generateCaptureFingerprint(
            packageName = raw.packageName,
            conversationTitle = conversationTitle,
            senderName = senderName,
            messageText = messageText,
            notificationKey = raw.notificationKey,
            notificationId = raw.notificationId,
            notificationTag = raw.notificationTag,
            postTimeMillis = ts
        )
        val convId = NotificationMessageEntity.generateConversationId(
            packageName = raw.packageName,
            isGroup = isGroup,
            conversationTitle = conversationTitle
        )
        return NotificationMessageEntity(
            packageName = raw.packageName,
            conversationTitle = conversationTitle,
            senderName = senderName,
            messageText = messageText,
            timestamp = ts,
            postTimeMillis = ts,
            isGroup = isGroup,
            groupTitle = if (isGroup) conversationTitle else null,
            notificationKey = raw.notificationKey,
            notificationId = raw.notificationId,
            notificationTag = raw.notificationTag,
            subText = raw.subText,
            summaryText = raw.summaryText,
            isHiddenPreview = false,
            mediaTypeHint = NotificationMessageEntity.MEDIA_HINT_NONE,
            status = NotificationMessageEntity.STATUS_CALL_LOG,
            isRead = !isMissed,
            fingerprint = fp,
            captureFingerprint = captureFp,
            conversationId = convId
        )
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
            val convAtSplit = splitSenderAtGroup(raw.conversationTitle)
            val titleAtSplit = splitSenderAtGroup(raw.title)
            val rawConvCandidate = convAtSplit?.second ?: raw.conversationTitle

            val isInstaTitleHandle = isInstagramUserHandle(raw.title, raw)
            val isGenericTitle = isGenericAppTitle(raw.title) ||
                isSelfName(raw.title, raw.selfName, raw.extraSelfNames) ||
                isInstaTitleHandle
            val normalizedTitle = if (titleAtSplit != null) titleAtSplit.second else NotificationMessageEntity.normalizeTitle(raw.title)
            val normalizedConv = cleanConversationCandidate(rawConvCandidate, raw)
            val normalizedSub = cleanConversationCandidate(usableSubText, raw)

            val distinctNonSelfSenders = raw.messagingStyleMessages
                .mapNotNull { rawMsg ->
                    val sSplit = splitSenderAtGroup(rawMsg.sender)
                    sSplit?.first ?: NotificationMessageEntity.normalizeTitle(rawMsg.sender)
                }
                .filter { !isSelfName(it, raw.selfName, raw.extraSelfNames) && !isInstagramUserHandle(it, raw) }
                .distinctBy { it.lowercase() }

            val otherSender = distinctNonSelfSenders.lastOrNull()

            // True when Android delivered a multi-chat bundle with MessagingStyle messages
            // from multiple distinct senders without a confirmed group thread title or group header.
            val isBundledWithoutGroupHeader = raw.isGroupSummary || isGenericTitle || isInstaTitleHandle
            val isMultiSenderSummaryBundle = isBundledWithoutGroupHeader &&
                normalizedConv.isNullOrBlank() &&
                normalizedSub.isNullOrBlank() &&
                titleAtSplit == null &&
                distinctNonSelfSenders.size > 1 &&
                raw.isGroupConversation != true

            val rawConvTitle = if (isMultiSenderSummaryBundle) {
                null
            } else if (raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
                val convLooksLikeSelfHandle = raw.isGroupConversation != true &&
                    distinctNonSelfSenders.size == 1 &&
                    !normalizedConv.isNullOrBlank() &&
                    !otherSender.isNullOrBlank() &&
                    !normalizedConv.equals(otherSender, ignoreCase = true) &&
                    normalizedConv.startsWith("_")
                when {
                    convLooksLikeSelfHandle -> otherSender
                    !normalizedConv.isNullOrBlank() -> normalizedConv
                    raw.isGroupConversation == true && !isGenericTitle && !isInstaTitleHandle && !normalizedTitle.isNullOrBlank() ->
                        normalizedTitle
                    else -> otherSender ?: (if (!isGenericTitle && !isInstaTitleHandle) normalizedTitle else null)
                }
            } else {
                normalizedConv
                    ?: normalizedSub
                    ?: (if (!isGenericTitle && !normalizedTitle.isNullOrBlank()) normalizedTitle else null)
            }

            var convTitle = rawConvTitle
                ?: otherSender
                ?: defaultFallbackTitle

            val hasAtGroupHeader = convAtSplit != null || titleAtSplit != null
            val isGroup = if (isMultiSenderSummaryBundle) {
                false
            } else if (hasAtGroupHeader) {
                true
            } else if (raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM) {
                raw.isGroupConversation == true || distinctNonSelfSenders.size > 1
            } else if (raw.isGroupConversation != null) {
                raw.isGroupConversation
            } else {
                !normalizedSub.isNullOrBlank() ||
                    distinctNonSelfSenders.size > 1 ||
                    (normalizedConv != null && otherSender != null && !normalizedConv.equals(otherSender, ignoreCase = true))
            }
            val extractedTexts = mutableSetOf<String>()

            for (msg in raw.messagingStyleMessages) {
                val msgAtSplit = splitSenderAtGroup(msg.sender)
                val normalizedMsgSender = msgAtSplit?.first ?: NotificationMessageEntity.normalizeTitle(msg.sender)
                var sender = normalizedMsgSender
                    ?: titleAtSplit?.first?.takeUnless { isSelfName(it, raw.selfName, raw.extraSelfNames) }
                    ?: (if (!isGenericTitle && !isInstaTitleHandle) normalizedTitle else null)
                    ?: convTitle
                if (isSelfName(sender, raw.selfName, raw.extraSelfNames)) {
                    continue
                }
                var msgConvTitle = when {
                    isMultiSenderSummaryBundle && msgAtSplit != null -> msgAtSplit.second
                    isMultiSenderSummaryBundle && !normalizedMsgSender.isNullOrBlank() -> normalizedMsgSender
                    msgAtSplit != null && (NotificationMessageEntity.isGenericConversationTitle(convTitle) || convTitle.equals(msg.sender?.trim(), true)) ->
                        msgAtSplit.second
                    else -> convTitle
                }
                var msgIsGroup = if (isMultiSenderSummaryBundle && msgAtSplit != null) true else isGroup
                var text = msg.text ?: continue

                // Only parse leading "Sender: text" when the sender is a generic/account placeholder
                // OR an explicit group title; never split 1-on-1 DM text (e.g. reactions or URLs/colons).
                val canExtractColonSender = isInstagramUserHandle(sender, raw) ||
                    isGenericAppTitle(sender) ||
                    (msgIsGroup && sender.equals(msgConvTitle, ignoreCase = true))
                if (canExtractColonSender && text.contains(": ")) {
                    val colonSender = NotificationMessageEntity.normalizeTitle(text.substringBefore(": ").trim())
                    val colonRest = text.substringAfter(": ").trim()
                    if (colonSender != null &&
                        colonRest.isNotBlank() &&
                        !isInstagramUserHandle(colonSender, raw) &&
                        !isInvalidColonSenderCandidate(colonSender)
                    ) {
                        if (isSelfName(colonSender, raw.selfName, raw.extraSelfNames)) {
                            continue
                        }
                        val colonAtSplit = splitSenderAtGroup(colonSender)
                        if (colonAtSplit != null) {
                            sender = colonAtSplit.first
                            msgConvTitle = colonAtSplit.second
                            msgIsGroup = true
                        } else {
                            sender = colonSender
                            if (isInstagramUserHandle(msgConvTitle, raw) ||
                                isGenericAppTitle(msgConvTitle) ||
                                NotificationMessageEntity.isGenericConversationTitle(msgConvTitle)
                            ) {
                                msgConvTitle = colonSender
                            }
                        }
                        text = colonRest
                    }
                }
                extractedTexts.add(text.trim())

                results.add(
                    createEntity(
                        raw = raw,
                        conversationTitle = msgConvTitle,
                        senderName = sender,
                        text = text,
                        timestamp = if (msg.timestamp > 0) msg.timestamp else raw.postTime,
                        isGroup = msgIsGroup,
                        groupTitle = if (msgIsGroup) msgConvTitle else null,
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
                val extraConvTitle = if (isMultiSenderSummaryBundle && !extraSender.isNullOrBlank()) {
                    extraSender
                } else {
                    convTitle
                }
                val extraIsGroup = if (isMultiSenderSummaryBundle) false else (isGroup || isGroupMsg)

                if (!isSelfName(finalSender, raw.selfName)) {
                    results.add(
                        createEntity(
                            raw = raw,
                            conversationTitle = extraConvTitle,
                            senderName = finalSender,
                            text = extraMessage,
                            timestamp = raw.postTime,
                            isGroup = extraIsGroup,
                            groupTitle = if (extraIsGroup) extraConvTitle else null,
                            isMessagingStyle = false
                        )
                    )
                }
            }

            val filteredResults = results.filterNot {
                isSelfName(it.senderName, raw.selfName, raw.extraSelfNames) ||
                    isSelfName(it.conversationTitle, raw.selfName, raw.extraSelfNames)
            }
            return assignCaptureOccurrences(raw, propagateViewOnceFromExtras(raw, filteredResults))
        }

        // Case 2: Multi-line inbox updates (EXTRA_TEXT_LINES)
        if (raw.textLines.isNotEmpty()) {
            val convAtSplit = splitSenderAtGroup(raw.conversationTitle)
            val titleAtSplit = splitSenderAtGroup(raw.title)
            val isInstaTitleHandle = isInstagramUserHandle(raw.title, raw)
            val isGenericTitle = isGenericAppTitle(raw.title) ||
                isSelfName(raw.title, raw.selfName, raw.extraSelfNames) ||
                isInstaTitleHandle
            val normalizedTitle = titleAtSplit?.second ?: NotificationMessageEntity.normalizeTitle(raw.title)
            val normalizedConv = cleanConversationCandidate(convAtSplit?.second ?: raw.conversationTitle, raw)
            val normalizedSub = cleanConversationCandidate(usableSubText, raw)

            val rawConvTitle = normalizedConv
                ?: normalizedSub
                ?: (if (!isGenericTitle && !normalizedTitle.isNullOrBlank()) normalizedTitle else null)

            val convTitle = rawConvTitle ?: defaultFallbackTitle
            val hasExplicitGroup = raw.isGroupConversation
                ?: (convAtSplit != null || titleAtSplit != null || !normalizedConv.isNullOrBlank() || !normalizedSub.isNullOrBlank())

            val distinctLineSenders = raw.textLines.mapNotNull { line ->
                parseSenderAndText(
                    effectiveText = line,
                    effectiveTitle = normalizedTitle,
                    defaultFallbackTitle = defaultFallbackTitle,
                    isGenericAppTitle = isGenericTitle
                ).first
            }.filterNot { isSelfName(it, raw.selfName, raw.extraSelfNames) || isInstagramUserHandle(it, raw) }.distinctBy { it.lowercase() }

            val isMultiChatInboxSummary = (raw.isGroupSummary || isGenericTitle) &&
                normalizedConv.isNullOrBlank() &&
                normalizedSub.isNullOrBlank() &&
                convAtSplit == null &&
                titleAtSplit == null &&
                raw.isGroupConversation != true &&
                distinctLineSenders.size > 1

            for ((index, line) in raw.textLines.withIndex()) {
                val (lineSender, lineText, isGroupMsg) = parseSenderAndText(
                    effectiveText = line,
                    effectiveTitle = normalizedTitle,
                    defaultFallbackTitle = defaultFallbackTitle,
                    isGenericAppTitle = isGenericTitle
                )
                val finalSender = lineSender
                    ?: titleAtSplit?.first
                    ?: (if (!isGenericTitle) normalizedTitle else null)
                    ?: convTitle
                if (isSelfName(finalSender, raw.selfName, raw.extraSelfNames) || isInstagramUserHandle(finalSender, raw)) {
                    continue
                }
                // If this was a multi-chat summary without a confirmed group thread title,
                // keep each sender isolated in their own thread rather than merging distinct senders.
                var resolvedSender = finalSender
                var lineConvTitle = if ((rawConvTitle == null || isMultiChatInboxSummary) && lineSender != null) {
                    lineSender
                } else {
                    convTitle
                }
                var lineIsGroup = if ((rawConvTitle == null || isMultiChatInboxSummary) && lineSender != null) {
                    false
                } else if (raw.isGroupConversation != null) {
                    raw.isGroupConversation
                } else if (lineSender != null && lineSender.equals(lineConvTitle, ignoreCase = true) && !hasExplicitGroup) {
                    false
                } else {
                    hasExplicitGroup || isGroupMsg
                }

                val lineAtSplit = splitSenderAtGroup(resolvedSender)
                if (lineAtSplit != null) {
                    resolvedSender = lineAtSplit.first
                    if (rawConvTitle == null || isMultiChatInboxSummary || lineConvTitle.equals(finalSender, ignoreCase = true)) {
                        lineConvTitle = lineAtSplit.second
                    }
                    lineIsGroup = true
                }
                if (isSelfName(resolvedSender, raw.selfName, raw.extraSelfNames)) {
                    continue
                }
                val lineTime = raw.postTime - (raw.textLines.size - 1 - index) * 1000L

                results.add(
                    createEntity(
                        raw = raw,
                        conversationTitle = lineConvTitle,
                        senderName = resolvedSender,
                        text = lineText,
                        timestamp = lineTime,
                        isGroup = lineIsGroup,
                        groupTitle = if (lineIsGroup) lineConvTitle else null,
                        isMessagingStyle = false
                    )
                )
            }
            val filteredResults = results.filterNot {
                isSelfName(it.senderName, raw.selfName, raw.extraSelfNames) ||
                    isSelfName(it.conversationTitle, raw.selfName, raw.extraSelfNames)
            }
            return assignCaptureOccurrences(raw, propagateViewOnceFromExtras(raw, filteredResults))
        }

        // Case 3: Standard single notification
        val effectiveText = raw.bigText ?: raw.text
        if (effectiveText.isNullOrBlank() || isNonMessageContent(raw.title, effectiveText)) {
            return emptyList()
        }

        val convAtSplit = splitSenderAtGroup(raw.conversationTitle)
        val titleAtSplit = splitSenderAtGroup(raw.title)

        val isInstaTitle = isInstagramUserHandle(raw.title, raw)
        val normalizedTitle = NotificationMessageEntity.normalizeTitle(raw.title)
        val isGenericApp = isGenericAppTitle(raw.title) || isInstaTitle
        val isSelf = isSelfName(raw.title, raw.selfName, raw.extraSelfNames)
        val nonSelfTitle = if (!isGenericApp && !isSelf && !isInstaTitle) normalizedTitle else null

        val peopleFallbackPeer = raw.extraPeopleNames.lastOrNull {
            !isSelfName(it, raw.selfName, raw.extraSelfNames) &&
                !isInstagramUserHandle(it, raw) &&
                !isGenericAppTitle(it)
        }
        val normalizedConv = cleanConversationCandidate(convAtSplit?.second ?: raw.conversationTitle, raw)
            ?.takeUnless { conv ->
                raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                    raw.isGroupConversation != true &&
                    conv.startsWith("_") &&
                    ((nonSelfTitle != null && !nonSelfTitle.equals(conv, ignoreCase = true)) ||
                        (peopleFallbackPeer != null && !peopleFallbackPeer.equals(conv, ignoreCase = true)))
            }
        val normalizedSub = cleanConversationCandidate(usableSubText, raw)
        val igSpaceAction = if (isGenericApp || isSelf || isInstaTitle) {
            extractInstagramActionSender(raw.packageName, effectiveText, raw)
        } else null

        if (isSelf && !effectiveText.contains(": ") && igSpaceAction == null && peopleFallbackPeer == null) {
            return emptyList()
        }

        val activeAtSplit = convAtSplit ?: titleAtSplit
        val effectiveTitle = normalizedConv ?: normalizedSub ?: activeAtSplit?.second ?: nonSelfTitle ?: defaultFallbackTitle

        var senderName = activeAtSplit?.first ?: nonSelfTitle ?: defaultFallbackTitle
        var convTitle = effectiveTitle
        var messageContent = effectiveText
        var isGroup = false
        var groupTitle: String? = null

        if (activeAtSplit != null) {
            convTitle = normalizedConv ?: activeAtSplit.second
            groupTitle = convTitle
            isGroup = true
            senderName = activeAtSplit.first
            if (isSelfName(senderName, raw.selfName, raw.extraSelfNames)) {
                return emptyList()
            }
            if (effectiveText.contains(": ") && (senderName.equals(convTitle, ignoreCase = true) || isSelfName(senderName, raw.selfName, raw.extraSelfNames))) {
                val (colonSender, colonText, _) = parseSenderAndText(
                    effectiveText = effectiveText,
                    effectiveTitle = convTitle,
                    defaultFallbackTitle = defaultFallbackTitle,
                    isGenericAppTitle = false
                )
                if (colonSender != null && !isSelfName(colonSender, raw.selfName, raw.extraSelfNames)) {
                    senderName = colonSender
                    messageContent = colonText
                }
            }
        } else if (normalizedConv != null && normalizedConv.isNotBlank()) {
            convTitle = normalizedConv
            val explicitGroup = raw.isGroupConversation
            val titleMatchesConv = nonSelfTitle != null && nonSelfTitle.equals(normalizedConv, ignoreCase = true)
            if (explicitGroup == false || (explicitGroup == null && titleMatchesConv)) {
                isGroup = false
                groupTitle = null
                senderName = nonSelfTitle ?: normalizedConv
            } else if (explicitGroup == true || (nonSelfTitle != null && !titleMatchesConv)) {
                isGroup = true
                groupTitle = normalizedConv
                if (effectiveText.contains(": ") && (nonSelfTitle == null || titleMatchesConv)) {
                    val (colonSender, colonText, _) = parseSenderAndText(
                        effectiveText = effectiveText,
                        effectiveTitle = nonSelfTitle,
                        defaultFallbackTitle = defaultFallbackTitle,
                        isGenericAppTitle = isGenericApp || isSelf || isInstaTitle
                    )
                    if (colonSender != null && !isSelfName(colonSender, raw.selfName, raw.extraSelfNames)) {
                        senderName = colonSender
                        messageContent = colonText
                    } else {
                        senderName = nonSelfTitle ?: normalizedConv
                    }
                } else {
                    senderName = nonSelfTitle ?: normalizedConv
                }
            } else {
                isGroup = false
                groupTitle = null
                senderName = normalizedConv
            }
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
            val keepExplicitDmText = raw.isGroupConversation == false &&
                !nonSelfTitle.isNullOrBlank() &&
                !isGenericApp && !isSelf && !isInstaTitle &&
                (colonSender == null || !colonSender.equals(nonSelfTitle, ignoreCase = true))

            if (!keepExplicitDmText && colonSender != null && !isInvalidColonSenderCandidate(colonSender)) {
                if (isSelfName(colonSender, raw.selfName, raw.extraSelfNames)) {
                    return emptyList()
                }
                val senderMatchesTitle = !nonSelfTitle.isNullOrBlank() && colonSender.equals(nonSelfTitle, ignoreCase = true)
                val isIgSelfPrefixedHeader = raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                        raw.isGroupConversation != true &&
                        !nonSelfTitle.isNullOrBlank() &&
                        nonSelfTitle.startsWith("_") &&
                        !senderMatchesTitle
                val isInstaHandle = raw.packageName == NotificationMessageEntity.PKG_INSTAGRAM &&
                        (isInstagramUserHandle(effectiveTitle, raw) || isInstaTitle || isIgSelfPrefixedHeader)
                if (senderMatchesTitle && raw.isGroupConversation != true) {
                    isGroup = false
                    groupTitle = null
                    convTitle = nonSelfTitle!!
                    senderName = colonSender
                    messageContent = colonText
                } else {
                    senderName = colonSender
                    messageContent = colonText
                    convTitle = if (isGenericApp || isSelf || isInstaHandle || isInstaTitle) colonSender else effectiveTitle
                    isGroup = if (isInstaHandle || isInstaTitle || raw.isGroupConversation == false) false else isGroupMsg
                    groupTitle = if (isGroup) effectiveTitle else null
                }
            } else if (!nonSelfTitle.isNullOrBlank()) {
                convTitle = nonSelfTitle
                senderName = nonSelfTitle
                messageContent = effectiveText
                isGroup = false
                groupTitle = null
            }
        } else if (igSpaceAction != null) {
            senderName = igSpaceAction.first
            convTitle = igSpaceAction.first
            messageContent = igSpaceAction.second
            isGroup = false
            groupTitle = null
        } else if ((isGenericApp || isSelf || isInstaTitle) && !peopleFallbackPeer.isNullOrBlank()) {
            senderName = peopleFallbackPeer
            convTitle = peopleFallbackPeer
            messageContent = effectiveText
            isGroup = raw.isGroupConversation == true
            groupTitle = if (isGroup) peopleFallbackPeer else null
        } else if (isGenericApp || isSelf) {
            convTitle = defaultFallbackTitle
            if (isSelf) {
                return emptyList()
            }
        }

        // Final guard against conversationTitle or senderName becoming "You" or "Me"
        if (isSelfName(convTitle, raw.selfName, raw.extraSelfNames)) {
            convTitle = if (!isSelfName(senderName, raw.selfName, raw.extraSelfNames) && senderName.isNotBlank() && senderName != defaultFallbackTitle) {
                senderName
            } else {
                defaultFallbackTitle
            }
        }

        if (isSelfName(senderName, raw.selfName, raw.extraSelfNames) || isSelfName(convTitle, raw.selfName, raw.extraSelfNames)) {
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

        return assignCaptureOccurrences(raw, propagateViewOnceFromExtras(raw, results))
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

            if (potentialSender != null &&
                potentialSender.length in 1..40 &&
                !potentialSender.contains("\n") &&
                !isInvalidColonSenderCandidate(potentialSender)
            ) {
                val isGroup = !isGenericAppTitle
                return Triple(potentialSender, potentialText, isGroup)
            }
        }
        val fallbackSender = if (isGenericAppTitle) null else effectiveTitle
        return Triple(fallbackSender, effectiveText.trim(), false)
    }

    private fun isInvalidColonSenderCandidate(colonSender: String): Boolean {
        val trimmed = colonSender.trim()
        if (trimmed.isEmpty()) return true
        if (NotificationMessageEntity.isReactionSenderCorruption(trimmed)) return true
        if (trimmed.startsWith("Reacted ", ignoreCase = true) ||
            trimmed.startsWith("Liked ", ignoreCase = true) ||
            trimmed.startsWith("Loved ", ignoreCase = true)
        ) {
            return true
        }
        val lower = trimmed.lowercase()
        if (lower == "http" || lower == "https" || lower == "ftp") return true
        if (trimmed.matches(Regex("^\\d{1,2}$"))) return true
        return false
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

    fun isSelfName(
        name: String?,
        selfName: String? = null,
        extraSelfNames: Set<String> = emptySet()
    ): Boolean {
        if (name.isNullOrBlank()) return false
        val trimmed = name.trim()
        return trimmed.equals(SELF_SENDER, ignoreCase = true) ||
                trimmed.equals("Me", ignoreCase = true) ||
                trimmed.equals("Sent by you", ignoreCase = true) ||
                (!selfName.isNullOrBlank() && trimmed.equals(selfName.trim(), ignoreCase = true)) ||
                extraSelfNames.any { it.isNotBlank() && trimmed.equals(it.trim(), ignoreCase = true) }
    }

    fun isInstagramUserHandle(name: String?, raw: RawNotificationData): Boolean {
        if (name.isNullOrBlank() || raw.packageName != NotificationMessageEntity.PKG_INSTAGRAM) return false
        val trimmed = name.trim()
        return isSelfName(trimmed, raw.selfName, raw.extraSelfNames) ||
                (!raw.subText.isNullOrBlank() && trimmed.equals(raw.subText.trim(), ignoreCase = true))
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
        text: String?,
        hasStructuredMessages: Boolean = false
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

        // When Android already extracted structured MessagingStyle chat items, do not discard
        // the entire notification if a chat text/title contains words like "sharing" or "whatsapp web".
        if (hasStructuredMessages) return false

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

    private val IG_ACTION_SENDER_REGEX = Regex(
        "^([A-Za-z0-9._]{2,35})\\s+((?:sent you|sent a|sent an|shared a|shared an|reacted\\b|liked a|loved a|replied to).*)$",
        RegexOption.IGNORE_CASE
    )
    private val IG_ACTION_NON_SENDERS = setOf(
        "sent", "shared", "reacted", "liked", "loved", "replied", "someone", "they", "you", "me", "a", "an", "the"
    )

    private fun extractInstagramActionSender(
        packageName: String,
        effectiveText: String,
        raw: RawNotificationData
    ): Pair<String, String>? {
        if (packageName != NotificationMessageEntity.PKG_INSTAGRAM) return null
        if (effectiveText.contains(": ")) return null
        val match = IG_ACTION_SENDER_REGEX.find(effectiveText.trim()) ?: return null
        val candidate = NotificationMessageEntity.normalizeTitle(match.groupValues[1]) ?: return null
        val actionBody = match.groupValues[2].trim().ifBlank { return null }
        if (candidate.lowercase() in IG_ACTION_NON_SENDERS) return null
        if (isSelfName(candidate, raw.selfName, raw.extraSelfNames) || isInstagramUserHandle(candidate, raw)) return null
        return candidate to actionBody.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun cleanConversationCandidate(rawText: String?, raw: RawNotificationData): String? {
        val normalized = NotificationMessageEntity.normalizeTitle(rawText) ?: return null
        if (isSelfName(normalized, raw.selfName, raw.extraSelfNames) ||
            isInstagramUserHandle(normalized, raw) ||
            isGenericAppTitle(normalized) ||
            NotificationMessageEntity.isGenericConversationTitle(normalized) ||
            isSummaryText(normalized)
        ) {
            return null
        }
        return normalized
    }

    /**
     * Parses Android WhatsApp group notification headers formatted as `"Sender @ Group Name"`.
     * Requires space-around-at (`" @ "`) and ignores email-style or generic app strings.
     */
    fun splitSenderAtGroup(rawValue: String?): Pair<String, String>? {
        if (rawValue.isNullOrBlank()) return null
        val cleaned = NotificationMessageEntity.normalizeTitle(rawValue) ?: return null
        if (!cleaned.contains(" @ ")) return null
        val sender = NotificationMessageEntity.normalizeTitle(cleaned.substringBeforeLast(" @ ").trim()) ?: return null
        val group = NotificationMessageEntity.normalizeTitle(cleaned.substringAfterLast(" @ ").trim()) ?: return null
        if (sender.isBlank() || group.isBlank()) return null
        if (sender.contains("@") || group.contains("://")) return null
        if (isGenericAppTitle(group) || NotificationMessageEntity.isGenericConversationTitle(group)) return null
        return sender to group
    }

    fun isSummaryText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val trimmed = text.trim()
        return trimmed.matches(Regex("\\d+\\s+new messages.*", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("\\d+\\s+messages.*", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("\\d+\\s+new notifications?.*", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("\\d+\\s+notifications?.*", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("^\\d+\\s+(?:active\\s+)?(?:chats?|conversations?)$", RegexOption.IGNORE_CASE))
    }

    internal fun shouldIgnoreExplicitGroupSummary(
        isExplicitSummary: Boolean,
        messagingMessages: List<ParsedMessagingMessage>,
        parsedLines: List<String> = emptyList(),
        hasSingleFallbackText: Boolean = false
    ): Boolean = isExplicitSummary && messagingMessages.isEmpty() && parsedLines.isEmpty() && !hasSingleFallbackText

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
        val isViewOnce = isViewOnceText(cleanText)
        val conversationId = NotificationMessageEntity.generateConversationId(
            packageName = raw.packageName,
            isGroup = isGroup,
            conversationTitle = cleanConv
        )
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
            ),
            conversationId = conversationId,
            isViewOnce = isViewOnce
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

    fun isExplicitViewOnceMarker(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase()
        return trimmed.contains("①") ||
            trimmed.contains("\u2460") ||
            trimmed.contains("1️⃣") ||
            trimmed.contains("1\u20E3") ||
            lower.contains("view once") ||
            lower.contains("view-once") ||
            lower.contains("disappearing photo") ||
            lower.contains("disappearing video") ||
            lower.contains("opened a photo") ||
            lower.contains("opened a video") ||
            lower.contains("sent a view once") ||
            lower.contains("photo (view once)") ||
            lower.contains("video (view once)")
    }

    private fun rawHasExplicitViewOnce(raw: RawNotificationData): Boolean {
        return listOf(raw.text, raw.bigText, raw.subText, raw.summaryText, raw.infoText)
            .any { !it.isNullOrBlank() && isExplicitViewOnceMarker(it) }
    }

    private fun isGenericMediaPlaceholder(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower == "photo" ||
            lower == "video" ||
            lower == "attachment" ||
            lower == "image" ||
            lower == "sent a photo" ||
            lower == "sent a video" ||
            lower == "sent you a photo" ||
            lower == "sent you a video" ||
            lower == "shared a photo" ||
            lower == "shared a video" ||
            lower == "📷 photo" ||
            lower == "🎥 video" ||
            lower.startsWith("📷 ") ||
            lower.startsWith("🎥 ")
    }

    private fun propagateViewOnceFromExtras(
        raw: RawNotificationData,
        entities: List<NotificationMessageEntity>
    ): List<NotificationMessageEntity> {
        if (entities.isEmpty() || !rawHasExplicitViewOnce(raw)) return entities
        val isMultiBatch = raw.messagingStyleMessages.size > 1 || raw.textLines.size > 1
        if (!isMultiBatch) {
            return entities.map { entity ->
                if (!NotificationMessageEntity.isDeletedNotice(entity.status, entity.mediaTypeHint, entity.messageText)) {
                    entity.copy(isViewOnce = true)
                } else {
                    entity
                }
            }
        }
        val latestNonDeletedIdx = entities.indexOfLast {
            !NotificationMessageEntity.isDeletedNotice(it.status, it.mediaTypeHint, it.messageText)
        }
        if (latestNonDeletedIdx < 0) return entities
        val target = entities[latestNonDeletedIdx]
        val isMediaOrAttachment = target.mediaTypeHint != NotificationMessageEntity.MEDIA_HINT_NONE ||
            isGenericMediaPlaceholder(target.messageText) ||
            raw.hasImageAttachment
        if (!isMediaOrAttachment) return entities
        return entities.mapIndexed { idx, entity ->
            if (idx == latestNonDeletedIdx) entity.copy(isViewOnce = true) else entity
        }
    }

    fun isViewOnceText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return isExplicitViewOnceMarker(trimmed)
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
