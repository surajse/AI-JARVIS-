package com.example.ui.hud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.example.R

private const val TAG = "JarvisOverlayService"
private const val CHANNEL_ID = "jarvis_hud_channel"
private const val NOTIF_ID = 1042

class JarvisOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var pillView: TextView? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        if (Settings.canDrawOverlays(this)) {
            attachTopPill()
        } else {
            Log.w(TAG, "Overlay permission not granted; running without system window.")
        }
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

    private fun attachTopPill() {
        runCatching {
            windowManager = getSystemService(WindowManager::class.java)
            val tv = TextView(this).apply {
                text = "● Jarvis"
                setTextColor(Color.parseColor("#22D3EE"))
                textSize = 13f
                setPadding(36, 16, 36, 16)
                setBackgroundColor(Color.parseColor("#E6141720"))
            }
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 24
            }
            windowManager?.addView(tv, params)
            pillView = tv
        }.onFailure { e -> Log.e(TAG, "Failed to attach overlay pill", e) }
    }

    override fun onDestroy() {
        super.onDestroy()
        pillView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        pillView = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
