package com.deepanjanxyz.notepad.core.domain.ipc

import java.net.URI
import java.net.URISyntaxException

data class NetworkRequest(
    val requestId: String,
    val url: String,
    val method: String,
    val headers: Map<String, String>,
    val body: ByteArray
)

object NetworkCapabilityPolicy {
    const val MAX_REQUEST_ID_LENGTH = 128
    const val MAX_URL_LENGTH = 4_096
    const val MAX_HEADERS_COUNT = 64
    const val MAX_HEADERS_LENGTH = 16_384
    const val MAX_REQUEST_BODY_BYTES = 256 * 1_024
    const val MAX_RESPONSE_BODY_BYTES = 512 * 1_024

    private val requestIdPattern = Regex("[A-Za-z0-9._:-]{1,$MAX_REQUEST_ID_LENGTH}")
    private val headerNamePattern = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    private val supportedMethods = setOf("GET", "POST", "PUT", "DELETE")
    private val forbiddenHeaders = setOf(
        "connection",
        "content-length",
        "host",
        "proxy-authorization",
        "transfer-encoding",
        "upgrade"
    )

    fun validate(request: NetworkRequest) {
        require(request.requestId.matches(requestIdPattern)) { "Invalid request ID." }
        require(request.url.length in 1..MAX_URL_LENGTH) { "Invalid URL length." }
        val uri = try {
            URI(request.url)
        } catch (exception: URISyntaxException) {
            throw IllegalArgumentException("Invalid network URL.", exception)
        }
        require(uri.scheme?.equals("https", ignoreCase = true) == true) {
            "Network capability supports HTTPS URLs only."
        }
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null) {
            "Network URL must have a host and must not contain credentials or a fragment."
        }

        require(request.method in supportedMethods) { "Unsupported HTTP method." }
        require(request.headers.size <= MAX_HEADERS_COUNT) { "Too many request headers." }
        var headersLength = 0
        request.headers.forEach { (name, value) ->
            require(name.matches(headerNamePattern)) { "Invalid HTTP header name." }
            require(name.lowercase() !in forbiddenHeaders) { "Restricted HTTP header." }
            require('\r' !in value && '\n' !in value) { "Invalid HTTP header value." }
            headersLength += name.length + value.length
        }
        require(headersLength <= MAX_HEADERS_LENGTH) { "Request headers are too large." }
        require(request.body.size <= MAX_REQUEST_BODY_BYTES) { "Request body is too large." }
        require(request.method in setOf("POST", "PUT") || request.body.isEmpty()) {
            "This HTTP method must not include a body."
        }
    }
}
