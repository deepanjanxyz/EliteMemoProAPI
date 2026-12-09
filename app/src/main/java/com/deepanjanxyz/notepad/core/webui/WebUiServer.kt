package com.deepanjanxyz.notepad.core.webui

import android.content.Context
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Serves the browser view of the notes over the local network.
 *
 * Only the snapshot Elite Memo Pro published is readable here, and the only write it accepts is
 * a title edit, which is forwarded back to the phone app. The phone app stays the owner of the
 * data and keeps its permission-free manifest.
 */
class WebUiServer(
    private val context: Context,
    private val store: WebNoteStore
) {
    private var socket: ServerSocket? = null

    @Volatile
    private var running = false

    val isRunning: Boolean
        get() = running

    /** Starts the server and returns the address to open in a browser. */
    fun start(): String {
        if (running) return address()
        val server = bind()
        socket = server
        running = true
        Thread({ acceptLoop(server) }, "web-ui-server").apply {
            isDaemon = true
            start()
        }
        return address()
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
    }

    fun address(): String = "http://${localAddress()}:${socket?.localPort ?: PORT}"

    private fun bind(): ServerSocket {
        var last: IOException? = null
        for (port in PORT until PORT + PORT_ATTEMPTS) {
            try {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
            } catch (exception: IOException) {
                last = exception
            }
        }
        throw last ?: IOException("The web UI port is unavailable.")
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running) {
            val client = try {
                server.accept()
            } catch (exception: IOException) {
                break
            }
            Thread({ handle(client) }, "web-ui-client").apply { isDaemon = true }.start()
        }
    }

    private fun handle(client: Socket) {
        try {
            client.use { connection ->
                connection.soTimeout = SOCKET_TIMEOUT_MS
                val request = readRequest(connection)
                write(connection, route(request))
            }
        } catch (exception: IOException) {
            // A closed tab is normal; nothing to report.
        }
    }

    private fun route(request: HttpRequest): HttpResponse {
        val path = request.path.substringBefore('?')
        return when {
            path == "/" || path == "/index.html" -> page()
            path == "/api/notes" -> notes()
            path == "/api/note" -> note(request.query["id"].orEmpty())
            path == "/api/title" && request.method == "POST" -> title(request.body)
            else -> HttpResponse(404, TEXT, "Not found".toByteArray())
        }
    }

    private fun page(): HttpResponse {
        val bytes = runCatching {
            context.assets.open(ASSET_PAGE).use { it.readBytes() }
        }.getOrNull() ?: return HttpResponse(500, TEXT, "Missing page".toByteArray())
        return HttpResponse(200, HTML, bytes)
    }

    private fun notes(): HttpResponse {
        val array = JSONArray()
        store.snapshot().forEach { note ->
            array.put(
                JSONObject()
                    .put("id", note.id)
                    .put("title", note.title)
                    .put("label", note.label)
                    .put("updatedAt", note.updatedAt)
                    .put("preview", note.content.take(PREVIEW_LENGTH))
            )
        }
        val body = JSONObject()
            .put("notes", array)
            .put("editable", store.editEnabled)
            .toString()
        return HttpResponse(200, JSON, body.toByteArray())
    }

    private fun note(id: String): HttpResponse {
        val note = store.get(id)
            ?: return HttpResponse(404, JSON, "{}".toByteArray())
        val body = JSONObject()
            .put("id", note.id)
            .put("title", note.title)
            .put("content", note.content)
            .put("label", note.label)
            .put("editable", store.editEnabled)
            .toString()
        return HttpResponse(200, JSON, body.toByteArray())
    }

    private fun title(body: String): HttpResponse {
        val payload = runCatching { JSONObject(body) }.getOrNull()
            ?: return HttpResponse(400, JSON, "{}".toByteArray())
        val id = payload.optString("id")
        val title = payload.optString("title").trim()
        if (id.isBlank() || title.isEmpty() || title.length > MAX_TITLE_LENGTH) {
            return HttpResponse(400, JSON, "{}".toByteArray())
        }
        val saved = store.updateTitle(id, title)
        return HttpResponse(if (saved) 200 else 409, JSON, "{}".toByteArray())
    }

    private fun readRequest(connection: Socket): HttpRequest {
        val input = connection.getInputStream().buffered()
        val requestLine = readLine(input) ?: throw IOException("Empty request.")
        val parts = requestLine.split(' ')
        if (parts.size < 2) throw IOException("Malformed request line.")
        var contentLength = 0
        while (true) {
            val header = readLine(input) ?: break
            if (header.isEmpty()) break
            if (header.substringBefore(':').trim().equals("Content-Length", ignoreCase = true)) {
                contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        val body = if (contentLength in 1..MAX_BODY_BYTES) {
            val buffer = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val count = input.read(buffer, read, contentLength - read)
                if (count < 0) break
                read += count
            }
            String(buffer, 0, read, Charsets.UTF_8)
        } else {
            ""
        }
        val query = parts[1].substringAfter('?', "")
            .split('&')
            .filter { it.contains('=') }
            .associate {
                decode(it.substringBefore('=')) to decode(it.substringAfter('='))
            }
        return HttpRequest(parts[0].uppercase(), parts[1], query, body)
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val value = input.read()
            if (value < 0) return if (builder.isEmpty()) null else builder.toString()
            if (value == '\n'.code) return builder.toString().trimEnd('\r')
            if (builder.length > MAX_LINE_LENGTH) throw IOException("Header line too long.")
            builder.append(value.toChar())
        }
    }

    private fun write(connection: Socket, response: HttpResponse) {
        val output = BufferedOutputStream(connection.getOutputStream())
        val header = "HTTP/1.1 ${response.status} ${statusText(response.status)}\r\n" +
            "Content-Type: ${response.contentType}\r\n" +
            "Content-Length: ${response.body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray())
        output.write(response.body)
        output.flush()
    }

    private fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        404 -> "Not Found"
        409 -> "Conflict"
        else -> "Internal Server Error"
    }

    private fun localAddress(): String = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull() ?: "127.0.0.1"

    private data class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: String
    )

    private data class HttpResponse(
        val status: Int,
        val contentType: String,
        val body: ByteArray
    )

    private companion object {
        const val ASSET_PAGE = "webui/index.html"
        const val HTML = "text/html; charset=utf-8"
        const val JSON = "application/json; charset=utf-8"
        const val TEXT = "text/plain; charset=utf-8"
        const val PORT = 8477
        const val PORT_ATTEMPTS = 6
        const val SOCKET_TIMEOUT_MS = 10_000
        const val MAX_BODY_BYTES = 64 * 1_024
        const val MAX_LINE_LENGTH = 4_096
        const val MAX_TITLE_LENGTH = 200
        const val PREVIEW_LENGTH = 180
    }
}
