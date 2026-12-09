package com.deepanjanxyz.notepad.core.ipc

import com.deepanjanxyz.notepad.core.domain.ipc.NetworkCapabilityPolicy
import com.deepanjanxyz.notepad.core.domain.ipc.NetworkRequest
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject

data class NetworkCapabilityResponse(
    val statusCode: Int,
    val headersJson: String,
    val body: ByteArray
)

class NetworkCapabilityExecutor {
    fun execute(request: NetworkRequest): NetworkCapabilityResponse {
        NetworkCapabilityPolicy.validate(request)
        val connection = URL(request.url).openConnection() as HttpsURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.requestMethod = request.method
        request.headers.forEach(connection::setRequestProperty)

        try {
            if (request.method == "POST" || request.method == "PUT") {
                connection.doOutput = true
                connection.outputStream.use { it.write(request.body) }
            }
            val statusCode = connection.responseCode
            val headersJson = responseHeadersJson(connection)
            if (headersJson.length > NetworkCapabilityPolicy.MAX_HEADERS_LENGTH) {
                throw IOException("Network response headers are too large.")
            }
            val responseStream = if (statusCode >= 400) {
                connection.errorStream
            } else {
                connection.inputStream
            }
            val body = responseStream?.use(::readBounded)
                ?: byteArrayOf()
            return NetworkCapabilityResponse(statusCode, headersJson, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun responseHeadersJson(connection: HttpsURLConnection): String =
        JSONObject().apply {
            var totalLength = 0
            var headerCount = 0
            connection.headerFields.forEach { (name, values) ->
                if (name != null && values != null) {
                    headerCount++
                    totalLength += name.length + values.sumOf(String::length)
                    if (
                        headerCount > NetworkCapabilityPolicy.MAX_HEADERS_COUNT ||
                        totalLength > NetworkCapabilityPolicy.MAX_HEADERS_LENGTH
                    ) {
                        throw IOException("Network response headers are too large.")
                    }
                    put(name, JSONArray(values))
                }
            }
        }.toString()

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > NetworkCapabilityPolicy.MAX_RESPONSE_BODY_BYTES) {
                throw IOException("Network response body is too large.")
            }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
    }
}
