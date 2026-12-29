package com.example

import com.example.core.model.NormalizedBounds
import com.example.perception.AccessibilityTreePruner
import com.example.perception.UiNodeSnapshot
import com.example.perception.WindowProtectionSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityTreePrunerTest {

    @Test
    fun largeWebViewFixtureStaysWithin800TokensAndKeepsSearchAndAdsFiltered() {
        val noiseChildren = (1..250).map { idx ->
            UiNodeSnapshot(
                className = "android.widget.TextView",
                viewId = "org.chromium:id/item_$idx",
                text = "Verbose article paragraph line number $idx with extra filler words to bloat raw DOM size",
                isClickable = false,
                bounds = NormalizedBounds(0, idx * 10, 1080, idx * 10 + 10)
            )
        }
        val adNode = UiNodeSnapshot(
            className = "android.widget.Button",
            viewId = "org.chromium:id/ad_banner_download",
            text = "Install Free App Now",
            isClickable = true,
            bounds = NormalizedBounds(0, 0, 1080, 120)
        )
        val searchInput = UiNodeSnapshot(
            className = "android.widget.EditText",
            viewId = "org.chromium:id/search_box",
            contentDescription = "Search Wikipedia",
            isEditable = true,
            isClickable = true,
            bounds = NormalizedBounds(24, 140, 1056, 240)
        )
        val firstResult = UiNodeSnapshot(
            className = "android.widget.Button",
            viewId = "org.chromium:id/result_0",
            text = "First search result",
            isClickable = true,
            bounds = NormalizedBounds(24, 260, 1056, 360)
        )
        val invisibleNode = UiNodeSnapshot(
            className = "android.widget.Button",
            text = "Hidden button",
            isClickable = true,
            isVisible = false,
            bounds = NormalizedBounds(0, 0, 200, 100)
        )

        val root = UiNodeSnapshot(
            className = "android.widget.FrameLayout",
            children = listOf(adNode, invisibleNode, searchInput, firstResult) + noiseChildren
        )

        val pruned = AccessibilityTreePruner.prune("com.android.chrome", root, epoch = 42L)

        assertTrue(
            "Expected <= 800 tokens, got ${pruned.estimatedTokens}",
            pruned.estimatedTokens <= AccessibilityTreePruner.MAX_TOKENS
        )
        assertTrue(pruned.serializedText.contains("Search Wikipedia"))
        assertTrue(pruned.serializedText.contains("First search result"))
        assertFalse(pruned.serializedText.contains("Install Free App Now"))
        assertFalse(pruned.serializedText.contains("Hidden button"))
        assertFalse(pruned.needsVisionFallback)
    }

    @Test
    fun sparseTreeTriggersVisionFallback() {
        val sparse = UiNodeSnapshot(
            className = "android.view.View",
            children = listOf(
                UiNodeSnapshot("android.widget.Button", text = "Play", isClickable = true)
            )
        )
        val pruned = AccessibilityTreePruner.prune("com.game.canvas", sparse, epoch = 1L)
        assertTrue(pruned.needsVisionFallback)
    }

    @Test
    fun detectsProtectedWindowsAndAllowsNormalInteractiveScreen() {
        val nullPruned = AccessibilityTreePruner.prune("com.bank.secure", null, epoch = 1L)
        assertEquals(WindowProtectionSignal.EMPTY_OR_SECURE_WINDOW, nullPruned.protectionSignal)

        val emptyRoot = UiNodeSnapshot(
            className = "android.widget.FrameLayout",
            bounds = NormalizedBounds(0, 0, 1080, 2400),
            children = emptyList()
        )
        val emptyPruned = AccessibilityTreePruner.prune("com.bank.secure", emptyRoot, epoch = 2L)
        assertEquals(WindowProtectionSignal.EMPTY_OR_SECURE_WINDOW, emptyPruned.protectionSignal)

        val passwordOnly = UiNodeSnapshot(
            className = "android.widget.LinearLayout",
            children = listOf(
                UiNodeSnapshot("android.widget.EditText", text = "Password", isEditable = true, isPassword = true),
                UiNodeSnapshot("android.widget.Button", text = "Sign in", isClickable = true)
            )
        )
        val passwordPruned = AccessibilityTreePruner.prune("com.example.login", passwordOnly, epoch = 3L)
        assertEquals(WindowProtectionSignal.PROTECTED_PASSWORD_FIELD, passwordPruned.protectionSignal)

        val normalRoot = UiNodeSnapshot(
            className = "android.widget.LinearLayout",
            children = listOf(
                UiNodeSnapshot("android.widget.Button", text = "Home", isClickable = true),
                UiNodeSnapshot("android.widget.Button", text = "Search", isClickable = true),
                UiNodeSnapshot("android.widget.Button", text = "Settings", isClickable = true),
                UiNodeSnapshot("android.widget.Button", text = "Profile", isClickable = true)
            )
        )
        val normalPruned = AccessibilityTreePruner.prune("com.example.home", normalRoot, epoch = 4L)
        assertEquals(WindowProtectionSignal.NORMAL, normalPruned.protectionSignal)
    }
}
