package com.example

import com.example.core.model.HardwareCmd
import com.example.core.model.JarvisAction
import com.example.core.model.NavAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.ScrollDir
import com.example.perception.ExecutionOutcome
import com.example.perception.JarvisPlatformExecutor
import com.example.perception.PlatformDispatchHooks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisPlatformExecutorTest {

    private fun hooks(
        a11yConnected: Boolean = true,
        globalNavResult: Boolean = true,
        scrollResult: Boolean = true,
        tapResult: Boolean = true,
        setTextResult: Boolean = true,
        displaySize: Pair<Int, Int> = 1080 to 2400,
        dialerResult: Result<Unit> = Result.success(Unit),
        intentResult: Result<Unit> = Result.success(Unit),
        torchResult: Result<Unit> = Result.success(Unit),
        volumeResult: Result<Unit> = Result.success(Unit),
        batteryPct: Int? = 82
    ) = PlatformDispatchHooks(
        a11yConnected = a11yConnected,
        performGlobalNav = { globalNavResult },
        performScroll = { scrollResult },
        performTap = { _, _ -> tapResult },
        setTextByLabel = { _, _ -> setTextResult },
        displaySizePx = { displaySize },
        launchDialer = { dialerResult },
        launchIntent = { intentResult },
        setTorchMode = { torchResult },
        adjustVolume = { volumeResult },
        readBatteryPercent = { batteryPct }
    )

    @Test
    fun tapNodeChecksBoundsAccessibilityAndGestureResult() {
        val noBounds = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = 1L, bounds = null),
            hooks = hooks()
        )
        assertTrue(noBounds is ExecutionOutcome.Failed)

        val invalidBounds = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = 1L, bounds = NormalizedBounds(50, 50, 50, 50)),
            hooks = hooks()
        )
        assertTrue(invalidBounds is ExecutionOutcome.Failed)

        val noA11y = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = 1L, bounds = NormalizedBounds(0, 0, 100, 100)),
            hooks = hooks(a11yConnected = false)
        )
        assertTrue(noA11y is ExecutionOutcome.Failed && noA11y.needsSetup)

        val failedGesture = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = 1L, bounds = NormalizedBounds(0, 0, 100, 100)),
            hooks = hooks(tapResult = false)
        )
        assertTrue(failedGesture is ExecutionOutcome.Failed && !failedGesture.needsSetup)

        val okGesture = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = 1L, bounds = NormalizedBounds(0, 0, 100, 100)),
            hooks = hooks(tapResult = true)
        )
        assertEquals(ExecutionOutcome.Succeeded("Tapped Continue."), okGesture)
    }

    @Test
    fun scrollAndNavigatePropagatePlatformBooleanResults() {
        val scrollFail = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.Scroll(ScrollDir.DOWN, epoch = 1L),
            hooks = hooks(scrollResult = false)
        )
        assertTrue(scrollFail is ExecutionOutcome.Failed)

        val scrollOk = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.Scroll(ScrollDir.UP, epoch = 1L),
            hooks = hooks(scrollResult = true)
        )
        assertEquals(ExecutionOutcome.Succeeded("Scrolled up."), scrollOk)

        val navFail = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.Navigate(NavAction.BACK),
            hooks = hooks(globalNavResult = false)
        )
        assertTrue(navFail is ExecutionOutcome.Failed)

        val navNoA11y = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.Navigate(NavAction.HOME),
            hooks = hooks(a11yConnected = false)
        )
        assertTrue(navNoA11y is ExecutionOutcome.Failed && navNoA11y.needsSetup)
    }

    @Test
    fun emergencySosAndOpenIntentReportLaunchFailuresTruthfully() {
        val missingNumber = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.EmergencySos(caregiverLabel = "Mom", phoneNumber = "  "),
            hooks = hooks()
        )
        assertTrue(missingNumber is ExecutionOutcome.Failed && missingNumber.needsSetup)

        val dialerFail = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.EmergencySos(caregiverLabel = "Mom", phoneNumber = "+910000000001"),
            hooks = hooks(dialerResult = Result.failure(SecurityException("denied")))
        )
        assertTrue(dialerFail is ExecutionOutcome.Failed && !dialerFail.needsSetup)

        val dialerOk = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.EmergencySos(caregiverLabel = "Mom", phoneNumber = "+910000000001"),
            hooks = hooks()
        )
        assertEquals(ExecutionOutcome.Succeeded("Opened dialer for Mom."), dialerOk)

        val openFail = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.OpenIntent(uri = "https://example.com", label = "Browser"),
            hooks = hooks(intentResult = Result.failure(IllegalStateException("no handler")))
        )
        assertTrue(openFail is ExecutionOutcome.Failed)
    }

    @Test
    fun hardwareTorchSpeakerAnswerAndInspectCropAreHonest() {
        val torchFail = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.HardwareControl(HardwareCmd.TORCH_ON),
            hooks = hooks(torchResult = Result.failure(IllegalStateException("no flash")))
        )
        assertTrue(torchFail is ExecutionOutcome.Failed)

        val torchOk = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.HardwareControl(HardwareCmd.TORCH_OFF),
            hooks = hooks(torchResult = Result.success(Unit))
        )
        assertEquals(ExecutionOutcome.Succeeded("Flashlight turned off."), torchOk)

        val speakerAnswer = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.HardwareControl(HardwareCmd.SPEAKER_ANSWER),
            hooks = hooks()
        )
        assertTrue(speakerAnswer is ExecutionOutcome.Failed && speakerAnswer.needsSetup)

        val missingBattery = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.HardwareControl(HardwareCmd.BATTERY_STATUS),
            hooks = hooks(batteryPct = null)
        )
        assertTrue(missingBattery is ExecutionOutcome.Failed)

        val inspectCrop = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.InspectCrop(0, 0, 100, 100),
            hooks = hooks()
        )
        assertTrue(inspectCrop is ExecutionOutcome.Failed)
    }

    @Test
    fun typeTextRespectsAccessibilityAndSandboxFallbackExplicitly() {
        var drafted = ""
        val liveNoA11y = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.TypeText(nodeId = 1, targetLabel = "Message", text = "Hi", epoch = 1L),
            hooks = hooks(a11yConnected = false),
            allowSandboxDraftFallback = false,
            onSandboxDraft = { drafted = it }
        )
        assertTrue(liveNoA11y is ExecutionOutcome.Failed && liveNoA11y.needsSetup)
        assertFalse(drafted.isNotEmpty())

        val sandboxDraft = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.TypeText(nodeId = 2, targetLabel = "Note", text = "Hello", epoch = 1L),
            hooks = hooks(a11yConnected = false),
            allowSandboxDraftFallback = true,
            onSandboxDraft = { drafted = it }
        )
        assertTrue(sandboxDraft is ExecutionOutcome.Succeeded)
        assertEquals("Hello", drafted)
    }

    @Test
    fun videoBug_formatAppLabelNeverLeaksRawIntentUri() {
        val ytUri = "intent://#Intent;package=com.google.android.youtube;end;"
        assertEquals("YouTube", JarvisPlatformExecutor.formatAppLabel(ytUri, ytUri))
        assertEquals("YouTube", JarvisPlatformExecutor.formatAppLabel("", ytUri))
        assertEquals("WhatsApp", JarvisPlatformExecutor.formatAppLabel("intent://#Intent;package=com.whatsapp;end;"))
        assertEquals("Chrome", JarvisPlatformExecutor.formatAppLabel("app://com.android.chrome"))
        assertEquals("YouTube: arijit singh song", JarvisPlatformExecutor.formatAppLabel("YouTube: arijit singh song", ytUri))
    }

    @Test
    fun videoBug_classifyLaunchUriAndDispatchUseCleanLabel() {
        val raw = "intent://#Intent;package=com.google.android.youtube;end;"
        val parsed = JarvisPlatformExecutor.classifyLaunchUri(raw, explicitPackage = null)
        assertEquals("com.google.android.youtube", parsed.packageName)
        assertTrue(parsed.isIntentScheme)

        val outcome = JarvisPlatformExecutor.dispatchAction(
            action = JarvisAction.OpenIntent(uri = raw, label = raw),
            hooks = hooks(intentResult = Result.success(Unit))
        )
        assertEquals(ExecutionOutcome.Succeeded("Opened YouTube."), outcome)
    }
}
