package com.deepanjanxyz.notepad.core.webui

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Carries a write from the browser to Elite Memo Pro and waits for its answer.
 *
 * The companion owns no data, so a write is only a request: it is handed to the app over the
 * callback and the reply arrives on `notes.write.result` with the same request id.
 */
class WebUiWriteBridge {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

    fun register(requestId: String): CompletableDeferred<String> {
        val deferred = CompletableDeferred<String>()
        pending[requestId] = deferred
        return deferred
    }

    fun complete(requestId: String, payloadJson: String) {
        pending.remove(requestId)?.complete(payloadJson)
    }

    fun fail(requestId: String, reason: String) {
        pending.remove(requestId)?.complete(ERROR_PREFIX + reason)
    }

    fun clear() {
        pending.keys.toList().forEach { key ->
            pending.remove(key)?.complete(ERROR_PREFIX + "The session ended.")
        }
    }

    suspend fun await(requestId: String, deferred: CompletableDeferred<String>): String =
        withTimeoutOrNull(TIMEOUT_MS) { deferred.await() }
            ?: ERROR_PREFIX + "Elite Memo Pro did not answer in time."

    companion object {
        const val ERROR_PREFIX = "!error:"
        private const val TIMEOUT_MS = 8_000L
    }
}
