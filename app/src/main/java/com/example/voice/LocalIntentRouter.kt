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

    private val APP_URI_REGISTRY = listOf(
        Triple(listOf("youtube", "gaana", "video"), "https://www.youtube.com", "YouTube"),
        Triple(listOf("whatsapp", "chat"), "https://wa.me/", "WhatsApp"),
        Triple(listOf("chrome", "browser", "google"), "https://www.google.com", "Chrome"),
        Triple(listOf("maps", "navigation", "rasta"), "geo:0,0?q=", "Maps"),
        Triple(listOf("settings", "wifi"), "android.settings.SETTINGS", "Settings"),
        Triple(listOf("camera", "selfie", "photo"), "android.media.action.IMAGE_CAPTURE", "Camera"),
        Triple(listOf("alarm", "clock", "timer"), "android.intent.action.SHOW_ALARMS", "Clock")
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
        val norm = normalize(rawText)
        return norm in KILL_WORDS || norm.startsWith("stop ") || norm.startsWith("ruko ")
    }

    fun route(
        rawText: String,
        currentEpoch: Long,
        customAliases: List<ContactAliasRecord> = emptyList(),
        customMacros: List<MacroRecord> = emptyList(),
        depth: Int = 0
    ): LocalRouteResult {
        val text = normalize(rawText)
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
        if ("emergency" in text || "sos" in text || "help me" in text || "bachao" in text) {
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
            ("torch" in text || "flashlight" in text || "light" in text) &&
                ("off" in text || "band" in text) ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.TORCH_OFF),
                    "Flashlight off."
                )
            ("torch" in text || "flashlight" in text || "light" in text) &&
                ("on" in text || "jala" in text || "turn" in text || text == "torch") ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.TORCH_ON),
                    "Flashlight on."
                )
            "volume up" in text || "louder" in text || "awaaz badha" in text ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.VOLUME_UP),
                    "Volume up."
                )
            "volume down" in text || "quieter" in text || "awaaz kam" in text ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.VOLUME_DOWN),
                    "Volume down."
                )
            "mute" in text || "silent" in text ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.VOLUME_MUTE),
                    "Muted."
                )
            "battery" in text || "charge" in text ->
                return LocalRouteResult.Matched(
                    JarvisAction.HardwareControl(HardwareCmd.BATTERY_STATUS),
                    "Checking battery."
                )
            "answer" in text && ("call" in text || "speaker" in text || text == "answer") ->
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
            "notification" in text ->
                return LocalRouteResult.Matched(
                    JarvisAction.Navigate(NavAction.NOTIFICATIONS),
                    "Opening notifications."
                )
            "scroll up" in text || "upar" in text ->
                return LocalRouteResult.Matched(
                    JarvisAction.Scroll(ScrollDir.UP, currentEpoch),
                    "Scrolling up."
                )
            "scroll" in text || "next" in text || "neeche" in text ->
                return LocalRouteResult.Matched(
                    JarvisAction.Scroll(ScrollDir.DOWN, currentEpoch),
                    "Scrolling down."
                )
        }

        // Fuzzy contact calling (e.g., "Call Papa", "Mummy ko call karo")
        if ("call" in text || "dial" in text || "phone" in text) {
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
        if ("open" in text || "kholo" in text || "launch" in text || "play" in text) {
            if ("youtube" in text && ("play" in text || "search" in text)) {
                val query = text
                    .replace("open", "")
                    .replace("youtube", "")
                    .replace("and", "")
                    .replace("play", "")
                    .replace("search", "")
                    .replace("on", "")
                    .trim()
                if (query.isNotEmpty()) {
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
            for ((keywords, uri, label) in APP_URI_REGISTRY) {
                if (keywords.any { it in text }) {
                    return LocalRouteResult.Matched(
                        JarvisAction.OpenIntent(uri = uri, label = label),
                        "Opening $label."
                    )
                }
            }
        }

        return LocalRouteResult.NeedsCloudBrain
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
