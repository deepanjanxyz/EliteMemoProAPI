package com.deepanjanxyz.notepad.core.ipc

import android.os.IBinder
import android.os.RemoteException
import com.deepanjanxyz.notepad.core.domain.ipc.TrustedCallerIdentity
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveBridgeSession(
    val id: String,
    val callerUid: Int,
    val identity: TrustedCallerIdentity,
    val callback: ICoreCallback
)

class BridgeSessionRegistry {
    private val lock = Any()
    private val sessions = mutableMapOf<String, RegisteredSession>()
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Throws(RemoteException::class)
    fun connect(
        callerUid: Int,
        identity: TrustedCallerIdentity,
        callback: ICoreCallback
    ): String {
        val id = UUID.randomUUID().toString()
        val callbackBinder = callback.asBinder()
        val deathRecipient = IBinder.DeathRecipient {
            remove(id, unlink = false)
        }
        synchronized(lock) {
            callbackBinder.linkToDeath(deathRecipient, 0)
            sessions[id] = RegisteredSession(
                session = ActiveBridgeSession(id, callerUid, identity, callback),
                callbackBinder = callbackBinder,
                deathRecipient = deathRecipient
            )
            publishConnectionState()
        }
        return id
    }

    fun find(
        id: String,
        callerUid: Int,
        identity: TrustedCallerIdentity
    ): ActiveBridgeSession? = synchronized(lock) {
        sessions[id]?.session?.takeIf {
            it.callerUid == callerUid && it.identity == identity
        }
    }

    fun disconnect(id: String, callerUid: Int) {
        val registered = synchronized(lock) {
            sessions[id]?.takeIf { it.session.callerUid == callerUid }?.also {
                sessions.remove(id)
                publishConnectionState()
            }
        } ?: return
        registered.callbackBinder.unlinkToDeath(registered.deathRecipient, 0)
    }

    fun disconnectAll() {
        val removed = synchronized(lock) {
            sessions.values.toList().also {
                sessions.clear()
                publishConnectionState()
            }
        }
        removed.forEach { it.callbackBinder.unlinkToDeath(it.deathRecipient, 0) }
    }

    private fun remove(id: String, unlink: Boolean) {
        val registered = synchronized(lock) {
            sessions.remove(id)?.also { publishConnectionState() }
        } ?: return
        if (unlink) registered.callbackBinder.unlinkToDeath(registered.deathRecipient, 0)
    }

    private fun publishConnectionState() {
        _connected.value = sessions.isNotEmpty()
    }

    private data class RegisteredSession(
        val session: ActiveBridgeSession,
        val callbackBinder: IBinder,
        val deathRecipient: IBinder.DeathRecipient
    )
}
