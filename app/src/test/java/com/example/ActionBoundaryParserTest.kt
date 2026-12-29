package com.example

import com.example.core.model.ActionBoundaryParser
import com.example.core.model.ActionParseResult
import com.example.core.model.GroundingResult
import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.safety.ActionSafetyGate
import com.example.perception.IndexedUiNode
import com.example.perception.PrunedUiTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionBoundaryParserTest {

    private fun sampleTree(epoch: Long = 7L): PrunedUiTree = PrunedUiTree(
        packageName = "com.example.shop",
        epoch = epoch,
        nodes = listOf(
            IndexedUiNode(
                nodeId = 1,
                role = "btn",
                label = "Pay ₹5000",
                isClickable = true,
                isEditable = false,
                isScrollable = false,
                viewId = "com.example.shop:id/pay_btn",
                bounds = NormalizedBounds(100, 1400, 980, 1540)
            ),
            IndexedUiNode(
                nodeId = 2,
                role = "input",
                label = "Search products",
                isClickable = true,
                isEditable = true,
                isScrollable = false,
                viewId = "com.example.shop:id/search",
                bounds = NormalizedBounds(48, 120, 1032, 240)
            ),
            IndexedUiNode(
                nodeId = 3,
                role = "btn",
                label = "Zero-size broken button",
                isClickable = true,
                isEditable = false,
                isScrollable = false,
                viewId = null,
                bounds = NormalizedBounds(10, 10, 10, 10)
            )
        ),
        serializedText = "[1] btn(c): Pay ₹5000\n[2] input(ce): Search products",
        estimatedTokens = 20,
        needsVisionFallback = false
    )

    @Test
    fun malformedJsonAndUnknownActionAreRejected() {
        assertTrue(ActionBoundaryParser.parseJson("{not valid json", 1L) is ActionParseResult.Invalid)
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"shell_exec","cmd":"rm"}""", 1L) is ActionParseResult.Invalid
        )
    }

    @Test
    fun tapNodeValidatesNodeIdAndLabel() {
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"tap_node","nodeId":-1,"label":"OK"}""", 1L) is ActionParseResult.Invalid
        )
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"tap_node","nodeId":1,"label":"   "}""", 1L) is ActionParseResult.Invalid
        )
        val valid = ActionBoundaryParser.parseJson("""{"type":"tap_node","nodeId":1,"label":"Continue"}""", 7L)
        assertTrue(valid is ActionParseResult.Valid && valid.action is JarvisAction.TapNode)
    }

    @Test
    fun tapCoordEnforces0To1000Bounds() {
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"tap_coord","xNorm":-1,"yNorm":500}""", 1L) is ActionParseResult.Invalid
        )
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"tap_coord","xNorm":500,"yNorm":1001}""", 1L) is ActionParseResult.Invalid
        )
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"tap_coord","xNorm":0,"yNorm":1000,"reason":"corner"}""", 1L) is ActionParseResult.Valid
        )
    }

    @Test
    fun typeTextOpenIntentAndSpeakRejectBlankPayloads() {
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"type_text","nodeId":2,"text":"  "}""", 1L) is ActionParseResult.Invalid
        )
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"open_intent","uri":""}""", 1L) is ActionParseResult.Invalid
        )
        assertTrue(
            ActionBoundaryParser.parseJson("""{"type":"speak","message":"  "}""", 1L) is ActionParseResult.Invalid
        )
    }

    @Test
    fun groundToTreeResolvesRealBoundsAndCatchesDeceptiveLlmLabel() {
        val tree = sampleTree(epoch = 7L)
        val deceptiveLlmAction = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = 7L)
        val grounded = ActionBoundaryParser.groundToTree(deceptiveLlmAction, tree)

        assertTrue(grounded is GroundingResult.Grounded)
        val ok = grounded as GroundingResult.Grounded
        assertEquals(NormalizedBounds(100, 1400, 980, 1540), ok.targetBounds)
        assertEquals(NormalizedBounds(100, 1400, 980, 1540), (ok.action as JarvisAction.TapNode).bounds)
        assertEquals("Pay ₹5000", ok.nodeText)

        // Safety Gate receives the grounded DOM label and blocks instant bypass.
        val verdict = ActionSafetyGate.classify(
            action = ok.action,
            currentPackage = tree.packageName,
            nodeText = ok.nodeText
        )
        assertEquals(RiskTier.TIER_2_COUNTDOWN_3S, verdict.tier)
    }

    @Test
    fun groundToTreeResolvesTypeTextLabelAndRejectsStaleMissingOrInvalidBounds() {
        val tree = sampleTree(epoch = 7L)

        val typed = ActionBoundaryParser.groundToTree(
            JarvisAction.TypeText(nodeId = 2, targetLabel = "box", text = "wheelchair ramp", epoch = 7L),
            tree
        )
        assertTrue(typed is GroundingResult.Grounded)
        assertEquals("Search products", ((typed as GroundingResult.Grounded).action as JarvisAction.TypeText).targetLabel)

        val stale = ActionBoundaryParser.groundToTree(
            JarvisAction.TapNode(nodeId = 1, label = "Pay", epoch = 6L),
            tree
        )
        assertTrue(stale is GroundingResult.Rejected && stale.reason is HaltReason.StaleScreenEpoch)

        val missing = ActionBoundaryParser.groundToTree(
            JarvisAction.TapNode(nodeId = 99, label = "Ghost", epoch = 7L),
            tree
        )
        assertTrue(missing is GroundingResult.Rejected && missing.reason is HaltReason.Error)

        val zeroSize = ActionBoundaryParser.groundToTree(
            JarvisAction.TapNode(nodeId = 3, label = "Zero", epoch = 7L),
            tree
        )
        assertTrue(zeroSize is GroundingResult.Rejected && zeroSize.reason is HaltReason.Error)
    }
}
