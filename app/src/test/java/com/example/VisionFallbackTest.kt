package com.example

import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.perception.IndexedUiNode
import com.example.perception.PrunedUiTree
import com.example.perception.VisionFallbackPolicy
import com.example.perception.VisionFrameProcessor
import com.example.perception.VisionTriggerReason
import com.example.perception.WindowProtectionSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionFallbackTest {

    private fun buildTree(
        nodeCount: Int,
        protection: WindowProtectionSignal = WindowProtectionSignal.NORMAL,
        unlabeledClickable: Boolean = false
    ): PrunedUiTree {
        val nodes = (1..nodeCount).map { id ->
            IndexedUiNode(
                nodeId = id,
                role = if (unlabeledClickable && id == 1) "icon_btn" else "btn",
                label = if (unlabeledClickable && id == 1) "unlabeled" else "Button $id",
                isClickable = true,
                isEditable = false,
                isScrollable = false,
                viewId = "com.example.app:id/btn_$id",
                bounds = NormalizedBounds(0, id * 50, 200, id * 50 + 40)
            )
        }
        return PrunedUiTree(
            packageName = "com.example.app",
            epoch = 1L,
            nodes = nodes,
            serializedText = "pkg=com.example.app epoch=1",
            estimatedTokens = 10,
            needsVisionFallback = nodeCount < 5,
            protectionSignal = protection
        )
    }

    @Test
    fun policyEnforcesStrictTriggerOrderAndBlocksProtectedWindows() {
        val protectedTree = buildTree(nodeCount = 2, protection = WindowProtectionSignal.PROTECTED_PASSWORD_FIELD)
        assertEquals(
            VisionTriggerReason.BLOCKED_PROTECTED_WINDOW,
            VisionFallbackPolicy.evaluate(protectedTree, isVisualQuestion = true, hasUnlabeledIconCacheMiss = true)
        )

        val normalFullTree = buildTree(nodeCount = 6)
        assertEquals(
            VisionTriggerReason.NONE,
            VisionFallbackPolicy.evaluate(normalFullTree, isVisualQuestion = false, hasUnlabeledIconCacheMiss = false)
        )
        assertEquals(
            VisionTriggerReason.VISUAL_QUESTION,
            VisionFallbackPolicy.evaluate(normalFullTree, isVisualQuestion = true, hasUnlabeledIconCacheMiss = false)
        )
        assertEquals(
            VisionTriggerReason.UNLABELED_ICON_CACHE_MISS,
            VisionFallbackPolicy.evaluate(normalFullTree, isVisualQuestion = false, hasUnlabeledIconCacheMiss = true)
        )

        val sparseTree = buildTree(nodeCount = 4)
        assertEquals(
            VisionTriggerReason.SPARSE_TREE,
            VisionFallbackPolicy.evaluate(sparseTree, isVisualQuestion = false, hasUnlabeledIconCacheMiss = false)
        )
    }

    @Test
    fun findsOnlyUnlabeledClickableIconsAndBuildsStableCacheKey() {
        val tree = buildTree(nodeCount = 5, unlabeledClickable = true)
        val unlabeled = VisionFallbackPolicy.findUnlabeledClickableIcons(tree)
        assertEquals(1, unlabeled.size)
        assertEquals(1, unlabeled.first().nodeId)
        assertEquals(
            "com.example.app|0|com.example.app:id/btn_1",
            VisionFallbackPolicy.iconCacheKey("Com.Example.App", "com.example.app:id/btn_1")
        )
    }

    @Test
    fun frameProcessorScalesWithin720pxAndClampsCropRectsSafely() {
        val portrait = VisionFrameProcessor.computeScaledSize(srcWidth = 1080, srcHeight = 2400)
        assertEquals(324, portrait?.width)
        assertEquals(720, portrait?.height)

        val landscape = VisionFrameProcessor.computeScaledSize(srcWidth = 1920, srcHeight = 1080)
        assertEquals(720, landscape?.width)
        assertEquals(405, landscape?.height)

        val alreadySmall = VisionFrameProcessor.computeScaledSize(srcWidth = 480, srcHeight = 640)
        assertEquals(480, alreadySmall?.width)
        assertEquals(640, alreadySmall?.height)

        assertNull(VisionFrameProcessor.computeScaledSize(srcWidth = 0, srcHeight = 100))

        val clamped = VisionFrameProcessor.clampCropRect(
            JarvisAction.InspectCrop(left = -20, top = 50, right = 900, bottom = 500),
            frameWidth = 720,
            frameHeight = 405
        )
        assertEquals(0, clamped?.left)
        assertEquals(50, clamped?.top)
        assertEquals(720, clamped?.right)
        assertEquals(405, clamped?.bottom)

        assertNull(
            VisionFrameProcessor.clampCropRect(
                JarvisAction.InspectCrop(left = 200, top = 100, right = 200, bottom = 300),
                frameWidth = 720,
                frameHeight = 405
            )
        )
        assertNull(
            VisionFrameProcessor.clampCropRect(
                JarvisAction.InspectCrop(left = 800, top = 10, right = 900, bottom = 100),
                frameWidth = 720,
                frameHeight = 405
            )
        )
        assertTrue(VisionFrameProcessor.MAX_DIMENSION_PX == 720)
    }
}
