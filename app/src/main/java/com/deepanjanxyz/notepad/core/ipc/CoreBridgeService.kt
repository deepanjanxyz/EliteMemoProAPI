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
import com.deepanjanxyz.notepad.core.service.CompanionService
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
            return JSONArray()
                .put(WEB_CAPABILITY)
                .put(MEDIA_CAPTURE_CAPABILITY)
                .put(INSTALL_STATE_CAPABILITY)
                .put(WRITE_CAPABILITY)
                .toString()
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
                        "audio.start" -> {
                            val granted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                JSONObject().put("error", "permission").toString()
                            } else {
                                val reason = AudioRecordingService.startAndAwait(this@CoreBridgeService)
                                if (reason == null) {
                                    JSONObject().put("recording", true).toString()
                                } else {
                                    try {
                                        AudioRecordingService.stop(this@CoreBridgeService)
                                    } catch (_: Exception) {
                                    }
                                    JSONObject().put("error", reason).toString()
                                }
                            }
                        }

                        "audio.stop" -> {
                            val completed = AudioRecorder.stopWithDetails()
                            AudioRecordingService.stop(this@CoreBridgeService)
                            val hasMicPermission = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                            if (completed == null) {
                                JSONObject()
                                    .put("error", if (!hasMicPermission) "permission_revoked" else "Nothing was recorded.")
                                    .toString()
                            } else {
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    this@CoreBridgeService,
                                    "${packageName}.captures",
                                    completed.file
                                )
                                grantUriPermission(
                                    "com.deepanjanxyz.notepad",
                                    uri,
                                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                                val peaksArray = org.json.JSONArray()
                                completed.peaks.forEach { peaksArray.put(it) }
                                JSONObject()
                                    .put("uri", uri.toString())
                                    .put("mime", "audio/mp4")
                                    .put("bytes", completed.file.length())
                                    .put("durationMs", completed.durationMs)
                                    .put("peaks", peaksArray)
                                    .apply {
                                        if (!hasMicPermission) put("warning", "permission_revoked")
                                    }
                                    .toString()
                            }
                        }

                        "audio.pause" -> JSONObject()
                            .put("paused", AudioRecorder.pause())
                            .toString()

                        "audio.resume" -> JSONObject()
                            .put("resumed", AudioRecorder.resume())
                            .toString()

                        "audio.level" -> {
                            val hasMicPermission = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                            val amp = AudioRecorder.level()
                            JSONObject()
                                .put("level", amp)
                                .put("normalized", (amp / 32_767f).coerceIn(0f, 1f).toDouble())
                                .put("recording", AudioRecorder.isRecording)
                                .put("paused", AudioRecorder.isPaused)
                                .put("permission", hasMicPermission)
                                .toString()
                        }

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
                        if (webServer.isRunning) {
                            webServer.address()
                        } else {
                            val url = webServer.start()
                            CompanionService.acquire(this@CoreBridgeService)
                            url
                        }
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
                    val started = runCatching {
                        if (webServer.isRunning) {
                            webServer.address()
                        } else {
                            val url = webServer.start()
                            CompanionService.acquire(this@CoreBridgeService)
                            url
                        }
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

                ACTION_STATUS -> {
                    if (webServer.isRunning) {
                        webNotes.editEnabled = true
                        webNotes.onTitleEdit = { noteId, title -> forwardTitleEdit(session, noteId, title) }
                        webServer.writeHandler = { p -> forwardWrite(session, p) }
                    }
                    val liveUrl = if (webServer.isRunning) webServer.address() else ""
                    replyCapability(session, name, validRequestId, STATUS_OK, statusPayload(liveUrl))
                }

                ACTION_UPDATE_NOTES -> {
                    webNotes.replaceAll(payload.optString("notes"))
                    if (webServer.isRunning) {
                        webNotes.editEnabled = true
                        webNotes.onTitleEdit = { noteId, title -> forwardTitleEdit(session, noteId, title) }
                        webServer.writeHandler = { p -> forwardWrite(session, p) }
                    }
                    val liveUrl = if (webServer.isRunning) webServer.address() else ""
                    replyCapability(session, name, validRequestId, STATUS_OK, statusPayload(liveUrl))
                }

                ACTION_STOP -> {
                    webServer.stop()
                    CompanionService.release(this@CoreBridgeService)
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
                // A download outlives the tap that started it, so the process has to stay up
                // until it finishes, not only while Elite Memo Pro is in front.
                CompanionService.acquire(this@CoreBridgeService)
                try {
                    releaseInstaller.install(validUrl, validLabel) { progress ->
                        replyCapability(
                            session,
                            INSTALL_STATE_CAPABILITY,
                            validRequestId,
                            STATUS_OK,
                            installProgressPayload(progress)
                        )
                    }
                    session.callback.onInstallPrompted(validRequestId, validLabel)
                } catch (exception: InstallPermissionRequiredException) {
                    notifyError(
                        session,
                        validRequestId,
                        ERROR_INSTALL,
                        INSTALL_PERMISSION_REQUIRED
                    )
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
                    CompanionService.release(this@CoreBridgeService)
                    requestSlots.release()
                }
            }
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

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == BIND_ACTION) binder else null

    override fun onUnbind(intent: Intent?): Boolean {
        sessions.disconnectAll()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        sessions.disconnectAll()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun forwardTitleEdit(
        session: ActiveBridgeSession,
        noteId: String,
        title: String
    ): Boolean = try {
        val payload = JSONObject().put("id", noteId).put("title", title).toString()
        session.callback.onCapabilityResult(WEB_NOTE_CAPABILITY, "", STATUS_OK, payload)
        true
    } catch (exception: RemoteException) {
        android.util.Log.w(TAG, "The connected Pro client is no longer available.")
        false
    }

    /** Sends a write to the app and blocks this client thread until it answers. */
    private fun forwardWrite(session: ActiveBridgeSession, payloadJson: String): String? {
        val requestId = java.util.UUID.randomUUID().toString()
        val deferred = webWrites.register(requestId)
        return try {
            session.callback.onCapabilityResult(WRITE_CAPABILITY, requestId, STATUS_OK, payloadJson)
            kotlinx.coroutines.runBlocking { webWrites.await(requestId, deferred) }
        } catch (exception: RemoteException) {
            webWrites.fail(requestId, "Elite Memo Pro is not connected.")
            null
        }
    }

    private fun replyCapability(
        session: ActiveBridgeSession,
        capability: String,
        requestId: String,
        status: Int,
        payloadJson: String
    ) {
        try {
            session.callback.onCapabilityResult(capability, requestId, status, payloadJson)
        } catch (exception: RemoteException) {
            android.util.Log.w(TAG, "The connected Pro client is no longer available.")
        }
    }

    private fun configure(payload: JSONObject): String? {
        val port = payload.optInt("port", 0)
        if (port != 0) {
            if (port < WebUiCredentials.MIN_PORT || port > WebUiCredentials.MAX_PORT) {
                return "Choose a port between ${WebUiCredentials.MIN_PORT} and " +
                    "${WebUiCredentials.MAX_PORT}."
            }
            webCredentials.setPort(port)
        }
        val password = payload.optString("password")
        if (password.isNotEmpty()) {
            if (password.length < WebUiCredentials.MIN_PASSWORD_LENGTH) {
                return "The password needs at least " +
                    "${WebUiCredentials.MIN_PASSWORD_LENGTH} characters."
            }
            webCredentials.setPassword(password)
        }
        if (!webCredentials.hasPassword()) {
            return "Set a password before sharing your notes."
        }
        return null
    }

    private fun errorPayload(message: String): String =
        JSONObject().put("error", message).toString()

    private fun statusPayload(url: String): String {
        val certStatus = webServer.certificateStatus()
        return JSONObject()
            .put("url", url)
            .put("running", webServer.isRunning)
            .put("hasPassword", webCredentials.hasPassword())
            .put("port", webCredentials.port())
            .put("assetsLoaded", webAssets.has(WebUiAssets.INDEX))
            .put("notes", webNotes.size)
            .put("fingerprint", certStatus.fingerprint)
            .put("httpsActive", certStatus.httpsActive)
            .put("certValid", certStatus.isCaValid)
            .put("certExpiresAt", certStatus.notAfter)
            .toString()
    }

    private fun installProgressPayload(progress: InstallProgress): String =
        JSONObject()
            .put("stage", progress.stage)
            .put("bytes", progress.bytes)
            .put("total", progress.total)
            .put("path", progress.path)
            .toString()

    private fun verifyCaller(uid: Int) =
        callerVerifier.verifyCallingUid(uid)
            ?: throw SecurityException("Caller must be Elite Memo Pro signed with Core's certificate.")

    private fun parseHeaders(headersJson: String): Map<String, String> {
        require(headersJson.length <= NetworkCapabilityPolicy.MAX_HEADERS_LENGTH) {
            "Request headers are too large."
        }
        val json = try {
            JSONObject(headersJson)
        } catch (exception: JSONException) {
            throw IllegalArgumentException("Request headers must be a JSON object.", exception)
        }
        val headers = mutableMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            val value = json.opt(name)
            require(value is String) { "HTTP header values must be strings." }
            headers[name] = value
        }
        return headers
    }

    private fun notifyError(
        session: ActiveBridgeSession,
        requestId: String,
        code: Int,
        message: String
    ) {
        try {
            session.callback.onError(requestId, code, message)
        } catch (exception: RemoteException) {
            android.util.Log.w(TAG, "The connected Pro client is no longer available.")
        }
    }

    private companion object {
        const val BIND_ACTION = "com.deepanjanxyz.notepad.core.BIND_CORE"
        const val TAG = "CoreBridgeService"
        const val MAX_CONCURRENT_REQUESTS = 4
        const val WEB_CAPABILITY = "web.ui"
        const val WEB_NOTE_CAPABILITY = "web.note.title"
        const val MEDIA_CAPTURE_CAPABILITY = "media.capture"
        const val WRITE_CAPABILITY = "notes.write"
        const val WRITE_RESULT_CAPABILITY = "notes.write.result"
        const val INSTALL_STATE_CAPABILITY = "install.state"
        const val INSTALL_PERMISSION_REQUIRED = "install.permission_required"
        const val STATUS_OK = 0
        const val ACTION_SHARE = "share"
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_STATUS = "status"
        const val ACTION_UPDATE_NOTES = "update_notes"
    }
}
