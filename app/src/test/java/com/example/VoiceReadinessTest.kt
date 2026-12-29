package com.example

import android.os.Build
import android.speech.SpeechRecognizer
import com.example.voice.JarvisSpeechAndEarcon
import com.example.voice.VoiceStartDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceReadinessTest {

    @Test
    fun decideVoiceStartPrioritizesCallMuteThenMicPermission() {
        assertEquals(
            VoiceStartDecision.BLOCKED_IN_CALL,
            JarvisSpeechAndEarcon.decideVoiceStart(hasMicPermission = true, isInCall = true)
        )
        assertEquals(
            VoiceStartDecision.BLOCKED_IN_CALL,
            JarvisSpeechAndEarcon.decideVoiceStart(hasMicPermission = false, isInCall = true)
        )
        assertEquals(
            VoiceStartDecision.NEEDS_MIC_PERMISSION,
            JarvisSpeechAndEarcon.decideVoiceStart(hasMicPermission = false, isInCall = false)
        )
        assertEquals(
            VoiceStartDecision.START,
            JarvisSpeechAndEarcon.decideVoiceStart(hasMicPermission = true, isInCall = false)
        )
    }

    @Test
    fun shouldRequestPostNotificationsOnlyOnApi33PlusWhenMissing() {
        assertFalse(
            JarvisSpeechAndEarcon.shouldRequestPostNotifications(
                sdkInt = Build.VERSION_CODES.S_V2,
                hasNotificationPermission = false
            )
        )
        assertTrue(
            JarvisSpeechAndEarcon.shouldRequestPostNotifications(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                hasNotificationPermission = false
            )
        )
        assertFalse(
            JarvisSpeechAndEarcon.shouldRequestPostNotifications(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                hasNotificationPermission = true
            )
        )
    }

    @Test
    fun mapSpeechRecognizerErrorProducesCalmActionableMessagesWithoutRawCodes() {
        val codes = listOf(
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            999
        )
        for (code in codes) {
            val msg = JarvisSpeechAndEarcon.mapSpeechRecognizerError(code)
            assertTrue("Expected non-blank message for code $code", msg.isNotBlank())
            assertFalse("Message should not leak raw code numbers: $msg", msg.contains("code "))
        }
        assertTrue(
            JarvisSpeechAndEarcon.mapSpeechRecognizerError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                .contains("permission", ignoreCase = true)
        )
        assertTrue(
            JarvisSpeechAndEarcon.mapSpeechRecognizerError(SpeechRecognizer.ERROR_NETWORK)
                .contains("offline", ignoreCase = true)
        )
    }
}
