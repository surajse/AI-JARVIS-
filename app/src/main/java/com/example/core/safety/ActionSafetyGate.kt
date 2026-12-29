package com.example.core.safety

import com.example.core.model.JarvisAction
import com.example.core.model.RiskTier

data class SafetyVerdict(
    val tier: RiskTier,
    val spokenPrompt: String,
    val reason: String
)

object ActionSafetyGate {

    val DEFAULT_BLOCKED_PACKAGES: Set<String> = setOf(
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",
        "com.sbi.lotusintouch",
        "com.icicibank.mobile",
        "com.snapwork.hdfc",
        "com.axis.mobile",
        "com.dreamplug.androidapp"
    )

    private val OS_SECURITY_PACKAGES: Set<String> = setOf(
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller"
    )

    private val TIER_3_KEYWORDS: List<String> = listOf(
        "delete all",
        "erase all",
        "factory reset",
        "uninstall",
        "format",
        "permanently delete",
        "bulk delete",
        "clear all data",
        "remove account",
        "disable accessibility",
        "allow restricted",
        "sab delete",
        "sab mitao"
    )

    private val TIER_2_KEYWORDS: List<String> = listOf(
        "send",
        "pay",
        "pay now",
        "slide to pay",
        "transfer",
        "upi",
        "checkout",
        "place order",
        "buy now",
        "confirm order",
        "confirm ride",
        "book ride",
        "post",
        "publish",
        "tweet",
        "submit payment",
        "delete",
        "remove",
        "bhejo",
        "bhugtan",
        "paise bhejo",
        "order karo"
    )

    private val SAFE_PREFIX_EXEMPTIONS: List<String> = listOf(
        "cancel",
        "dismiss",
        "stop",
        "back",
        "draft",
        "preview",
        "read",
        "search"
    )

    fun classify(
        action: JarvisAction,
        currentPackage: String,
        nodeText: String = "",
        isFlagSecure: Boolean = false,
        safeModeEnabled: Boolean = false,
        blockedPackages: Set<String> = DEFAULT_BLOCKED_PACKAGES
    ): SafetyVerdict {
        if (action is JarvisAction.EmergencySos) {
            return SafetyVerdict(
                tier = RiskTier.TIER_2_COUNTDOWN_3S,
                spokenPrompt = "Emergency SOS to ${action.caregiverLabel}. Say Stop to cancel.",
                reason = "Emergency call and GPS alert"
            )
        }

        if (isFlagSecure && action !is JarvisAction.Navigate && action !is JarvisAction.Speak) {
            return SafetyVerdict(
                tier = RiskTier.BLOCKED_OS_SECURITY,
                spokenPrompt = "This screen is protected by FLAG_SECURE. I have paused here.",
                reason = "FLAG_SECURE protected window"
            )
        }

        if (currentPackage.isNotBlank() && currentPackage in blockedPackages &&
            action !is JarvisAction.Navigate && action !is JarvisAction.Speak
        ) {
            return SafetyVerdict(
                tier = RiskTier.BLOCKED_OS_SECURITY,
                spokenPrompt = "This app is in your protected exclusion list. Pausing safely.",
                reason = "Blocked package: $currentPackage"
            )
        }

        if (currentPackage in OS_SECURITY_PACKAGES &&
            action !is JarvisAction.Navigate && action !is JarvisAction.Speak
        ) {
            return SafetyVerdict(
                tier = RiskTier.TIER_3_EXPLICIT_CONFIRM,
                spokenPrompt = "Android security or permission dialog detected. Say Confirm or Cancel.",
                reason = "System security package: $currentPackage"
            )
        }

        val combinedText = when (action) {
            is JarvisAction.TapNode -> "${action.label} $nodeText"
            is JarvisAction.TapCoord -> "${action.reason} $nodeText"
            is JarvisAction.TypeText -> "${action.targetLabel} $nodeText"
            is JarvisAction.OpenIntent -> {
                if (action.uri.startsWith("tel:")) "call ${action.label}" else action.label
            }
            else -> nodeText
        }.lowercase().trim()

        if (action is JarvisAction.OpenIntent && action.uri.startsWith("tel:")) {
            return SafetyVerdict(
                tier = RiskTier.TIER_2_COUNTDOWN_3S,
                spokenPrompt = "Calling ${action.label}. Say Stop to cancel.",
                reason = "Outgoing phone call"
            )
        }

        val isExemptReadOrCancel = action is JarvisAction.Scroll ||
            action is JarvisAction.Navigate ||
            action is JarvisAction.Speak ||
            action is JarvisAction.HardwareControl ||
            action is JarvisAction.InspectCrop

        if (isExemptReadOrCancel) {
            return SafetyVerdict(
                tier = RiskTier.TIER_1_INSTANT,
                spokenPrompt = "",
                reason = "Reversible navigation or local read"
            )
        }

        if (action is JarvisAction.TypeText) {
            return SafetyVerdict(
                tier = RiskTier.TIER_1_INSTANT,
                spokenPrompt = "",
                reason = "Drafting text is reversible before Send"
            )
        }

        if (SAFE_PREFIX_EXEMPTIONS.any { combinedText.startsWith("$it ") || combinedText == it }) {
            return SafetyVerdict(
                tier = RiskTier.TIER_1_INSTANT,
                spokenPrompt = "",
                reason = "Safe reversible control"
            )
        }

        val hitsTier3 = TIER_3_KEYWORDS.any { keyword -> keyword in combinedText }
        if (hitsTier3) {
            return SafetyVerdict(
                tier = RiskTier.TIER_3_EXPLICIT_CONFIRM,
                spokenPrompt = "Explicit confirmation required to ${action.summary}. Say Confirm to proceed or Cancel.",
                reason = "Destructive or system-level action"
            )
        }

        val hitsTier2 = TIER_2_KEYWORDS.any { keyword ->
            Regex("\\b${Regex.escape(keyword)}\\b").containsMatchIn(combinedText)
        }
        if (hitsTier2) {
            if (safeModeEnabled && (combinedText.contains("pay") || combinedText.contains("upi") || combinedText.contains("transfer"))) {
                return SafetyVerdict(
                    tier = RiskTier.BLOCKED_OS_SECURITY,
                    spokenPrompt = "Safe Mode blocked this payment action.",
                    reason = "Safe Mode financial guard"
                )
            }
            return SafetyVerdict(
                tier = RiskTier.TIER_2_COUNTDOWN_3S,
                spokenPrompt = "${action.summary}. Say Stop to cancel.",
                reason = "Irreversible action requires 3s countdown"
            )
        }

        return SafetyVerdict(
            tier = RiskTier.TIER_1_INSTANT,
            spokenPrompt = "",
            reason = "Reversible action"
        )
    }

    fun isHighRiskLabel(label: String): Boolean {
        val lower = label.lowercase()
        return TIER_3_KEYWORDS.any { it in lower } ||
            TIER_2_KEYWORDS.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(lower) }
    }
}
