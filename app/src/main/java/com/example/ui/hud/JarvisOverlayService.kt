package com.example.ui.hud

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.model.NormalizedBounds
import com.example.core.state.HudAccentRole
import com.example.core.state.HudRenderSpec
import com.example.core.state.JarvisRuntimeHolder
import com.example.core.telemetry.JarvisMetrics
import com.example.ui.theme.DarkAmberActing
import com.example.ui.theme.DarkBorder
import com.example.ui.theme.DarkCoralConfirmStop
import com.example.ui.theme.DarkCyanListening
import com.example.ui.theme.DarkEmeraldDone
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.DarkTextPrimary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "JarvisOverlayService"
private const val CHANNEL_ID = "jarvis_hud_channel"
private const val NOTIF_ID = 1042

/**
 * Cross-app non-focusable floating HUD observing [JarvisRuntimeHolder.stateMachine] live.
 * Switches pill touch flags dynamically between pass-through (Idle/Observing/Halted) and
 * interactive (Listening/Executing/AwaitingConfirmation) so the coral STOP button is always
 * tappable during active actions without stealing keyboard focus from underlying apps.
 */
class JarvisOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var pillContainer: LinearLayout? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var statusDot: View? = null
    private var statusLabel: TextView? = null
    private var stopButton: Button? = null
    private var focusRingView: FocusRingView? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        if (Settings.canDrawOverlays(this)) {
            windowManager = getSystemService(WindowManager::class.java)
            attachFocusRing()
            attachTopPill()
            observeStateMachine()
            _isRunning.value = true
        } else {
            Log.w(TAG, "Overlay permission missing or revoked; stopping JarvisOverlayService cleanly.")
            _isRunning.value = false
            stopSelf()
        }
    }

    private fun observeStateMachine() {
        scope.launch {
            JarvisRuntimeHolder.stateMachine.state.collect { state ->
                val spec = JarvisRuntimeHolder.resolveHudSpec(state)
                renderHudSpec(spec)
            }
        }
    }

    private fun renderHudSpec(spec: HudRenderSpec) {
        val accentArgb = when (spec.accentRole) {
            HudAccentRole.IDLE -> DarkBorder.toArgb()
            HudAccentRole.CYAN_LISTENING -> DarkCyanListening.toArgb()
            HudAccentRole.AMBER_ACTING -> DarkAmberActing.toArgb()
            HudAccentRole.CORAL_STOP -> DarkCoralConfirmStop.toArgb()
            HudAccentRole.EMERALD_DONE -> DarkEmeraldDone.toArgb()
        }

        statusDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accentArgb)
        }
        statusLabel?.text = spec.statusText
        statusLabel?.setTextColor(
            if (spec.accentRole == HudAccentRole.IDLE) DarkTextPrimary.toArgb() else accentArgb
        )

        pillContainer?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999f)
            setColor(DarkSurface.copy(alpha = 0.94f).toArgb())
            setStroke(dpInt(1f).coerceAtLeast(1), accentArgb)
        }

        stopButton?.visibility = if (spec.showStopButton) View.VISIBLE else View.GONE

        val params = pillParams
        val container = pillContainer
        if (params != null && container != null && windowManager != null) {
            val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            val desiredFlags = if (spec.isInteractive) {
                baseFlags
            } else {
                baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            if (params.flags != desiredFlags) {
                params.flags = desiredFlags
                runCatching { windowManager?.updateViewLayout(container, params) }
                    .onFailure { e -> Log.w(TAG, "Failed to update pill touch flags", e) }
            }
        }

        focusRingView?.updateBounds(spec.focusRingBounds)
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(R.string.overlay_notification_body))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notification)
    }

    private fun attachFocusRing() {
        runCatching {
            val ring = FocusRingView(this).apply { visibility = View.GONE }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            windowManager?.addView(ring, params)
            focusRingView = ring
        }.onFailure { e -> Log.e(TAG, "Failed to attach focus ring overlay", e) }
    }

    private fun attachTopPill() {
        runCatching {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dpInt(8f), dpInt(8f)).apply {
                    marginEnd = dpInt(8f)
                }
            }
            val label = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(DarkTextPrimary.toArgb())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dpInt(220f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                text = "Jarvis · Ready"
            }
            val stop = Button(this).apply {
                text = getString(R.string.action_stop)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(DarkTextPrimary.toArgb())
                isAllCaps = true
                minHeight = dpInt(48f)
                minimumHeight = dpInt(48f)
                minWidth = dpInt(64f)
                setPadding(dpInt(14f), dpInt(4f), dpInt(14f), dpInt(4f))
                contentDescription = getString(R.string.cd_stop_button)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999f)
                    setColor(DarkCoralConfirmStop.toArgb())
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dpInt(10f)
                }
                visibility = View.GONE
                setOnClickListener {
                    val startedAtMs = JarvisMetrics.monotonicNowMs()
                    JarvisRuntimeHolder.requestKillSwitch()
                    JarvisMetrics.recordKillSwitchSince(JarvisMetrics.KillSwitchSource.HUD_BUTTON, startedAtMs)
                }
            }
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpInt(14f), dpInt(8f), dpInt(14f), dpInt(8f))
                addView(dot)
                addView(label)
                addView(stop)
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dpInt(12f)
            }
            windowManager?.addView(container, params)
            pillContainer = container
            pillParams = params
            statusDot = dot
            statusLabel = label
            stopButton = stop
        }.onFailure { e -> Log.e(TAG, "Failed to attach overlay pill", e) }
    }

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private fun dpInt(value: Float): Int = dp(value).toInt()

    override fun onDestroy() {
        _isRunning.value = false
        scope.cancel()
        pillContainer?.let { view ->
            runCatching { windowManager?.removeView(view) }
                .onFailure { e -> Log.w(TAG, "Failed to remove pill overlay view", e) }
        }
        focusRingView?.let { view ->
            view.updateBounds(null)
            runCatching { windowManager?.removeView(view) }
                .onFailure { e -> Log.w(TAG, "Failed to remove focus ring overlay view", e) }
        }
        pillContainer = null
        pillParams = null
        statusDot = null
        statusLabel = null
        stopButton = null
        focusRingView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    enum class OverlayControlResult {
        STARTED,
        STOPPED,
        PERMISSION_MISSING,
        START_BLOCKED
    }

    companion object {
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): OverlayControlResult {
            val appContext = context.applicationContext
            if (!Settings.canDrawOverlays(appContext)) {
                _isRunning.value = false
                Log.w(TAG, "Cannot start overlay HUD: SYSTEM_ALERT_WINDOW permission not granted.")
                return OverlayControlResult.PERMISSION_MISSING
            }
            val intent = Intent(appContext, JarvisOverlayService::class.java)
            return try {
                ContextCompat.startForegroundService(appContext, intent)
                OverlayControlResult.STARTED
            } catch (e: SecurityException) {
                _isRunning.value = false
                Log.w(TAG, "SecurityException starting JarvisOverlayService", e)
                OverlayControlResult.PERMISSION_MISSING
            } catch (e: IllegalStateException) {
                _isRunning.value = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                    Log.w(TAG, "Foreground service start blocked by OS background restriction", e)
                } else {
                    Log.w(TAG, "IllegalStateException starting JarvisOverlayService", e)
                }
                OverlayControlResult.START_BLOCKED
            }
        }

        fun stop(context: Context): OverlayControlResult {
            val appContext = context.applicationContext
            val intent = Intent(appContext, JarvisOverlayService::class.java)
            try {
                appContext.stopService(intent)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException stopping JarvisOverlayService", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "IllegalStateException stopping JarvisOverlayService", e)
            }
            _isRunning.value = false
            return OverlayControlResult.STOPPED
        }
    }
}

private class FocusRingView(context: Context) : View(context) {
    private val strokePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        1.5f,
        resources.displayMetrics
    )
    private val cornerPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        8f,
        resources.displayMetrics
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        color = DarkAmberActing.toArgb()
    }
    private val rect = RectF()
    private val windowLocation = IntArray(2)
    private var currentBounds: NormalizedBounds? = null

    fun updateBounds(bounds: NormalizedBounds?) {
        val valid = bounds?.takeIf { it.isValid }
        currentBounds = valid
        visibility = if (valid != null) VISIBLE else GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bounds = currentBounds ?: return
        getLocationOnScreen(windowLocation)
        val offsetX = windowLocation[0].toFloat()
        val offsetY = windowLocation[1].toFloat()
        rect.set(
            bounds.left - offsetX,
            bounds.top - offsetY,
            bounds.right - offsetX,
            bounds.bottom - offsetY
        )
        canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
    }
}
