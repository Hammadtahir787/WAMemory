package com.wamemory.app.ai

import com.wamemory.app.data.local.dao.ConversationEmbeddingTuple
import com.wamemory.app.data.local.dao.EmbeddingDao
import com.wamemory.app.data.local.entity.Int8VectorCodec
import com.wamemory.app.data.local.entity.MessageEmbeddingEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class ThreadSummaryHighlight(
    val messageId: Long,
    val senderName: String,
    val text: String,
    val timestamp: Long,
    val importanceScore: Float
)

data class ThreadSummaryResult(
    val conversationId: String,
    val analyzedMessageCount: Int,
    val highlights: List<ThreadSummaryHighlight>
)

/**
 * Zero-model extractive thread summarizer ("Catch Me Up") operating on compact Int8 embeddings.
 * Uses noise filtering + LexRank-style centroid/pairwise centrality + Maximal Marginal Relevance
 * (MMR, lambda = 0.7) to pick diverse key highlights in chronological order.
 */
class ThreadSummarizer(
    private val embeddingDao: EmbeddingDao
) {

    suspend fun summarizeConversation(
        conversationId: String,
        sinceMillis: Long,
        limit: Int = 150,
        topK: Int = 5
    ): ThreadSummaryResult = withContext(Dispatchers.Default) {
        val tuples = embeddingDao.getConversationEmbeddings(
            conversationId = conversationId,
            sinceMillis = sinceMillis,
            limit = limit,
            modelVersion = MessageEmbeddingEntity.CURRENT_MODEL_VERSION
        )
        summarizeTuples(conversationId = conversationId, tuples = tuples, topK = topK)
    }

    companion object {
        private val NOISE_EXACT = setOf(
            "ok", "okay", "okk", "k", "kk", "haan", "han", "hanji", "ji", "yes", "no", "nah",
            "haha", "hahaha", "lol", "lmao", "rofl", "nice", "good", "cool", "great", "thanks",
            "thank you", "ty", "thx", "welcome", "np", "done", "alright", "aight", "same", "true",
            "hm", "hmm", "hmmm", "accha", "acha", "theek", "thik", "sahi", "bro", "yaar"
        )

        fun isNoiseMessage(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.length < 8) return true
            val normalized = trimmed.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9\\s]"), "")
                .trim()
            if (normalized in NOISE_EXACT) return true
            val words = normalized.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size <= 1 && normalized.length < 12) return true
            return false
        }

        fun summarizeTuples(
            conversationId: String,
            tuples: List<ConversationEmbeddingTuple>,
            topK: Int = 5,
            lambda: Float = 0.7f
        ): ThreadSummaryResult {
            val candidates = tuples
                .filter { !isNoiseMessage(it.messageText) }
                .distinctBy { it.messageId }

            if (candidates.isEmpty()) {
                return ThreadSummaryResult(
                    conversationId = conversationId,
                    analyzedMessageCount = tuples.size,
                    highlights = emptyList()
                )
            }

            val highlights = extractiveSummarize(
                candidates = candidates,
                vectorSelector = { it.embeddingInt8 },
                topK = topK,
                lambda = lambda
            )
            return ThreadSummaryResult(
                conversationId = conversationId,
                analyzedMessageCount = tuples.size,
                highlights = highlights
            )
        }

        /**
         * Pure-Kotlin LexRank centrality + Maximal Marginal Relevance (MMR, lambda = 0.7) over Int8 vectors.
         * Selected highlights are returned in chronological ascending order.
         */
        fun extractiveSummarize(
            candidates: List<ConversationEmbeddingTuple>,
            vectorSelector: (ConversationEmbeddingTuple) -> ByteArray = { it.embeddingInt8 },
            topK: Int = 5,
            lambda: Float = 0.7f
        ): List<ThreadSummaryHighlight> {
            if (candidates.isEmpty()) return emptyList()
            val n = candidates.size
            val vectors = Array(n) { vectorSelector(candidates[it]) }

            // Compute centroid in float space using normalized Int8 unit directions
            val dims = vectors.firstOrNull()?.size ?: 0
            val centroid = FloatArray(dims)
            if (dims > 0) {
                for (vec in vectors) {
                    val dequant = FloatArray(minOf(dims, vec.size)) { idx -> vec[idx].toFloat() }
                    val norm = Int8VectorCodec.l2Normalize(dequant)
                    for (d in norm.indices) {
                        centroid[d] += norm[d]
                    }
                }
            }
            val unitCentroid = Int8VectorCodec.l2Normalize(centroid)

            // Precompute pairwise similarity & centrality (LexRank mean similarity)
            val centrality = FloatArray(n)
            for (i in 0 until n) {
                var sumSim = 0f
                var peers = 0
                for (j in 0 until n) {
                    if (i != j) {
                        sumSim += Int8VectorCodec.cosineSimilarityInt8(vectors[i], vectors[j]).coerceAtLeast(0f)
                        peers++
                    }
                }
                val meanPeerSim = if (peers > 0) sumSim / peers else 0f
                val centroidSim = if (dims > 0) {
                    Int8VectorCodec.cosineSimilarity(unitCentroid, vectors[i], 1f).coerceAtLeast(0f)
                } else 0f
                // Boost slightly for substantive informative sentences
                val lengthBonus = (candidates[i].messageText.length.coerceAtMost(140) / 140f) * 0.12f
                centrality[i] = 0.55f * meanPeerSim + 0.45f * centroidSim + lengthBonus
            }

            // Normalize centrality into [0.72, 1.0] across non-noise messages so genuine MMR (lambda = 0.7)
            // suppresses redundant echoes when diverse topics remain.
            val minCent = centrality.minOrNull() ?: 0f
            val maxCent = centrality.maxOrNull() ?: 1f
            val centSpan = maxCent - minCent
            val baseScores = FloatArray(n) { i ->
                if (centSpan > 1e-5f) {
                    (0.72f + 0.28f * ((centrality[i] - minCent) / centSpan)).coerceIn(0.72f, 1f)
                } else {
                    0.85f
                }
            }

            val targetCount = topK.coerceIn(1, n)
            val selectedIndices = mutableListOf<Int>()
            val remaining = (0 until n).toMutableList()

            while (selectedIndices.size < targetCount && remaining.isNotEmpty()) {
                var bestIdx = -1
                var bestMmr = Float.NEGATIVE_INFINITY

                for (candIdx in remaining) {
                    val relevance = baseScores[candIdx]
                    val maxRedundancy = if (selectedIndices.isEmpty()) {
                        0f
                    } else {
                        selectedIndices.maxOf { selIdx ->
                            Int8VectorCodec.cosineSimilarityInt8(vectors[candIdx], vectors[selIdx])
                                .coerceAtLeast(0f)
                        }
                    }
                    val mmr = lambda * relevance - (1f - lambda) * maxRedundancy
                    if (mmr > bestMmr) {
                        bestMmr = mmr
                        bestIdx = candIdx
                    }
                }

                if (bestIdx < 0) break
                selectedIndices.add(bestIdx)
                remaining.remove(bestIdx)
            }

            return selectedIndices
                .map { idx ->
                    val item = candidates[idx]
                    ThreadSummaryHighlight(
                        messageId = item.messageId,
                        senderName = item.senderName,
                        text = item.messageText.trim(),
                        timestamp = item.timestamp,
                        importanceScore = baseScores[idx]
                    )
                }
                .sortedBy { it.timestamp }
        }
    }
}
