package com.example.voice

/**
 * Result emitted when an on-device detector identifies a local kill-switch word.
 */
data class KillWordMatch(
    val keyword: String,
    val confidence: Float,
    val detectedAtNanos: Long
)

/**
 * Pluggable boundary for on-device PCM wake/stop keyword engines (e.g., ONNX/Sherpa).
 * Implementations must run strictly locally with zero network calls and return quickly
 * so the audio loop stays well within the 200ms kill-switch budget.
 */
interface KillWordDetector {
    val name: String
    val isPcmModelLoaded: Boolean

    fun processPcmFrame(
        samples: ShortArray,
        length: Int,
        sampleRateHz: Int,
        nowNanos: Long = System.nanoTime()
    ): KillWordMatch?

    fun reset() = Unit
}

/**
 * Honest default PCM detector used when no bundled ONNX/acoustic model weights are loaded.
 * Never fabricates detections.
 */
object NoOpPcmKillWordDetector : KillWordDetector {
    override val name: String = "No PCM model loaded (transcript kill-switch active)"
    override val isPcmModelLoaded: Boolean = false

    override fun processPcmFrame(
        samples: ShortArray,
        length: Int,
        sampleRateHz: Int,
        nowNanos: Long
    ): KillWordMatch? = null
}

/**
 * Deterministic kill-word matcher for streaming ASR / SpeechRecognizer partial transcripts.
 * Delegates phrase normalization and matching to [LocalIntentRouter.isKillSwitch].
 */
class TranscriptKillWordDetector {
    fun evaluate(transcript: String, nowNanos: Long = System.nanoTime()): KillWordMatch? {
        if (!LocalIntentRouter.isKillSwitch(transcript)) return null
        val normalized = transcript.trim().lowercase()
        return KillWordMatch(
            keyword = normalized,
            confidence = 1.0f,
            detectedAtNanos = nowNanos
        )
    }
}
