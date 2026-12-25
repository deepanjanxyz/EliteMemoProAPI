package com.deepanjanxyz.notepad.core.media

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Records a voice note reliably into persistent app storage as AAC-LC MPEG-4 (.m4a).
 *
 * Uses AudioRecord + MediaCodec + MediaMuxer directly instead of MediaRecorder so repeated
 * start/stop cycles release the native microphone handle deterministically and avoid
 * StagefrightRecorder "setAudioSource failed." errors across Android versions and OEMs.
 */
object AudioRecorder {
    private const val TAG = "AudioRecorder"
    private const val VOICE_DIR = "voice"
    private const val MAX_AMPLITUDE = 32_767f
    private const val MAX_PEAK_SAMPLES = 480
    private const val DRAIN_TIMEOUT_US = 10_000L

    private val running = AtomicBoolean(false)
    private val pausedFlag = AtomicBoolean(false)
    private val peakLock = Any()

    @Volatile
    private var captureThread: Thread? = null

    @Volatile
    private var currentFile: File? = null

    @Volatile
    private var lastAmplitude: Int = 0

    @Volatile
    var lastStartError: String? = null

    @Volatile
    private var activeSinceMs: Long = 0L

    @Volatile
    private var activeDurationMs: Long = 0L

    @Volatile
    private var lastCompleted: CompletedRecording? = null

    @Volatile
    private var audioManagerRef: AudioManager? = null

    @Volatile
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    private var lastStopFinishedMs: Long = 0L

    private val peaks = mutableListOf<Int>()
    private var samplesPerPeak = 1L
    private var samplesInLastPeak = 0L

    data class CompletedRecording(
        val file: File,
        val durationMs: Long,
        val peaks: List<Int>
    )

    val isRecording: Boolean
        get() = running.get()

    val isPaused: Boolean
        get() = pausedFlag.get()

    fun start(context: Context): Boolean = startWithReason(context) == null

    /**
     * Starts recording using AudioRecord -> MediaCodec (AAC-LC) -> MediaMuxer (.m4a).
     * Returns null on success, or a readable failure reason when recording cannot start.
     */
    @Synchronized
    fun startWithReason(context: Context): String? {
        if (running.get()) return null
        lastCompleted = null

        // Make sure any previous capture thread has fully exited and released hardware.
        captureThread?.let { previous ->
            if (previous.isAlive && previous !== Thread.currentThread()) {
                try {
                    previous.join(2_500L)
                } catch (_: InterruptedException) {
                }
            }
        }
        captureThread = null

        // Brief cooldown if the previous session just closed so AudioFlinger frees the input slot.
        val sinceStop = SystemClock.elapsedRealtime() - lastStopFinishedMs
        if (lastStopFinishedMs > 0L && sinceStop in 0L..180L) {
            try {
                Thread.sleep(180L - sinceStop)
            } catch (_: InterruptedException) {
            }
        }

        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, VOICE_DIR).apply { mkdirs() }
        val file = File(dir, "voice-${System.currentTimeMillis()}.m4a")

        val openResult = openAudioRecord(appContext)
        val audioRecord = openResult.record
        if (audioRecord == null) {
            val diag = collectDiagnostics(appContext)
            val message = "The microphone could not start: ${openResult.error} ($diag)"
            lastStartError = message
            Log.w(TAG, message)
            return message
        }

        val sampleRate = openResult.sampleRate
        val readBufferSize = openResult.bufferSize
        val bitRate = if (sampleRate >= 44_100) 96_000 else 64_000

        val codec: MediaCodec
        val muxer: MediaMuxer
        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                1
            ).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, readBufferSize)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (exception: Exception) {
            try { audioRecord.stop() } catch (_: Exception) {}
            try { audioRecord.release() } catch (_: Exception) {}
            file.delete()
            val message = "The microphone could not start: encoder failed (${exception.message ?: exception.javaClass.simpleName})"
            lastStartError = message
            Log.w(TAG, message, exception)
            return message
        }

        requestAudioFocus(appContext)

        synchronized(peakLock) {
            peaks.clear()
            samplesPerPeak = 1L
            samplesInLastPeak = 0L
        }
        lastAmplitude = 0
        pausedFlag.set(false)
        activeDurationMs = 0L
        activeSinceMs = SystemClock.elapsedRealtime()
        currentFile = file
        running.set(true)
        lastStartError = null

        val startedLatch = CountDownLatch(1)
        val worker = Thread({
            runCaptureLoop(
                audioRecord = audioRecord,
                codec = codec,
                muxer = muxer,
                sampleRate = sampleRate,
                readBufferSize = readBufferSize,
                startedLatch = startedLatch
            )
        }, "EliteMemoAudioCapture")
        captureThread = worker
        worker.start()

        try {
            startedLatch.await(500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        return null
    }

    private data class OpenResult(
        val record: AudioRecord?,
        val sampleRate: Int = 44_100,
        val bufferSize: Int = 4096,
        val error: String = "AudioRecord unavailable"
    )

    @SuppressLint("MissingPermission")
    private fun openAudioRecord(context: Context): OpenResult {
        val configs = listOf(
            MediaRecorder.AudioSource.MIC to 44_100,
            MediaRecorder.AudioSource.DEFAULT to 44_100,
            MediaRecorder.AudioSource.VOICE_RECOGNITION to 44_100,
            MediaRecorder.AudioSource.MIC to 16_000,
            MediaRecorder.AudioSource.DEFAULT to 16_000,
            MediaRecorder.AudioSource.VOICE_RECOGNITION to 16_000
        )
        var lastErr = "no compatible audio source"
        for ((attempt, pair) in configs.withIndex()) {
            val (source, sampleRate) = pair
            if (attempt > 0) {
                try {
                    Thread.sleep(150L)
                } catch (_: InterruptedException) {
                }
            }
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                lastErr = "invalid buffer size $minBuf at ${sampleRate}Hz"
                continue
            }
            val bufferSize = maxOf(minBuf * 2, 4096)
            var record: AudioRecord? = null
            try {
                record = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(bufferSize)
                        .apply {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                setContext(context)
                            }
                        }
                        .build()
                } else {
                    AudioRecord(
                        source,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                    )
                }
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    lastErr = "source=$source rate=$sampleRate state=${record.state}"
                    record.release()
                    continue
                }
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    try {
                        Thread.sleep(80L)
                    } catch (_: InterruptedException) {
                    }
                }
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    lastErr = "source=$source rate=$sampleRate recState=${record.recordingState}"
                    try { record.stop() } catch (_: Exception) {}
                    record.release()
                    continue
                }
                return OpenResult(record = record, sampleRate = sampleRate, bufferSize = bufferSize)
            } catch (exception: Exception) {
                lastErr = "source=$source rate=$sampleRate err=${exception.message ?: exception.javaClass.simpleName}"
                Log.w(TAG, "AudioRecord attempt $attempt failed: $lastErr", exception)
                try { record?.stop() } catch (_: Exception) {}
                try { record?.release() } catch (_: Exception) {}
            }
        }
        return OpenResult(record = null, error = lastErr)
    }

    private fun runCaptureLoop(
        audioRecord: AudioRecord,
        codec: MediaCodec,
        muxer: MediaMuxer,
        sampleRate: Int,
        readBufferSize: Int,
        startedLatch: CountDownLatch
    ) {
        val pcmBuffer = ByteArray(readBufferSize)
        val bufferInfo = MediaCodec.BufferInfo()
        var muxerStarted = false
        var trackIndex = -1
        var totalSamples = 0L

        try {
            startedLatch.countDown()
            while (running.get()) {
                val read = audioRecord.read(pcmBuffer, 0, pcmBuffer.size)
                if (read <= 0) {
                    if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_DEAD_OBJECT) {
                        Log.w(TAG, "AudioRecord.read returned error=$read; stopping capture")
                        break
                    }
                    continue
                }
                if (pausedFlag.get()) {
                    lastAmplitude = 0
                    continue
                }

                recordPeakFromPcm(pcmBuffer, read)

                val sampleCount = read / 2
                val ptsUs = totalSamples * 1_000_000L / sampleRate
                totalSamples += sampleCount

                var offset = 0
                while (offset < read && running.get()) {
                    val inputIndex = codec.dequeueInputBuffer(DRAIN_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex) ?: continue
                        inputBuffer.clear()
                        val chunk = minOf(read - offset, inputBuffer.remaining())
                        inputBuffer.put(pcmBuffer, offset, chunk)
                        codec.queueInputBuffer(inputIndex, 0, chunk, ptsUs, 0)
                        offset += chunk
                    } else {
                        val state = drainEncoder(codec, muxer, bufferInfo, trackIndex, muxerStarted, false)
                        trackIndex = state.first
                        muxerStarted = state.second
                    }
                }

                val state = drainEncoder(codec, muxer, bufferInfo, trackIndex, muxerStarted, false)
                trackIndex = state.first
                muxerStarted = state.second
            }

            // Signal end of stream and flush remaining AAC frames.
            val eosIndex = codec.dequeueInputBuffer(DRAIN_TIMEOUT_US)
            if (eosIndex >= 0) {
                val eosPts = totalSamples * 1_000_000L / sampleRate
                codec.queueInputBuffer(eosIndex, 0, 0, eosPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainEncoder(codec, muxer, bufferInfo, trackIndex, muxerStarted, true)
        } catch (exception: Exception) {
            Log.w(TAG, "Error during audio capture loop", exception)
        } finally {
            startedLatch.countDown()
            running.set(false)
            lastAmplitude = 0
            try { audioRecord.stop() } catch (_: Exception) {}
            try { audioRecord.release() } catch (_: Exception) {}
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            if (muxerStarted) {
                try { muxer.stop() } catch (_: Exception) {}
            }
            try { muxer.release() } catch (_: Exception) {}
            // Preserve captured audio even if the OS revoked mic permission or killed the stream.
            val capturedFile = currentFile
            if (capturedFile != null && capturedFile.isFile && capturedFile.length() > 0L) {
                val elapsed = activeDurationMs + if (pausedFlag.get()) {
                    0L
                } else {
                    SystemClock.elapsedRealtime() - activeSinceMs
                }
                val snapshotPeaks = synchronized(peakLock) { peaks.toList() }
                lastCompleted = CompletedRecording(
                    file = capturedFile,
                    durationMs = elapsed.coerceAtLeast(0L),
                    peaks = snapshotPeaks
                )
            }
            abandonAudioFocus()
            lastStopFinishedMs = SystemClock.elapsedRealtime()
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        initialTrackIndex: Int,
        initialMuxerStarted: Boolean,
        endOfStream: Boolean
    ): Pair<Int, Boolean> {
        var trackIndex = initialTrackIndex
        var muxerStarted = initialMuxerStarted
        while (true) {
            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) DRAIN_TIMEOUT_US else 0L)
            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                }
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                }
                outputIndex >= 0 -> {
                    val encoded = codec.getOutputBuffer(outputIndex)
                    if (encoded != null &&
                        (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                        bufferInfo.size > 0 &&
                        muxerStarted &&
                        trackIndex >= 0
                    ) {
                        encoded.position(bufferInfo.offset)
                        encoded.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(trackIndex, encoded, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
                else -> break
            }
        }
        return trackIndex to muxerStarted
    }

    private fun recordPeakFromPcm(buffer: ByteArray, length: Int) {
        var maxSample = 0
        var i = 0
        while (i + 1 < length) {
            val lo = buffer[i].toInt() and 0xFF
            val hi = buffer[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val magnitude = abs(sample)
            if (magnitude > maxSample) maxSample = magnitude
            i += 2
        }
        lastAmplitude = maxSample.coerceIn(0, 32_767)
        val normalized = ((lastAmplitude / MAX_AMPLITUDE) * 100f).toInt().coerceIn(0, 100)
        synchronized(peakLock) {
            if (samplesInLastPeak == samplesPerPeak) {
                if (peaks.size == MAX_PEAK_SAMPLES) {
                    val half = peaks.size / 2
                    for (index in 0 until half) {
                        peaks[index] = maxOf(peaks[2 * index], peaks[2 * index + 1])
                    }
                    peaks.subList(half, peaks.size).clear()
                    samplesPerPeak *= 2
                }
                samplesInLastPeak = 0L
            }
            if (samplesInLastPeak == 0L) {
                peaks.add(normalized)
            } else {
                peaks[peaks.lastIndex] = maxOf(peaks.last(), normalized)
            }
            samplesInLastPeak++
        }
    }

    private fun requestAudioFocus(context: Context) {
        try {
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            audioManagerRef = manager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                focusRequest = request
                manager.requestAudioFocus(request)
            }
        } catch (_: Exception) {
        }
    }

    private fun abandonAudioFocus() {
        try {
            val manager = audioManagerRef ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { manager.abandonAudioFocusRequest(it) }
            }
        } catch (_: Exception) {
        } finally {
            focusRequest = null
            audioManagerRef = null
        }
    }

    @Suppress("DEPRECATION")
    private fun collectDiagnostics(context: Context): String {
        val opMode = try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            if (appOps != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_RECORD_AUDIO,
                        Process.myUid(),
                        context.packageName
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_RECORD_AUDIO,
                        Process.myUid(),
                        context.packageName
                    )
                }
            } else {
                -1
            }
        } catch (_: Exception) {
            -1
        }
        val activeRec = try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                am?.activeRecordingConfigurations?.size ?: -1
            } else {
                -1
            }
        } catch (_: Exception) {
            -1
        }
        return "appOp=$opMode,activeMic=$activeRec"
    }

    /** Finalizes and retains the recording even if invoked from service teardown. */
    fun stopWithDetails(): CompletedRecording? {
        val worker = captureThread
        if (worker == null && !running.get()) {
            return lastCompleted?.takeIf { it.file.isFile && it.file.length() > 0L }
        }
        val durationMs = activeDurationMs + if (pausedFlag.get()) {
            0L
        } else {
            SystemClock.elapsedRealtime() - activeSinceMs
        }
        running.set(false)
        pausedFlag.set(false)
        if (worker != null && worker !== Thread.currentThread()) {
            try {
                worker.join(3_000L)
            } catch (_: InterruptedException) {
            }
        }
        captureThread = null
        val file = currentFile
        currentFile = null
        val snapshotPeaks = synchronized(peakLock) { peaks.toList() }
        return if (file != null && file.isFile && file.length() > 0L) {
            CompletedRecording(file, durationMs.coerceAtLeast(0L), snapshotPeaks).also {
                lastCompleted = it
            }
        } else {
            file?.delete()
            null
        }
    }

    /** Backward-compatible stop returning only the saved audio file. */
    fun stop(): File? = stopWithDetails()?.file

    fun pause(): Boolean {
        if (!running.get()) return false
        if (pausedFlag.get()) return true
        activeDurationMs += SystemClock.elapsedRealtime() - activeSinceMs
        pausedFlag.set(true)
        lastAmplitude = 0
        return true
    }

    fun resume(): Boolean {
        if (!running.get()) return false
        if (!pausedFlag.get()) return true
        activeSinceMs = SystemClock.elapsedRealtime()
        pausedFlag.set(false)
        return true
    }

    fun level(): Int = if (running.get() && !pausedFlag.get()) lastAmplitude else 0

    fun cancel() {
        val worker = captureThread
        running.set(false)
        pausedFlag.set(false)
        if (worker != null && worker !== Thread.currentThread()) {
            try {
                worker.join(2_500L)
            } catch (_: InterruptedException) {
            }
        }
        captureThread = null
        lastCompleted = null
        synchronized(peakLock) {
            peaks.clear()
        }
        currentFile?.delete()
        currentFile = null
        lastAmplitude = 0
    }
}
