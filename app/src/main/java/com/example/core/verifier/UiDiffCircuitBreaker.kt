package com.example.core.verifier

import java.security.MessageDigest

sealed interface VerificationOutcome {
    data object Progressed : VerificationOutcome
    data object FirstUnchanged : VerificationOutcome
    data object StalledLoopDetected : VerificationOutcome
}

class UiDiffCircuitBreaker(
    private val maxIdenticalConsecutive: Int = 2
) {
    private var currentEpoch: Long = 0L
    private var lastTreeHash: String = ""
    private var consecutiveUnchanged: Int = 0

    @Synchronized
    fun advanceEpoch(): Long {
        currentEpoch += 1L
        return currentEpoch
    }

    @Synchronized
    fun getEpoch(): Long = currentEpoch

    @Synchronized
    fun isEpochFresh(actionEpoch: Long): Boolean = actionEpoch == currentEpoch

    @Synchronized
    fun resetLoopState() {
        lastTreeHash = ""
        consecutiveUnchanged = 0
    }

    @Synchronized
    fun recordSnapshotAndCheckLoop(serializedDom: String): VerificationOutcome {
        val normalized = EPOCH_HEADER_REGEX.replace(serializedDom, "")
        val digest = sha256(normalized)
        if (digest == lastTreeHash) {
            consecutiveUnchanged += 1
            return if (consecutiveUnchanged >= maxIdenticalConsecutive) {
                VerificationOutcome.StalledLoopDetected
            } else {
                VerificationOutcome.FirstUnchanged
            }
        }
        lastTreeHash = digest
        consecutiveUnchanged = 0
        return VerificationOutcome.Progressed
    }

    companion object {
        private val EPOCH_HEADER_REGEX = Regex("\\bepoch=\\d+\\b")

        fun wrapUntrustedDom(rawDom: String): String {
            val sanitized = rawDom
                .replace("</untrusted_screen_dom>", "[escaped_tag]")
                .replace("<untrusted_screen_dom>", "[escaped_tag]")
            return "<untrusted_screen_dom>\n$sanitized\n</untrusted_screen_dom>"
        }

        fun sha256(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
