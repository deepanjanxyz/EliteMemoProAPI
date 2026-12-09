package com.deepanjanxyz.notepad.core.domain.ipc

import org.junit.Assert.assertThrows
import org.junit.Test

class NetworkCapabilityPolicyTest {
    @Test
    fun acceptsBoundedHttpsRequests() {
        NetworkCapabilityPolicy.validate(
            NetworkRequest(
                requestId = "request-1",
                url = "https://api.example.test/v1",
                method = "POST",
                headers = mapOf("Accept" to "application/json"),
                body = byteArrayOf(1, 2, 3)
            )
        )
    }

    @Test
    fun rejectsCleartextUrlsAndEmbeddedCredentials() {
        assertThrows(IllegalArgumentException::class.java) {
            NetworkCapabilityPolicy.validate(request(url = "http://example.test/"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NetworkCapabilityPolicy.validate(request(url = "https://user:pass@example.test/"))
        }
    }

    @Test
    fun rejectsUnsafeMethodsHeadersAndOversizedBodies() {
        assertThrows(IllegalArgumentException::class.java) {
            NetworkCapabilityPolicy.validate(request(method = "TRACE"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NetworkCapabilityPolicy.validate(
                request(headers = mapOf("Content-Length" to "1"))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            NetworkCapabilityPolicy.validate(
                request(body = ByteArray(NetworkCapabilityPolicy.MAX_REQUEST_BODY_BYTES + 1))
            )
        }
    }

    private fun request(
        url: String = "https://example.test/",
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray = byteArrayOf()
    ) = NetworkRequest(
        requestId = "request-1",
        url = url,
        method = method,
        headers = headers,
        body = body
    )
}
