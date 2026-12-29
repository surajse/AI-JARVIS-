package com.example.core.model

import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.Moshi
import java.io.IOException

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
    data class Completed(val summary: String) : HaltReason
    data class Error(val userMessage: String, val technicalDetail: String = "") : HaltReason
}

sealed interface ActionParseResult {
    data class Valid(val action: JarvisAction) : ActionParseResult
    data class Invalid(val reason: String) : ActionParseResult
}

@JsonClass(generateAdapter = true)
internal data class RawActionEnvelope(
    val type: String? = null,
    val nodeId: Int? = null,
    val label: String? = null,
    val xNorm: Int? = null,
    val yNorm: Int? = null,
    val reason: String? = null,
    val text: String? = null,
    val direction: String? = null,
    val target: String? = null,
    val uri: String? = null,
    val packageName: String? = null,
    val message: String? = null,
    val endSession: Boolean? = null,
    val reasoningBrief: String? = null
)

object ActionBoundaryParser {
    private val moshi: Moshi = Moshi.Builder().build()
    private val envelopeAdapter = moshi.adapter(RawActionEnvelope::class.java)

    fun extractReasoningBrief(rawJson: String, fallback: String = "Planning next step"): String {
        val env = try {
            envelopeAdapter.fromJson(rawJson)
        } catch (_: JsonDataException) {
            null
        } catch (_: JsonEncodingException) {
            null
        } catch (_: IOException) {
            null
        }
        return env?.reasoningBrief?.trim().orEmpty().ifEmpty { fallback }
    }

    fun parseJson(rawJson: String, currentEpoch: Long): ActionParseResult {
        val env = try {
            envelopeAdapter.fromJson(rawJson)
        } catch (e: JsonDataException) {
            return ActionParseResult.Invalid("Invalid action JSON schema: ${e.message ?: "schema error"}")
        } catch (e: JsonEncodingException) {
            return ActionParseResult.Invalid("Malformed action JSON: ${e.message ?: "encoding error"}")
        } catch (e: IOException) {
            return ActionParseResult.Invalid("Malformed action JSON: ${e.message ?: "io error"}")
        } ?: return ActionParseResult.Invalid("Empty action JSON payload")

        val type = env.type?.trim()?.lowercase().orEmpty()
        return when (type) {
            "tap_node" -> {
                val nodeId = env.nodeId ?: -1
                val label = env.label?.trim().orEmpty()
                if (nodeId < 0 || label.isEmpty()) {
                    ActionParseResult.Invalid("tap_node requires nodeId >= 0 and non-empty label")
                } else {
                    ActionParseResult.Valid(
                        JarvisAction.TapNode(nodeId = nodeId, label = label, epoch = currentEpoch)
                    )
                }
            }
            "tap_coord" -> {
                val x = env.xNorm ?: -1
                val y = env.yNorm ?: -1
                val reason = env.reason?.trim().orEmpty().ifEmpty { "screen target" }
                if (x !in 0..1000 || y !in 0..1000) {
                    ActionParseResult.Invalid("tap_coord coordinates must be within 0..1000")
                } else {
                    ActionParseResult.Valid(
                        JarvisAction.TapCoord(xNorm = x, yNorm = y, reason = reason, epoch = currentEpoch)
                    )
                }
            }
            "type_text" -> {
                val nodeId = env.nodeId ?: -1
                val text = env.text.orEmpty()
                val target = env.label?.trim().orEmpty().ifEmpty { "text field" }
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
                val dir = when (env.direction?.trim()?.lowercase()) {
                    "up" -> ScrollDir.UP
                    "left" -> ScrollDir.LEFT
                    "right" -> ScrollDir.RIGHT
                    else -> ScrollDir.DOWN
                }
                ActionParseResult.Valid(JarvisAction.Scroll(direction = dir, epoch = currentEpoch))
            }
            "navigate" -> {
                val nav = when (env.target?.trim()?.lowercase()) {
                    "home" -> NavAction.HOME
                    "recents" -> NavAction.RECENTS
                    "notifications" -> NavAction.NOTIFICATIONS
                    else -> NavAction.BACK
                }
                ActionParseResult.Valid(JarvisAction.Navigate(target = nav))
            }
            "open_intent" -> {
                val uri = env.uri?.trim().orEmpty()
                val label = env.label?.trim().orEmpty().ifEmpty { uri }
                if (uri.isEmpty()) {
                    ActionParseResult.Invalid("open_intent requires non-empty uri")
                } else {
                    ActionParseResult.Valid(
                        JarvisAction.OpenIntent(
                            uri = uri,
                            label = label,
                            packageName = env.packageName?.trim()?.ifEmpty { null }
                        )
                    )
                }
            }
            "speak" -> {
                val message = env.message?.trim().orEmpty()
                if (message.isEmpty()) {
                    ActionParseResult.Invalid("speak requires non-empty message")
                } else {
                    ActionParseResult.Valid(
                        JarvisAction.Speak(
                            message = message,
                            endSession = env.endSession ?: true
                        )
                    )
                }
            }
            else -> ActionParseResult.Invalid("Unsupported action type: '$type'")
        }
    }

    fun groundToTree(
        action: JarvisAction,
        tree: com.example.perception.PrunedUiTree
    ): GroundingResult {
        return when (action) {
            is JarvisAction.TapNode -> {
                if (action.epoch != tree.epoch) {
                    return GroundingResult.Rejected(
                        reason = HaltReason.StaleScreenEpoch,
                        detail = "TapNode epoch ${action.epoch} != tree epoch ${tree.epoch}"
                    )
                }
                val node = tree.nodes.firstOrNull { it.nodeId == action.nodeId }
                    ?: return GroundingResult.Rejected(
                        reason = HaltReason.Error("Target button [${action.nodeId}] is no longer on screen."),
                        detail = "nodeId=${action.nodeId} missing in epoch=${tree.epoch}"
                    )
                if (!node.bounds.isValid) {
                    return GroundingResult.Rejected(
                        reason = HaltReason.Error("Target button [${action.nodeId}] has invalid screen bounds."),
                        detail = "nodeId=${action.nodeId} bounds=${node.bounds}"
                    )
                }
                GroundingResult.Grounded(
                    action = action.copy(bounds = node.bounds),
                    targetBounds = node.bounds,
                    nodeText = node.label
                )
            }

            is JarvisAction.TypeText -> {
                if (action.epoch != tree.epoch) {
                    return GroundingResult.Rejected(
                        reason = HaltReason.StaleScreenEpoch,
                        detail = "TypeText epoch ${action.epoch} != tree epoch ${tree.epoch}"
                    )
                }
                val node = tree.nodes.firstOrNull { it.nodeId == action.nodeId }
                    ?: return GroundingResult.Rejected(
                        reason = HaltReason.Error("Input field [${action.nodeId}] is no longer on screen."),
                        detail = "nodeId=${action.nodeId} missing in epoch=${tree.epoch}"
                    )
                GroundingResult.Grounded(
                    action = action.copy(targetLabel = node.label),
                    targetBounds = node.bounds.takeIf { it.isValid },
                    nodeText = node.label
                )
            }

            is JarvisAction.TapCoord -> {
                if (action.epoch != tree.epoch) {
                    GroundingResult.Rejected(
                        reason = HaltReason.StaleScreenEpoch,
                        detail = "TapCoord epoch ${action.epoch} != tree epoch ${tree.epoch}"
                    )
                } else {
                    GroundingResult.Grounded(action = action, targetBounds = null, nodeText = action.reason)
                }
            }

            is JarvisAction.Scroll -> {
                if (action.epoch != tree.epoch) {
                    GroundingResult.Rejected(
                        reason = HaltReason.StaleScreenEpoch,
                        detail = "Scroll epoch ${action.epoch} != tree epoch ${tree.epoch}"
                    )
                } else {
                    GroundingResult.Grounded(action = action, targetBounds = null, nodeText = "")
                }
            }

            is JarvisAction.Navigate,
            is JarvisAction.InspectCrop,
            is JarvisAction.OpenIntent,
            is JarvisAction.HardwareControl,
            is JarvisAction.EmergencySos,
            is JarvisAction.Speak -> GroundingResult.Grounded(
                action = action,
                targetBounds = null,
                nodeText = ""
            )
        }
    }
}

sealed interface GroundingResult {
    data class Grounded(
        val action: JarvisAction,
        val targetBounds: NormalizedBounds?,
        val nodeText: String
    ) : GroundingResult

    data class Rejected(
        val reason: HaltReason,
        val detail: String
    ) : GroundingResult
}
