package com.wamemory.app.ai

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * Pure-Kotlin perceptual hashing (64-bit dHash) and focus/blur detection (3x3 Laplacian variance).
 * Safe on both Android Bitmaps and JVM unit tests via raw luminance grids.
 */
object PerceptualHashAnalyzer {

    const val DEFAULT_DUPLICATE_HAMMING_THRESHOLD = 6
    const val DEFAULT_BLUR_THRESHOLD = 100f

    /**
     * Computes a 64-bit difference hash (dHash) from an arbitrary [Bitmap] by scaling to 9x8
     * grayscale pixels and encoding adjacent horizontal luminance gradients.
     */
    fun computeDHash(bitmap: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        return try {
            val luma = IntArray(9 * 8)
            var idx = 0
            for (y in 0 until 8) {
                for (x in 0 until 9) {
                    val c = scaled.getPixel(x, y)
                    luma[idx++] = rgbToLuma(Color.red(c), Color.green(c), Color.blue(c))
                }
            }
            computeDHashFromGrid(luma, width = 9, height = 8)
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    /**
     * Pure-Kotlin 64-bit dHash computation on a width x height (default 9x8) luminance grid.
     */
    fun computeDHashFromGrid(luma: IntArray, width: Int = 9, height: Int = 8): Long {
        require(width == 9 && height == 8 && luma.size >= 72) {
            "dHash requires a 9x8 luminance grid (at least 72 samples)"
        }
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            val rowOffset = y * 9
            for (x in 0 until 8) {
                if (luma[rowOffset + x] < luma[rowOffset + x + 1]) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /**
     * Computes the 3x3 Laplacian variance of a 256x256 grayscale version of [bitmap].
     * Higher scores indicate sharper focus; scores below 100f usually indicate blur or very flat frames.
     */
    fun computeBlurScore(bitmap: Bitmap): Float {
        val w = 256
        val h = 256
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        return try {
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            val gray = FloatArray(w * h)
            for (i in pixels.indices) {
                val c = pixels[i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                gray[i] = 0.299f * r + 0.587f * g + 0.114f * b
            }
            computeLaplacianVarianceFromGrid(gray, width = w, height = h)
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    /**
     * Computes variance of discrete 3x3 Laplacian responses:
     * L(x,y) = -4*I(x,y) + I(x-1,y) + I(x+1,y) + I(x,y-1) + I(x,y+1)
     */
    fun computeLaplacianVarianceFromGrid(gray: FloatArray, width: Int, height: Int): Float {
        if (width < 3 || height < 3 || gray.size < width * height) return 0f
        val count = (width - 2) * (height - 2)
        var sum = 0.0
        var sumSq = 0.0
        for (y in 1 until (height - 1)) {
            val row = y * width
            for (x in 1 until (width - 1)) {
                val idx = row + x
                val lap = (
                    -4f * gray[idx] +
                        gray[idx - 1] +
                        gray[idx + 1] +
                        gray[idx - width] +
                        gray[idx + width]
                    ).toDouble()
                sum += lap
                sumSq += lap * lap
            }
        }
        val mean = sum / count
        val variance = (sumSq / count) - (mean * mean)
        return variance.coerceAtLeast(0.0).toFloat()
    }

    /**
     * Clusters items into near-duplicate groups (size >= 2) using Hamming distance <= [maxHamming].
     */
    fun <T> groupNearDuplicates(
        items: List<T>,
        hashSelector: (T) -> Long?,
        maxHamming: Int = DEFAULT_DUPLICATE_HAMMING_THRESHOLD
    ): List<List<T>> {
        val valid = items.filter { hashSelector(it) != null }
        if (valid.size < 2) return emptyList()

        val visited = BooleanArray(valid.size)
        val groups = mutableListOf<List<T>>()

        for (i in valid.indices) {
            if (visited[i]) continue
            val rootHash = hashSelector(valid[i]) ?: continue
            val cluster = mutableListOf(valid[i])
            visited[i] = true

            for (j in (i + 1) until valid.size) {
                if (visited[j]) continue
                val candidateHash = hashSelector(valid[j]) ?: continue
                if (hammingDistance(rootHash, candidateHash) <= maxHamming) {
                    visited[j] = true
                    cluster.add(valid[j])
                }
            }
            if (cluster.size >= 2) {
                groups.add(cluster)
            }
        }
        return groups
    }

    private fun rgbToLuma(r: Int, g: Int, b: Int): Int =
        (0.299f * r + 0.587f * g + 0.114f * b).roundToInt().coerceIn(0, 255)
}
