package com.wamemory.app.ai

import android.content.Context
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import com.wamemory.app.data.local.entity.Int8VectorCodec
import com.wamemory.app.data.local.entity.MessageEmbeddingEntity
import com.wamemory.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

interface TextEmbeddingEngine {
    val modelVersion: Int
    val engineName: String
    fun isNeuralModelActive(): Boolean
    suspend fun embed(text: String): FloatArray
    suspend fun embedQuantized(text: String): Pair<ByteArray, Float> = Int8VectorCodec.quantize(embed(text))
}

/**
 * Lightweight pure-Kotlin L2-normalized semantic hashing embedder used as a deterministic fallback
 * in JVM unit tests or environments where native MediaPipe TFLite libraries cannot load.
 */
class FallbackHashEmbeddingEngine(
    private val dimensions: Int = 100
) : TextEmbeddingEngine {

    override val modelVersion: Int = MessageEmbeddingEntity.CURRENT_MODEL_VERSION
    override val engineName: String = "Local Lexical Hash Embedder"

    override fun isNeuralModelActive(): Boolean = false

    private val stopWords = setOf(
        "the", "is", "are", "was", "were", "am", "be", "to", "of", "in",
        "on", "at", "for", "from", "with", "and", "or", "we", "you", "where"
    )

    override suspend fun embed(text: String): FloatArray {
        val vec = FloatArray(dimensions)
        val clean = text.lowercase(Locale.US).replace(Regex("[^a-z0-9\\s]"), " ").trim()
        if (clean.isEmpty()) return vec

        val tokens = clean.split(Regex("\\s+")).filter { it.length >= 2 && it !in stopWords }
        val activeTokens = if (tokens.isNotEmpty()) tokens else clean.split(Regex("\\s+")).filter { it.length >= 2 }
        for (token in activeTokens) {
            val h1 = token.hashCode() * 0x9e3779b9.toInt()
            val h2 = (h1 ushr 13) xor (token.reversed().hashCode() * 0x85ebca6b.toInt())
            val idx1 = abs(h1) % dimensions
            val idx2 = abs(h2) % dimensions
            vec[idx1] += (if ((h1 and 1) == 0) 1f else -1f) * 2.5f
            vec[idx2] += (if ((h2 and 1) == 0) 1f else -1f) * 1.5f

            // Light character trigrams for morphological overlap (e.g., eat/eating)
            val padded = "#$token#"
            for (i in 0..(padded.length - 3)) {
                val triHash = padded.substring(i, i + 3).hashCode() * 0x45d9f3b
                val triIdx = abs(triHash) % dimensions
                vec[triIdx] += (if ((triHash and 1) == 0) 1f else -1f) * 0.2f
            }
        }
        return Int8VectorCodec.l2Normalize(vec)
    }
}

/**
 * 100% offline neural sentence embedder powered by MediaPipe Tasks Text + bundled
 * Universal Sentence Encoder (.tflite) running on-device CPU/NNAPI with zero network calls.
 */
class MediaPipeTextEmbeddingEngine(
    private val context: Context,
    private val modelAssetPath: String = MODEL_ASSET_PATH
) : TextEmbeddingEngine {

    override val modelVersion: Int = MessageEmbeddingEntity.CURRENT_MODEL_VERSION

    @Volatile
    private var textEmbedder: TextEmbedder? = null

    @Volatile
    private var initializationFailed = false

    private val fallback = FallbackHashEmbeddingEngine(dimensions = 100)
    private val initLock = Any()

    override val engineName: String
        get() = if (isNeuralModelActive()) "MediaPipe USE (Offline Neural)" else fallback.engineName

    override fun isNeuralModelActive(): Boolean {
        ensureInitialized()
        return textEmbedder != null && !initializationFailed
    }

    private fun ensureInitialized() {
        if (textEmbedder != null || initializationFailed) return
        synchronized(initLock) {
            if (textEmbedder != null || initializationFailed) return
            try {
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath(modelAssetPath)
                    .build()
                val options = TextEmbedder.TextEmbedderOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setL2Normalize(true)
                    .build()
                textEmbedder = TextEmbedder.createFromOptions(context, options)
                AppLog.i(TAG, "Initialized offline MediaPipe TextEmbedder from $modelAssetPath")
            } catch (t: Throwable) {
                initializationFailed = true
                AppLog.w(TAG, "Falling back to deterministic local embedder: ${t.message}")
            }
        }
    }

    override suspend fun embed(text: String): FloatArray = withContext(Dispatchers.Default) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext FloatArray(100)

        ensureInitialized()
        val embedder = textEmbedder
        if (embedder != null && !initializationFailed) {
            try {
                val result = embedder.embed(trimmed)
                val embedding = result.embeddingResult().embeddings().firstOrNull()
                val raw = embedding?.floatEmbedding()
                if (raw != null && raw.isNotEmpty()) {
                    return@withContext Int8VectorCodec.l2Normalize(raw)
                }
            } catch (t: Throwable) {
                AppLog.w(TAG, "Neural embedder failed on snippet, using fallback: ${t.message}")
            }
        }
        fallback.embed(trimmed)
    }

    companion object {
        private const val TAG = "TextEmbeddingEngine"
        const val MODEL_ASSET_PATH = "models/universal_sentence_encoder.tflite"
    }
}
