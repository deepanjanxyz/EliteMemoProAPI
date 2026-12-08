package com.deepanjanxyz.notepad.core.ipc

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import com.deepanjanxyz.notepad.core.BuildConfig
import com.deepanjanxyz.notepad.core.CoreApplication
import com.deepanjanxyz.notepad.core.domain.ai.AiProviderException
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.ERROR_NOT_APPROVED
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.ERROR_NOT_CONFIGURED
import com.deepanjanxyz.notepad.core.ipc.ICoreBridge.ERROR_PROVIDER
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException

class CoreBridgeService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var certificateVerifier: CallerCertificateVerifier

    private val binder = object : ICoreBridge.Stub() {
        override fun getProtocolVersion(): Int {
            return PROTOCOL_VERSION
        }

        override fun generateText(requestId: String, prompt: String, callback: ICoreCallback) {
            val identity = certificateVerifier.verifyCallingUid(Binder.getCallingUid())
                ?: throw SecurityException("Calling application is not trusted.")
            require(requestId.isNotBlank()) { "requestId must not be blank." }
            require(prompt.isNotBlank() && prompt.length <= MAX_PROMPT_LENGTH) {
                "Prompt must contain between 1 and $MAX_PROMPT_LENGTH characters."
            }
            serviceScope.launch {
                try {
                    val container = (application as CoreApplication).container
                    if (!container.ipcAccessRepository.isApproved(identity)) {
                        notifyError(callback, requestId, ERROR_NOT_APPROVED, "Calling application has not been approved.")
                        return@launch
                    }
                    val response = container.generateText(prompt)
                    try {
                        callback.onComplete(requestId, response)
                    } catch (exception: RemoteException) {
                        android.util.Log.w(TAG, "The IPC client disconnected before receiving a response.")
                    }
                } catch (exception: AiProviderException) {
                    notifyError(callback, requestId, ERROR_PROVIDER, exception.message.orEmpty())
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: IllegalStateException) {
                    notifyError(callback, requestId, ERROR_NOT_CONFIGURED, exception.message.orEmpty())
                } catch (exception: IOException) {
                    notifyError(callback, requestId, ERROR_NOT_CONFIGURED, "Core settings could not be read.")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        certificateVerifier = CallerCertificateVerifier(
            this,
            BuildConfig.TRUSTED_CALLER_CERTIFICATES.split(",")
                .map(String::trim)
                .filter(String::isNotEmpty)
                .toSet()
        )
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun notifyError(
        callback: ICoreCallback,
        requestId: String,
        code: Int,
        message: String
    ) {
        try {
            callback.onError(requestId, code, message)
        } catch (exception: RemoteException) {
            android.util.Log.w(TAG, "The IPC client disconnected before receiving an error.")
        }
    }

    private companion object {
        const val PROTOCOL_VERSION = 1
        const val MAX_PROMPT_LENGTH = 32_000
        const val TAG = "CoreBridgeService"
    }
}
