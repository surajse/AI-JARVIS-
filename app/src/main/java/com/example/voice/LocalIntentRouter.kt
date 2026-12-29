package com.example.voice

import com.example.core.model.HardwareCmd
import com.example.core.model.JarvisAction
import com.example.core.model.NavAction
import com.example.core.model.ScrollDir

data class ContactAliasRecord(
    val alias: String,
    val displayName: String,
    val phoneNumber: String
)

data class MacroRecord(
    val triggerPhrase: String,
    val targetCommand: String
)

sealed interface LocalRouteResult {
    data object KillSwitch : LocalRouteResult
    data object ConfirmPending : LocalRouteResult
    data class Matched(val action: JarvisAction, val spokenConfirmation: String) : LocalRouteResult
    data object NeedsCloudBrain : LocalRouteResult
}

/**
 * Layer 1 deterministic offline router.
 * Executes high-frequency commands at 0 kbps and zero token cost in <250ms.
 */
object LocalIntentRouter {

    private val KILL_WORDS = setOf(
        "stop",
        "cancel",
        "ruko",
        "ruk jao",
        "band karo",
        "halt",
        "abort",
        "bas"
    )

    private val CONFIRM_WORDS = setOf(
        "confirm",
        "confirm delete",
        "yes proceed",
        "haan karo",
        "proceed"
    )

    private data class AppLaunchSpec(
        val keywords: List<String>,
        val uri: String,
        val defaultLabel: String,
        val packageName: String? = null,
        val labelByKeyword: Map<String, String> = emptyMap()
    )

    private val WAKE_PREFIX_REGEX = Regex("^(?:(?:hey|he|hi|ok|okay)\\s+jarvis|jarvis)\\b\\s*")
    private val YOUTUBE_NOISE_WORDS = Regex("\\b(?:open|youtube|and|play|search|on|in|for|the|me|please|plz)\\b")

    private val COMPOUND_ACTION_WORDS = setOf(
        "send", "message", "msg", "text", "type", "write", "reply", "share",
        "pay", "book", "order", "delete", "uninstall", "post", "search",
        "aur", "bhej", "bhejo", "likh", "likho", "chala", "chalao", "kar", "karo", "gana", "gaana"
    )

    private val APP_URI_REGISTRY = listOf(
        AppLaunchSpec(listOf("youtube", "video"), "https://www.youtube.com", "YouTube", "com.google.android.youtube"),
        AppLaunchSpec(listOf("whatsapp", "chat"), "app://com.whatsapp", "WhatsApp", "com.whatsapp"),
        AppLaunchSpec(
            keywords = listOf("chrome", "browser", "google"),
            uri = "https://www.google.com",
            defaultLabel = "Browser",
            labelByKeyword = mapOf("chrome" to "Chrome", "browser" to "Browser", "google" to "Google")
        ),
        AppLaunchSpec(listOf("maps", "navigation", "rasta"), "geo:0,0?q=", "Maps"),
        AppLaunchSpec(listOf("settings", "wifi"), "android.settings.SETTINGS", "Settings"),
        AppLaunchSpec(listOf("camera", "selfie", "photo"), "android.media.action.IMAGE_CAPTURE", "Camera"),
        AppLaunchSpec(listOf("alarm", "clock", "timer"), "android.intent.action.SHOW_ALARMS", "Clock")
    )

    private val DEFAULT_CONTACTS = listOf(
        ContactAliasRecord("mummy", "Mom", "+910000000001"),
        ContactAliasRecord("mom", "Mom", "+910000000001"),
        ContactAliasRecord("maa", "Mom", "+910000000001"),
        ContactAliasRecord("papa", "Dad", "+910000000002"),
        ContactAliasRecord("dad", "Dad", "+910000000002"),
        ContactAliasRecord("bhai", "Brother", "+910000000003"),
        ContactAliasRecord("doctor", "Dr. Mehta", "+910000000004")
    )

    fun isKillSwitch(rawText: String): Boolean {
        val norm = stripWakePrefix(normalize(rawText))
        return norm in KILL_WORDS || norm.startsWith("stop ") || norm.startsWith("ruko ")
    }

    fun route(
        rawText: String,
        currentEpoch: Long,
        customAliases: List<ContactAliasRecord> = emptyList(),
        customMacros: List<MacroRecord> = emptyList(),
        depth: Int = 0
    ): LocalRouteResult {
        val text = stripWakePrefix(normalize(rawText))
        if (text.isEmpty()) return LocalRouteResult.NeedsCloudBrain

        if (isKillSwitch(text)) {
            return LocalRouteResult.KillSwitch
        }

        if (text in CONFIRM_WORDS) {
            return LocalRouteResult.ConfirmPending
        }

        // Custom 1-word macros take priority (bounded recursion avoids macro loops)
        if (depth == 0) {
            val macro = customMacros.firstOrNull { normalize(it.triggerPhrase) == text }
            if (macro != null) {
                return route(
                    rawText = macro.targetCommand,
                    currentEpoch = currentEpoch,
                    customAliases = customAliases,
                    customMacros = customMacros,
                    depth = 1
                )
            }
        }

        // Emergency SOS beacon (offline-first)
        if (hasAnyPhrase(text, listOf("emergency", "sos", "help me", "bachao"))) {
            val caregiver = (customAliases + DEFAULT_CONTACTS).firstOrNull()
                ?: ContactAliasRecord("caregiver", "Primary Caregiver", "+910000000001")
            return LocalRouteResult.Matched(
                action = JarvisAction.EmergencySos(
                    caregiverLabel = caregiver.displayName,
                    phoneNumber = caregiver.phoneNumber
                ),
                spokenConfirmation = "Emergency SOS triggered."
            )
        }

        // Hardware toggles & device checks
        when {
            hasAnyWord(text, listOf("torch", "flashlight", "light")) &&
                hasAnyWord(text, listOf("off", "band")) ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.TORCH_OFF),
                    "Flashlight off."
                )
            hasAnyWord(text, listOf("torch", "flashlight", "light")) &&
                (hasAnyWord(text, listOf("on", "jala", "turn")) || text == "torch") ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.TORCH_ON),
                    "Flashlight on."
                )
            hasAnyPhrase(text, listOf("volume up", "louder", "awaaz badha")) ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.VOLUME_UP),
                    "Volume up."
                )
            hasAnyPhrase(text, listOf("volume down", "quieter", "awaaz kam")) ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.VOLUME_DOWN),
                    "Volume down."
                )
            hasAnyWord(text, listOf("mute", "silent")) ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.VOLUME_MUTE),
                    "Muted."
                )
            hasAnyWord(text, listOf("battery", "charge")) ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.BATTERY_STATUS),
                    "Checking battery."
                )
            hasWord(text, "answer") && (hasAnyWord(text, listOf("call", "speaker")) || text == "answer") ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.SPEAKER_ANSWER),
                    "Answering on speaker."
                )
        }

        // Navigation & scroll
        when {
            text == "back" || text == "go back" || text == "peeche" ->
                return LocalRouteResult.Matched(
                    JarvisAction.Navigate(NavAction.BACK),
                    "Going back."
                )
            text == "home" || text == "go home" ->
                return LocalRouteResult.Matched(
                    JarvisAction.Navigate(NavAction.HOME),
                    "Home."
                )
            hasAnyWord(text, listOf("notification", "notifications")) ->
                return LocalRouteResult.Matched(
                    JarvisAction.Navigate(NavAction.NOTIFICATIONS),
                    "Opening notifications."
                )
            hasAnyPhrase(text, listOf("scroll up", "upar")) ->
                return LocalRouteResult.Matched(
                    JarvisAction.Scroll(ScrollDir.UP, currentEpoch),
                    "Scrolling up."
                )
            hasWord(text, "scroll") || hasWord(text, "neeche") || text == "next" || text == "next one" ->
                return LocalRouteResult.Matched(
                    JarvisAction.Scroll(ScrollDir.DOWN, currentEpoch),
                    "Scrolling down."
                )
        }

        // Fuzzy contact calling (e.g., "Call Papa", "Mummy ko call karo")
        if (hasAnyWord(text, listOf("call", "dial", "phone")) && !hasAnyWord(text, listOf("message", "text", "whatsapp"))) {
            val allContacts = customAliases + DEFAULT_CONTACTS
            val matched = findBestContact(text, allContacts)
            if (matched != null) {
                return LocalRouteResult.Matched(
                    action = JarvisAction.OpenIntent(
                        uri = "tel:${matched.phoneNumber}",
                        label = matched.displayName
                    ),
                    spokenConfirmation = "Calling ${matched.displayName}."
                )
            }
        }

        // Direct app / deep link launches
        if (hasAnyWord(text, listOf("open", "kholo", "launch", "play"))) {
            if (hasWord(text, "youtube") &&
                hasAnyWord(text, listOf("play", "search")) &&
                !hasAnyWord(text, listOf("aur", "chala", "chalao", "kar", "karo", "gana", "gaana"))
            ) {
                val query = text
                    .replace(YOUTUBE_NOISE_WORDS, " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (query.isNotEmpty() && !hasWord(query, "next")) {
                    val encoded = query.replace(" ", "+")
                    return LocalRouteResult.Matched(
                        JarvisAction.OpenIntent(
                            uri = "https://www.youtube.com/results?search_query=$encoded",
                            label = "YouTube: $query"
                        ),
                        "Opening YouTube."
                    )
                }
            }
            if (isCompoundCommand(text)) {
                return LocalRouteResult.NeedsCloudBrain
            }
            for (spec in APP_URI_REGISTRY) {
                val matchedKeyword = spec.keywords.firstOrNull { hasWord(text, it) }
                if (matchedKeyword != null) {
                    val label = spec.labelByKeyword[matchedKeyword] ?: spec.defaultLabel
                    return LocalRouteResult.Matched(
                        JarvisAction.OpenIntent(uri = spec.uri, label = label, packageName = spec.packageName),
                        "Opening $label."
                    )
                }
            }
        }

        return LocalRouteResult.NeedsCloudBrain
    }

    private fun stripWakePrefix(text: String): String {
        var cleaned = text
        while (true) {
            val next = WAKE_PREFIX_REGEX.replaceFirst(cleaned, "").trim()
            if (next == cleaned) return cleaned
            cleaned = next
        }
    }

    private fun isCompoundCommand(text: String): Boolean {
        val tokens = text.split(" ")
        return tokens.any { it in COMPOUND_ACTION_WORDS } ||
            hasAnyPhrase(text, listOf("and play", "and open", "next song", "to my"))
    }

    private fun hasWord(text: String, word: String): Boolean =
        Regex("\\b${Regex.escape(word)}\\b").containsMatchIn(text)

    private fun hasAnyWord(text: String, words: Collection<String>): Boolean =
        words.any { hasWord(text, it) }

    private fun hasAnyPhrase(text: String, phrases: Collection<String>): Boolean =
        phrases.any { phrase ->
            val pattern = phrase.trim().split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }
            Regex("\\b$pattern\\b").containsMatchIn(text)
        }

    private fun findBestContact(text: String, contacts: List<ContactAliasRecord>): ContactAliasRecord? {
        val exact = contacts.firstOrNull {
            val alias = normalize(it.alias)
            val name = normalize(it.displayName)
            alias in text || name in text
        }
        if (exact != null) return exact

        val tokens = text.split(" ").filter { it.length >= 3 && it !in setOf("call", "dial", "phone", "karo", "speaker") }
        for (token in tokens) {
            val fuzzy = contacts.minByOrNull { contact ->
                minOf(
                    levenshtein(token, normalize(contact.alias)),
                    levenshtein(token, normalize(contact.displayName))
                )
            }
            if (fuzzy != null) {
                val dist = minOf(
                    levenshtein(token, normalize(fuzzy.alias)),
                    levenshtein(token, normalize(fuzzy.displayName))
                )
                if (dist <= 2) return fuzzy
            }
        }
        return null
    }

    private fun normalize(input: String): String =
        input.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    internal fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = i - 1
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }
}
