package com.example.perception

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.model.JarvisAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "JarvisMediaProjection"
private const val CHANNEL_ID = "jarvis_vision_channel"
private const val NOTIF_ID = 1043
private const val ACTION_START_SESSION = "com.example.action.START_VISION_SESSION"
private const val ACTION_STOP_SESSION = "com.example.action.STOP_VISION_SESSION"

sealed interface VisionSessionState {
    data object Idle : VisionSessionState
    data object AwaitingConsent : VisionSessionState
    data object Active : VisionSessionState
    data object StoppedBySystem : VisionSessionState
    data object Denied : VisionSessionState
}

sealed interface CapturedFrameResult {
    data class Captured(
        val webpBytes: ByteArray,
        val isCropped: Boolean,
        val width: Int,
        val height: Int
    ) : CapturedFrameResult

    data object ProtectedBlackFrame : CapturedFrameResult
    data object Unavailable : CapturedFrameResult
}

data class PendingProjectionConsent(
    val resultCode: Int,
    val data: Intent
)

/**
 * In-memory holder enforcing Android 14+/15+ single-use consent tokens.
 * Tokens are cleared immediately upon consumption and never persisted across process death.
 */
object VisionSessionHolder {
    private val _state = MutableStateFlow<VisionSessionState>(VisionSessionState.Idle)
    val state: StateFlow<VisionSessionState> = _state.asStateFlow()

    private val pendingConsent = AtomicReference<PendingProjectionConsent?>(null)

    @Volatile
    private var activeService: JarvisMediaProjectionService? = null

    fun isActive(): Boolean = _state.value is VisionSessionState.Active && activeService != null

    fun markAwaitingConsent() {
        _state.value = VisionSessionState.AwaitingConsent
    }

    fun markDenied() {
        pendingConsent.set(null)
        _state.value = VisionSessionState.Denied
    }

    fun stageSingleUseConsent(resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            pendingConsent.set(PendingProjectionConsent(resultCode, data))
        } else {
            markDenied()
        }
    }

    fun consumePendingConsent(): PendingProjectionConsent? = pendingConsent.getAndSet(null)

    internal fun attachService(service: JarvisMediaProjectionService) {
        activeService = service
        _state.value = VisionSessionState.Active
    }

    internal fun detachService(stoppedBySystem: Boolean) {
        activeService = null
        pendingConsent.set(null)
        _state.value = if (stoppedBySystem) VisionSessionState.StoppedBySystem else VisionSessionState.Idle
    }

    fun captureFrame(crop: JarvisAction.InspectCrop? = null): CapturedFrameResult {
        val service = activeService ?: return CapturedFrameResult.Unavailable
        return service.captureSingleFrameWebP(crop)
    }

    fun resetForTest() {
        activeService = null
        pendingConsent.set(null)
        _state.value = VisionSessionState.Idle
    }
}

/**
 * Single-session Android 14+/15+ MediaProjection foreground service.
 * Strictly ephemeral: acquires frames in RAM, rejects black/FLAG_SECURE frames, encodes
 * crop-first <=720px WebP bytes, closes/recycles every Image & Bitmap in finally, and
 * releases all capture resources immediately upon Callback.onStop() (including screen lock).
 */
class JarvisMediaProjectionService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system or user; releasing capture resources.")
            teardownCapture(stoppedBySystem = true)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SESSION) {
            teardownCapture(stoppedBySystem = false)
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundForProjection()
        if (mediaProjection != null) {
            return START_NOT_STICKY
        }

        val consent = VisionSessionHolder.consumePendingConsent()
        if (consent == null) {
            Log.w(TAG, "Missing single-use MediaProjection consent token; stopping cleanly.")
            VisionSessionHolder.detachService(stoppedBySystem = false)
            stopSelf()
            return START_NOT_STICKY
        }

        runCatching {
            val mgr = getSystemService(MediaProjectionManager::class.java)
            val projection = mgr?.getMediaProjection(consent.resultCode, consent.data)
                ?: error("MediaProjectionManager returned null projection.")
            projection.registerCallback(projectionCallback, mainHandler)

            val metrics = resources.displayMetrics
            val srcW = metrics.widthPixels.coerceAtLeast(1)
            val srcH = metrics.heightPixels.coerceAtLeast(1)
            val target = VisionFrameProcessor.computeScaledSize(srcW, srcH) ?: FrameSize(srcW, srcH)
            val reader = ImageReader.newInstance(target.width, target.height, PixelFormat.RGBA_8888, 2)
            val display = projection.createVirtualDisplay(
                "JarvisVisionCapture",
                target.width,
                target.height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )
            mediaProjection = projection
            imageReader = reader
            virtualDisplay = display
            VisionSessionHolder.attachService(this)
        }.onFailure { e ->
            Log.w(TAG, "Failed to initialize MediaProjection session", e)
            teardownCapture(stoppedBySystem = false)
            stopSelf()
        }

        return START_NOT_STICKY
    }

    fun captureSingleFrameWebP(crop: JarvisAction.InspectCrop? = null): CapturedFrameResult {
        val reader = imageReader ?: return CapturedFrameResult.Unavailable
        val image = runCatching { reader.acquireLatestImage() }
            .onFailure { e -> Log.w(TAG, "ImageReader acquire failed", e) }
            .getOrNull() ?: return CapturedFrameResult.Unavailable

        var rawBitmap: Bitmap? = null
        var outBitmap: Bitmap? = null
        return try {
            val plane = image.planes.firstOrNull() ?: return CapturedFrameResult.Unavailable
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = (rowStride - pixelStride * image.width).coerceAtLeast(0)
            val paddedWidth = image.width + if (pixelStride > 0) rowPadding / pixelStride else 0
            if (paddedWidth <= 0 || image.height <= 0) return CapturedFrameResult.Unavailable

            val buffer = plane.buffer
            buffer.rewind()
            val full = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(buffer)
            rawBitmap = if (paddedWidth > image.width) {
                val trimmed = Bitmap.createBitmap(full, 0, 0, image.width, image.height)
                full.recycle()
                trimmed
            } else {
                full
            }

            if (FrameProtectionDetector.inspectBitmap(rawBitmap) == FrameProtectionResult.PROTECTED_BLACK_FRAME) {
                return CapturedFrameResult.ProtectedBlackFrame
            }

            val clampedCrop = crop?.let {
                VisionFrameProcessor.clampCropRect(it, rawBitmap.width, rawBitmap.height)
            }
            val bitmapToEncode = if (clampedCrop != null) {
                Bitmap.createBitmap(
                    rawBitmap,
                    clampedCrop.left,
                    clampedCrop.top,
                    clampedCrop.right - clampedCrop.left,
                    clampedCrop.bottom - clampedCrop.top
                ).also { outBitmap = it }
            } else {
                rawBitmap
            }

            val bytes = VisionFrameProcessor.encodeBitmapToWebP(bitmapToEncode)
            CapturedFrameResult.Captured(
                webpBytes = bytes,
                isCropped = clampedCrop != null,
                width = bitmapToEncode.width,
                height = bitmapToEncode.height
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Frame capture failed safely", e)
            CapturedFrameResult.Unavailable
        } finally {
            runCatching { image.close() }
                .onFailure { e -> Log.w(TAG, "Image close skipped: ${e.message}") }
            if (outBitmap != null && outBitmap !== rawBitmap) {
                outBitmap.recycle()
            }
            rawBitmap?.recycle()
        }
    }

    private fun startForegroundForProjection() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vision_notification_channel),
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
            .setContentTitle(getString(R.string.vision_notification_title))
            .setContentText(getString(R.string.vision_notification_body))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun teardownCapture(stoppedBySystem: Boolean) {
        virtualDisplay?.let { display ->
            runCatching { display.release() }
                .onFailure { e -> Log.w(TAG, "VirtualDisplay release failed: ${e.message}") }
        }
        virtualDisplay = null

        imageReader?.let { reader ->
            runCatching { reader.close() }
                .onFailure { e -> Log.w(TAG, "ImageReader close failed: ${e.message}") }
        }
        imageReader = null

        mediaProjection?.let { projection ->
            runCatching { projection.unregisterCallback(projectionCallback) }
                .onFailure { e -> Log.w(TAG, "Projection unregister failed: ${e.message}") }
            if (!stoppedBySystem) {
                runCatching { projection.stop() }
                    .onFailure { e -> Log.w(TAG, "Projection stop failed: ${e.message}") }
            }
        }
        mediaProjection = null
        VisionSessionHolder.detachService(stoppedBySystem)
    }

    override fun onDestroy() {
        teardownCapture(stoppedBySystem = false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun startWithConsent(context: Context, resultCode: Int, data: Intent?) {
            VisionSessionHolder.stageSingleUseConsent(resultCode, data)
            if (resultCode != Activity.RESULT_OK || data == null) return
            val intent = Intent(context.applicationContext, JarvisMediaProjectionService::class.java).apply {
                action = ACTION_START_SESSION
            }
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure { e ->
                Log.w(TAG, "Failed to start JarvisMediaProjectionService", e)
                VisionSessionHolder.detachService(stoppedBySystem = false)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, JarvisMediaProjectionService::class.java).apply {
                action = ACTION_STOP_SESSION
            }
            runCatching {
                context.applicationContext.stopService(intent)
            }.onFailure { e ->
                Log.w(TAG, "Failed to stop JarvisMediaProjectionService", e)
            }
            VisionSessionHolder.detachService(stoppedBySystem = false)
        }
    }
}
