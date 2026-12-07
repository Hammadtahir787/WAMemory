package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Entity representing a captured WhatsApp notification message.
 * Truthful status tracking: never fabricates deleted events.
 */
@Entity(
    tableName = "notification_messages",
    indices = [
        Index(value = ["conversationId"]),
        Index(value = ["conversationId", "timestamp"]),
        Index(value = ["conversationTitle"]),
        Index(value = ["timestamp"]),
        Index(value = ["packageName"]),
        Index(value = ["notificationKey"]),
        Index(value = ["senderName"]),
        Index(value = ["fingerprint"], unique = true),
        // A notification callback is an event distinct from the logical message identity.
        // Keep it unique as well so a replayed callback cannot insert a second row when
        // Android changes the notification payload shape between deliveries.
        Index(value = ["captureFingerprint"], unique = true),
        Index(value = ["isViewOnce"]),
        Index(value = ["isProtected"]),
        Index(value = ["isProtected", "protectedAt"])
    ]
)
data class NotificationMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val packageName: String,
    val conversationTitle: String,
    val senderName: String,
    val messageText: String,
    val timestamp: Long,
    val postTimeMillis: Long,
    val isGroup: Boolean = false,
    val groupTitle: String? = null,
    val notificationKey: String = "",
    val notificationId: Int = 0,
    val notificationTag: String? = null,
    val subText: String? = null,
    val summaryText: String? = null,
    val isHiddenPreview: Boolean = false,
    val mediaTypeHint: String? = null, // "PHOTO", "VIDEO", "AUDIO", "VOICE", "STICKER", "DOCUMENT", "NONE"
    val status: String = STATUS_CAPTURED, // "CAPTURED", "EDITED", "DELETED_NOTICE", "PREVIEW_HIDDEN"
    val isEdited: Boolean = false,
    val originalText: String? = null,
    val isRead: Boolean = false,
    val archivedAtMillis: Long = System.currentTimeMillis(),
    val fingerprint: String = "",
    val captureFingerprint: String = "",
    val thumbnailPath: String? = null,
    val conversationId: String = "",
    val isViewOnce: Boolean = false,
    val viewOnceLocalPath: String? = null,
    val isProtected: Boolean = false,
    val protectedAt: Long? = null
) {
    companion object {
        const val STATUS_CAPTURED = "CAPTURED"
        const val STATUS_EDITED = "EDITED"
        const val STATUS_DELETED_NOTICE = "DELETED_NOTICE"
        const val STATUS_PREVIEW_HIDDEN = "PREVIEW_HIDDEN"
        const val STATUS_CALL_LOG = "CALL_LOG"

        fun isCallLog(status: String): Boolean = status == STATUS_CALL_LOG

        fun isMissedCallText(text: String): Boolean {
            val lower = text.trim().lowercase()
            return lower.contains("missed") ||
                lower.contains("unanswered") ||
                lower.contains("no answer") ||
                lower.contains("declined")
        }

        const val MEDIA_HINT_PHOTO = "PHOTO"
        const val MEDIA_HINT_VIDEO = "VIDEO"
        const val MEDIA_HINT_AUDIO = "AUDIO"
        const val MEDIA_HINT_VOICE = "VOICE"
        const val MEDIA_HINT_STICKER = "STICKER"
        const val MEDIA_HINT_DOCUMENT = "DOCUMENT"
        const val MEDIA_HINT_NONE = "NONE"

        const val PKG_WHATSAPP = "com.whatsapp"
        const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        const val PKG_INSTAGRAM = "com.instagram.android"

        private val INVISIBLE_MARKS_REGEX = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")
        private val IG_ACCOUNT_PREFIX_REGEX = Regex(
            "^\\((?:_[a-zA-Z0-9._]{1,29}|[a-zA-Z0-9._]*[._][a-zA-Z0-9._]{2,29})\\)\\s+"
        )

        /**
         * Normalizes conversation titles and sender names by stripping ephemeral notification
         * suffixes such as "(2 messages)", "(3 new messages)", or "(2)" added by WhatsApp,
         * Instagram multi-account handle prefixes such as "(_account) ", and invisible Unicode marks.
         */
        fun normalizeTitle(title: String?): String? {
            if (title.isNullOrBlank()) return null
            var cleaned = title
                .replace('\u00A0', ' ')
                .replace(INVISIBLE_MARKS_REGEX, "")
                .replace(Regex("\\s+"), " ")
                .trim()
            cleaned = cleaned.replace(IG_ACCOUNT_PREFIX_REGEX, "").trim()
            cleaned = cleaned.replace(Regex("\\s*:\\s*$"), "")
            cleaned = cleaned.replace(Regex("\\s*\\(\\d+\\s+new\\s+messages?\\)$", RegexOption.IGNORE_CASE), "")
            cleaned = cleaned.replace(Regex("\\s*\\(\\d+\\s+messages?\\)$", RegexOption.IGNORE_CASE), "")
            cleaned = cleaned.replace(Regex("\\s*\\(\\d+\\)$"), "")
            cleaned = cleaned.replace(Regex("\\s*:\\s*$"), "")
            val result = cleaned.trim().ifBlank { null } ?: return null
            if (result.matches(Regex("^\\d+\\s+new\\s+messages?.*$", RegexOption.IGNORE_CASE)) ||
                result.matches(Regex("^\\d+\\s+messages?.*$", RegexOption.IGNORE_CASE))
            ) {
                return null
            }
            return result
        }

        fun isReactionSenderCorruption(senderName: String?): Boolean {
            if (senderName.isNullOrBlank()) return false
            val trimmed = senderName.trim()
            return trimmed.matches(Regex("^(?:reacted|liked|loved)\\b.*\\bto your message\\b.*$", RegexOption.IGNORE_CASE))
        }

        /**
         * Generates a deterministic thread key from package name, group flag, and normalized conversation title.
         * Ensures WhatsApp and WhatsApp Business remain separated and unread counts like "(2 messages)"
         * never split one chat into multiple threads.
         */
        fun generateConversationId(
            packageName: String,
            isGroup: Boolean,
            conversationTitle: String
        ): String {
            val normPkg = packageName.trim().lowercase()
            val cleanConv = (normalizeTitle(conversationTitle) ?: conversationTitle.trim()).lowercase()
            val kind = if (isGroup) "GROUP" else "DM"
            return sha256("THREAD|$normPkg|$kind|$cleanConv")
        }

        fun isGenericConversationTitle(title: String?): Boolean {
            if (title.isNullOrBlank()) return true
            val trimmed = title.trim()
            return trimmed.equals("WhatsApp", ignoreCase = true) ||
                    trimmed.equals("WhatsApp Chat", ignoreCase = true) ||
                    trimmed.equals("WhatsApp Business", ignoreCase = true) ||
                    trimmed.equals("Instagram", ignoreCase = true) ||
                    trimmed.equals("Instagram Direct", ignoreCase = true) ||
                    trimmed.equals("You", ignoreCase = true) ||
                    trimmed.equals("Me", ignoreCase = true) ||
                    trimmed.equals("Unknown", ignoreCase = true)
        }

        fun isDeletedNotice(status: String?, mediaTypeHint: String?, text: String?): Boolean {
            if (status == STATUS_DELETED_NOTICE || mediaTypeHint == STATUS_DELETED_NOTICE) return true
            if (text.isNullOrBlank()) return false
            val trimmed = text.trim()
            return trimmed.equals("This message was deleted", ignoreCase = true) ||
                    trimmed.equals("You deleted this message", ignoreCase = true) ||
                    trimmed.equals("Message deleted", ignoreCase = true) ||
                    trimmed.equals("Unsent a message", ignoreCase = true) ||
                    trimmed.equals("This message was unsent", ignoreCase = true) ||
                    trimmed.equals("Unsent an attachment", ignoreCase = true)
        }

        /**
         * Generates a stable deterministic fingerprint using normalized package, conversation,
         * sender, message text, and message timestamp.  This deliberately does not
         * include the notification key or parsing mode: a MessagingStyle update and a
         * fallback payload can represent the same message.
         */
        fun generateFingerprint(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String,
            timestamp: Long,
            notificationKey: String = "",
            postTimeMillis: Long = 0L,
            isMessagingStyle: Boolean = true
        ): String {
            val normPkg = packageName.trim().lowercase()
            val cleanConv = normalizeTitle(conversationTitle) ?: conversationTitle.trim()
            val normConv = cleanConv.lowercase()
            val cleanSender = normalizeTitle(senderName) ?: senderName.trim()
            val normSender = cleanSender.lowercase()
            val normText = messageText.trim()
            // The fallback parser uses postTime as timestamp when the source does not
            // expose a message timestamp.  It is still preferable to a broad text/time
            // window and preserves separate, identical messages at different times.
            return sha256("MSG|$normPkg|$normConv|$normSender|$timestamp|$normText")
        }

        /**
         * Identifies one captured StatusBarNotification event. This is intentionally
         * separate from [generateFingerprint]: one event can be parsed through different
         * Android payload representations but must only be stored once.
         */
        fun generateCaptureFingerprint(
            packageName: String,
            conversationTitle: String,
            senderName: String,
            messageText: String,
            notificationKey: String,
            notificationId: Int,
            notificationTag: String?,
            postTimeMillis: Long,
            occurrence: Int = 0
        ): String {
            val normPkg = packageName.trim().lowercase()
            val normConv = (normalizeTitle(conversationTitle) ?: conversationTitle.trim()).lowercase()
            val normSender = (normalizeTitle(senderName) ?: senderName.trim()).lowercase()
            // StatusBarNotification keys encode the notification tag. WhatsApp can
            // publish a group-summary and a MessagingStyle child for the same event
            // with only that tag segment changed, so omit it here.
            val stableNotificationKey = notificationKey
                .split('|')
                .let { parts -> if (parts.size >= 5) parts.mapIndexed { index, value -> if (index == 3) "" else value }.joinToString("|") else notificationKey.trim() }
            val raw = listOf(
                "EVENT", normPkg, stableNotificationKey, notificationId.toString(),
                postTimeMillis.toString(), normConv,
                normSender, messageText.trim(), occurrence.toString()
            ).joinToString("|")
            return sha256(raw)
        }

        fun sha256(input: String): String {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /**
         * Stable comparator ordering notifications newest first (descending timestamp),
         * using database record ID descending as a secondary tie-breaker.
         */
        val NEWEST_FIRST_COMPARATOR: Comparator<NotificationMessageEntity> =
            Comparator { a, b ->
                val effectiveA = if (a.timestamp > 0) a.timestamp else a.postTimeMillis
                val effectiveB = if (b.timestamp > 0) b.timestamp else b.postTimeMillis
                val timeCompare = effectiveB.compareTo(effectiveA)
                if (timeCompare != 0) timeCompare else b.id.compareTo(a.id)
            }

        /**
         * Stable comparator ordering notifications oldest first (ascending timestamp),
         * using database record ID ascending as a secondary tie-breaker.
         */
        val OLDEST_FIRST_COMPARATOR: Comparator<NotificationMessageEntity> =
            Comparator { a, b ->
                val effectiveA = if (a.timestamp > 0) a.timestamp else a.postTimeMillis
                val effectiveB = if (b.timestamp > 0) b.timestamp else b.postTimeMillis
                val timeCompare = effectiveA.compareTo(effectiveB)
                if (timeCompare != 0) timeCompare else a.id.compareTo(b.id)
            }
    }
}
