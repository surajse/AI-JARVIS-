package com.example.perception

import com.example.core.model.NormalizedBounds

enum class WindowProtectionSignal {
    NORMAL,
    PROTECTED_PASSWORD_FIELD,
    EMPTY_OR_SECURE_WINDOW
}

data class UiNodeSnapshot(
    val className: String,
    val viewId: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isScrollable: Boolean = false,
    val isVisible: Boolean = true,
    val isEnabled: Boolean = true,
    val isPassword: Boolean = false,
    val isFocused: Boolean = false,
    val bounds: NormalizedBounds = NormalizedBounds(0, 0, 100, 100),
    val children: List<UiNodeSnapshot> = emptyList()
)

data class IndexedUiNode(
    val nodeId: Int,
    val role: String,
    val label: String,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val viewId: String?,
    val bounds: NormalizedBounds
)

data class PrunedUiTree(
    val packageName: String,
    val epoch: Long,
    val nodes: List<IndexedUiNode>,
    val serializedText: String,
    val estimatedTokens: Int,
    val needsVisionFallback: Boolean,
    val protectionSignal: WindowProtectionSignal = WindowProtectionSignal.NORMAL
)

/**
 * Compresses raw AccessibilityNodeInfo snapshots into compact [node_id] lines capped at <= 800 tokens.
 * Filters invisible, zero-size, ad-container, and non-interactive wrapper nodes.
 */
object AccessibilityTreePruner {
    const val MAX_TOKENS = 800
    private const val APPROX_CHARS_PER_TOKEN = 4
    private const val MAX_CHARS = MAX_TOKENS * APPROX_CHARS_PER_TOKEN
    private const val MAX_LABEL_CHARS = 72
    private const val MIN_NODES_BEFORE_VISION_FALLBACK = 5

    private val AD_VIEW_TOKENS = listOf("ad_banner", "ad_container", "sponsored_ad", "adview")

    fun prune(
        packageName: String,
        root: UiNodeSnapshot?,
        epoch: Long
    ): PrunedUiTree {
        if (root == null) {
            val emptyText = "pkg=$packageName epoch=$epoch nodes=0"
            return PrunedUiTree(
                packageName = packageName,
                epoch = epoch,
                nodes = emptyList(),
                serializedText = emptyText,
                estimatedTokens = estimateTokens(emptyText),
                needsVisionFallback = true,
                protectionSignal = WindowProtectionSignal.EMPTY_OR_SECURE_WINDOW
            )
        }

        val collected = mutableListOf<IndexedUiNode>()
        var nextId = 1

        fun visit(node: UiNodeSnapshot) {
            if (!node.isVisible || !node.bounds.isValid) return
            val idLower = node.viewId.orEmpty().lowercase()
            if (AD_VIEW_TOKENS.any { it in idLower }) return

            val rawLabel = when {
                !node.text.isNullOrBlank() -> node.text.trim()
                !node.contentDescription.isNullOrBlank() -> node.contentDescription.trim()
                else -> ""
            }
            val cleanLabel = rawLabel.replace("\n", " ").replace("\r", " ").take(MAX_LABEL_CHARS)
            val isInteractive = node.isClickable || node.isEditable || node.isScrollable

            if (isInteractive || cleanLabel.isNotEmpty()) {
                val role = shortenRole(node.className, node.isEditable, node.isClickable)
                val labelToUse = cleanLabel.ifEmpty {
                    node.viewId?.substringAfterLast(":id/")?.replace('_', ' ').orEmpty().ifEmpty { "unlabeled" }
                }
                collected.add(
                    IndexedUiNode(
                        nodeId = nextId++,
                        role = role,
                        label = labelToUse,
                        isClickable = node.isClickable,
                        isEditable = node.isEditable,
                        isScrollable = node.isScrollable,
                        viewId = node.viewId,
                        bounds = node.bounds
                    )
                )
            }

            for (child in node.children) {
                visit(child)
            }
        }

        visit(root)

        val prioritized = collected.sortedByDescending { node ->
            when {
                node.isEditable -> 4
                node.isClickable && node.label != "unlabeled" -> 3
                node.isClickable -> 2
                node.isScrollable -> 1
                else -> 0
            }
        }

        val header = "pkg=$packageName epoch=$epoch\n"
        val builder = StringBuilder(header)
        val keptNodes = mutableListOf<IndexedUiNode>()

        for (node in prioritized) {
            val flags = buildString {
                if (node.isClickable) append('c')
                if (node.isEditable) append('e')
                if (node.isScrollable) append('s')
            }
            val line = "[${node.nodeId}] ${node.role}${if (flags.isNotEmpty()) "($flags)" else ""}: ${node.label}\n"
            if (builder.length + line.length > MAX_CHARS) {
                break
            }
            builder.append(line)
            keptNodes.add(node)
        }

        val serialized = builder.toString().trimEnd()
        val interactiveCount = keptNodes.count { it.isClickable || it.isEditable || it.isScrollable }

        val protection = detectWindowProtection(root = root, interactiveCount = interactiveCount, usableNodeCount = keptNodes.size)

        return PrunedUiTree(
            packageName = packageName,
            epoch = epoch,
            nodes = keptNodes.sortedBy { it.nodeId },
            serializedText = serialized,
            estimatedTokens = estimateTokens(serialized),
            needsVisionFallback = interactiveCount < MIN_NODES_BEFORE_VISION_FALLBACK && keptNodes.size < MIN_NODES_BEFORE_VISION_FALLBACK,
            protectionSignal = protection
        )
    }

    fun detectWindowProtection(
        root: UiNodeSnapshot?,
        interactiveCount: Int,
        usableNodeCount: Int
    ): WindowProtectionSignal {
        if (root == null || usableNodeCount == 0) {
            return WindowProtectionSignal.EMPTY_OR_SECURE_WINDOW
        }
        var hasVisiblePasswordField = false
        var hasFocusedPasswordField = false

        fun scan(node: UiNodeSnapshot) {
            if (!node.isVisible) return
            if (node.isPassword) {
                hasVisiblePasswordField = true
                if (node.isFocused) {
                    hasFocusedPasswordField = true
                }
            }
            for (child in node.children) {
                scan(child)
            }
        }

        scan(root)
        return when {
            hasFocusedPasswordField -> WindowProtectionSignal.PROTECTED_PASSWORD_FIELD
            hasVisiblePasswordField && interactiveCount <= 3 -> WindowProtectionSignal.PROTECTED_PASSWORD_FIELD
            else -> WindowProtectionSignal.NORMAL
        }
    }

    fun estimateTokens(text: String): Int = (text.length + APPROX_CHARS_PER_TOKEN - 1) / APPROX_CHARS_PER_TOKEN

    private fun shortenRole(className: String, isEditable: Boolean, isClickable: Boolean): String {
        val simple = className.substringAfterLast('.')
        return when {
            isEditable || simple.contains("EditText") -> "input"
            simple.contains("Button") -> "btn"
            simple.contains("Image") && isClickable -> "icon_btn"
            simple.contains("CheckBox") || simple.contains("Switch") -> "toggle"
            simple.contains("TextView") -> "txt"
            else -> if (isClickable) "item" else "view"
        }
    }
}
