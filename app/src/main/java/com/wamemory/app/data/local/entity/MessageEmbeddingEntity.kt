package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Compact Int8-quantized on-device sentence embedding linked to [NotificationMessageEntity].
 * Stored as symmetric signed 8-bit integers (~100 bytes per message) plus [quantScale] for
 * fast, low-RAM cosine similarity scans.
 */
@Entity(
    tableName = "message_embeddings",
    foreignKeys = [
        ForeignKey(
            entity = NotificationMessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["conversationId"]),
        Index(value = ["modelVersion"])
    ]
)
data class MessageEmbeddingEntity(
    @PrimaryKey
    val messageId: Long,
    val conversationId: String,
    val embeddingInt8: ByteArray,
    val quantScale: Float,
    val modelVersion: Int = CURRENT_MODEL_VERSION,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MessageEmbeddingEntity) return false
        return messageId == other.messageId &&
            conversationId == other.conversationId &&
            quantScale == other.quantScale &&
            modelVersion == other.modelVersion &&
            createdAtMillis == other.createdAtMillis &&
            embeddingInt8.contentEquals(other.embeddingInt8)
    }

    override fun hashCode(): Int {
        var result = messageId.hashCode()
        result = 31 * result + conversationId.hashCode()
        result = 31 * result + embeddingInt8.contentHashCode()
        result = 31 * result + quantScale.hashCode()
        result = 31 * result + modelVersion
        result = 31 * result + createdAtMillis.hashCode()
        return result
    }

    companion object {
        const val CURRENT_MODEL_VERSION = 2
    }
}

object Int8VectorCodec {

    fun l2Normalize(vector: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vector) {
            sumSq += (v * v).toDouble()
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-8f) return vector.copyOf()
        val out = FloatArray(vector.size)
        for (i in vector.indices) {
            out[i] = vector[i] / norm
        }
        return out
    }

    /**
     * Symmetric Int8 quantization on an L2-normalized Float32 vector:
     * scale = max(|v|) / 127f, q_i = round(v_i / scale).coerceIn(-127, 127).
     */
    fun quantize(vector: FloatArray): Pair<ByteArray, Float> {
        val normalized = l2Normalize(vector)
        var maxAbs = 0f
        for (v in normalized) {
            val a = abs(v)
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs <= 1e-8f) {
            return ByteArray(normalized.size) to 1f
        }
        val scale = maxAbs / 127f
        val quantized = ByteArray(normalized.size)
        for (i in normalized.indices) {
            val q = (normalized[i] / scale).roundToInt().coerceIn(-127, 127)
            quantized[i] = q.toByte()
        }
        return quantized to scale
    }

    fun dequantize(quantized: ByteArray, scale: Float): FloatArray {
        val out = FloatArray(quantized.size)
        for (i in quantized.indices) {
            out[i] = quantized[i].toInt() * scale
        }
        return out
    }

    /**
     * Zero-allocation cosine similarity between a unit Float32 query vector and a quantized Int8 target vector.
     */
    fun cosineSimilarity(queryFloat: FloatArray, targetInt8: ByteArray, targetScale: Float): Float {
        val dims = minOf(queryFloat.size, targetInt8.size)
        if (dims == 0 || targetScale <= 0f) return 0f

        var dot = 0.0
        var queryNormSq = 0.0
        var targetNormSqInt = 0L

        for (i in 0 until dims) {
            val qf = queryFloat[i].toDouble()
            val qi = targetInt8[i].toInt()
            dot += qf * qi
            queryNormSq += qf * qf
            targetNormSqInt += (qi * qi).toLong()
        }

        if (queryNormSq <= 1e-12 || targetNormSqInt == 0L) return 0f
        val cosine = dot / (sqrt(queryNormSq) * sqrt(targetNormSqInt.toDouble()))
        return cosine.toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Zero-allocation pure integer cosine similarity between two symmetric Int8 quantized vectors.
     * Note that uniform positive scalar scales cancel out in cosine similarity.
     */
    fun cosineSimilarityInt8(a: ByteArray, b: ByteArray): Float {
        val dims = minOf(a.size, b.size)
        if (dims == 0) return 0f

        var dot = 0L
        var normSqA = 0L
        var normSqB = 0L

        for (i in 0 until dims) {
            val va = a[i].toInt()
            val vb = b[i].toInt()
            dot += (va * vb).toLong()
            normSqA += (va * va).toLong()
            normSqB += (vb * vb).toLong()
        }

        if (normSqA == 0L || normSqB == 0L) return 0f
        val cosine = dot.toDouble() / (sqrt(normSqA.toDouble()) * sqrt(normSqB.toDouble()))
        return cosine.toFloat().coerceIn(-1f, 1f)
    }
}
