package com.deepanjanxyz.notepad.core.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Foreground service keeping voice recording alive if the editor screen is closed or interrupted.
 *
 * On teardown, finalizes and retains any captured audio instead of cancelling/deleting it.
 */
class AudioRecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        } catch (exception: Exception) {
            android.util.Log.w("AudioRecordingService", "Could not enter foreground.", exception)
            lastResult = "Could not start recording service: ${exception.message ?: exception.javaClass.simpleName}"
            pendingStart.getAndSet(null)?.countDown()
            stopSelf()
            return START_NOT_STICKY
        }

        if (AudioRecorder.isRecording) {
            lastResult = null
            pendingStart.getAndSet(null)?.countDown()
            return START_STICKY
        }

        val serviceRef = this
        Thread({
            val reason = AudioRecorder.startWithReason(serviceRef)
            lastResult = reason
            pendingStart.getAndSet(null)?.countDown()
            if (reason != null) {
                serviceRef.stopSelf()
            }
        }, "EliteMemoAudioStart").start()
        return START_STICKY
    }

    private fun notification(): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Voice notes", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Recording a voice note")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        // Never discard captured audio on interruption; finalize and keep the file safely.
        if (AudioRecorder.isRecording) {
            AudioRecorder.stopWithDetails()
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "voice"
        private const val NOTIFICATION_ID = 42

        private val pendingStart = AtomicReference<CountDownLatch?>(null)

        @Volatile
        private var lastResult: String? = null

        fun start(context: Context) {
            val intent = Intent(context, AudioRecordingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /**
         * Starts the microphone foreground service and waits for it to enter foreground and
         * open AudioRecord. Returns null on success or a descriptive failure reason.
         */
        fun startAndAwait(context: Context, timeoutMs: Long = 4_000L): String? {
            if (AudioRecorder.isRecording) return null
            val latch = CountDownLatch(1)
            pendingStart.getAndSet(latch)?.countDown()
            lastResult = null
            try {
                start(context)
            } catch (exception: Exception) {
                pendingStart.compareAndSet(latch, null)
                return AudioRecorder.startWithReason(context)
            }
            val completed = try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                false
            }
            pendingStart.compareAndSet(latch, null)
            return when {
                completed -> lastResult
                AudioRecorder.isRecording -> null
                else -> "The microphone timed out while starting."
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AudioRecordingService::class.java))
        }
    }
}
