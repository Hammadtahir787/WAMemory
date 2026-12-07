package com.wamemory.app.ai

import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.view.textclassifier.TextLinks
import com.wamemory.app.data.local.entity.ExtractedEntity
import java.util.Calendar
import java.util.Locale

/**
 * 100% offline structured information extractor for WAMemory Smart Vault.
 * Uses compiled regular expressions + optional offline Android TextClassifier (API 26+)
 * to extract IBANs, wallets/payment IDs, phones, currency amounts, URLs, emails, OTPs, and deadlines.
 */
class SmartVaultExtractor(
    private val context: Context? = null
) {

    fun extractFromText(
        text: String,
        conversationId: String,
        sourceMessageId: Long? = null,
        sourceMediaId: Long? = null,
        referenceTimeMillis: Long = System.currentTimeMillis()
    ): List<ExtractedEntity> {
        if (text.isBlank() || conversationId.isBlank()) return emptyList()
        val results = mutableListOf<ExtractedEntity>()
        val seenKeys = HashSet<String>()

        fun addEntity(
            type: String,
            raw: String,
            normalized: String,
            matchStart: Int,
            eventTimestampMillis: Long? = null
        ) {
            val cleanRaw = raw.trim()
            val cleanNorm = normalized.trim()
            if (cleanRaw.isEmpty() || cleanNorm.isEmpty()) return
            val key = "$type|$cleanNorm|$conversationId"
            if (!seenKeys.add(key)) return

            results.add(
                ExtractedEntity(
                    entityType = type,
                    rawValue = cleanRaw,
                    normalizedValue = cleanNorm,
                    contextSnippet = buildSnippet(text, matchStart, cleanRaw.length),
                    conversationId = conversationId,
                    sourceMessageId = sourceMessageId,
                    sourceMediaId = sourceMediaId,
                    eventTimestampMillis = eventTimestampMillis,
                    createdAtMillis = referenceTimeMillis
                )
            )
        }

        // 1. Pakistani & International IBANs
        PK_IBAN_REGEX.findAll(text).forEach { m ->
            val norm = m.value.replace(Regex("\\s+"), "").uppercase(Locale.US)
            addEntity(ExtractedEntity.TYPE_IBAN, m.value, norm, m.range.first)
        }
        GENERAL_IBAN_REGEX.findAll(text).forEach { m ->
            val norm = m.value.replace(Regex("\\s+"), "").uppercase(Locale.US)
            if (norm.length in 15..34) {
                addEntity(ExtractedEntity.TYPE_IBAN, m.value, norm, m.range.first)
            }
        }

        // 2. Payment Wallet / Account Numbers (Easypaisa, JazzCash, SadaPay, NayaPay, Raast, Bank Account)
        PAYMENT_CONTEXT_REGEX.findAll(text).forEach { m ->
            val valueGroup = m.groups[2]?.value ?: return@forEach
            val norm = valueGroup.replace(Regex("[\\s-]"), "")
            if (norm.length >= 8) {
                addEntity(ExtractedEntity.TYPE_PAYMENT_ID, m.value.trim(), norm, m.range.first)
            }
        }

        // 3. Pakistani / Mobile Phones (03XX-XXXXXXX or +92 3XX XXXXXXX)
        PK_PHONE_REGEX.findAll(text).forEach { m ->
            val digits = m.value.replace(Regex("[^0-9]"), "")
            val normalized = when {
                digits.startsWith("923") && digits.length == 12 -> "0" + digits.substring(2)
                digits.startsWith("03") && digits.length == 11 -> digits
                else -> digits
            }
            if (normalized.length >= 10) {
                addEntity(ExtractedEntity.TYPE_PHONE, m.value, normalized, m.range.first)
            }
        }

        // 4. Currency Amounts (Rs., PKR, $, USD, EUR, GBP)
        AMOUNT_PREFIX_REGEX.findAll(text).forEach { m ->
            val norm = m.value.replace(Regex("\\s+"), " ").uppercase(Locale.US)
            addEntity(ExtractedEntity.TYPE_AMOUNT, m.value, norm, m.range.first)
        }
        AMOUNT_SUFFIX_REGEX.findAll(text).forEach { m ->
            val norm = m.value.replace(Regex("\\s+"), " ").uppercase(Locale.US)
            addEntity(ExtractedEntity.TYPE_AMOUNT, m.value, norm, m.range.first)
        }

        // 5. URLs
        URL_REGEX.findAll(text).forEach { m ->
            val trimmedUrl = m.value.trimEnd('.', ',', ';', ')', ']')
            val norm = trimmedUrl.lowercase(Locale.US)
            addEntity(ExtractedEntity.TYPE_URL, trimmedUrl, norm, m.range.first)
        }

        // 6. Emails
        EMAIL_REGEX.findAll(text).forEach { m ->
            addEntity(ExtractedEntity.TYPE_EMAIL, m.value, m.value.lowercase(Locale.US), m.range.first)
        }

        // 7. OTP / Verification Codes
        OTP_REGEX.findAll(text).forEach { m ->
            val code = m.groups[1]?.value ?: return@forEach
            addEntity(ExtractedEntity.TYPE_OTP_CODE, code, code, m.range.first)
        }

        // 8. Deadlines / Action Dates (intent cue + date/day expression or offline TextClassifier datetime)
        if (DEADLINE_INTENT_REGEX.containsMatchIn(text)) {
            val explicitDateMatch = DATE_CUE_REGEX.find(text)
            if (explicitDateMatch != null) {
                val parsedTs = estimateDateMillis(explicitDateMatch.value, referenceTimeMillis)
                val rawLabel = buildSnippet(text, explicitDateMatch.range.first, explicitDateMatch.value.length, maxRadius = 35)
                addEntity(
                    type = ExtractedEntity.TYPE_DEADLINE,
                    raw = explicitDateMatch.value,
                    normalized = explicitDateMatch.value.lowercase(Locale.US),
                    matchStart = explicitDateMatch.range.first,
                    eventTimestampMillis = parsedTs
                )
                // Also ensure contextSnippet isn't identical/empty
                if (rawLabel.isBlank()) {
                    // no-op
                }
            } else {
                extractDateTimeViaTextClassifier(text, referenceTimeMillis)?.let { (dateText, ts) ->
                    addEntity(
                        type = ExtractedEntity.TYPE_DEADLINE,
                        raw = dateText,
                        normalized = dateText.lowercase(Locale.US),
                        matchStart = text.indexOf(dateText).coerceAtLeast(0),
                        eventTimestampMillis = ts
                    )
                }
            }
        }

        return results
    }

    private fun extractDateTimeViaTextClassifier(
        text: String,
        referenceTimeMillis: Long
    ): Pair<String, Long?>? {
        val ctx = context ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return try {
            val manager = ctx.getSystemService(TextClassificationManager::class.java) ?: return null
            val classifier = manager.textClassifier
            val request = TextLinks.Request.Builder(text)
                .setEntityConfig(
                    TextClassifier.EntityConfig.createWithExplicitEntityList(
                        listOf(TextClassifier.TYPE_DATE_TIME, TextClassifier.TYPE_DATE)
                    )
                )
                .build()
            val links = classifier.generateLinks(request)
            val firstDateLink = links.links.firstOrNull { link ->
                (0 until link.entityCount).any { idx ->
                    val ent = link.getEntity(idx)
                    ent == TextClassifier.TYPE_DATE || ent == TextClassifier.TYPE_DATE_TIME
                }
            } ?: return null
            val matchedText = text.substring(firstDateLink.start, firstDateLink.end).trim()
            if (matchedText.isBlank()) return null
            matchedText to estimateDateMillis(matchedText, referenceTimeMillis)
        } catch (_: Throwable) {
            null
        }
    }

    private fun estimateDateMillis(cue: String, refMillis: Long): Long? {
        val lower = cue.lowercase(Locale.US).trim()
        val cal = Calendar.getInstance().apply {
            timeInMillis = refMillis
            set(Calendar.HOUR_OF_DAY, 10)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return when {
            lower == "today" -> cal.timeInMillis
            lower == "tomorrow" -> {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                cal.timeInMillis
            }
            DAY_NAME_MAP.containsKey(lower.removePrefix("next ").trim()) -> {
                val targetDow = DAY_NAME_MAP[lower.removePrefix("next ").trim()] ?: return null
                var daysAhead = (targetDow - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7
                if (daysAhead == 0) daysAhead = 7
                cal.add(Calendar.DAY_OF_YEAR, daysAhead)
                cal.timeInMillis
            }
            else -> {
                val numeric = Regex("^(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{2,4}))?$").find(lower)
                if (numeric != null) {
                    val day = numeric.groupValues[1].toIntOrNull() ?: return null
                    val month = (numeric.groupValues[2].toIntOrNull() ?: return null) - 1
                    val yearRaw = numeric.groupValues[3].toIntOrNull()
                    val year = when {
                        yearRaw == null -> cal.get(Calendar.YEAR)
                        yearRaw < 100 -> 2000 + yearRaw
                        else -> yearRaw
                    }
                    if (day in 1..31 && month in 0..11) {
                        cal.set(year, month, day)
                        cal.timeInMillis
                    } else null
                } else {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                    cal.timeInMillis
                }
            }
        }
    }

    private fun buildSnippet(
        fullText: String,
        start: Int,
        matchLen: Int,
        maxRadius: Int = 45
    ): String {
        val from = (start - maxRadius).coerceAtLeast(0)
        val to = (start + matchLen + maxRadius).coerceAtMost(fullText.length)
        val slice = fullText.substring(from, to).replace('\n', ' ').trim()
        return buildString {
            if (from > 0) append("…")
            append(slice)
            if (to < fullText.length) append("…")
        }
    }

    companion object {
        private val PK_IBAN_REGEX = Regex("\\bPK\\d{2}\\s?[A-Z]{4}\\s?\\d{4}\\s?\\d{4}\\s?\\d{4}\\s?\\d{4}\\b", RegexOption.IGNORE_CASE)
        private val GENERAL_IBAN_REGEX = Regex("\\b[A-Z]{2}\\d{2}(?:\\s?[A-Z0-9]{4}){3,7}\\b")
        private val PAYMENT_CONTEXT_REGEX = Regex(
            "(?i)\\b(easypaisa|jazzcash|sadapay|nayapay|raast|meezan|hbl|ubl|alfalah|mcb|acc(?:ount)?(?:\\s*no\\.?)?)\\b\\s*(?:is|:|-|#)?\\s*(\\+?\\d[\\d\\s-]{7,18}\\d)"
        )
        private val PK_PHONE_REGEX = Regex("(?:\\+92[- ]?3\\d{2}[- ]?\\d{7}|\\b03\\d{2}[- ]?\\d{7}\\b)")
        private val AMOUNT_PREFIX_REGEX = Regex("(?i)(?:Rs\\.?|PKR|USD|EUR|\\$|£)\\s?\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?|\\b(?:Rs\\.?|PKR)\\s?\\d+(?:\\.\\d{1,2})?\\b")
        private val AMOUNT_SUFFIX_REGEX = Regex("(?i)\\b\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?\\s?(?:rupees|pkr|rs|usd|dollars)\\b")
        private val URL_REGEX = Regex("https?://[^\\s<>\"]+|\\bwww\\.[^\\s<>\"]+", RegexOption.IGNORE_CASE)
        private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
        private val OTP_REGEX = Regex("(?i)\\b(?:otp|code|pin|verification(?:\\s+code)?|passcode)\\s*(?:is|:|-)?\\s*(\\d{4,8})\\b")
        private val DEADLINE_INTENT_REGEX = Regex(
            "(?i)\\b(submit|submission|exam|quiz|assignment|meeting|meet|pay|payment|due|deadline|viva|presentation|interview|appointment|class|session|test)\\b"
        )
        private val DATE_CUE_REGEX = Regex(
            "(?i)\\b(today|tomorrow|(?:next\\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)|\\d{1,2}[/-]\\d{1,2}(?:[/-]\\d{2,4})?|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+\\d{1,2})\\b"
        )

        private val DAY_NAME_MAP = mapOf(
            "sunday" to Calendar.SUNDAY,
            "monday" to Calendar.MONDAY,
            "tuesday" to Calendar.TUESDAY,
            "wednesday" to Calendar.WEDNESDAY,
            "thursday" to Calendar.THURSDAY,
            "friday" to Calendar.FRIDAY,
            "saturday" to Calendar.SATURDAY
        )
    }
}
