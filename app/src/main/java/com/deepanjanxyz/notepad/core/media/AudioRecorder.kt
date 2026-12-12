package com.deepanjanxyz.notepad.core.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Records a voice note without any UI.
 *
 * The recording used to live inside the prompt activity, which is translucent and covers the
 * whole screen: while it ran, Elite Memo Pro looked frozen because every touch landed on an
 * invisible window. Keeping the recorder here means the app can show its own screen and drive
 * start and stop through the binder.
 */
object AudioRecorder {
    private var recorder: MediaRecorder? = null
    private var target: File? = null

    val isRecording: Boolean
        get() = recorder != null

    @Suppress("DEPRECATION")
    fun start(context: Context): Boolean {
        if (recorder != null) return true
        val file = File(context.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        val media = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            MediaRecorder()
        }
        return try {
            media.setAudioSource(MediaRecorder.AudioSource.MIC)
            media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            media.setOutputFile(file.absolutePath)
            media.prepare()
            media.start()
            recorder = media
            target = file
            true
        } catch (exception: Exception) {
            media.release()
            file.delete()
            recorder = null
            target = null
            false
        }
    }

    /** Stops the recording and returns the finished file, or null when nothing was recorded. */
    fun stop(): File? {
        val media = recorder ?: return null
        recorder = null
        try {
            media.stop()
        } catch (exception: RuntimeException) {
            target?.delete()
            media.release()
            target = null
            return null
        }
        media.release()
        val file = target
        target = null
        return if (file != null && file.exists() && file.length() > 0L) file else null
    }

    /** Pauses the current recording; the file keeps growing when it resumes. */
    fun pause(): Boolean {
        val media = recorder ?: return false
        return try {
            media.pause()
            true
        } catch (exception: RuntimeException) {
            false
        }
    }

    fun resume(): Boolean {
        val media = recorder ?: return false
        return try {
            media.resume()
            true
        } catch (exception: RuntimeException) {
            false
        }
    }

    /** Peak amplitude of the last buffer, so the app can draw the real waveform. */
    fun level(): Int = try {
        recorder?.maxAmplitude ?: 0
    } catch (exception: RuntimeException) {
        0
    }

    fun cancel() {
        recorder?.let { media ->
            try {
                media.stop()
            } catch (exception: RuntimeException) {
                // Never started; nothing to stop.
            }
            media.release()
        }
        recorder = null
        target?.delete()
        target = null
    }
}
