package com.example

import com.example.core.model.JarvisAction
import com.example.core.model.RiskTier
import com.example.core.safety.ActionSafetyGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ActionSafetyGateTest {

    @Test
    fun tier2KeywordsNeverBypassCountdown() {
        val riskyLabels = listOf(
            "Send",
            "Pay ₹500",
            "Slide to Pay",
            "Place Order",
            "Confirm Ride",
            "Post comment",
            "Delete chat",
            "Paise bhejo",
            "Order karo"
        )
        for (label in riskyLabels) {
            val verdict = ActionSafetyGate.classify(
                action = JarvisAction.TapNode(nodeId = 1, label = label, epoch = 1L),
                currentPackage = "com.whatsapp"
            )
            assertNotEquals("Label '$label' must never be TIER_1_INSTANT", RiskTier.TIER_1_INSTANT, verdict.tier)
            assertEquals("Label '$label' should be TIER_2_COUNTDOWN_3S", RiskTier.TIER_2_COUNTDOWN_3S, verdict.tier)
        }
    }

    @Test
    fun tier3DestructiveActionsRequireExplicitConfirmation() {
        val labels = listOf("Delete All Photos", "Uninstall app", "Factory Reset", "Sab delete karo")
        for (label in labels) {
            val verdict = ActionSafetyGate.classify(
                action = JarvisAction.TapNode(nodeId = 2, label = label, epoch = 1L),
                currentPackage = "com.android.gallery"
            )
            assertEquals(RiskTier.TIER_3_EXPLICIT_CONFIRM, verdict.tier)
        }
    }

    @Test
    fun flagSecureAlwaysBlocksInteractiveActions() {
        val verdict = ActionSafetyGate.classify(
            action = JarvisAction.TapNode(nodeId = 1, label = "Next", epoch = 1L),
            currentPackage = "com.example.bank",
            isFlagSecure = true
        )
        assertEquals(RiskTier.BLOCKED_OS_SECURITY, verdict.tier)
    }

    @Test
    fun blockedBankingPackageHaltsCleanly() {
        val verdict = ActionSafetyGate.classify(
            action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = 1L),
            currentPackage = "com.phonepe.app"
        )
        assertEquals(RiskTier.BLOCKED_OS_SECURITY, verdict.tier)
    }

    @Test
    fun safeModeBlocksFinancialTransfers() {
        val verdict = ActionSafetyGate.classify(
            action = JarvisAction.TapNode(nodeId = 5, label = "Transfer ₹1000 via UPI", epoch = 1L),
            currentPackage = "com.example.shop",
            safeModeEnabled = true
        )
        assertEquals(RiskTier.BLOCKED_OS_SECURITY, verdict.tier)
    }

    @Test
    fun reversibleNavigationExecutesInstantly() {
        val verdict = ActionSafetyGate.classify(
            action = JarvisAction.TapNode(nodeId = 3, label = "Search videos", epoch = 1L),
            currentPackage = "com.google.android.youtube"
        )
        assertEquals(RiskTier.TIER_1_INSTANT, verdict.tier)
    }

    @Test
    fun emergencySosUsesCountdownGate() {
        val verdict = ActionSafetyGate.classify(
            action = JarvisAction.EmergencySos("Mom", "+910000000001"),
            currentPackage = "com.example"
        )
        assertEquals(RiskTier.TIER_2_COUNTDOWN_3S, verdict.tier)
    }

    @Test
    fun osPermissionControllerRequiresExplicitConfirm() {
        val verdict = ActionSafetyGate.classify(
            action = JarvisAction.TapNode(nodeId = 1, label = "Allow", epoch = 1L),
            currentPackage = "com.google.android.permissioncontroller"
        )
        assertEquals(RiskTier.TIER_3_EXPLICIT_CONFIRM, verdict.tier)
    }
}
