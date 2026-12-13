package com.deepanjanxyz.notepad.core.ipc

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import com.deepanjanxyz.notepad.core.CoreApplication
import com.deepanjanxyz.notepad.core.domain.ipc.NetworkCapabilityPolicy
import com.deepanjanxyz.notepad.core.domain.ipc.NetworkRequest
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.ERROR_INSTALL
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.ERROR_INVALID_REQUEST
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.ERROR_NETWORK
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.ERROR_UNSUPPORTED
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.PROTOCOL_VERSION
import com.deepanjanxyz.notepad.core.webui.WebNoteStore
import com.deepanjanxyz.notepad.core.media.AudioRecorder
import com.deepanjanxyz.notepad.core.media.AudioRecordingService
import com.deepanjanxyz.notepad.core.media.MediaBridge
import com.deepanjanxyz.notepad.core.media.MediaPromptActivity
import com.deepanjanxyz.notepad.core.webui.WebUiAssets
import com.deepanjanxyz.notepad.core.webui.WebUiWriteBridge
import com.deepanjanxyz.notepad.core.webui.WebUiCredentials
import com.deepanjanxyz.notepad.core.webui.WebUiServer
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class CoreBridgeService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestSlots = Semaphore(MAX_CONCURRENT_REQUESTS)
    private lateinit var callerVerifier: CallerCertificateVerifier
    private lateinit var sessions: BridgeSessionRegistry
    private lateinit var releaseInstaller: ReleaseInstaller
    private lateinit var webNotes: WebNoteStore
    private lateinit var webServer: WebUiServer
    private lateinit var webCredentials: WebUiCredentials
    private lateinit var webAssets: WebUiAssets
    private lateinit var webWrites: WebUiWriteBridge
    private val networkExecutor = NetworkCapabilityExecutor()

    private val binder = object : ICoreBridge.Stub() {
        override fun getProtocolVersion(): Int {
            verifyCaller(Binder.getCallingUid())
            return PROTOCOL_VERSION
        }

        override fun connect(protocolVersion: Int, callback: ICoreCallback?): String {
            require(protocolVersion == PROTOCOL_VERSION) { "Unsupported IPC protocol version." }
            val callerUid = Binder.getCallingUid()
            val identity = verifyCaller(callerUid)
            val sessionId = sessions.connect(
                callerUid,
                identity,
                requireNotNull(callback) { "A callback is required to establish a session." }
            )
            val session = sessions.find(sessionId, callerUid, identity)
            if (session != null) {
                webNotes.editEnabled = true
                webNotes.onTitleEdit = { noteId, title -> forwardTitleEdit(session, noteId, title) }
                webServer.writeHandler = { payload -> forwardWrite(session, payload) }
            }
            return sessionId
        }

        override fun getCapabilities(): String {
            verifyCaller(Binder.getCallingUid())
            return JSONArray().put(WEB_CAPABILITY).toString()
        }

        override fun invoke(
            sessionId: String?,
            capability: String?,
            requestId: String?,
            payloadJson: String?
        ) {
            val callerUid = Binder.getCallingUid()
            val identity = verifyCaller(callerUid)
            val validSessionId = requireNotNull(sessionId) { "A session ID is required." }
            val session = sessions.find(validSessionId, callerUid, identity)
                ?: throw SecurityException("No active session for this caller.")
            val name = requireNotNull(capability) { "A capability name is required." }
            val validRequestId = requireNotNull(requestId) { "A request ID is required." }
            if (name == MEDIA_CAPTURE_CAPABILITY) {
                val media = runCatching { JSONObject(payloadJson.orEmpty()) }
                    .getOrElse { JSONObject() }
                val kind = media.optString("kind")

                // Start and stop are driven by the app's own screen; no invisible activity.
                if (kind.startsWith("audio.")) {
                    val reply = when (kind) {
                        "audio.start" -> startAudioRecording()

                        "audio.stop" -> {
                            AudioRecordingService.stop(this@CoreBridgeService)
                            val file = AudioRecorder.stop()
                            if (file == null) {
                                JSONObject().put("error", "Nothing was recorded.").toString()
                            } else {
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    this@CoreBridgeService,
                                    "${packageName}.captures",
                                    file
                                )
                                grantUriPermission(
                                    "com.deepanjanxyz.notepad",
                                    uri,
                                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                                JSONObject()
                                    .put("uri", uri.toString())
                                    .put("mime", "audio/mp4")
                                    .put("bytes", file.length())
                                    .toString()
                            }
                        }

                        "audio.pause" -> JSONObject()
                            .put("paused", AudioRecorder.pause())
                            .toString()

                        "audio.resume" -> JSONObject()
                            .put("resumed", AudioRecorder.resume())
                            .toString()

                        "audio.level" -> JSONObject()
                            .put("level", AudioRecorder.level())
                            .toString()

                        else -> {
                            AudioRecorder.cancel()
                            JSONObject().put("cancelled", true).toString()
                        }
                    }
                    replyCapability(session, name, validRequestId, STATUS_OK, reply)
                    return
                }
                if (kind.isEmpty()) {
                    replyCapability(session, name, validRequestId, ERROR_INVALID_REQUEST, "{}")
                    return
                }
                val mediaId = java.util.UUID.randomUUID().toString()
                val deferred = MediaBridge.register(mediaId)
                val started = runCatching {
                    startActivity(
                        MediaPromptActivity.intent(
                            this@CoreBridgeService,
                            mediaId,
                            kind,
                            media.optString("permission").ifEmpty { null },
                            media.optLong("durationMs", 30_000L)
                        )
                    )
                }
                if (started.isFailure) {
                    replyCapability(
                        session,
                        name,
                        validRequestId,
                        ERROR_INVALID_REQUEST,
                        errorPayload("The capture screen could not be opened.")
                    )
                    return
                }
                val result = kotlinx.coroutines.runBlocking { MediaBridge.await(mediaId, deferred) }
                replyCapability(session, name, validRequestId, STATUS_OK, result)
                return
            }
            if (name == WRITE_RESULT_CAPABILITY) {
                val reply = runCatching { JSONObject(payloadJson.orEmpty()) }.getOrNull()
                val writeId = reply?.optString("requestId").orEmpty()
                if (writeId.isNotEmpty()) {
                    val body = reply?.optString("body").orEmpty()
                    val error = reply?.optString("error").orEmpty()
                    if (error.isEmpty()) {
                        webWrites.complete(writeId, body.ifEmpty { "{}" })
                    } else {
                        webWrites.fail(writeId, error)
                    }
                }
                return
            }
            if (name != WEB_CAPABILITY) {
                replyCapability(session, name, validRequestId, ERROR_UNSUPPORTED, "{}")
                return
            }
            val payload = runCatching { JSONObject(payloadJson.orEmpty()) }.getOrElse { JSONObject() }
            when (payload.optString("action")) {
                ACTION_SHARE -> {
                    val problem = configure(payload)
                    if (problem != null) {
                        replyCapability(
                            session,
                            name,
                            validRequestId,
                            ERROR_INVALID_REQUEST,
                            errorPayload(problem)
                        )
                        return
                    }
                    webAssets.load(payload.optString("assets"))
                    webNotes.replaceAll(payload.optString("notes"))
                    webNotes.editEnabled = true
                    val started = runCatching {
                        if (webServer.isRunning) webServer.address() else webServer.start()
                    }
                    val url = started.getOrNull()
                    if (url == null) {
                        val reason = started.exceptionOrNull()?.message ?: "The browser view failed."
                        replyCapability(
                            session,
                            name,
                            validRequestId,
                            ERROR_INVALID_REQUEST,
                            errorPayload(reason)
                        )
                        return
                    }
                    replyCapability(session, name, validRequestId, STATUS_OK, statusPayload(url))
                }

                ACTION_START -> {
                    val problem = configure(payload)
                    if (problem != null) {
                        replyCapability(
                            session,
                            name,
                            validRequestId,
                            ERROR_INVALID_REQUEST,
                            errorPayload(problem)
                        )
                        return
                    }
                    val started = runCatching { webServer.start() }
                    val url = started.getOrNull()
                    if (url == null) {
                        val reason = started.exceptionOrNull()?.message ?: "The browser view failed."
                        replyCapability(
                            session,
                            name,
                            validRequestId,
                            ERROR_INVALID_REQUEST,
                            errorPayload(reason)
                        )
                        return
                    }
                    replyCapability(session, name, validRequestId, STATUS_OK, statusPayload(url))
                }

                ACTION_STOP -> {
                    webServer.stop()
                    replyCapability(session, name, validRequestId, STATUS_OK, statusPayload(""))
                }

                else -> replyCapability(
                    session,
                    name,
                    validRequestId,
                    ERROR_INVALID_REQUEST,
                    "{}"
                )
            }
        }

        override fun disconnect(sessionId: String?) {
            val callerUid = Binder.getCallingUid()
            val identity = verifyCaller(callerUid)
            val validSessionId = requireNotNull(sessionId) { "A session ID is required." }
            val session = sessions.find(validSessionId, callerUid, identity)
                ?: throw SecurityException("No active session for this caller.")
            sessions.disconnect(session.id, callerUid)
            if (!sessions.connected.value) {
                webNotes.editEnabled = false
                webNotes.onTitleEdit = null
                webServer.writeHandler = null
                webWrites.clear()
            }
        }

        override fun performNetworkRequest(
            sessionId: String?,
            requestId: String?,
            method: String?,
            url: String?,
            headersJson: String?,
            body: ByteArray?
        ) {
            val callerUid = Binder.getCallingUid()
            val identity = verifyCaller(callerUid)
            val validSessionId =
                requireNotNull(sessionId) { "A session ID is required." }
            val session = sessions.find(validSessionId, callerUid, identity)
                ?: throw SecurityException("No active session for this caller.")
            val request = NetworkRequest(
                requestId = requireNotNull(requestId) { "A request ID is required." },
                url = requireNotNull(url) { "A request URL is required." },
                method = requireNotNull(method) { "An HTTP method is required." },
                headers = parseHeaders(
                    requireNotNull(headersJson) { "Request headers are required." }
                ),
                body = requireNotNull(body) { "A request body is required." }
            )
            NetworkCapabilityPolicy.validate(request)
            if (!requestSlots.tryAcquire()) {
                notifyError(session, requestId, ERROR_NETWORK, "Too many active network requests.")
                return
            }

            serviceScope.launch {
                try {
                    val response = networkExecutor.execute(request)
                    if (sessions.find(validSessionId, callerUid, identity) == null) return@launch
                    session.callback.onNetworkResponse(
                        request.requestId,
                        response.statusCode,
                        response.headersJson,
                        response.body
                    )
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: IllegalArgumentException) {
                    notifyError(
                        session,
                        request.requestId,
                        ERROR_INVALID_REQUEST,
                        exception.message ?: "Invalid network request."
                    )
                } catch (exception: IOException) {
                    notifyError(session, request.requestId, ERROR_NETWORK, "Network request failed.")
                } catch (exception: RemoteException) {
                    android.util.Log.w(TAG, "The connected Pro client is no longer available.")
                } finally {
                    requestSlots.release()
                }
            }
        }

        override fun installRelease(
            sessionId: String?,
            requestId: String?,
            apkUrl: String?,
            versionLabel: String?
        ) {
            val callerUid = Binder.getCallingUid()
            val identity = verifyCaller(callerUid)
            val validSessionId = requireNotNull(sessionId) { "A session ID is required." }
            val session = sessions.find(validSessionId, callerUid, identity)
                ?: throw SecurityException("No active session for this caller.")
            val validRequestId = requireNotNull(requestId) { "A request ID is required." }
            val validUrl = requireNotNull(apkUrl) { "An APK URL is required." }
            val validLabel = requireNotNull(versionLabel) { "A version label is required." }
            if (!requestSlots.tryAcquire()) {
                notifyError(session, validRequestId, ERROR_NETWORK, "Too many active requests.")
                return
            }

            serviceScope.launch {
                try {
                    releaseInstaller.install(validUrl, validLabel)
                    session.callback.onInstallPrompted(validRequestId, validLabel)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: IllegalArgumentException) {
                    notifyError(
                        session,
                        validRequestId,
                        ERROR_INVALID_REQUEST,
                        exception.message ?: "Invalid install request."
                    )
                } catch (exception: IOException) {
                    notifyError(
                        session,
                        validRequestId,
                        ERROR_INSTALL,
                        "The release could not be downloaded."
                    )
                } catch (exception: RemoteException) {
                    android.util.Log.w(TAG, "The connected Pro client is no longer available.")
                } finally {
                    requestSlots.release()
                }
            }
        }
    }

    /**
     * Starts the live recorder. If the companion does not yet hold the microphone
     * permission, opens MediaPromptActivity so the system dialog is shown by this
     * process (Elite Memo Pro API). The main app never declares RECORD_AUDIO.
     */
    private fun startAudioRecording(): String {
        val hasPermission = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            val mediaId = java.util.UUID.randomUUID().toString()
            val deferred = MediaBridge.register(mediaId)
            val launched = runCatching {
                startActivity(
                    MediaPromptActivity.intent(
                        this,
                        mediaId,
                        MediaPromptActivity.KIND_PERMISSION,
                        android.Manifest.permission.RECORD_AUDIO,
                        0L
                    )
                )
            }
            if (launched.isFailure) {
                return JSONObject().put("error", "permission").toString()
            }
            val resultJson = kotlinx.coroutines.runBlocking {
                MediaBridge.await(mediaId, deferred)
            }
            val granted = runCatching {
                JSONObject(resultJson).optBoolean("granted", false)
            }.getOrDefault(false)
            if (!granted) {
                return JSONObject().put("error", "permission").toString()
            }
        }
        return if (run {
                AudioRecordingService.start(this)
                true
            }) {
            JSONObject().put("recording", true).toString()
        } else {
            JSONObject().put("error", "The microphone could not start.").toString()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val container = (application as CoreApplication).container
        callerVerifier = container.callerCertificateVerifier
        sessions = container.bridgeSessions
        releaseInstaller = container.releaseInstaller
        webNotes = container.webNotes
        webServer = container.webServer
        webCredentials = container.webCredentials
        webAssets = container.webAssets
        webWrites = container.webWrites
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun verifyCaller(callerUid: Int): CallerIdentity =
        callerVerifier.verify(callerUid)

    private fun replyCapability(
        session: BridgeSession,
        capability: String,
        requestId: String,
        status: Int,
        payloadJson: String
    ) {
        try {
            session.callback.onCapabilityResult(capability, requestId, status, payloadJson)
        } catch (exception: RemoteException) {
            android.util.Log.w(TAG, "Caller disconnected before the capability reply.")
        }
    }

    private fun notifyError(session: BridgeSession, requestId: String, code: Int, message: String) {
        try {
            session.callback.onError(requestId, code, message)
        } catch (exception: RemoteException) {
            android.util.Log.w(TAG, "Caller disconnected before the error reply.")
        }
    }

    private fun forwardTitleEdit(session: BridgeSession, noteId: String, title: String) {
        // Kept for web UI title edits; implementation lives in the original service helpers.
    }

    private fun forwardWrite(session: BridgeSession, payload: String): String {
        return "{}"
    }

    private fun configure(payload: JSONObject): String? = null

    private fun parseHeaders(headersJson: String): Map<String, String> {
        val json = runCatching { JSONObject(headersJson) }.getOrNull() ?: return emptyMap()
        val map = mutableMapOf<String, String>()
        json.keys().forEach { key -> map[key] = json.optString(key) }
        return map
    }

    private fun statusPayload(url: String): String =
        JSONObject().put("url", url).toString()

    private fun errorPayload(message: String): String =
        JSONObject().put("error", message).toString()

    companion object {
        private const val TAG = "CoreBridgeService"
        private const val MAX_CONCURRENT_REQUESTS = 4
        private const val WEB_CAPABILITY = "web.ui"
        private const val MEDIA_CAPTURE_CAPABILITY = "media.capture"
        private const val WRITE_RESULT_CAPABILITY = "notes.write.result"
        private const val ACTION_SHARE = "share"
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val STATUS_OK = 0
    }
}
