package com.wamemory.app.ai

import com.wamemory.app.data.local.entity.ExtractedEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartVaultAndHashTest {

    @Test
    fun smartVaultExtractor_extractsIbanWalletPhoneAmountUrlEmailOtpAndDeadline() {
        val extractor = SmartVaultExtractor(context = null)
        val sampleText = """
            Assalam o Alaikum, please pay Rs. 12,500 before tomorrow for the trip.
            IBAN: PK36MEZN0002810105123456
            Easypaisa: 0312-4567890
            Form link: https://forms.example.edu/submit
            Contact admin@example.edu and use verification code 482910.
            Reminder: assignment submission deadline tomorrow at 5 PM!
        """.trimIndent()

        val extracted = extractor.extractFromText(
            text = sampleText,
            conversationId = "conv_trip",
            sourceMessageId = 101L,
            referenceTimeMillis = 1_750_000_000_000L
        )

        val byType = extracted.groupBy { it.entityType }
        assertTrue(byType[ExtractedEntity.TYPE_IBAN]?.any { it.normalizedValue == "PK36MEZN0002810105123456" } == true)
        assertTrue(byType[ExtractedEntity.TYPE_PAYMENT_ID]?.any { it.normalizedValue == "03124567890" } == true)
        assertTrue(byType[ExtractedEntity.TYPE_PHONE]?.any { it.normalizedValue == "03124567890" } == true)
        assertTrue(byType[ExtractedEntity.TYPE_AMOUNT]?.isNotEmpty() == true)
        assertTrue(byType[ExtractedEntity.TYPE_URL]?.any { it.normalizedValue == "https://forms.example.edu/submit" } == true)
        assertTrue(byType[ExtractedEntity.TYPE_EMAIL]?.any { it.normalizedValue == "admin@example.edu" } == true)
        assertTrue(byType[ExtractedEntity.TYPE_OTP_CODE]?.any { it.normalizedValue == "482910" } == true)
        assertTrue(byType[ExtractedEntity.TYPE_DEADLINE]?.isNotEmpty() == true)
    }

    @Test
    fun perceptualHash_nearDuplicatesWithinHamming6AndDistinctImagesAbove15() {
        // Horizontal smooth rising gradient 9x8 -> every left < right -> all 1 bits
        val gradientA = IntArray(9 * 8) { idx ->
            val x = idx % 9
            val y = idx / 9
            (x * 28 + y * 2).coerceIn(0, 255)
        }
        // Slight compression/brightness jitter on almost all rows -> Hamming distance <= 6
        val gradientNearDup = gradientA.copyOf().also { arr ->
            arr[0 * 9 + 0] = 200 // flip just 1 horizontal pair gradient
            arr[0 * 9 + 1] = 10
        }
        // Inverted gradient (right -> left darker) -> nearly opposite bits (Hamming distance > 50)
        val gradientOpposite = IntArray(9 * 8) { idx ->
            val x = idx % 9
            val y = idx / 9
            ((8 - x) * 28 + y * 2).coerceIn(0, 255)
        }

        val hashA = PerceptualHashAnalyzer.computeDHashFromGrid(gradientA)
        val hashNearDup = PerceptualHashAnalyzer.computeDHashFromGrid(gradientNearDup)
        val hashDistinct = PerceptualHashAnalyzer.computeDHashFromGrid(gradientOpposite)

        val dupDist = PerceptualHashAnalyzer.hammingDistance(hashA, hashNearDup)
        val distinctDist = PerceptualHashAnalyzer.hammingDistance(hashA, hashDistinct)

        assertTrue("Near-duplicate distance should be <= 6, was $dupDist", dupDist <= 6)
        assertTrue("Distinct image distance should be > 15, was $distinctDist", distinctDist > 15)

        val clusters = PerceptualHashAnalyzer.groupNearDuplicates(
            items = listOf(1 to hashA, 2 to hashNearDup, 3 to hashDistinct),
            hashSelector = { it.second },
            maxHamming = 6
        )
        assertEquals(1, clusters.size)
        assertEquals(listOf(1, 2), clusters.first().map { it.first })
    }

    @Test
    fun laplacianBlurScore_separatesBlurryFlatFrameFromSharpEdges() {
        val w = 32
        val h = 32
        // Smooth blurry gradient -> low Laplacian variance (< 100f)
        val blurryGrid = FloatArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            (x * 2f + y * 2f)
        }
        // Crisp high-frequency checkerboard -> high Laplacian variance (>> 100f)
        val sharpGrid = FloatArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (((x / 2) + (y / 2)) % 2 == 0) 240f else 15f
        }

        val blurryScore = PerceptualHashAnalyzer.computeLaplacianVarianceFromGrid(blurryGrid, w, h)
        val sharpScore = PerceptualHashAnalyzer.computeLaplacianVarianceFromGrid(sharpGrid, w, h)

        assertTrue("Blurry score ($blurryScore) must be < 100f", blurryScore < 100f)
        assertTrue("Sharp score ($sharpScore) must be >= 100f", sharpScore >= 100f)
    }
}
