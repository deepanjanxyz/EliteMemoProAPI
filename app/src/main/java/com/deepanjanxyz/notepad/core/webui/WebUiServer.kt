package com.deepanjanxyz.notepad.core.webui

import android.content.Context
import android.os.PowerManager
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * Serves the browser view of the notes over the local network.
 *
 * The server refuses to start without a password, asks for it on a sign-in page, and keeps the
 * resulting session in an HttpOnly cookie. Only the snapshot Elite Memo Pro published is
 * readable, and the only write accepted is a title edit, forwarded back to the phone app.
 */
class WebUiServer(
    private val context: Context,
    private val store: WebNoteStore,
    private val credentials: WebUiCredentials,
    private val tls: WebUiTls,
    private val assets: WebUiAssets,
    private val writes: WebUiWriteBridge
) {
    /** Set by the service while a session is open; carries a write to the app. */
    @Volatile
    var writeHandler: ((String) -> String?)? = null
    private var socket: ServerSocket? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val sessions = ConcurrentHashMap<String, Long>()

    @Volatile
    private var running = false

    val isRunning: Boolean
        get() = running

    /** Starts the server and returns the address to open in a browser. */
    fun start(): String {
        if (!credentials.hasPassword()) {
            throw IllegalStateException("Set a password before starting the browser view.")
        }
        if (running) return address()
        val server = bind(credentials.port())
        socket = server
        running = true
        holdWakeLock()
        Thread({ acceptLoop(server) }, "web-ui-server").apply {
            isDaemon = true
            start()
        }
        return address()
    }

    fun stop() {
        running = false
        releaseWakeLock()
        sessions.clear()
        try {
            socket?.close()
        } catch (exception: IOException) {
            // Closing an already closed socket is expected.
        }
        socket = null
    }

    fun address(): String = "https://${localAddress()}:${socket?.localPort ?: credentials.port()}"

    /** The SHA-256 fingerprint of the certificate the browser will be shown. */
    fun fingerprint(): String = tls.fingerprint()

    /** Keeps the CPU awake while the browser is open, so a long read is not cut short. */
    private fun holdWakeLock() {
        if (wakeLock != null) return
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EliteMemoProApi:webui")
        lock.setReferenceCounted(false)
        lock.acquire()
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) lock.release()
        wakeLock = null
    }

    private fun bind(preferred: Int): ServerSocket {
        var last: IOException? = null
        for (port in preferred until (preferred + PORT_ATTEMPTS).coerceAtMost(MAX_PORT + 1)) {
            try {
                return tls.sslContext().serverSocketFactory.createServerSocket(port)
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
                write(connection, route(readRequest(connection)))
            }
        } catch (exception: IOException) {
            // A closed tab is normal; nothing to report.
        }
    }

    private fun route(request: HttpRequest): HttpResponse {
        val path = request.path.substringBefore('?')
        val signedIn = isSignedIn(request.cookie)

        if (path == "/login") {
            return if (request.method == "POST") signIn(request.body) else loginPage()
        }
        if (path == "/logout" && request.method == "POST") {
            request.cookie?.let(sessions::remove)
            return redirect("/login", clearCookie = true)
        }
        if (path == "/cert") {
            val der = tls.certificateDer()
            return if (der.isEmpty()) {
                HttpResponse(404, TEXT, "Not found".toByteArray())
            } else {
                HttpResponse(200, CERTIFICATE, der)
            }
        }
        if (!signedIn) {
            return if (path.startsWith("/api/")) {
                HttpResponse(401, JSON, "{}".toByteArray())
            } else {
                redirect("/login")
            }
        }
        return when {
            path.startsWith("/api/") -> when {
                path == "/api/notes" -> notes()
                path == "/api/note" && request.method == "POST" -> write(request.body)
                path == "/api/note" -> note(request.query["id"].orEmpty())
                path == "/api/title" && request.method == "POST" -> title(request.body)
                else -> HttpResponse(404, TEXT, "Not found".toByteArray())
            }

            else -> bundleFile(path)
        }
    }

    private fun signIn(body: String): HttpResponse {
        val password = formValue(body, "password")
        if (password.isEmpty() || !credentials.verify(password)) {
            return loginPage(failed = true)
        }
        val token = UUID.randomUUID().toString()
        sessions[token] = System.currentTimeMillis() + SESSION_LIFETIME_MS
        return redirect("/", cookie = token)
    }

    private fun isSignedIn(token: String?): Boolean {
        val key = token ?: return false
        val expiry = sessions[key] ?: return false
        if (expiry < System.currentTimeMillis()) {
            sessions.remove(key)
            return false
        }
        return true
    }

    private fun loginPage(failed: Boolean = false): HttpResponse {
        val bytes = runCatching {
            context.assets.open(ASSET_LOGIN).use { it.readBytes() }
        }.getOrNull() ?: return HttpResponse(500, TEXT, "Missing page".toByteArray())
        val html = String(bytes, Charsets.UTF_8)
            .replace(FAILED_MARKER, if (failed) FAILED_VISIBLE else FAILED_HIDDEN)
        return HttpResponse(200, HTML, html.toByteArray())
    }

    /** Serves a file from the bundle the app pushed; nothing is shipped in the companion. */
    private fun bundleFile(path: String): HttpResponse {
        val name = if (path == "/" || path.isEmpty()) WebUiAssets.INDEX else path.trimStart('/')
        val bytes = assets.get(name)
            ?: return HttpResponse(404, TEXT, "Not found".toByteArray())
        return HttpResponse(200, contentTypeFor(name), bytes)
    }

    private fun contentTypeFor(name: String): String = when {
        name.endsWith(".wasm") -> WASM
        name.endsWith(".css") -> CSS
        name.endsWith(".js") -> JAVASCRIPT
        name.endsWith(".svg") -> SVG
        name.endsWith(".json") -> JSON
        else -> HTML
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
                    .put("colorIndex", note.colorIndex)
                    .put("pinned", note.pinned)
                    .put("archived", note.archived)
                    .put("tags", note.tags)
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
        val note = store.get(id) ?: return HttpResponse(404, JSON, "{}".toByteArray())
        val body = JSONObject()
            .put("id", note.id)
            .put("title", note.title)
            .put("content", note.content)
            .put("label", note.label)
            .put("colorIndex", note.colorIndex)
            .put("pinned", note.pinned)
            .put("archived", note.archived)
            .put("tags", note.tags)
            .put("editable", store.editEnabled)
            .toString()
        return HttpResponse(200, JSON, body.toByteArray())
    }

    /** Hands a write to the app and returns its answer; nothing is stored here. */
    private fun write(body: String): HttpResponse {
        val handler = writeHandler
            ?: return HttpResponse(503, JSON, errorBody("Elite Memo Pro is not connected."))
        val reply = handler(body)
            ?: return HttpResponse(503, JSON, errorBody("Elite Memo Pro did not answer."))
        if (reply.startsWith(WebUiWriteBridge.ERROR_PREFIX)) {
            return HttpResponse(409, JSON, errorBody(reply.removePrefix(WebUiWriteBridge.ERROR_PREFIX)))
        }
        return HttpResponse(200, JSON, reply.toByteArray())
    }

    private fun errorBody(message: String): ByteArray =
        JSONObject().put("error", message).toString().toByteArray()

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
        var cookie: String? = null
        while (true) {
            val header = readLine(input) ?: break
            if (header.isEmpty()) break
            val name = header.substringBefore(':').trim()
            when {
                name.equals("Content-Length", ignoreCase = true) ->
                    contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0

                name.equals("Cookie", ignoreCase = true) ->
                    cookie = header.substringAfter(':').trim()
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
            .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=')) }
        return HttpRequest(
            method = parts[0].uppercase(),
            path = parts[1],
            query = query,
            body = body,
            cookie = cookie?.let(::sessionToken)
        )
    }

    private fun sessionToken(header: String): String? =
        header.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("$COOKIE_NAME=") }
            ?.substringAfter('=')

    private fun formValue(body: String, key: String): String =
        body.split('&')
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            ?.let(::decode)
            .orEmpty()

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
        val headers = StringBuilder()
            .append("HTTP/1.1 ${response.status} ${statusText(response.status)}\r\n")
            .append("Content-Type: ${response.contentType}\r\n")
            .append("Content-Length: ${response.body.size}\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("X-Content-Type-Options: nosniff\r\n")
            .append("X-Frame-Options: DENY\r\n")
            .append("Referrer-Policy: no-referrer\r\n")
        response.setCookie?.let { headers.append("Set-Cookie: $it\r\n") }
        response.location?.let { headers.append("Location: $it\r\n") }
        headers.append("Connection: close\r\n\r\n")
        output.write(headers.toString().toByteArray())
        output.write(response.body)
        output.flush()
    }

    private fun redirect(location: String, cookie: String? = null, clearCookie: Boolean = false): HttpResponse {
        val setCookie = when {
            cookie != null ->
                "$COOKIE_NAME=$cookie; Path=/; HttpOnly; SameSite=Strict; Max-Age=${SESSION_LIFETIME_MS / 1000}"

            clearCookie -> "$COOKIE_NAME=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0"
            else -> null
        }
        return HttpResponse(303, HTML, ByteArray(0), setCookie, location)
    }

    private fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        303 -> "See Other"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        409 -> "Conflict"
        503 -> "Service Unavailable"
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
        val body: String,
        val cookie: String?
    )

    private data class HttpResponse(
        val status: Int,
        val contentType: String,
        val body: ByteArray,
        val setCookie: String? = null,
        val location: String? = null
    )

    private companion object {
        const val WASM = "application/wasm"
        const val CSS = "text/css; charset=utf-8"
        const val JAVASCRIPT = "text/javascript; charset=utf-8"
        const val SVG = "image/svg+xml"
        const val CERTIFICATE = "application/x-x509-ca-cert"
        const val ASSET_LOGIN = "webui/login.html"
        const val HTML = "text/html; charset=utf-8"
        const val JSON = "application/json; charset=utf-8"
        const val TEXT = "text/plain; charset=utf-8"
        const val COOKIE_NAME = "sid"
        const val SESSION_LIFETIME_MS = 12L * 60L * 60L * 1_000L
        const val PORT_ATTEMPTS = 6
        const val MAX_PORT = 65_535
        const val SOCKET_TIMEOUT_MS = 10_000
        const val MAX_BODY_BYTES = 64 * 1_024
        const val MAX_LINE_LENGTH = 4_096
        const val MAX_TITLE_LENGTH = 200
        const val PREVIEW_LENGTH = 180
        const val FAILED_MARKER = "<!--error-->"
        const val FAILED_VISIBLE = "<p class=\"error\">That password is not correct.</p>"
        const val FAILED_HIDDEN = ""
    }
}
