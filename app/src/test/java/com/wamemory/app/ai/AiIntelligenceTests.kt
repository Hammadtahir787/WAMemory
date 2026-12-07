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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.math.abs

class AiIntelligenceTests {

    @Test
    fun classifyMediaTags_detectsReceiptNotesScreenshotAndCodeFromOcr() {
        val receiptTags = MediaIntelligenceAnalyzer.classifyMediaTags(
            fileName = "IMG-20261206-WA001.jpg",
            ocrText = "IESCO Electricity Bill\nTotal Amount Due: Rs. 4,520\nPaid via Easypaisa Ref# 99812"
        )
        assertTrue(receiptTags.contains("Receipt"))
        assertTrue(receiptTags.contains("Document"))

        val notesTags = MediaIntelligenceAnalyzer.classifyMediaTags(
            fileName = "IMG-20261206-WA002.jpg",
            ocrText = "CS-401 Midterm Exam Schedule\nChapter 4: Dynamic Programming & Algorithm Analysis\nSubmission deadline Monday"
        )
        assertTrue(notesTags.contains("Notes & Docs"))
        assertTrue(notesTags.contains("Document"))

        val codeTags = MediaIntelligenceAnalyzer.classifyMediaTags(
            fileName = "Screenshot_20261206.png",
            ocrText = "fun calculateCosine(a: FloatArray) {\n return a.sum()\n}"
        )
        assertTrue(codeTags.contains("Code"))
        assertTrue(codeTags.contains("Screenshot"))
    }

    @Test
    fun int8VectorCodec_quantizationErrorWithinToleranceAndCosineAccurate() = runTest {
        val engine = FallbackHashEmbeddingEngine()
        val vecA = engine.embed("Meet at Butt Karahi at 8pm for dinner")
        val vecB = engine.embed("Where are we eating dinner tonight?")
        val vecC = engine.embed("Database SQLite index performance optimization")

        val (qA, scaleA) = Int8VectorCodec.quantize(vecA)
        assertEquals(100, qA.size)
        val restoredA = Int8VectorCodec.dequantize(qA, scaleA)
        for (i in vecA.indices) {
            assertTrue(abs(vecA[i] - restoredA[i]) <= 0.015f)
        }

        val simSelf = Int8VectorCodec.cosineSimilarity(vecA, qA, scaleA)
        assertTrue("Self similarity should be ~1.0, was $simSelf", simSelf > 0.99f)

        val simDinner = Int8VectorCodec.cosineSimilarity(vecB, qA, scaleA)
        val simDb = Int8VectorCodec.cosineSimilarity(vecC, qA, scaleA)
        assertTrue("Dinner query ($simDinner) must score higher than unrelated query ($simDb)", simDinner > simDb)
    }

    @Test
    fun localRagEngine_buildSafeFtsQueryStripsStopWordsAndSpecialChars() {
        val q = LocalRagEngine.buildSafeFtsQuery("where did we agree to eat?")
        assertEquals("agree* OR eat*", q)

        val allStops = LocalRagEngine.buildSafeFtsQuery("who is there")
        assertFalse(allStops.contains("?"))
        assertTrue(allStops.isNotBlank())
    }

    @Test
    fun localRagEngine_searchAndAnswer_fusesFtsVectorsAndMediaOcrWithCitations() = runTest {
        val embedder = FallbackHashEmbeddingEngine()

        val msgDinner = NotificationMessageEntity(
            id = 10L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "3 idiots",
            senderName = "Ali",
            messageText = "Let's agree to eat at Butt Karahi at 8:30 PM",
            timestamp = 1700010000000L,
            postTimeMillis = 1700010000000L,
            isGroup = true,
            conversationId = "grp_3idiots"
        )
        val msgExam = NotificationMessageEntity(
            id = 11L,
            packageName = NotificationMessageEntity.PKG_WHATSAPP,
            conversationTitle = "Muhammad Suleman",
            senderName = "Muhammad Suleman",
            messageText = "Midterm AI paper moved to Friday at 9:00 AM",
            timestamp = 1700020000000L,
            postTimeMillis = 1700020000000L,
            isGroup = false,
            conversationId = "dm_suleman"
        )
        val allMsgs = listOf(msgDinner, msgExam)

        val (vecDinner, scaleDinner) = embedder.embedQuantized("${msgDinner.conversationTitle} ${msgDinner.senderName}: ${msgDinner.messageText}")
        val (vecExam, scaleExam) = embedder.embedQuantized("${msgExam.conversationTitle}: ${msgExam.messageText}")
        val projections = listOf(
            MessageEmbeddingProjection(10L, "grp_3idiots", vecDinner, scaleDinner),
            MessageEmbeddingProjection(11L, "dm_suleman", vecExam, scaleExam)
        )

        val receiptMedia = MediaFileEntity(
            id = 50L,
            uriString = "content://media/50",
            fileName = "IMG_BILL.jpg",
            relativePath = "WhatsApp Images",
            mimeType = "image/jpeg",
            fileSizeBytes = 1024L,
            dateAddedMillis = 1700015000000L,
            mediaType = MediaFileEntity.TYPE_IMAGE,
            isArchivedToPrivate = true,
            privateStoragePath = "/private/IMG_BILL.jpg",
            checksumSha256 = "sha50",
            ocrText = "Electricity bill total Rs 4500",
            aiTags = "Receipt, Document"
        )

        val fakeNotifDao = Proxy.newProxyInstance(
            NotificationDao::class.java.classLoader,
            arrayOf(NotificationDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "searchFtsMessages" -> {
                    val fts = (args[0] as String).replace("*", "").lowercase()
                    val terms = fts.split("or").map { it.trim() }.filter { it.isNotBlank() }
                    allMsgs.filter { m -> terms.any { m.messageText.lowercase().contains(it) } }
                }
                "getMessagesByIds" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = args[0] as List<Long>
                    allMsgs.filter { it.id in ids }
                }
                else -> null
            }
        } as NotificationDao

        val fakeMediaDao = Proxy.newProxyInstance(
            MediaDao::class.java.classLoader,
            arrayOf(MediaDao::class.java)
        ) { _, method, args ->
            if (method.name == "searchMediaFts") {
                val fts = (args[0] as String).replace("*", "").lowercase()
                val terms = fts.split("or").map { it.trim() }.filter { it.isNotBlank() }
                listOf(receiptMedia).filter { m ->
                    terms.any { t ->
                        (m.ocrText?.lowercase()?.contains(t) == true) ||
                            (m.aiTags?.lowercase()?.contains(t) == true)
                    }
                }
            } else null
        } as MediaDao

        val fakeEmbeddingDao = object : EmbeddingDao {
            override suspend fun upsertAll(embeddings: List<MessageEmbeddingEntity>) {}
            override suspend fun getUnembeddedMessages(modelVersion: Int, limit: Int): List<NotificationMessageEntity> = emptyList()
            override suspend fun getAllEmbeddings(modelVersion: Int): List<MessageEmbeddingProjection> = projections
            override suspend fun getConversationEmbeddings(
                conversationId: String,
                sinceMillis: Long,
                limit: Int,
                modelVersion: Int
            ): List<ConversationEmbeddingTuple> = emptyList()
            override fun observeIndexingStats(modelVersion: Int): Flow<AiIndexingStats> = flowOf(AiIndexingStats(2, 2))
            override suspend fun deleteAll(): Int = 0
        }

        val ragEngine = LocalRagEngine(fakeNotifDao, fakeMediaDao, fakeEmbeddingDao, embedder)

        val dinnerResult = ragEngine.searchAndAnswer("where did we agree to eat?")
        assertTrue(dinnerResult.semanticHits.isNotEmpty())
        assertEquals(10L, dinnerResult.semanticHits.first().message.id)
        assertTrue(dinnerResult.answerSummary.contains("Butt Karahi"))
        assertTrue(dinnerResult.citations.any { it.messageId == 10L })

        val billResult = ragEngine.searchAndAnswer("electricity bill")
        assertEquals(1, billResult.mediaOcrHits.size)
        assertTrue(billResult.answerSummary.contains("IMG_BILL.jpg"))
        assertTrue(billResult.answerSummary.contains("Receipt"))
    }
}
