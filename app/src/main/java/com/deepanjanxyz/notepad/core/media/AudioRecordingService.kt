package com.deepanjanxyz.notepad.core.media

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class AudioRecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(42, notification())
        if (!AudioRecorder.isRecording) AudioRecorder.start(this)
        return START_STICKY
    }
    private fun notification(): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel("voice", "Voice notes", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, "voice") else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder.setContentTitle("Recording a voice note").setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build()
    }
    override fun onDestroy() { AudioRecorder.cancel(); super.onDestroy() }
    companion object {
        fun start(context: Context) {
            val intent = Intent(context, AudioRecordingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
        }
        fun stop(context: Context) { context.stopService(Intent(context, AudioRecordingService::class.java)) }
    }
}
