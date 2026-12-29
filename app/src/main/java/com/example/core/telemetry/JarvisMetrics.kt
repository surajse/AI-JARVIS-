package com.example.core.telemetry

import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * Privacy-safe structured telemetry emitter for guarded latency and safety metrics.
 * Only accepts typed enums, bounded tokens, booleans, and monotonic millisecond deltas—
 * never user transcripts, DOM text, contact names, screenshots, or API keys.
 */
object JarvisMetrics {
    const val TAG = "JarvisMetrics"

    enum class KillSwitchSource(val token: String) {
        VOICE_TRANSCRIPT("voice_transcript"),
        VOICE_PCM("voice_pcm"),
        HUD_BUTTON("hud_button"),
        COMMAND("command"),
        VIEWMODEL("viewmodel")
    }

    enum class SafetyMetricKind(val token: String) {
        TIER2_COUNTDOWN("tier2_countdown"),
        TIER3_BLOCKED("tier3_blocked"),
        PROTECTED_WINDOW_BLOCKED("protected_window_blocked"),
        MUTED_IN_CALL("muted_in_call")
    }

    enum class LocalIntentOutcome(val token: String) {
        DONE("done"),
        FAILED("failed"),
        BLOCKED("blocked"),
        COUNTDOWN("countdown"),
        CONFIRM("confirm")
    }

    enum class CloudStepOutcome(val token: String) {
        OK("ok"),
        FAILED("failed"),
        REJECTED("rejected"),
        STALE("stale"),
        LOOP("loop"),
        CAP("cap"),
        PROTECTED("protected"),
        VISION_DOM_ONLY("vision_dom_only"),
        NON_INSTANT("non_instant")
    }

    @Volatile
    private var testSink: ((String) -> Unit)? = null

    private val isAndroidRuntime: Boolean by lazy {
        runCatching { Build.VERSION.SDK_INT > 0 }.getOrDefault(false)
    }

    internal fun setSinkForTest(sink: ((String) -> Unit)?) {
        testSink = sink
    }

    fun monotonicNowMs(): Long =
        if (isAndroidRuntime) SystemClock.elapsedRealtime() else System.nanoTime() / 1_000_000L

    fun elapsedMs(startMs: Long, endMs: Long): Long = (endMs - startMs).coerceAtLeast(0L)

    fun sanitizeToken(raw: String, maxLen: Int = 32): String {
        val cleaned = buildString(raw.length) {
            var lastWasUnderscore = false
            for (ch in raw.lowercase()) {
                val safe = (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_' || ch == '-' || ch == '.'
                if (safe) {
                    append(ch)
                    lastWasUnderscore = (ch == '_')
                } else if (!lastWasUnderscore && isNotEmpty()) {
                    append('_')
                    lastWasUnderscore = true
                }
            }
        }.trim('_', '.', '-').take(maxLen).trimEnd('_', '.', '-')
        return cleaned.ifEmpty { "unknown" }
    }

    fun formatKillSwitch(durationMs: Long, source: KillSwitchSource, halted: Boolean): String =
        "event=kill_switch kill_switch_ms=${durationMs.coerceAtLeast(0L)} source=${source.token} halted=$halted"

    fun formatLocalIntent(
        durationMs: Long,
        tier: String,
        outcome: LocalIntentOutcome,
        offline: Boolean
    ): String =
        "event=local_intent local_intent_ms=${durationMs.coerceAtLeast(0L)} tier=${sanitizeToken(tier)} outcome=${outcome.token} offline=$offline"

    fun formatCloudStep(
        durationMs: Long,
        step: Int,
        model: String,
        outcome: CloudStepOutcome
    ): String =
        "event=cloud_step cloud_step_ms=${durationMs.coerceAtLeast(0L)} step=${step.coerceAtLeast(0)} model=${sanitizeToken(model)} outcome=${outcome.token}"

    fun formatSafetyEvent(kind: SafetyMetricKind, tier: String): String =
        "event=safety_event kind=${kind.token} tier=${sanitizeToken(tier)}"

    fun recordKillSwitch(source: KillSwitchSource, durationMs: Long, halted: Boolean = true) {
        emit(formatKillSwitch(durationMs, source, halted))
    }

    fun recordKillSwitchSince(
        source: KillSwitchSource,
        startMs: Long,
        endMs: Long = monotonicNowMs(),
        halted: Boolean = true
    ) {
        emit(formatKillSwitch(elapsedMs(startMs, endMs), source, halted))
    }

    fun recordLocalIntent(
        startMs: Long,
        tier: String,
        outcome: LocalIntentOutcome,
        offline: Boolean,
        endMs: Long = monotonicNowMs()
    ) {
        emit(formatLocalIntent(elapsedMs(startMs, endMs), tier, outcome, offline))
    }

    fun recordCloudStep(
        step: Int,
        model: String,
        outcome: CloudStepOutcome,
        startMs: Long,
        endMs: Long = monotonicNowMs()
    ) {
        emit(formatCloudStep(elapsedMs(startMs, endMs), step, model, outcome))
    }

    fun recordSafetyEvent(kind: SafetyMetricKind, tier: String) {
        emit(formatSafetyEvent(kind, tier))
    }

    private fun emit(line: String) {
        val custom = testSink
        if (custom != null) {
            custom(line)
        } else if (isAndroidRuntime) {
            Log.i(TAG, line)
        }
    }
}
