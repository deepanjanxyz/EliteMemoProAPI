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
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.PROTOCOL_VERSION
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONException
import org.json.JSONObject

class CoreBridgeService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestSlots = Semaphore(MAX_CONCURRENT_REQUESTS)
    private lateinit var callerVerifier: CallerCertificateVerifier
    private lateinit var sessions: BridgeSessionRegistry
    private lateinit var releaseInstaller: ReleaseInstaller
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
            return sessions.connect(
                callerUid,
                identity,
                requireNotNull(callback) { "A callback is required to establish a session." }
            )
        }

        override fun disconnect(sessionId: String?) {
            val callerUid = Binder.getCallingUid()
            val identity = verifyCaller(callerUid)
            val validSessionId = requireNotNull(sessionId) { "A session ID is required." }
            val session = sessions.find(validSessionId, callerUid, identity)
                ?: throw SecurityException("No active session for this caller.")
            sessions.disconnect(session.id, callerUid)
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

    override fun onCreate() {
        super.onCreate()
        val container = (application as CoreApplication).container
        callerVerifier = container.callerCertificateVerifier
        sessions = container.bridgeSessions
        releaseInstaller = container.releaseInstaller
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
    }
}
