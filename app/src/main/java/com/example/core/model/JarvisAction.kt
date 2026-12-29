package com.example.core.model

import org.json.JSONObject

enum class RiskTier {
    TIER_1_INSTANT,
    TIER_2_COUNTDOWN_3S,
    TIER_3_EXPLICIT_CONFIRM,
    BLOCKED_OS_SECURITY
}

enum class ScrollDir {
    UP,
    DOWN,
    LEFT,
    RIGHT
}

enum class NavAction {
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS
}

enum class HardwareCmd {
    TORCH_ON,
    TORCH_OFF,
    VOLUME_UP,
    VOLUME_DOWN,
    VOLUME_MUTE,
    BATTERY_STATUS,
    SPEAKER_ANSWER
}

data class NormalizedBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isValid: Boolean get() = right > left && bottom > top
}

sealed interface JarvisAction {
    val summary: String

    data class TapNode(
        val nodeId: Int,
        val label: String,
        val epoch: Long,
        val bounds: NormalizedBounds? = null
    ) : JarvisAction {
        override val summary: String get() = "Tap \"$label\""
    }

    data class TapCoord(
        val xNorm: Int,
        val yNorm: Int,
        val reason: String,
        val epoch: Long
    ) : JarvisAction {
        override val summary: String get() = "Tap $reason"
    }

    data class TypeText(
        val nodeId: Int,
        val targetLabel: String,
        val text: String,
        val epoch: Long
    ) : JarvisAction {
        override val summary: String get() = "Type into \"$targetLabel\""
    }

    data class Scroll(
        val direction: ScrollDir,
        val epoch: Long
    ) : JarvisAction {
        override val summary: String get() = "Scroll ${direction.name.lowercase()}"
    }

    data class Navigate(
        val target: NavAction
    ) : JarvisAction {
        override val summary: String get() = "Navigate ${target.name.lowercase()}"
    }

    data class InspectCrop(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) : JarvisAction {
        override val summary: String get() = "Inspect region"
    }

    data class OpenIntent(
        val uri: String,
        val label: String,
        val packageName: String? = null
    ) : JarvisAction {
        override val summary: String get() = "Open $label"
    }

    data class HardwareControl(
        val command: HardwareCmd
    ) : JarvisAction {
        override val summary: String
            get() = when (command) {
                HardwareCmd.TORCH_ON -> "Turn flashlight on"
                HardwareCmd.TORCH_OFF -> "Turn flashlight off"
                HardwareCmd.VOLUME_UP -> "Increase volume"
                HardwareCmd.VOLUME_DOWN -> "Decrease volume"
                HardwareCmd.VOLUME_MUTE -> "Mute volume"
                HardwareCmd.BATTERY_STATUS -> "Check battery"
                HardwareCmd.SPEAKER_ANSWER -> "Answer on speaker"
            }
    }

    data class EmergencySos(
        val caregiverLabel: String,
        val phoneNumber: String? = null
    ) : JarvisAction {
        override val summary: String get() = "Emergency SOS to $caregiverLabel"
    }

    data class Speak(
        val message: String,
        val endSession: Boolean = false
    ) : JarvisAction {
        override val summary: String get() = message
    }
}

sealed interface HaltReason {
    data object UserKillSwitch : HaltReason
    data object ActivePhoneCall : HaltReason
    data object FlagSecureBlocked : HaltReason
    data class BlockedPackage(val packageName: String) : HaltReason
    data object CircuitBreakerLoop : HaltReason
    data object StaleScreenEpoch : HaltReason
    data class NetworkOffline(val lastStep: Int) : HaltReason
    data class DailyTokenCapReached(val limit: Int) : HaltReason
    data object AutoSleepTimeout : HaltReason
    data class Error(val userMessage: String, val technicalDetail: String = "") : HaltReason
}

sealed interface ActionParseResult {
    data class Valid(val action: JarvisAction) : ActionParseResult
    data class Invalid(val reason: String) : ActionParseResult
}

object ActionBoundaryParser {
    fun parseJson(rawJson: String, currentEpoch: Long): ActionParseResult {
        return try {
            val obj = JSONObject(rawJson)
            val type = obj.optString("type").trim().lowercase()
            when (type) {
                "tap_node" -> {
                    val nodeId = obj.optInt("nodeId", -1)
                    val label = obj.optString("label").trim()
                    if (nodeId < 0 || label.isEmpty()) {
                        ActionParseResult.Invalid("tap_node requires nodeId >= 0 and non-empty label")
                    } else {
                        ActionParseResult.Valid(
                            JarvisAction.TapNode(nodeId = nodeId, label = label, epoch = currentEpoch)
                        )
                    }
                }
                "tap_coord" -> {
                    val x = obj.optInt("xNorm", -1)
                    val y = obj.optInt("yNorm", -1)
                    val reason = obj.optString("reason").trim().ifEmpty { "screen target" }
                    if (x !in 0..1000 || y !in 0..1000) {
                        ActionParseResult.Invalid("tap_coord coordinates must be within 0..1000")
                    } else {
                        ActionParseResult.Valid(
                            JarvisAction.TapCoord(xNorm = x, yNorm = y, reason = reason, epoch = currentEpoch)
                        )
                    }
                }
                "type_text" -> {
                    val nodeId = obj.optInt("nodeId", -1)
                    val text = obj.optString("text")
                    val target = obj.optString("label").trim().ifEmpty { "text field" }
                    if (nodeId < 0 || text.isBlank()) {
                        ActionParseResult.Invalid("type_text requires nodeId >= 0 and non-blank text")
                    } else {
                        ActionParseResult.Valid(
                            JarvisAction.TypeText(
                                nodeId = nodeId,
                                targetLabel = target,
                                text = text,
                                epoch = currentEpoch
                            )
                        )
                    }
                }
                "scroll" -> {
                    val dir = when (obj.optString("direction").trim().lowercase()) {
                        "up" -> ScrollDir.UP
                        "left" -> ScrollDir.LEFT
                        "right" -> ScrollDir.RIGHT
                        else -> ScrollDir.DOWN
                    }
                    ActionParseResult.Valid(JarvisAction.Scroll(direction = dir, epoch = currentEpoch))
                }
                "navigate" -> {
                    val nav = when (obj.optString("target").trim().lowercase()) {
                        "home" -> NavAction.HOME
                        "recents" -> NavAction.RECENTS
                        "notifications" -> NavAction.NOTIFICATIONS
                        else -> NavAction.BACK
                    }
                    ActionParseResult.Valid(JarvisAction.Navigate(target = nav))
                }
                "open_intent" -> {
                    val uri = obj.optString("uri").trim()
                    val label = obj.optString("label").trim().ifEmpty { uri }
                    if (uri.isEmpty()) {
                        ActionParseResult.Invalid("open_intent requires non-empty uri")
                    } else {
                        ActionParseResult.Valid(
                            JarvisAction.OpenIntent(
                                uri = uri,
                                label = label,
                                packageName = obj.optString("packageName").trim().ifEmpty { null }
                            )
                        )
                    }
                }
                "speak" -> {
                    val message = obj.optString("message").trim()
                    if (message.isEmpty()) {
                        ActionParseResult.Invalid("speak requires non-empty message")
                    } else {
                        ActionParseResult.Valid(
                            JarvisAction.Speak(
                                message = message,
                                endSession = obj.optBoolean("endSession", true)
                            )
                        )
                    }
                }
                else -> ActionParseResult.Invalid("Unsupported action type: '$type'")
            }
        } catch (e: Exception) {
            ActionParseResult.Invalid("Malformed action JSON: ${e.message ?: "parse error"}")
        }
    }
}
