package com.wamemory.app.ai

import com.wamemory.app.data.local.dao.EmbeddingDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.Int8VectorCodec
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.util.DateFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class SemanticMessageHit(
    val message: NotificationMessageEntity,
    val semanticSimilarity: Float,
    val fusedScore: Float,
    val matchPercent: Int,
    val matchedViaFts: Boolean,
    val matchedViaVector: Boolean
)

data class RagCitation(
    val messageId: Long,
    val conversationId: String,
    val conversationTitle: String,
    val senderName: String,
    val timestamp: Long,
    val snippet: String,
    val matchPercent: Int
)

data class LocalRagResult(
    val query: String,
    val answerSummary: String,
    val engineLabel: String,
    val confidence: Float = 0f,
    val citations: List<RagCitation>,
    val semanticHits: List<SemanticMessageHit>,
    val mediaOcrHits: List<MediaFileEntity>
)

/**
 * On-Device Hybrid Search (Room FTS4 + Cosine Vector RRF) and Local Extractive RAG Engine.
 * Runs completely offline on Dispatchers.IO / Dispatchers.Default.
 */
class LocalRagEngine(
    private val notificationDao: NotificationDao,
    private val mediaDao: MediaDao,
    private val embeddingDao: EmbeddingDao,
    private val embeddingEngine: TextEmbeddingEngine
) {

    suspend fun searchAndAnswer(
        rawQuery: String,
        limit: Int = 30
    ): LocalRagResult = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.length < 2) {
            return@withContext LocalRagResult(
                query = query,
                answerSummary = "",
                engineLabel = embeddingEngine.engineName,
                confidence = 0f,
                citations = emptyList(),
                semanticHits = emptyList(),
                mediaOcrHits = emptyList()
            )
        }

        val ftsQuery = buildSafeFtsQuery(query)

        // 1. Lexical branch: Room FTS4 messages & Media OCR FTS4
        val ftsMessages = if (ftsQuery.isNotBlank()) {
            try {
                notificationDao.searchFtsMessages(ftsQuery, limit = 40)
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()

        val mediaHits = if (ftsQuery.isNotBlank()) {
            try {
                mediaDao.searchMediaFts(ftsQuery, limit = 15)
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()

        // 2. Semantic branch: Zero-allocation cosine similarity over Int8 vectors on Dispatchers.Default
        val storedVectors = embeddingDao.getAllEmbeddings(embeddingEngine.modelVersion)
        val queryVector = embeddingEngine.embed(query)

        val vectorRanked = withContext(Dispatchers.Default) {
            if (storedVectors.isEmpty()) return@withContext emptyList()
            storedVectors
                .asSequence()
                .map { proj ->
                    val sim = Int8VectorCodec.cosineSimilarity(
                        queryFloat = queryVector,
                        targetInt8 = proj.embeddingInt8,
                        targetScale = proj.quantScale
                    )
                    proj.messageId to sim
                }
                .filter { (_, sim) -> sim >= 0.22f }
                .sortedByDescending { it.second }
                .take(40)
                .toList()
        }

        val ftsRankById = HashMap<Long, Int>(ftsMessages.size)
        val messageById = HashMap<Long, NotificationMessageEntity>(ftsMessages.size + vectorRanked.size)
        ftsMessages.forEachIndexed { idx, msg ->
            ftsRankById[msg.id] = idx + 1
            messageById[msg.id] = msg
        }

        val missingIds = vectorRanked.map { it.first }.filter { it !in messageById }
        if (missingIds.isNotEmpty()) {
            for (chunk in missingIds.chunked(200)) {
                val loaded = notificationDao.getMessagesByIds(chunk)
                for (msg in loaded) {
                    messageById[msg.id] = msg
                }
            }
        }

        val vectorRankById = HashMap<Long, Pair<Int, Float>>(vectorRanked.size)
        vectorRanked.forEachIndexed { idx, (msgId, sim) ->
            vectorRankById[msgId] = (idx + 1) to sim
        }

        // 3. Reciprocal Rank Fusion (k = 40) combining FTS4 + Neural/Lexical Cosine Similarity
        val semanticHits = fuseAndRank(
            candidateMessages = messageById.values.toList(),
            ftsRankById = ftsRankById,
            vectorRankById = vectorRankById,
            query = query,
            limit = limit
        )

        val ragAnswer = synthesizeAnswer(
            query = query,
            semanticHits = semanticHits,
            mediaOcrHits = mediaHits
        )

        val confidenceScore = (semanticHits.firstOrNull()?.matchPercent ?: if (mediaHits.isNotEmpty()) 70 else 0) / 100f

        LocalRagResult(
            query = query,
            answerSummary = ragAnswer.first,
            engineLabel = embeddingEngine.engineName,
            confidence = confidenceScore,
            citations = ragAnswer.second,
            semanticHits = semanticHits,
            mediaOcrHits = mediaHits
        )
    }

    companion object {
        private val STOP_WORDS = setOf(
            "the", "a", "an", "is", "are", "was", "were", "am", "be", "been",
            "do", "did", "does", "what", "where", "when", "who", "whom", "which",
            "how", "why", "we", "you", "i", "me", "my", "our", "your", "they",
            "to", "of", "in", "on", "at", "for", "from", "with", "about", "that",
            "this", "it", "and", "or", "if", "so", "please", "tell", "find", "show"
        )

        private val ANSWER_SIGNAL_REGEX = Regex(
            "(\\b\\d{1,2}:\\d{2}\\b|\\b\\d{1,2}\\s?(?:am|pm)\\b|\\btoday\\b|\\btomorrow\\b|\\bmonday\\b|\\btuesday\\b|\\bwednesday\\b|\\bthursday\\b|\\bfriday\\b|\\bsaturday\\b|\\bsunday\\b|\\brs\\.?\\s?\\d+|\\$\\d+|\\bat\\s+[A-Z][a-z]+)",
            RegexOption.IGNORE_CASE
        )

        fun buildSafeFtsQuery(rawQuery: String): String {
            val cleanTokens = rawQuery
                .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .trim()
                .split(Regex("\\s+"))
                .map { it.trim() }
                .filter { it.length >= 2 }

            if (cleanTokens.isEmpty()) return ""
            val contentTokens = cleanTokens.filter { it.lowercase(Locale.US) !in STOP_WORDS }
            val chosen = if (contentTokens.isNotEmpty()) contentTokens else cleanTokens
            return chosen.distinct().joinToString(" OR ") { "$it*" }
        }

        fun fuseAndRank(
            candidateMessages: List<NotificationMessageEntity>,
            ftsRankById: Map<Long, Int>,
            vectorRankById: Map<Long, Pair<Int, Float>>,
            query: String,
            limit: Int = 30,
            nowMillis: Long = System.currentTimeMillis()
        ): List<SemanticMessageHit> {
            if (candidateMessages.isEmpty()) return emptyList()
            val rrfK = 40f
            val queryLower = query.lowercase(Locale.US)

            val scored = candidateMessages.mapNotNull { msg ->
                if (msg.status == NotificationMessageEntity.STATUS_DELETED_NOTICE ||
                    msg.status == NotificationMessageEntity.STATUS_PREVIEW_HIDDEN
                ) return@mapNotNull null

                val ftsRank = ftsRankById[msg.id]
                val vecEntry = vectorRankById[msg.id]
                val vecRank = vecEntry?.first
                val vecSim = vecEntry?.second ?: 0f

                var rrfScore = 0f
                // Strongly weight lexical FTS4 hits so bilingual / Romanized Urdu terms stay at top
                if (ftsRank != null) rrfScore += 1.55f / (rrfK + ftsRank)
                if (vecRank != null) rrfScore += (1.15f / (rrfK + vecRank)) + (vecSim * 0.04f)
                if (msg.messageText.lowercase(Locale.US).contains(queryLower)) {
                    rrfScore += 0.035f
                }
                if (rrfScore <= 0f) return@mapNotNull null

                // Gentle recency tie-breaker (max +0.012 for recent messages)
                val ageDays = ((nowMillis - msg.timestamp).coerceAtLeast(0L) / 86_400_000f)
                rrfScore += 0.012f / (1f + ageDays / 30f)

                val displayPct = when {
                    ftsRank != null && vecSim > 0f -> (62f + vecSim * 35f).toInt().coerceIn(64, 99)
                    vecSim > 0f -> (vecSim * 100f).toInt().coerceIn(35, 96)
                    ftsRank != null -> (90 - (ftsRank * 2)).coerceIn(58, 94)
                    else -> 50
                }

                SemanticMessageHit(
                    message = msg,
                    semanticSimilarity = vecSim,
                    fusedScore = rrfScore,
                    matchPercent = displayPct,
                    matchedViaFts = ftsRank != null,
                    matchedViaVector = vecRank != null
                )
            }

            return scored
                .sortedWith(compareByDescending<SemanticMessageHit> { it.fusedScore }.thenByDescending { it.message.timestamp })
                .take(limit)
        }

        /**
         * Extractive local RAG synthesizer: summarizes grounded answers strictly from retrieved
         * messages and OCR-indexed media with zero hallucinated facts.
         */
        fun synthesizeAnswer(
            query: String,
            semanticHits: List<SemanticMessageHit>,
            mediaOcrHits: List<MediaFileEntity>
        ): Pair<String, List<RagCitation>> {
            if (semanticHits.isEmpty() && mediaOcrHits.isEmpty()) {
                return "No closely matching offline memories found for \"$query\"." to emptyList()
            }

            val topForAnswer = semanticHits
                .sortedWith(
                    compareByDescending<SemanticMessageHit> {
                        val hasSignal = ANSWER_SIGNAL_REGEX.containsMatchIn(it.message.messageText)
                        if (hasSignal) 1 else 0
                    }.thenByDescending { it.fusedScore }
                )
                .take(3)

            val citations = topForAnswer.map { hit ->
                val m = hit.message
                RagCitation(
                    messageId = m.id,
                    conversationId = m.conversationId,
                    conversationTitle = m.conversationTitle,
                    senderName = m.senderName,
                    timestamp = m.timestamp,
                    snippet = m.messageText.trim().take(140),
                    matchPercent = hit.matchPercent
                )
            }

            val summary = buildString {
                if (citations.isNotEmpty()) {
                    val best = citations.first()
                    val dateStr = DateFormatters.formatTime12h(best.timestamp)
                    append("Most relevant from ${best.conversationTitle} (${best.senderName}, $dateStr): \"${best.snippet}\"")
                    if (citations.size > 1) {
                        val others = citations.drop(1).joinToString(" | ") { "${it.conversationTitle}: \"${it.snippet.take(65)}\"" }
                        append("\n\nRelated context: $others")
                    }
                }
                if (mediaOcrHits.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    val firstImg = mediaOcrHits.first()
                    val tags = firstImg.aiTags?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
                    val ocrPreview = firstImg.ocrText?.replace('\n', ' ')?.trim()?.take(90).orEmpty()
                    append("Matched ${mediaOcrHits.size} image(s) via OCR (${firstImg.fileName}$tags)")
                    if (ocrPreview.isNotBlank()) {
                        append(": \"$ocrPreview\"")
                    }
                }
            }
            return summary to citations
        }
    }
}
