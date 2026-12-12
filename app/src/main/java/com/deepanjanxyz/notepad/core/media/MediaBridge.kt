package com.deepanjanxyz.notepad.core.media

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Carries a camera, video or microphone request from the binder thread to the activity that
 * actually shows the system prompt, and hands the answer back.
 */
object MediaBridge {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

    fun register(requestId: String): CompletableDeferred<String> {
        val deferred = CompletableDeferred<String>()
        pending[requestId] = deferred
        return deferred
    }

    fun complete(requestId: String, payloadJson: String) {
        pending.remove(requestId)?.complete(payloadJson)
    }

    suspend fun await(requestId: String, deferred: CompletableDeferred<String>): String =
        withTimeoutOrNull(TIMEOUT_MS) { deferred.await() }
            ?: "{\"error\":\"The device did not answer in time.\"}"

    private const val TIMEOUT_MS = 120_000L
}
