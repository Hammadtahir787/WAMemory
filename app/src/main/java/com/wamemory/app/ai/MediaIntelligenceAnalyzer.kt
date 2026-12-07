package com.wamemory.app.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.wamemory.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class MediaAiAnalysisResult(
    val ocrText: String?,
    val aiTags: String?,
    val tagsList: List<String>,
    val perceptualHash: Long? = null,
    val blurScore: Float? = null
)

/**
 * 100% offline image intelligence using bundled ML Kit Text Recognition + Image Labeling.
 * Runs exclusively on local app-private media files with zero network access.
 */
class MediaIntelligenceAnalyzer {

    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val imageLabeler by lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.65f)
                .build()
        )
    }

    suspend fun analyzeImageFile(filePath: String, fileName: String = ""): MediaAiAnalysisResult =
        withContext(Dispatchers.Default) {
            val file = File(filePath)
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                return@withContext MediaAiAnalysisResult(null, null, emptyList())
            }

            val bitmap = decodeDownsampledBitmap(filePath, maxDim = 1600)
                ?: return@withContext MediaAiAnalysisResult(null, null, emptyList())

            try {
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                var extractedText = ""
                var mlLabels = emptyList<Pair<String, Float>>()

                coroutineScope {
                    val ocrDeferred = async {
                        try {
                            textRecognizer.process(inputImage).await().text.trim()
                        } catch (e: Exception) {
                            AppLog.w(TAG, "ML Kit OCR skipped for ${file.name}: ${e.message}")
                            ""
                        }
                    }
                    val labelDeferred = async {
                        try {
                            imageLabeler.process(inputImage).await()
                                .map { it.text to it.confidence }
                        } catch (e: Exception) {
                            AppLog.w(TAG, "ML Kit image labeling skipped for ${file.name}: ${e.message}")
                            emptyList()
                        }
                    }
                    extractedText = ocrDeferred.await()
                    mlLabels = labelDeferred.await()
                }

                val dHash = try {
                    PerceptualHashAnalyzer.computeDHash(bitmap)
                } catch (e: Exception) {
                    AppLog.w(TAG, "dHash skipped for ${file.name}: ${e.message}")
                    null
                }
                val blur = try {
                    PerceptualHashAnalyzer.computeBlurScore(bitmap)
                } catch (e: Exception) {
                    AppLog.w(TAG, "Blur score skipped for ${file.name}: ${e.message}")
                    null
                }

                val cleanOcr = normalizeOcrText(extractedText)
                val tags = classifyMediaTags(
                    fileName = fileName.ifBlank { file.name },
                    ocrText = cleanOcr.orEmpty(),
                    mlLabels = mlLabels
                )
                MediaAiAnalysisResult(
                    ocrText = cleanOcr,
                    aiTags = tags.takeIf { it.isNotEmpty() }?.joinToString(", "),
                    tagsList = tags,
                    perceptualHash = dHash,
                    blurScore = blur
                )
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }

    private fun decodeDownsampledBitmap(path: String, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, decodeOpts)
        } catch (e: Exception) {
            AppLog.w(TAG, "Bitmap decode failed for $path: ${e.message}")
            null
        }
    }

    companion object {
        private const val TAG = "MediaIntelligence"
        private const val MAX_OCR_CHARS = 4000

        private val RECEIPT_KEYWORDS = listOf(
            "receipt", "invoice", "total", "subtotal", "amount", "paid", "payment",
            "bill", "electricity", "gas bill", "transaction", "trx", "ref#", "tid",
            "easypaisa", "jazzcash", "nayapay", "sadapay", "iban", "tax", "order #"
        )
        private val CURRENCY_REGEX = Regex("(?:rs\\.?|pkr|usd|\\$|€|£)\\s*\\d[\\d,]*(?:\\.\\d{1,2})?", RegexOption.IGNORE_CASE)
        private val NOTES_KEYWORDS = listOf(
            "assignment", "midterm", "final exam", "exam", "quiz", "lecture", "chapter",
            "syllabus", "timetable", "schedule", "theorem", "equation", "algorithm",
            "university", "lab", "submission", "deadline", "notes", "question", "marks"
        )
        private val SCREENSHOT_HINTS = listOf(
            "screenshot", "unread messages", "tap to reply", "search...", "battery",
            "liked by", "following", "subscribers", "wifi", "4g", "5g", "am", "pm"
        )
        private val CODE_TOKENS = listOf(
            "fun ", "class ", "import ", "package ", "return ", "public ", "private ",
            "def ", "const ", "function ", "exception", "stacktrace", "=>", "{}"
        )
        private val QR_ID_HINTS = listOf(
            "cnic", "identity card", "passport", "license", "qr code", "scan qr",
            "id no", "roll no", "registration no", "student id", "employee id"
        )

        fun normalizeOcrText(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val collapsed = raw
                .replace(Regex("[ \\t]+"), " ")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
            if (collapsed.length < 2) return null
            return if (collapsed.length > MAX_OCR_CHARS) collapsed.take(MAX_OCR_CHARS) else collapsed
        }

        /**
         * Combines OCR text heuristics and ML Kit image labels into searchable semantic category tags.
         */
        fun classifyMediaTags(
            fileName: String,
            ocrText: String,
            mlLabels: List<Pair<String, Float>> = emptyList()
        ): List<String> {
            val tags = LinkedHashSet<String>()
            val lowerOcr = ocrText.lowercase(Locale.US)
            val lowerName = fileName.lowercase(Locale.US)
            val wordsCount = lowerOcr.split(Regex("\\s+")).count { it.isNotBlank() }
            val lineCount = ocrText.lines().count { it.isNotBlank() }

            if (RECEIPT_KEYWORDS.any { lowerOcr.contains(it) } ||
                (CURRENCY_REGEX.containsMatchIn(ocrText) && (lowerOcr.contains("total") || lowerOcr.contains("paid") || lowerOcr.contains("bill")))
            ) {
                tags.add("Receipt")
                tags.add("Document")
            }

            if (NOTES_KEYWORDS.any { lowerOcr.contains(it) } || wordsCount >= 40 || lineCount >= 8) {
                tags.add("Notes & Docs")
                tags.add("Document")
            }

            if (lowerName.contains("screenshot") ||
                (wordsCount >= 6 && SCREENSHOT_HINTS.count { lowerOcr.contains(it) } >= 2)
            ) {
                tags.add("Screenshot")
            }

            if (CODE_TOKENS.count { lowerOcr.contains(it) } >= 2 ||
                (ocrText.contains("{") && ocrText.contains("}") && ocrText.contains("("))
            ) {
                tags.add("Code")
            }

            if (QR_ID_HINTS.any { lowerOcr.contains(it) } ||
                mlLabels.any { (lbl, conf) -> conf >= 0.65f && lbl.contains("barcode", ignoreCase = true) }
            ) {
                tags.add("QR / ID")
            }

            if (wordsCount >= 3) {
                tags.add("Text")
            }

            for ((rawLabel, confidence) in mlLabels.sortedByDescending { it.second }) {
                if (confidence >= 0.65f) {
                    val label = rawLabel.trim()
                    if (label.isNotBlank() && !label.equals("Font", ignoreCase = true)) {
                        tags.add(label)
                    }
                }
                if (tags.size >= 5) break
            }

            if (tags.isEmpty()) {
                tags.add("Photo")
            }
            return tags.take(5)
        }
    }
}
