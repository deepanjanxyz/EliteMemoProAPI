package com.deepanjanxyz.notepad.core.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.util.Collections

/**
 * Records a voice note reliably into persistent app storage without blocking UI.
 *
 * Recordings are stored under `filesDir/voice/` (not `cacheDir`) so the system cannot evict an
 * un-transferred voice note, and `stop()` finalizes the file cleanly on interruption instead of
 * discarding it. Peak amplitude samples are collected continuously so clients can render a real
 * waveform tied directly to microphone input.
 */
object AudioRecorder {
    private const val VOICE_DIR = "voice"
    private const val MAX_AMPLITUDE = 32_767f
    private const val MAX_PEAK_SAMPLES = 480

    @Volatile
    private var recorder: MediaRecorder? = null
    @Volatile
    private var target: File? = null
    @Volatile
    private var paused: Boolean = false
    @Volatile
    private var startedAtMs: Long = 0L
    @Volatile
    private var lastSavedFile: File? = null
    private val peaks: MutableList<Int> = Collections.synchronizedList(mutableListOf())

    data class CompletedRecording(
        val file: File,
        val durationMs: Long,
        val peaks: List<Int>
    )

    val isRecording: Boolean
        get() = recorder != null

    val isPaused: Boolean
        get() = paused

    @Synchronized
    @Suppress("DEPRECATION")
    fun start(context: Context): Boolean {
        if (recorder != null) return true
        val dir = File(context.filesDir, VOICE_DIR).apply { mkdirs() }
        val file = File(dir, "voice-${System.currentTimeMillis()}.m4a")
        val media = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            MediaRecorder()
        }
        return try {
            media.setAudioSource(MediaRecorder.AudioSource.MIC)
            media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            media.setAudioEncodingBitRate(96_000)
            media.setAudioSamplingRate(44_100)
            media.setOutputFile(file.absolutePath)
            media.prepare()
            media.start()
            peaks.clear()
            paused = false
            startedAtMs = System.currentTimeMillis()
            recorder = media
            target = file
            true
        } catch (_: Exception) {
            media.release()
            file.delete()
            recorder = null
            target = null
            paused = false
            startedAtMs = 0L
            false
        }
    }

    /** Finalizes and retains the recording even if invoked from service teardown. */
    @Synchronized
    fun stopWithDetails(): CompletedRecording? {
        val media = recorder ?: return lastSavedFile?.takeIf { it.isFile && it.length() > 0L }?.let {
            CompletedRecording(it, 0L, peaks.toList())
        }
        val durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        recorder = null
        paused = false
        startedAtMs = 0L
        val file = target
        target = null
        val stoppedOk = try {
            media.stop()
            true
        } catch (_: RuntimeException) {
            false
        } finally {
            media.release()
        }
        return if (file != null && file.exists() && file.length() > 0L && stoppedOk) {
            lastSavedFile = file
            CompletedRecording(file, durationMs, peaks.toList())
        } else if (file != null && file.exists() && file.length() > 0L) {
            // Preserve partial file if it contains captured audio bytes rather than dropping it.
            lastSavedFile = file
            CompletedRecording(file, durationMs, peaks.toList())
        } else {
            file?.delete()
            null
        }
    }

    /** Backward-compatible stop returning only the saved audio file. */
    fun stop(): File? = stopWithDetails()?.file

    /** Pauses the current recording; the file keeps growing when it resumes. */
    @Synchronized
    fun pause(): Boolean {
        val media = recorder ?: return false
        if (paused) return true
        return try {
            media.pause()
            paused = true
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    @Synchronized
    fun resume(): Boolean {
        val media = recorder ?: return false
        if (!paused) return true
        return try {
            media.resume()
            paused = false
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * Peak amplitude of the last microphone buffer (0..32767).
     * Also records a bounded sample stream (0..100) for real waveform playback rendering.
     */
    fun level(): Int {
        val current = recorder ?: return 0
        if (paused) return 0
        val amp = try {
            current.maxAmplitude
        } catch (_: RuntimeException) {
            0
        }
        val normalized = ((amp / MAX_AMPLITUDE) * 100f).toInt().coerceIn(0, 100)
        synchronized(peaks) {
            if (peaks.size < MAX_PEAK_SAMPLES) {
                peaks.add(normalized)
            } else {
                peaks[peaks.lastIndex] = maxOf(peaks.last(), normalized)
            }
        }
        return amp
    }

    @Synchronized
    fun cancel() {
        recorder?.let { media ->
            try {
                media.stop()
            } catch (_: RuntimeException) {
                // Never started; nothing to stop.
            }
            media.release()
        }
        recorder = null
        paused = false
        startedAtMs = 0L
        peaks.clear()
        target?.delete()
        target = null
    }
}
