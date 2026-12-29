package com.example.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.core.telemetry.JarvisMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "AecAudioSpotter"
private const val SAMPLE_RATE_HZ = 16_000
private const val FRAME_SAMPLES = 320 // 20ms PCM frames @ 16 kHz
private const val CALL_POLL_INTERVAL_MS = 100L

enum class StopSpotterState {
    STOPPED,
    LISTENING,
    MUTED_IN_CALL,
    NEEDS_MIC_PERMISSION,
    AUDIO_UNAVAILABLE,
    NO_PCM_MODEL
}

data class StopSpotterStatus(
    val state: StopSpotterState = StopSpotterState.STOPPED,
    val hasMicPermission: Boolean = false,
    val aecAvailable: Boolean = false,
    val aecAttached: Boolean = false,
    val pcmModelLoaded: Boolean = false,
    val detectorName: String = NoOpPcmKillWordDetector.name,
    val lastKillLatencyMs: Long? = null
)

/**
 * Hardware-AEC stop-spotter boundary managing [AudioRecord] + [AcousticEchoCanceler]
 * lifecycle on a managed coroutine scope, automatic call-mode muting, and instant local
 * kill-switch dispatch for both PCM detector hits and streaming transcripts.
 */
class AecAudioSpotter(
    private val context: Context?,
    private val detector: KillWordDetector = NoOpPcmKillWordDetector,
    private val transcriptDetector: TranscriptKillWordDetector = TranscriptKillWordDetector(),
    private val hasMicPermissionProvider: () -> Boolean = {
        context != null && ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    },
    private val isInCallProvider: () -> Boolean = {
        val mode = context?.getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
        mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    },
    private val aecAvailableProvider: () -> Boolean = {
        JarvisSpeechAndEarcon.isHardwareAecAvailable()
    },
    private val clockNanos: () -> Long = { System.nanoTime() },
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onStatusChanged: (StopSpotterStatus) -> Unit = {},
    private val onKillDetected: (KillWordMatch) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var captureJob: Job? = null
    private var started = false

    private val _status = MutableStateFlow(
        computeStatus(aecAttached = false, audioReady = true, lastLatencyMs = null)
    )
    val status: StateFlow<StopSpotterStatus> = _status.asStateFlow()

    init {
        onStatusChanged(_status.value)
    }

    fun start() {
        started = true
        val current = refreshStatus(aecAttached = false)
        if (!detector.isPcmModelLoaded || current.state == StopSpotterState.NEEDS_MIC_PERMISSION) {
            return
        }
        if (captureJob?.isActive == true) return
        captureJob = scope.launch { runCaptureLoop() }
    }

    fun stop() {
        started = false
        captureJob?.cancel()
        captureJob = null
        detector.reset()
        publish(computeStatus(aecAttached = false, audioReady = true))
    }

    fun release() {
        stop()
        scope.cancel()
    }

    fun refreshStatus(aecAttached: Boolean = _status.value.aecAttached): StopSpotterStatus {
        val updated = computeStatus(
            aecAttached = aecAttached,
            audioReady = _status.value.state != StopSpotterState.AUDIO_UNAVAILABLE
        )
        publish(updated)
        return updated
    }

    /**
     * Evaluates a partial or final speech transcript against the local kill-word list.
     * Suppressed automatically while the device is in an active call.
     */
    fun onTranscriptFragment(transcript: String): Boolean {
        if (isInCallProvider()) {
            publish(computeStatus(aecAttached = false, audioReady = true))
            return false
        }
        val startedAt = clockNanos()
        val match = transcriptDetector.evaluate(transcript, nowNanos = startedAt) ?: return false
        dispatchKill(match, startedAt, JarvisMetrics.KillSwitchSource.VOICE_TRANSCRIPT)
        return true
    }

    /**
     * Evaluates a single PCM frame directly. Returns true when a kill-word triggered halt.
     * Automatically suppressed during [AudioManager.MODE_IN_CALL] / [AudioManager.MODE_IN_COMMUNICATION].
     */
    fun evaluatePcmFrame(samples: ShortArray, length: Int, sampleRateHz: Int = SAMPLE_RATE_HZ): Boolean {
        if (isInCallProvider()) {
            publish(computeStatus(aecAttached = false, audioReady = true))
            return false
        }
        if (!detector.isPcmModelLoaded) return false
        val startedAt = clockNanos()
        val match = detector.processPcmFrame(samples, length, sampleRateHz, startedAt) ?: return false
        dispatchKill(match, startedAt, JarvisMetrics.KillSwitchSource.VOICE_PCM)
        return true
    }

    private fun dispatchKill(match: KillWordMatch, triggerNanos: Long, source: JarvisMetrics.KillSwitchSource) {
        onKillDetected(match)
        val elapsedMs = ((clockNanos() - triggerNanos) / 1_000_000L).coerceAtLeast(0L)
        JarvisMetrics.recordKillSwitch(source = source, durationMs = elapsedMs, halted = true)
        publish(_status.value.copy(lastKillLatencyMs = elapsedMs))
    }

    private suspend fun runCaptureLoop() {
        while (scope.isActive && started) {
            if (!hasMicPermissionProvider()) {
                publish(computeStatus(aecAttached = false, audioReady = true))
                delay(CALL_POLL_INTERVAL_MS * 5)
                continue
            }
            if (isInCallProvider()) {
                publish(computeStatus(aecAttached = false, audioReady = true))
                delay(CALL_POLL_INTERVAL_MS)
                continue
            }
            captureUntilInterrupted()
            if (started) delay(CALL_POLL_INTERVAL_MS)
        }
    }

    private suspend fun captureUntilInterrupted() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            publish(computeStatus(aecAttached = false, audioReady = false))
            return
        }
        val bufferSize = maxOf(minBuf, FRAME_SAMPLES * 4)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "RECORD_AUDIO denied while starting AecAudioSpotter", e)
            publish(computeStatus(aecAttached = false, audioReady = true))
            return
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "AudioRecord configuration rejected", e)
            publish(computeStatus(aecAttached = false, audioReady = false))
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
                .onFailure { e -> Log.w(TAG, "AudioRecord release failed: ${e.message}") }
            publish(computeStatus(aecAttached = false, audioReady = false))
            return
        }

        var aec: AcousticEchoCanceler? = null
        var audioHealthy = true
        try {
            if (aecAvailableProvider()) {
                aec = runCatching {
                    AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
                }.onFailure { e -> Log.w(TAG, "AEC attach skipped: ${e.message}") }.getOrNull()
            }
            record.startRecording()
            publish(computeStatus(aecAttached = aec?.enabled == true, audioReady = true))

            val frame = ShortArray(FRAME_SAMPLES)
            while (scope.isActive && started && !isInCallProvider()) {
                val read = record.read(frame, 0, frame.size)
                if (read > 0) {
                    evaluatePcmFrame(frame, read, SAMPLE_RATE_HZ)
                } else if (read < 0) {
                    Log.w(TAG, "AudioRecord read returned error=$read")
                    audioHealthy = false
                    break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.w(TAG, "Audio capture stopped due to revoked permission", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "AudioRecord state error during capture", e)
            audioHealthy = false
        } finally {
            runCatching { aec?.release() }
                .onFailure { e -> Log.w(TAG, "AEC release failed: ${e.message}") }
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            }.onFailure { e -> Log.w(TAG, "AudioRecord stop skipped: ${e.message}") }
            runCatching { record.release() }
                .onFailure { e -> Log.w(TAG, "AudioRecord release failed: ${e.message}") }
            publish(computeStatus(aecAttached = false, audioReady = audioHealthy))
        }
    }

    private fun computeStatus(
        aecAttached: Boolean,
        audioReady: Boolean,
        lastLatencyMs: Long? = _status.value.lastKillLatencyMs
    ): StopSpotterStatus {
        val hasPerm = hasMicPermissionProvider()
        val inCall = isInCallProvider()
        val aecAvail = aecAvailableProvider()
        val nextState = resolveSpotterState(
            hasMicPermission = hasPerm,
            isInCall = inCall,
            isStarted = started,
            hasPcmDetector = detector.isPcmModelLoaded,
            audioReady = audioReady
        )
        return StopSpotterStatus(
            state = nextState,
            hasMicPermission = hasPerm,
            aecAvailable = aecAvail,
            aecAttached = aecAttached && nextState == StopSpotterState.LISTENING,
            pcmModelLoaded = detector.isPcmModelLoaded,
            detectorName = detector.name,
            lastKillLatencyMs = lastLatencyMs
        )
    }

    private fun publish(next: StopSpotterStatus) {
        val prev = _status.value
        if (prev != next) {
            _status.value = next
            if (prev.state != StopSpotterState.MUTED_IN_CALL && next.state == StopSpotterState.MUTED_IN_CALL) {
                JarvisMetrics.recordSafetyEvent(JarvisMetrics.SafetyMetricKind.MUTED_IN_CALL, "none")
            }
            onStatusChanged(next)
        }
    }

    companion object {
        fun resolveSpotterState(
            hasMicPermission: Boolean,
            isInCall: Boolean,
            isStarted: Boolean,
            hasPcmDetector: Boolean,
            audioReady: Boolean
        ): StopSpotterState = when {
            isInCall -> StopSpotterState.MUTED_IN_CALL
            !hasMicPermission -> StopSpotterState.NEEDS_MIC_PERMISSION
            !audioReady -> StopSpotterState.AUDIO_UNAVAILABLE
            !hasPcmDetector -> StopSpotterState.NO_PCM_MODEL
            !isStarted -> StopSpotterState.STOPPED
            else -> StopSpotterState.LISTENING
        }
    }
}
