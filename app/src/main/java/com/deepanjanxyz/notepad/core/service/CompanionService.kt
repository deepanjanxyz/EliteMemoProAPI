package com.deepanjanxyz.notepad.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.deepanjanxyz.notepad.core.CoreApplication
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps this process alive while Elite Memo Pro is waiting on it,
 * and exposes a direct Stop button in the notification when the web server is running.
 */
class CompanionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVER) {
            try {
                (application as CoreApplication).container.webServer.stop()
            } catch (_: Exception) {
            }
            reasons.set(0)
            stopSelf()
            return START_NOT_STICKY
        }
        showForeground()
        // Nothing left to protect: the last release() raced with this start.
        if (reasons.get() <= 0) stopSelf()
        return START_NOT_STICKY
    }

    private fun showForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Background work",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val webServer = (application as CoreApplication).container.webServer
        val serverRunning = webServer.isRunning
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val title = if (serverRunning) "Elite Memo Pro web server" else "Elite Memo Core is working"
        val text = if (serverRunning) {
            "Running at ${webServer.address()}"
        } else {
            "A download or background task is running."
        }
        builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)

        if (serverRunning) {
            val stopIntent = Intent(this, CompanionService::class.java).apply {
                action = ACTION_STOP_SERVER
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val stopPendingIntent = PendingIntent.getService(this, 1001, stopIntent, flags)
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "Stop server",
                    stopPendingIntent
                ).build()
            )
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "CompanionService"
        private const val CHANNEL_ID = "companion"
        private const val NOTIFICATION_ID = 43
        const val ACTION_STOP_SERVER = "com.deepanjanxyz.notepad.core.action.STOP_WEB_SERVER"

        /** How many callers are relying on this process staying up. */
        private val reasons = AtomicInteger(0)

        /** Adds one reason to stay alive, and makes sure the service is running. */
        fun acquire(context: Context) {
            reasons.incrementAndGet()
            val intent = Intent(context, CompanionService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (exception: IllegalStateException) {
                Log.w(TAG, "Could not put the companion in the foreground.", exception)
            }
        }

        /** Drops one reason, and stops the service once the last one is gone. */
        fun release(context: Context) {
            val left = reasons.decrementAndGet()
            if (left > 0) return
            reasons.set(0)
            context.stopService(Intent(context, CompanionService::class.java))
        }
    }
}
