package com.deepanjanxyz.notepad.core.media

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.FileProvider
import java.io.File
import org.json.JSONObject

/**
 * The only screen in the companion. It exists because Android will not grant a dangerous
 * permission or open the camera without one: it asks, runs the capture, and reports back.
 */
class MediaPromptActivity : Activity() {
    private var requestId: String = ""
    private var kind: String = ""
    private var permission: String? = null
    private var durationMs: Long = DEFAULT_DURATION_MS
    private var target: File? = null
    private var recorder: MediaRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isCallerTrusted()) {
            finish()
            return
        }
        requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
        kind = intent.getStringExtra(EXTRA_KIND).orEmpty()
        permission = intent.getStringExtra(EXTRA_PERMISSION)
        durationMs = intent.getLongExtra(EXTRA_DURATION_MS, DEFAULT_DURATION_MS)
        if (kind.isEmpty()) {
            finish()
            return
        }
        holdWakeLock()
        when (kind) {
            KIND_BATTERY -> askBatteryExemption()
            KIND_PERMISSION -> askPermission()
            KIND_PHOTO -> launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE), CAPTURE_REQUEST)
            KIND_VIDEO -> launch(Intent(MediaStore.ACTION_VIDEO_CAPTURE), CAPTURE_REQUEST)
            KIND_AUDIO -> startRecording()
            KIND_START_AUDIO -> startForegroundAudioService()
            else -> reply(JSONObject().put("error", "Unknown capture kind.").toString())
        }
    }

    /** Asks the system to stop killing this app while it works in the background. */
    private fun askBatteryExemption() {
        val power = getSystemService(POWER_SERVICE) as? PowerManager
        if (power != null && power.isIgnoringBatteryOptimizations(packageName)) {
            return reply(JSONObject().put("granted", true).toString())
        }
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(android.net.Uri.parse("package:$packageName"))
        if (request.resolveActivity(packageManager) == null) {
            return reply(JSONObject().put("granted", false).toString())
        }
        startActivityForResult(request, BATTERY_REQUEST)
    }

    private fun holdWakeLock() {
        val power = getSystemService(POWER_SERVICE) as? PowerManager ?: return
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EliteMemoProApi:capture")
        lock.setReferenceCounted(false)
        lock.acquire(CAPTURE_WAKE_LOCK_MS)
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) lock.release()
        wakeLock = null
    }

    private fun askPermission() {
        val name = permission ?: return reply(JSONObject().put("error", "No permission named.").toString())
        if (checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) {
            return reply(JSONObject().put("granted", true).toString())
        }
        requestPermissionNow(name)
    }

    /**
     * Asks once the window is attached to the window manager.
     *
     * On several Android versions a request made straight from `onCreate` on a translucent
     * activity is dropped before the activity has a window, so the dialog never appears.
     * Posting it to the decor view guarantees there is a visible host for the prompt.
     */
    private fun requestPermissionNow(name: String) {
        permission = name
        window.decorView.post {
            if (isFinishing || isDestroyed) return@post
            if (checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) {
                // The grant can land while this block is still queued. A plain permission
                // request answers with the grant, but an audio request still has to record,
                // otherwise the caller is told it may record and never gets a file.
                when (kind) {
                    KIND_PERMISSION -> reply(JSONObject().put("granted", true).toString())
                    KIND_START_AUDIO -> startForegroundAudioService()
                    else -> startRecording()
                }
            } else {
                requestPermissions(arrayOf(name), PERMISSION_REQUEST)
            }
        }
    }

    private fun launch(intent: Intent, requestCode: Int) {
        val file = File(cacheDir, "capture-${System.currentTimeMillis()}")
        target = file
        val uri: Uri = FileProvider.getUriForFile(this, "${packageName}.captures", file)
        intent.putExtra(MediaStore.EXTRA_OUTPUT, uri)
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivityForResult(intent, requestCode)
    }

    @Suppress("DEPRECATION")
    private fun startRecording() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionNow(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        val file = File(cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        target = file
        val media = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            MediaRecorder()
        }
        recorder = media
        media.setAudioSource(MediaRecorder.AudioSource.MIC)
        media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        media.setOutputFile(file.absolutePath)
        media.prepare()
        media.start()
        window.decorView.postDelayed({ stopRecording() }, durationMs)
    }

    private fun startForegroundAudioService() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionNow(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        window.decorView.post {
            if (isFinishing || isDestroyed) return@post
            Thread({
                val reason = AudioRecordingService.startAndAwait(this)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (reason == null) {
                        reply(
                            JSONObject()
                                .put("granted", true)
                                .put("recording", true)
                                .toString()
                        )
                    } else {
                        reply(
                            JSONObject()
                                .put("granted", true)
                                .put("recording", false)
                                .put("error", reason)
                                .toString()
                        )
                    }
                }
            }, "EliteMemoStartAudioFg").start()
        }
    }

    private fun stopRecording() {
        val media = recorder ?: return
        recorder = null
        try {
            media.stop()
        } catch (exception: RuntimeException) {
            // Stopping a recorder that never started throws; the file is simply empty.
        }
        media.release()
        respondWithFile("audio/mp4")
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION_REQUEST) return
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (kind == KIND_AUDIO && granted) {
            startRecording()
            return
        }
        if (kind == KIND_START_AUDIO && granted) {
            startForegroundAudioService()
            return
        }
        val requested = permissions.firstOrNull() ?: permission
        val permanentlyDenied = !granted && requested != null &&
            !shouldShowRequestPermissionRationale(requested)
        reply(
            JSONObject()
                .put("granted", granted)
                .put("permanentlyDenied", permanentlyDenied)
                .toString()
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == BATTERY_REQUEST) {
            val power = getSystemService(POWER_SERVICE) as? PowerManager
            val granted = power?.isIgnoringBatteryOptimizations(packageName) ?: false
            return reply(JSONObject().put("granted", granted).toString())
        }
        if (requestCode != CAPTURE_REQUEST) return
        if (resultCode != RESULT_OK) {
            return reply(JSONObject().put("cancelled", true).toString())
        }
        respondWithFile(if (kind == KIND_VIDEO) "video/mp4" else "image/jpeg")
    }

    /**
     * Audio and video are handed over as a content URI with a read grant, not as base64: a
     * binder reply is capped near 1 MB, which a real recording exceeds within seconds. The
     * caller copies the bytes while the grant is alive, so nothing is re-encoded or lost.
     */
    private fun respondWithFile(mime: String) {
        val file = target
        if (file == null || !file.exists() || file.length() == 0L) {
            return reply(JSONObject().put("error", "Nothing was captured.").toString())
        }
        if (file.length() > INLINE_LIMIT_BYTES) {
            val uri = FileProvider.getUriForFile(this, "${packageName}.captures", file)
            grantUriPermission(
                TARGET_PACKAGE,
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            return reply(
                JSONObject()
                    .put("mime", mime)
                    .put("uri", uri.toString())
                    .put("bytes", file.length())
                    .toString()
            )
        }
        val encoded = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        file.delete()
        reply(
            JSONObject()
                .put("mime", mime)
                .put("base64", encoded)
                .toString()
        )
    }

    /**
     * Only Elite Memo Pro may drive this screen. It is exported so the app can start it from
     * the foreground - a background service may not - and the certificate is checked here.
     */
    private fun isCallerTrusted(): Boolean {
        val caller = callingPackage ?: return false
        if (caller != TARGET_PACKAGE) return false
        val theirs = signerDigests(caller) ?: return false
        val ours = signerDigests(packageName) ?: return false
        return theirs == ours
    }

    @Suppress("DEPRECATION")
    private fun signerDigests(packageName: String): Set<String>? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }.orEmpty()
        signatures.mapTo(mutableSetOf()) { signature ->
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { byte -> "%02X".format(byte) }
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun reply(payload: String) {
        releaseWakeLock()
        if (requestId.isNotEmpty()) MediaBridge.complete(requestId, payload)
        setResult(RESULT_OK, Intent().putExtra(RESULT_PAYLOAD, payload))
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        recorder?.let { media ->
            try {
                media.release()
            } catch (exception: RuntimeException) {
                // Already released.
            }
        }
        recorder = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_REQUEST_ID = "request_id"
        const val EXTRA_KIND = "kind"
        const val EXTRA_PERMISSION = "permission"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val KIND_PERMISSION = "permission"
        const val KIND_PHOTO = "photo"
        const val KIND_VIDEO = "video"
        const val KIND_AUDIO = "audio"
        const val KIND_START_AUDIO = "start_audio"
        const val KIND_BATTERY = "battery"
        const val RESULT_PAYLOAD = "payload"
        private const val PERMISSION_REQUEST = 41
        private const val CAPTURE_REQUEST = 42
        private const val DEFAULT_DURATION_MS = 30_000L
        private const val BATTERY_REQUEST = 43
        private const val CAPTURE_WAKE_LOCK_MS = 10L * 60L * 1_000L
        private const val INLINE_LIMIT_BYTES = 512L * 1_024L
        private const val TARGET_PACKAGE = "com.deepanjanxyz.notepad"

        fun intent(context: Context, requestId: String, kind: String, permission: String?, durationMs: Long): Intent =
            Intent(context, MediaPromptActivity::class.java)
                .putExtra(EXTRA_REQUEST_ID, requestId)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_PERMISSION, permission)
                .putExtra(EXTRA_DURATION_MS, durationMs)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
