package com.example.perception

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.core.model.NormalizedBounds
import com.example.core.model.ScrollDir
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "JarvisA11yService"

class JarvisAccessibilityService : AccessibilityService() {

    private val epochCounter = AtomicLong(0L)
    private var lastPackageName: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        Log.i(TAG, "JarvisAccessibilityService connected.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty()) {
            lastPackageName = pkg
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                _screenEpoch.value = epochCounter.incrementAndGet()
            }
            else -> Unit
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "JarvisAccessibilityService interrupted.")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
    }

    fun capturePrunedTree(): PrunedUiTree {
        val root = rootInActiveWindow
        val snapshot = root?.let { toSnapshot(it, depth = 0) }
        val pkg = root?.packageName?.toString().orEmpty().ifEmpty { lastPackageName }
        return AccessibilityTreePruner.prune(
            packageName = pkg,
            root = snapshot,
            epoch = _screenEpoch.value
        )
    }

    fun currentPackage(): String = rootInActiveWindow?.packageName?.toString().orEmpty().ifEmpty { lastPackageName }

    fun performTap(x: Float, y: Float, durationMs: Long = 90L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun performScroll(dir: ScrollDir): Boolean {
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels * 0.5f
        val cy = metrics.heightPixels * 0.5f
        val dy = metrics.heightPixels * 0.28f
        val dx = metrics.widthPixels * 0.32f
        val path = Path().apply {
            when (dir) {
                ScrollDir.DOWN -> {
                    moveTo(cx, cy + dy)
                    lineTo(cx, cy - dy)
                }
                ScrollDir.UP -> {
                    moveTo(cx, cy - dy)
                    lineTo(cx, cy + dy)
                }
                ScrollDir.RIGHT -> {
                    moveTo(cx + dx, cy)
                    lineTo(cx - dx, cy)
                }
                ScrollDir.LEFT -> {
                    moveTo(cx - dx, cy)
                    lineTo(cx + dx, cy)
                }
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performGlobalNav(actionId: Int): Boolean = performGlobalAction(actionId)

    fun setTextByNodeLabel(label: String, text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableNode(root, label.lowercase()) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo, labelHint: String): AccessibilityNodeInfo? {
        if (node.isEditable) {
            val combined = "${node.text?.toString().orEmpty()} ${node.contentDescription?.toString().orEmpty()} ${node.viewIdResourceName.orEmpty()}".lowercase()
            if (labelHint.isBlank() || labelHint in combined) return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findEditableNode(child, labelHint)
            if (match != null) return match
        }
        return null
    }

    private fun toSnapshot(node: AccessibilityNodeInfo, depth: Int): UiNodeSnapshot {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val children = if (depth < 14) {
            (0 until node.childCount).mapNotNull { idx ->
                node.getChild(idx)?.let { toSnapshot(it, depth + 1) }
            }
        } else {
            emptyList()
        }
        return UiNodeSnapshot(
            className = node.className?.toString().orEmpty(),
            viewId = node.viewIdResourceName,
            text = node.text?.toString(),
            contentDescription = node.contentDescription?.toString(),
            isClickable = node.isClickable,
            isEditable = node.isEditable,
            isScrollable = node.isScrollable,
            isVisible = node.isVisibleToUser,
            isEnabled = node.isEnabled,
            isPassword = node.isPassword,
            isFocused = node.isFocused,
            bounds = NormalizedBounds(rect.left, rect.top, rect.right, rect.bottom),
            children = children
        )
    }

    fun inspectWindowProtection(): WindowProtectionSignal = capturePrunedTree().protectionSignal

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _screenEpoch = MutableStateFlow(0L)
        val screenEpoch: StateFlow<Long> = _screenEpoch.asStateFlow()
    }
}
