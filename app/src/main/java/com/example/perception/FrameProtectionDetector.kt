package com.example.perception

import android.graphics.Bitmap
import kotlin.math.max

enum class FrameProtectionResult {
    NORMAL,
    PROTECTED_BLACK_FRAME,
    INVALID_FRAME
}

/**
 * Fast, zero-allocation strided luma detector guarding against FLAG_SECURE / black frames.
 * Requires BOTH ultra-low maximum luma AND near-zero variance so dark-mode UIs with readable
 * light text are never false-flagged as protected screens.
 */
object FrameProtectionDetector {
    const val DEFAULT_GRID_SIZE = 16
    const val MAX_PROTECTED_LUMA = 12.0
    const val MAX_PROTECTED_VARIANCE = 4.0

    fun evaluateLumaGrid(
        pixels: IntArray,
        width: Int,
        height: Int,
        gridSize: Int = DEFAULT_GRID_SIZE
    ): FrameProtectionResult {
        if (width <= 0 || height <= 0 || pixels.size.toLong() < width.toLong() * height.toLong()) {
            return FrameProtectionResult.INVALID_FRAME
        }
        val steps = gridSize.coerceIn(2, 32)
        return evaluateSampler(width, height, steps) { x, y -> pixels[y * width + x] }
    }

    fun inspectBitmap(
        bitmap: Bitmap,
        gridSize: Int = DEFAULT_GRID_SIZE
    ): FrameProtectionResult {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return FrameProtectionResult.INVALID_FRAME
        }
        val steps = gridSize.coerceIn(2, 32)
        return evaluateSampler(bitmap.width, bitmap.height, steps) { x, y -> bitmap.getPixel(x, y) }
    }

    private inline fun evaluateSampler(
        width: Int,
        height: Int,
        steps: Int,
        samplePixel: (x: Int, y: Int) -> Int
    ): FrameProtectionResult {
        var count = 0
        var sum = 0.0
        var sumSq = 0.0
        var maxLuma = 0.0

        val stepX = max(1, width / steps)
        val stepY = max(1, height / steps)
        var y = stepY / 2
        while (y < height) {
            var x = stepX / 2
            while (x < width) {
                val argb = samplePixel(x, y)
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                sum += luma
                sumSq += luma * luma
                if (luma > maxLuma) maxLuma = luma
                count++
                x += stepX
            }
            y += stepY
        }

        if (count == 0) return FrameProtectionResult.INVALID_FRAME
        val mean = sum / count
        val variance = (sumSq / count) - (mean * mean)
        return if (maxLuma <= MAX_PROTECTED_LUMA && variance <= MAX_PROTECTED_VARIANCE) {
            FrameProtectionResult.PROTECTED_BLACK_FRAME
        } else {
            FrameProtectionResult.NORMAL
        }
    }
}
