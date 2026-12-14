package com.deepanjanxyz.notepad.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps this process alive while Elite Memo Pro is waiting on it.
 *
 * The download and the browser server both run inside the bound bridge service, and a bound
 * service is only as safe as the process it lives in: Android is free to kill that process as
 * soon as the screen goes away, which from the outside looks like a download that never
 * finishes and a browser session that keeps dropping.
 */
class CompanionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Elite Memo Core is working")
            .setContentText("A download or the browser session is still running.")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "CompanionService"
        private const val CHANNEL_ID = "companion"
        private const val NOTIFICATION_ID = 43

        /** How many callers are relying on this process staying up. */
        private val reasons = AtomicInteger(0)

        /** Adds one reason to stay alive, and makes sure the service is running. */
        fun acquire(context: Context) {
            reasons.incrementAndGet()
            val intent = Intent(context, CompanionService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (exception: IllegalStateException) {
                // Android 12 and up refuse a foreground start from the background. The work
                // still runs, it just loses the protection, so record why.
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
