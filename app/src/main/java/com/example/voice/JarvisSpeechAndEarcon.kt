package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private const val TAG = "JarvisSpeech"

enum class EarconType {
    WAKE,
    TAP,
    COUNTDOWN,
    HALT
}

enum class VoiceStartDecision {
    START,
    BLOCKED_IN_CALL,
    NEEDS_MIC_PERMISSION
}

class JarvisSpeechAndEarcon(private val context: Context) : TextToSpeech.OnInitListener {
    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null

    init {
        tts = runCatching { TextToSpeech(context.applicationContext, this) }.getOrNull()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
            ttsReady = true
        } else {
            Log.w(TAG, "TextToSpeech init failed with status=$status")
        }
    }

    fun speak(message: String, speedRate: Float = 1.0f, whisperMode: Boolean = false) {
        if (!ttsReady || message.isBlank()) return
        runCatching {
            tts?.setSpeechRate(speedRate.coerceIn(0.6f, 1.8f))
            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, if (whisperMode) 0.35f else 0.9f)
            }
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, params, "jarvis_${System.nanoTime()}")
        }.onFailure { e -> Log.e(TAG, "TTS speak error", e) }
    }

    fun stopSpeaking() {
        runCatching { tts?.stop() }
            .onFailure { e -> Log.w(TAG, "TTS stop failed: ${e.message}") }
    }

    fun playEarcon(type: EarconType, enabled: Boolean) {
        if (!enabled) return
        audioScope.launch {
            try {
                when (type) {
                    EarconType.WAKE -> playToneSequence(listOf(523.25 to 45, 659.25 to 60), 0.22)
                    EarconType.TAP -> playToneSequence(listOf(880.0 to 24), 0.14)
                    EarconType.COUNTDOWN -> playToneSequence(listOf(330.0 to 70), 0.18)
                    EarconType.HALT -> playToneSequence(listOf(440.0 to 40, 293.66 to 75), 0.24)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Earcon playback skipped: ${e.message}")
            }
        }
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isDeviceInCall()) {
            onError("Microphone paused during an active phone call.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("On-device speech recognizer unavailable. Type your command below.")
            return
        }
        stopListening()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    onError(mapSpeechRecognizerError(error))
                }

                override fun onResults(results: Bundle?) {
                    val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!best.isNullOrBlank()) {
                        onFinal(best)
                    } else {
                        onError(mapSpeechRecognizerError(SpeechRecognizer.ERROR_NO_MATCH))
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!partial.isNullOrBlank()) onPartial(partial)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { speechRecognizer?.startListening(intent) }
            .onFailure { e ->
                Log.w(TAG, "SpeechRecognizer start failed", e)
                onError("Microphone unavailable right now. You can type your command below.")
            }
    }

    fun stopListening() {
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        }.onFailure { e -> Log.w(TAG, "SpeechRecognizer stop failed: ${e.message}") }
        speechRecognizer = null
    }

    fun release() {
        stopListening()
        stopSpeaking()
        audioScope.cancel()
        runCatching { tts?.shutdown() }
            .onFailure { e -> Log.w(TAG, "TTS shutdown failed: ${e.message}") }
        tts = null
    }

    private fun isDeviceInCall(): Boolean {
        val mode = context.getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private suspend fun playToneSequence(notes: List<Pair<Double, Int>>, gain: Double) {
        val sampleRate = 22_050
        val totalDurationMs = notes.sumOf { it.second }.toLong()
        val totalSamples = notes.sumOf { (sampleRate * it.second) / 1000 }
        if (totalSamples <= 0) return

        val pcm = ShortArray(totalSamples)
        var offset = 0
        for ((freq, durationMs) in notes) {
            val count = (sampleRate * durationMs) / 1000
            for (i in 0 until count) {
                val t = i.toDouble() / sampleRate
                val env = exp(-i.toDouble() / (count * 0.45))
                val sample = sin(2.0 * PI * freq * t) * env * gain
                pcm[offset + i] = (sample * Short.MAX_VALUE)
                    .toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
            offset += count
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            delay(totalDurationMs + 150L)
        } finally {
            runCatching { track.stop() }
                .onFailure { e -> Log.w(TAG, "AudioTrack stop skipped: ${e.message}") }
            runCatching { track.release() }
                .onFailure { e -> Log.w(TAG, "AudioTrack release skipped: ${e.message}") }
        }
    }

    companion object {
        fun decideVoiceStart(hasMicPermission: Boolean, isInCall: Boolean): VoiceStartDecision = when {
            isInCall -> VoiceStartDecision.BLOCKED_IN_CALL
            !hasMicPermission -> VoiceStartDecision.NEEDS_MIC_PERMISSION
            else -> VoiceStartDecision.START
        }

        fun shouldRequestPostNotifications(sdkInt: Int, hasNotificationPermission: Boolean): Boolean =
            sdkInt >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission

        fun isHardwareAecAvailable(): Boolean =
            runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)

        fun mapSpeechRecognizerError(errorCode: Int): String = when (errorCode) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                "Microphone permission needed. Allow it to speak hands-free or type below."
            SpeechRecognizer.ERROR_NO_MATCH ->
                "I didn't catch that. Try speaking closer or type your command below."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "No speech heard. Tap Speak whenever you're ready."
            SpeechRecognizer.ERROR_AUDIO ->
                "Microphone audio issue detected. Check if another app is using the mic."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Voice service is offline. Local typed commands still work immediately."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                "Speech recognizer is busy. Wait a moment and tap Speak again."
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                "Speech service is temporarily unavailable. Try again or type below."
            SpeechRecognizer.ERROR_CLIENT ->
                "Listening cancelled. Tap Speak whenever you're ready."
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                "Voice requests paused briefly. Wait a moment or type below."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                "Selected speech language is unavailable on this device."
            else -> "Voice input paused. Tap Speak to retry or type your command below."
        }
    }
}
