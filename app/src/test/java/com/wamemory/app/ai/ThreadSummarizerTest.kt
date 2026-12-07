package com.wamemory.app.ai

import com.wamemory.app.data.local.dao.ConversationEmbeddingTuple
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadSummarizerTest {

    @Test
    fun summarizeTuples_filtersNoiseAppliesMmrDiversityAndPreservesChronologicalOrder() = runTest {
        val embedder = FallbackHashEmbeddingEngine(dimensions = 100)
        val t0 = 1_750_000_000_000L

        suspend fun makeTuple(id: Long, sender: String, text: String, offsetSec: Long): ConversationEmbeddingTuple {
            val (q, s) = embedder.embedQuantized(text)
            return ConversationEmbeddingTuple(
                messageId = id,
                conversationId = "grp_project",
                senderName = sender,
                messageText = text,
                timestamp = t0 + offsetSec * 1000L,
                embeddingInt8 = q,
                quantScale = s
            )
        }

        val tuples = listOf(
            makeTuple(1L, "Ali", "ok", 10),
            makeTuple(2L, "Bilal", "haha", 20),
            makeTuple(3L, "Sara", "Midterm machine learning exam is scheduled on Monday 9 AM in Hall B", 30),
            makeTuple(4L, "Ali", "Yes midterm machine learning exam is on Monday 9 AM in Hall B!", 40),
            makeTuple(5L, "Usman", "Please bring printed lab manual and student ID card for submission", 50),
            makeTuple(6L, "Zain", "We will split dinner bill Rs 3200 at Savour Foods tonight", 60),
            makeTuple(7L, "Hina", "Upload final report PDF to Google Classroom before midnight", 70),
            makeTuple(8L, "Bilal", "hmm", 80),
            makeTuple(9L, "Sara", "Room 204 projector is booked for our team presentation demo", 90)
        )

        val result = ThreadSummarizer.summarizeTuples(
            conversationId = "grp_project",
            tuples = tuples,
            topK = 4,
            lambda = 0.7f
        )

        assertEquals(9, result.analyzedMessageCount)
        assertEquals(4, result.highlights.size)

        // Noise messages filtered out
        assertFalse(result.highlights.any { it.messageId in listOf(1L, 2L, 8L) })

        // MMR diversity: near-duplicate pair (3 and 4) shouldn't both be picked when distinct topics exist
        val has3 = result.highlights.any { it.messageId == 3L }
        val has4 = result.highlights.any { it.messageId == 4L }
        assertFalse("MMR should suppress redundant duplicate exam message", has3 && has4)

        // Chronological ascending order strictly preserved
        val timestamps = result.highlights.map { it.timestamp }
        assertEquals(timestamps.sorted(), timestamps)
    }
}
