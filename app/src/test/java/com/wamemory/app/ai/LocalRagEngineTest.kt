package com.wamemory.app.ai

import com.wamemory.app.data.local.dao.AiIndexingStats
import com.wamemory.app.data.local.dao.ConversationEmbeddingTuple
import com.wamemory.app.data.local.dao.EmbeddingDao
import com.wamemory.app.data.local.dao.MediaDao
import com.wamemory.app.data.local.dao.MessageEmbeddingProjection
import com.wamemory.app.data.local.dao.NotificationDao
import com.wamemory.app.data.local.entity.Int8VectorCodec
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.data.local.entity.MessageEmbeddingEntity
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.math.abs

class LocalRagEngineTest {

    @Test
    fun int8Quantization_staysWithinToleranceAnd100BytesPerMessage() = runTest {
        val engine = FallbackHashEmbeddingEngine(dimensions = 100)
        val unitFloat = engine.embed("Assignment deadline tomorrow 5 PM in LMS portal")

        val (quantized, scale) = Int8VectorCodec.quantize(unitFloat)
        assertEquals(100, quantized.size)

        val dequantized = Int8VectorCodec.dequantize(quantized, scale)
        for (i in unitFloat.indices) {
            val err = abs(unitFloat[i] - dequantized[i])
            assertTrue("Element $i error $err exceeded ±0.015", err <= 0.015f)
        }

        val floatSelfSim = unitFloat.zip(dequantized.toTypedArray()).sumOf { (a, b) -> (a * b).toDouble() }.toFloat()
        val int8Sim = Int8VectorCodec.cosineSimilarity(unitFloat, quantized, scale)
        assertTrue("Zero-alloc Int8 cosine ($int8Sim) should be close to float cosine ($floatSelfSim)", abs(floatSelfSim - int8Sim) <= 0.015f)
    }

    @Test
    fun hybridRrf_prefersBilingualRomanizedFtsAndReturnsRagCitations() = runTest {
        val embedder = FallbackHashEmbeddingEngine(dimensions = 100)
        val now = 1_750_000_000_000L

        val msgUrduFood = NotificationMessageEntity(
            id = 1L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Friends",
            senderName = "Hamza",
            messageText = "Yaar kal raat biryani khane chalen Liberty market",
            timestamp = now - 60_000L,
            postTimeMillis = now - 60_000L,
            isGroup = true,
            conversationId = "grp_friends"
        )
        val msgAssignment = NotificationMessageEntity(
            id = 2L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "CS Class",
            senderName = "CR",
            messageText = "Submit compiler assignment PDF before Friday midnight",
            timestamp = now - 120_000L,
            postTimeMillis = now - 120_000L,
            isGroup = true,
            conversationId = "grp_cs"
        )

        val msgs = listOf(msgUrduFood, msgAssignment)
        val projections = msgs.map { m ->
            val (q, s) = embedder.embedQuantized("${m.conversationTitle} ${m.senderName}: ${m.messageText}")
            MessageEmbeddingProjection(m.id, m.conversationId, q, s)
        }

        val notifDao = Proxy.newProxyInstance(
            NotificationDao::class.java.classLoader,
            arrayOf(NotificationDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "searchFtsMessages" -> {
                    val terms = (args[0] as String).replace("*", "").lowercase().split("or").map { it.trim() }
                    msgs.filter { m -> terms.any { m.messageText.lowercase().contains(it) } }
                }
                "getMessagesByIds" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = args[0] as List<Long>
                    msgs.filter { it.id in ids }
                }
                else -> null
            }
        } as NotificationDao

        val mediaDao = Proxy.newProxyInstance(
            MediaDao::class.java.classLoader,
            arrayOf(MediaDao::class.java)
        ) { _, method, _ ->
            if (method.name == "searchMediaFts") emptyList<MediaFileEntity>() else null
        } as MediaDao

        val embeddingDao = object : EmbeddingDao {
            override suspend fun upsertAll(embeddings: List<MessageEmbeddingEntity>) {}
            override suspend fun getUnembeddedMessages(modelVersion: Int, limit: Int) = emptyList<NotificationMessageEntity>()
            override suspend fun getAllEmbeddings(modelVersion: Int) = projections
            override suspend fun getConversationEmbeddings(
                conversationId: String,
                sinceMillis: Long,
                limit: Int,
                modelVersion: Int
            ) = emptyList<ConversationEmbeddingTuple>()
            override fun observeIndexingStats(modelVersion: Int): Flow<AiIndexingStats> = flowOf(AiIndexingStats(2, 2))
            override suspend fun deleteAll(): Int = 0
        }

        val rag = LocalRagEngine(notifDao, mediaDao, embeddingDao, embedder)
        val result = rag.searchAndAnswer("biryani Liberty")

        assertTrue(result.semanticHits.isNotEmpty())
        assertEquals(1L, result.semanticHits.first().message.id)
        assertTrue(result.semanticHits.first().matchedViaFts)
        assertTrue(result.confidence > 0f)
        assertTrue(result.citations.any { it.messageId == 1L })
        assertTrue(result.answerSummary.contains("biryani"))
    }
}
