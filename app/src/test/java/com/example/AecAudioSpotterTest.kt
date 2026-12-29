package com.example

import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.state.JarvisRuntimeHolder
import com.example.core.state.JarvisState
import com.example.voice.AecAudioSpotter
import com.example.voice.KillWordDetector
import com.example.voice.KillWordMatch
import com.example.voice.NoOpPcmKillWordDetector
import com.example.voice.StopSpotterState
import com.example.voice.TranscriptKillWordDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AecAudioSpotterTest {

    @After
    fun tearDown() {
        JarvisRuntimeHolder.stateMachine.registerHaltHook {}
        JarvisRuntimeHolder.stateMachine.returnToIdle()
    }

    private class KeywordStubPcmDetector(
        private var armedKeyword: String? = null
    ) : KillWordDetector {
        override val name: String = "Test PCM Detector"
        override val isPcmModelLoaded: Boolean = true

        fun arm(keyword: String?) {
            armedKeyword = keyword
        }

        override fun processPcmFrame(
            samples: ShortArray,
            length: Int,
            sampleRateHz: Int,
            nowNanos: Long
        ): KillWordMatch? {
            val kw = armedKeyword ?: return null
            armedKeyword = null
            return KillWordMatch(keyword = kw, confidence = 0.99f, detectedAtNanos = nowNanos)
        }
    }

    @Test
    fun transcriptKillWordsStopCancelAndRukoHaltImmediately() {
        val stateMachine = JarvisRuntimeHolder.stateMachine
        val spotter = AecAudioSpotter(
            context = null,
            hasMicPermissionProvider = { true },
            isInCallProvider = { false },
            aecAvailableProvider = { true },
            dispatcher = StandardTestDispatcher(),
            onKillDetected = { JarvisRuntimeHolder.requestKillSwitch() }
        )

        listOf("stop", "Cancel", "RUKO", "stop please").forEach { phrase ->
            stateMachine.beginExecuting(
                goal = "Send message",
                action = JarvisAction.TapNode(nodeId = 1, label = "Send", epoch = 1L),
                targetBounds = NormalizedBounds(10, 20, 100, 80)
            )

            val triggered = spotter.onTranscriptFragment(phrase)

            assertTrue("Expected kill switch for '$phrase'", triggered)
            val halted = stateMachine.state.value as JarvisState.Halted
            assertEquals(HaltReason.UserKillSwitch, halted.reason)
            assertNull(JarvisRuntimeHolder.resolveHudSpec(halted).focusRingBounds)
            assertNotNull(spotter.status.value.lastKillLatencyMs)
        }

        spotter.release()
    }

    @Test
    fun killSwitchCancelsActiveCloudStepAndCountdownWithin200ms() = runTest {
        val stateMachine = JarvisRuntimeHolder.stateMachine
        var cloudJobCancelled = false
        val cloudEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        var activeJob = launch(Dispatchers.Default) {
            try {
                cloudEntered.complete(Unit)
                delay(5_000L)
            } catch (e: CancellationException) {
                cloudJobCancelled = true
                throw e
            }
        }
        cloudEntered.await()
        stateMachine.registerHaltHook { activeJob.cancel() }
        stateMachine.beginExecuting(
            goal = "Book ride",
            action = JarvisAction.TapNode(nodeId = 4, label = "Confirm Ride", epoch = 2L),
            targetBounds = NormalizedBounds(0, 0, 200, 100)
        )

        val spotter = AecAudioSpotter(
            context = null,
            hasMicPermissionProvider = { true },
            isInCallProvider = { false },
            aecAvailableProvider = { true },
            dispatcher = StandardTestDispatcher(testScheduler),
            onKillDetected = { JarvisRuntimeHolder.requestKillSwitch() }
        )

        val startCloudNs = System.nanoTime()
        assertTrue(spotter.onTranscriptFragment("stop"))
        activeJob.join()
        val cloudCancelMs = (System.nanoTime() - startCloudNs) / 1_000_000L

        assertTrue("Expected cloud coroutine cancellation", cloudJobCancelled)
        assertTrue("Expected <200ms cloud cancel latency, got ${cloudCancelMs}ms", cloudCancelMs < 200L)
        assertEquals(HaltReason.UserKillSwitch, (stateMachine.state.value as JarvisState.Halted).reason)

        var countdownCancelled = false
        val countdownEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        activeJob = launch(Dispatchers.Default) {
            try {
                countdownEntered.complete(Unit)
                delay(3_000L)
            } catch (e: CancellationException) {
                countdownCancelled = true
                throw e
            }
        }
        countdownEntered.await()
        stateMachine.awaitConfirmation(
            goal = "Send payment note",
            action = JarvisAction.TapNode(nodeId = 9, label = "Send", epoch = 3L),
            tier = RiskTier.TIER_2_COUNTDOWN_3S,
            spokenPrompt = "Sending in 3 seconds",
            durationMs = 3_000L
        )

        val startCountdownNs = System.nanoTime()
        assertTrue(spotter.onTranscriptFragment("ruko"))
        activeJob.join()
        val countdownCancelMs = (System.nanoTime() - startCountdownNs) / 1_000_000L

        assertTrue("Expected countdown coroutine cancellation", countdownCancelled)
        assertTrue("Expected <200ms countdown cancel latency, got ${countdownCancelMs}ms", countdownCancelMs < 200L)
        assertNull("Pending confirmation must be cleared on halt", stateMachine.consumePendingConfirmation())
        assertEquals(HaltReason.UserKillSwitch, (stateMachine.state.value as JarvisState.Halted).reason)

        spotter.release()
    }

    @Test
    fun inCallSuppressesTriggersAndResumesCleanlyAfterCallEnds() {
        var inCall = true
        val pcmDetector = KeywordStubPcmDetector()
        var kills = 0
        val spotter = AecAudioSpotter(
            context = null,
            detector = pcmDetector,
            hasMicPermissionProvider = { true },
            isInCallProvider = { inCall },
            aecAvailableProvider = { true },
            dispatcher = StandardTestDispatcher(),
            onKillDetected = { kills++ }
        )
        spotter.start()

        assertEquals(StopSpotterState.MUTED_IN_CALL, spotter.status.value.state)
        assertFalse(spotter.onTranscriptFragment("stop"))
        pcmDetector.arm("cancel")
        assertFalse(spotter.evaluatePcmFrame(ShortArray(320), 320))
        assertEquals(0, kills)

        inCall = false
        val resumed = spotter.refreshStatus()
        assertEquals(StopSpotterState.LISTENING, resumed.state)

        pcmDetector.arm("cancel")
        assertTrue(spotter.evaluatePcmFrame(ShortArray(320), 320))
        assertEquals(1, kills)
        assertTrue(spotter.onTranscriptFragment("ruko"))
        assertEquals(2, kills)

        spotter.release()
    }

    @Test
    fun noOpPcmDetectorNeverFabricatesDetections() {
        val sample = ShortArray(320) { Short.MAX_VALUE }
        assertFalse(NoOpPcmKillWordDetector.isPcmModelLoaded)
        assertNull(NoOpPcmKillWordDetector.processPcmFrame(sample, sample.size, 16_000))
        assertNull(TranscriptKillWordDetector().evaluate("open youtube"))
    }

    @Test
    fun resolveSpotterStateCoversAllReadinessTransitions() {
        assertEquals(
            StopSpotterState.MUTED_IN_CALL,
            AecAudioSpotter.resolveSpotterState(
                hasMicPermission = true,
                isInCall = true,
                isStarted = true,
                hasPcmDetector = true,
                audioReady = true
            )
        )
        assertEquals(
            StopSpotterState.NEEDS_MIC_PERMISSION,
            AecAudioSpotter.resolveSpotterState(
                hasMicPermission = false,
                isInCall = false,
                isStarted = true,
                hasPcmDetector = true,
                audioReady = true
            )
        )
        assertEquals(
            StopSpotterState.AUDIO_UNAVAILABLE,
            AecAudioSpotter.resolveSpotterState(
                hasMicPermission = true,
                isInCall = false,
                isStarted = true,
                hasPcmDetector = true,
                audioReady = false
            )
        )
        assertEquals(
            StopSpotterState.NO_PCM_MODEL,
            AecAudioSpotter.resolveSpotterState(
                hasMicPermission = true,
                isInCall = false,
                isStarted = true,
                hasPcmDetector = false,
                audioReady = true
            )
        )
        assertEquals(
            StopSpotterState.STOPPED,
            AecAudioSpotter.resolveSpotterState(
                hasMicPermission = true,
                isInCall = false,
                isStarted = false,
                hasPcmDetector = true,
                audioReady = true
            )
        )
        assertEquals(
            StopSpotterState.LISTENING,
            AecAudioSpotter.resolveSpotterState(
                hasMicPermission = true,
                isInCall = false,
                isStarted = true,
                hasPcmDetector = true,
                audioReady = true
            )
        )
    }
}
