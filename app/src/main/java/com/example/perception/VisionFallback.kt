package com.example.perception

import android.graphics.Bitmap
import android.os.Build
import com.example.core.model.JarvisAction
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

enum class VisionTriggerReason {
    NONE,
    SPARSE_TREE,
    UNLABELED_ICON_CACHE_MISS,
    VISUAL_QUESTION,
    BLOCKED_PROTECTED_WINDOW
}

data class FrameSize(
    val width: Int,
    val height: Int
)

data class CropRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

/**
 * Deterministic Stage 3 policy ensuring MediaProjection vision fallback triggers ONLY when:
 * 1) Accessibility yields < 5 usable nodes,
 * 2) an unlabeled clickable icon misses the local IconLabelCache, or
 * 3) the user asks a visual question.
 * Never triggers on protected / FLAG_SECURE / password screens.
 */
object VisionFallbackPolicy {
    const val MIN_ACCESSIBILITY_NODES = 5

    fun evaluate(
        tree: PrunedUiTree,
        isVisualQuestion: Boolean,
        hasUnlabeledIconCacheMiss: Boolean
    ): VisionTriggerReason = when {
        tree.protectionSignal != WindowProtectionSignal.NORMAL -> VisionTriggerReason.BLOCKED_PROTECTED_WINDOW
        isVisualQuestion -> VisionTriggerReason.VISUAL_QUESTION
        hasUnlabeledIconCacheMiss -> VisionTriggerReason.UNLABELED_ICON_CACHE_MISS
        tree.nodes.size < MIN_ACCESSIBILITY_NODES -> VisionTriggerReason.SPARSE_TREE
        else -> VisionTriggerReason.NONE
    }

    fun findUnlabeledClickableIcons(tree: PrunedUiTree): List<IndexedUiNode> =
        tree.nodes.filter { node ->
            node.isClickable && (node.label.isBlank() || node.label.equals("unlabeled", ignoreCase = true))
        }

    fun iconCacheKey(packageName: String, viewId: String?, appVersionCode: Long = 0L): String {
        val cleanPkg = packageName.trim().lowercase()
        val cleanViewId = viewId?.trim().orEmpty().ifEmpty { "no_view_id" }
        return "$cleanPkg|$appVersionCode|$cleanViewId"
    }
}

/**
 * Pure geometry and in-memory WebP encoding utilities for Stage 3 vision frames.
 * Never persists screenshots or cropped images to disk or cloud storage.
 */
object VisionFrameProcessor {
    const val MAX_DIMENSION_PX = 720
    const val DEFAULT_WEBP_QUALITY = 78

    fun computeScaledSize(
        srcWidth: Int,
        srcHeight: Int,
        maxDimensionPx: Int = MAX_DIMENSION_PX
    ): FrameSize? {
        if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return null
        val largest = max(srcWidth, srcHeight)
        if (largest <= maxDimensionPx) return FrameSize(srcWidth, srcHeight)
        val scale = maxDimensionPx.toFloat() / largest.toFloat()
        val outW = (srcWidth * scale).roundToInt().coerceIn(1, maxDimensionPx)
        val outH = (srcHeight * scale).roundToInt().coerceIn(1, maxDimensionPx)
        return FrameSize(outW, outH)
    }

    fun clampCropRect(
        crop: JarvisAction.InspectCrop,
        frameWidth: Int,
        frameHeight: Int
    ): CropRect? {
        if (frameWidth <= 0 || frameHeight <= 0) return null
        if (crop.right <= crop.left || crop.bottom <= crop.top) return null
        val left = crop.left.coerceIn(0, frameWidth)
        val top = crop.top.coerceIn(0, frameHeight)
        val right = crop.right.coerceIn(0, frameWidth)
        val bottom = crop.bottom.coerceIn(0, frameHeight)
        if (right <= left || bottom <= top) return null
        return CropRect(left = left, top = top, right = right, bottom = bottom)
    }

    fun encodeBitmapToWebP(
        bitmap: Bitmap,
        quality: Int = DEFAULT_WEBP_QUALITY
    ): ByteArray {
        val clampedQuality = quality.coerceIn(1, 100)
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(format, clampedQuality, out)
            out.toByteArray()
        }
    }
}
