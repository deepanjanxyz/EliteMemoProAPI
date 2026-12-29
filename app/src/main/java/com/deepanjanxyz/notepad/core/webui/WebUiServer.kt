package com.deepanjanxyz.notepad.core.webui

import android.content.Context
import android.os.PowerManager
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseClientCookiesHeader
import io.ktor.http.parseQueryString
import io.ktor.http.renderSetCookieHeader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.URISyntaxException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import org.apache.hc.core5.http.ClassicHttpRequest
import org.apache.hc.core5.http.ClassicHttpResponse
import org.apache.hc.core5.http.ContentType as EntityContentType
import org.apache.hc.core5.http.config.Http1Config
import org.apache.hc.core5.http.impl.bootstrap.HttpServer
import org.apache.hc.core5.http.impl.bootstrap.ServerBootstrap
import org.apache.hc.core5.http.io.HttpRequestHandler
import org.apache.hc.core5.http.io.SocketConfig
import org.apache.hc.core5.http.io.entity.ByteArrayEntity
import org.apache.hc.core5.io.CloseMode
import org.apache.hc.core5.util.Timeout

/** Serves the browser workspace over Android's TLS sockets and forwards note writes to the app. */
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

    private var server: HttpServer? = null
    private var activePort: Int = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private val sessions = ConcurrentHashMap<String, Long>()
    private val jsonCodec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var running = false

    val isRunning: Boolean
        get() = running

    /** Starts the HTTPS server and returns the URL to open in a browser. */
    @Synchronized
    fun start(): String {
        if (!credentials.hasPassword()) {
            throw IllegalStateException("Set a password before starting the browser view.")
        }
        if (running) return address()

        val sslContext = tls.sslContext()
        val preferred = credentials.port()
        var lastError: IOException? = null

        for (port in preferred until (preferred + PORT_ATTEMPTS).coerceAtMost(MAX_PORT + 1)) {
            val engine = ServerBootstrap.bootstrap()
                .setLocalAddress(InetAddress.getByName(BIND_HOST))
                .setListenerPort(port)
                .setSslContext(sslContext)
                .setSocketConfig(SocketConfig.custom().setSoTimeout(Timeout.ofSeconds(45)).build())
                .setHttp1Config(Http1Config.custom().setMaxHeaderCount(64).setMaxLineLength(8192).build())
                .setRequestRouter { _, _ -> HttpRequestHandler { request, response, _ -> handle(request, response) } }
                .create()
            try {
                engine.start()
            } catch (error: IOException) {
                engine.close(CloseMode.IMMEDIATE)
                lastError = error
                continue
            }
            server = engine
            activePort = engine.localPort
            running = true
            holdWakeLock()
            return address()
        }
        throw lastError ?: IOException("The web UI port is unavailable.")
    }

    @Synchronized
    fun stop() {
        running = false
        releaseWakeLock()
        sessions.clear()
        val current = server
        server = null
        activePort = 0
        if (current != null) {
            current.close(CloseMode.IMMEDIATE)
        }
    }

    fun address(): String {
        val host = tls.localAddress().ifEmpty { "127.0.0.1" }
        val port = if (activePort > 0) activePort else credentials.port()
        return "https://$host:$port"
    }

    /** SHA-256 fingerprint of the persistent Local Root CA certificate. */
    fun fingerprint(): String = tls.fingerprint()

    /** Accurate live status of the HTTPS server and certificate chain. */
    fun certificateStatus(): CertificateStatusDto = tls.status(httpsActive = running)

    private fun handle(request: ClassicHttpRequest, response: ClassicHttpResponse) {
        val call = Exchange(request, response)
        call.header(HttpHeaders.CacheControl, "no-store")
        call.header("X-Content-Type-Options", "nosniff")
        call.header("X-Frame-Options", "DENY")
        call.header("Referrer-Policy", "no-referrer")
        try {
            route(call)
        } catch (_: BodyTooLarge) {
            call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("Request too large (max ${MAX_BODY_BYTES / (1024 * 1024)} MB)."))
        } catch (_: IOException) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Could not read request body."))
        } catch (_: URISyntaxException) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid request URI."))
        } catch (cause: Exception) {
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse(cause.message ?: "Internal server error"))
        } finally {
            // HttpCore drains any unread entity before reusing a connection. Close instead
            // when we rejected or did not read a body, so the response does not depend on EOF.
            if (request.entity != null && !call.bodyRead) {
                request.entity = null
                call.header(HttpHeaders.Connection, "close")
            }
        }
    }

    private fun route(call: Exchange) {
        val uri = call.request.uri
        val path = uri.path.orEmpty().ifEmpty { "/" }
        when (call.request.method to path) {
            "GET" to "/login" -> {
                call.respondText(WebUiHtml.loginPage(failed = false), ContentType.Text.Html)
            }

            "POST" to "/login" -> {
                val params = call.receiveParameters()
                val password = params["password"].orEmpty()
                if (password.isEmpty() || !credentials.verify(password)) {
                    call.respondText(
                        WebUiHtml.loginPage(failed = true),
                        ContentType.Text.Html,
                        HttpStatusCode.Unauthorized
                    )
                    return
                }
                val token = UUID.randomUUID().toString()
                sessions[token] = System.currentTimeMillis() + SESSION_LIFETIME_MS
                call.setCookie(sessionCookie(token, maxAgeSeconds = SESSION_MAX_AGE_SECONDS))
                call.respondRedirect("/", permanent = false)
            }

            "POST" to "/logout" -> {
                call.cookies[COOKIE_NAME]?.let(sessions::remove)
                call.setCookie(sessionCookie("", maxAgeSeconds = 0))
                call.respondRedirect("/login", permanent = false)
            }

            // Certificate download & status endpoints remain accessible for setup before sign-in.
            "GET" to "/cert" -> {
                val der = tls.certificateDer()
                if (der.isEmpty()) {
                    call.respondText("Not found", status = HttpStatusCode.NotFound)
                } else {
                    call.header(
                        HttpHeaders.ContentDisposition,
                        "attachment; filename=\"elite-memo-ca.crt\""
                    )
                    call.respondBytes(der, ContentType.parse(CERT_DER_MIME), HttpStatusCode.OK)
                }
            }

            "GET" to "/cert.pem" -> {
                val pem = tls.certificatePem()
                if (pem.isBlank()) {
                    call.respondText("Not found", status = HttpStatusCode.NotFound)
                } else {
                    call.header(
                        HttpHeaders.ContentDisposition,
                        "attachment; filename=\"elite-memo-ca.pem\""
                    )
                    call.respondText(pem, ContentType.parse(CERT_PEM_MIME), HttpStatusCode.OK)
                }
            }

            "GET" to "/api/cert/status" -> {
                call.respond(certificateStatus())
            }

            "POST" to "/api/cert/renew" -> {
                call.respond(tls.renewCertificate(httpsActive = running))
            }

            "GET" to "/api/health" -> {
                call.respond(
                    HealthResponse(
                        status = "ok",
                        engine = "httpcore",
                        httpsActive = running,
                        notes = store.size
                    )
                )
            }

            "GET" to "/api/notes" -> {
                if (!requireAuth(call)) return
                val list = store.snapshot().map { note ->
                    WebNoteSummaryDto(
                        id = note.id,
                        title = note.title,
                        label = note.label,
                        updatedAt = note.updatedAt,
                        colorIndex = note.colorIndex,
                        pinned = note.pinned,
                        archived = note.archived,
                        tags = note.tags,
                        preview = note.content.take(PREVIEW_LENGTH)
                    )
                }
                call.respond(WebNoteListResponse(notes = list, editable = store.editEnabled))
            }

            "GET" to "/api/note" -> {
                if (!requireAuth(call)) return
                val id = parseQueryString(uri.rawQuery.orEmpty())["id"].orEmpty()
                val note = store.get(id)
                if (note == null) {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Note not found."))
                    return
                }
                call.respond(
                    WebNoteDetailDto(
                        id = note.id,
                        title = note.title,
                        content = note.content,
                        label = note.label,
                        colorIndex = note.colorIndex,
                        pinned = note.pinned,
                        archived = note.archived,
                        tags = note.tags,
                        editable = store.editEnabled
                    )
                )
            }

            "POST" to "/api/note" -> {
                if (!requireAuth(call)) return
                val body = offloadUploadedAudioToUri(call.receiveText())
                val handler = writeHandler
                if (handler == null) {
                    call.respond(
                        HttpStatusCode.ServiceUnavailable,
                        ErrorResponse("Elite Memo Pro is not connected.")
                    )
                    return
                }
                val reply = handler(body)
                if (reply == null) {
                    call.respond(
                        HttpStatusCode.ServiceUnavailable,
                        ErrorResponse("Elite Memo Pro did not answer.")
                    )
                    return
                }
                if (reply.startsWith(WebUiWriteBridge.ERROR_PREFIX)) {
                    call.respond(
                        HttpStatusCode.Conflict,
                        ErrorResponse(reply.removePrefix(WebUiWriteBridge.ERROR_PREFIX))
                    )
                    return
                }
                call.respondText(reply, ContentType.Application.Json, HttpStatusCode.OK)
            }

            "POST" to "/api/title" -> {
                if (!requireAuth(call)) return
                val raw = call.receiveText()
                val payload = runCatching {
                    jsonCodec.decodeFromString(TitleUpdateRequest.serializer(), raw)
                }.getOrNull()
                if (payload == null ||
                    payload.id.isBlank() ||
                    payload.title.trim().isEmpty() ||
                    payload.title.trim().length > MAX_TITLE_LENGTH
                ) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid title payload."))
                    return
                }
                val saved = store.updateTitle(payload.id, payload.title.trim())
                call.respondText(
                    "{}",
                    ContentType.Application.Json,
                    if (saved) HttpStatusCode.OK else HttpStatusCode.Conflict
                )
            }

            else -> {
                if (call.request.method != "GET") {
                    call.respondText("Not found", status = HttpStatusCode.NotFound)
                    return
                }
                val name = path.trimStart('/').ifEmpty { WebUiAssets.INDEX }
                if (name !in PUBLIC_ASSETS && !isSignedIn(call)) {
                    call.respondRedirect("/login", permanent = false)
                } else {
                    serveAsset(call, name)
                }
            }
        }
    }

    private fun serveAsset(call: Exchange, name: String) {
        val bytes = assets.get(name)
        when {
            bytes != null -> call.respondBytes(bytes, contentTypeFor(name), HttpStatusCode.OK)
            name == CERT_PAGE -> call.respondText(WebUiHtml.certificateSetupPage(), ContentType.Text.Html)
            else -> call.respondText("Not found", status = HttpStatusCode.NotFound)
        }
    }

    private fun requireAuth(call: Exchange): Boolean {
        if (isSignedIn(call)) return true
        call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Authentication required."))
        return false
    }

    private fun isSignedIn(call: Exchange): Boolean {
        val token = call.cookies[COOKIE_NAME] ?: return false
        val expiry = sessions[token] ?: return false
        if (expiry < System.currentTimeMillis()) {
            sessions.remove(token)
            return false
        }
        return true
    }

    private fun sessionCookie(value: String, maxAgeSeconds: Int): Cookie = Cookie(
        name = COOKIE_NAME,
        value = value,
        path = "/",
        maxAge = maxAgeSeconds,
        httpOnly = true,
        secure = true,
        extensions = mapOf("SameSite" to "Strict")
    )

    private fun contentTypeFor(name: String): ContentType = when {
        name.endsWith(".wasm") -> ContentType.parse("application/wasm")
        name.endsWith(".css") -> ContentType.Text.CSS
        name.endsWith(".js") -> ContentType.Text.JavaScript
        name.endsWith(".svg") -> ContentType.Image.SVG
        name.endsWith(".json") -> ContentType.Application.Json
        name.endsWith(".png") -> ContentType.Image.PNG
        else -> ContentType.Text.Html
    }

    private class BodyTooLarge : IOException()

    private inner class Exchange(val request: ClassicHttpRequest, private val response: ClassicHttpResponse) {
        val cookies by lazy {
            parseClientCookiesHeader(request.getHeaders(HttpHeaders.Cookie).joinToString("; ") { it.value })
        }
        var bodyRead = false
            private set

        fun receiveParameters() = parseQueryString(receiveText())

        fun receiveText(): String {
            val entity = request.entity ?: return ""
            if (entity.contentLength > MAX_BODY_BYTES) throw BodyTooLarge()
            val buffer = ByteArray(8192)
            val bytes = ByteArrayOutputStream()
            val input = entity.content
            while (true) {
                // Read at most one byte beyond the limit, including with chunked encoding.
                val read = input.read(buffer, 0, minOf(buffer.size, MAX_BODY_BYTES - bytes.size() + 1))
                if (read == -1) break
                if (read > MAX_BODY_BYTES - bytes.size()) throw BodyTooLarge()
                bytes.write(buffer, 0, read)
            }
            bodyRead = true
            val charset = entity.contentType?.let { EntityContentType.parse(it).charset } ?: Charsets.UTF_8
            return bytes.toString(charset.name())
        }

        fun header(name: String, value: String) { response.setHeader(name, value) }

        fun setCookie(cookie: Cookie) {
            response.addHeader(HttpHeaders.SetCookie, renderSetCookieHeader(cookie))
        }

        fun respondRedirect(location: String, permanent: Boolean) {
            header(HttpHeaders.Location, location)
            response.code = if (permanent) HttpStatusCode.MovedPermanently.value else HttpStatusCode.Found.value
        }

        inline fun <reified T> respond(status: HttpStatusCode, value: T) {
            respondText(jsonCodec.encodeToString(value), ContentType.Application.Json, status)
        }

        inline fun <reified T> respond(value: T) = respond(HttpStatusCode.OK, value)

        fun respondText(
            value: String,
            type: ContentType = ContentType.Text.Plain,
            status: HttpStatusCode = HttpStatusCode.OK
        ) {
            respondBytes(value.toByteArray(Charsets.UTF_8), type.withParameter("charset", "UTF-8"), status)
        }

        fun respondBytes(value: ByteArray, type: ContentType, status: HttpStatusCode) {
            val contentTypeValue = type.toString()
            response.code = status.value
            // Set the header explicitly so minified release builds never drop Content-Type
            // under X-Content-Type-Options: nosniff.
            header(HttpHeaders.ContentType, contentTypeValue)
            response.entity = ByteArrayEntity(value, EntityContentType.parse(contentTypeValue))
        }
    }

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


    /** Moves base64 browser audio into a FileProvider URI so Binder never hits its ~1 MB limit. */
    private fun offloadUploadedAudioToUri(rawBody: String): String {
        if (!rawBody.contains("\"save_audio\"") || !rawBody.contains("\"audioBase64\"")) {
            return rawBody
        }
        return runCatching {
            val json = org.json.JSONObject(rawBody)
            if (json.optString("action") != "save_audio") return rawBody
            val base64 = json.optString("audioBase64")
            if (base64.isBlank()) return rawBody
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            if (bytes.isEmpty()) return rawBody
            val mime = json.optString("audioMime").lowercase()
            val ext = when {
                mime.contains("wav") -> "wav"
                mime.contains("webm") -> "webm"
                mime.contains("ogg") -> "ogg"
                else -> "m4a"
            }
            val file = java.io.File(context.cacheDir, "web-audio-${System.currentTimeMillis()}.$ext")
            file.writeBytes(bytes)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.captures",
                file
            )
            context.grantUriPermission(
                "com.deepanjanxyz.notepad",
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            json.remove("audioBase64")
            json.put("audioUri", uri.toString())
            json.toString()
        }.getOrDefault(rawBody)
    }

    private companion object {
        const val BIND_HOST = "0.0.0.0"
        const val CERT_DER_MIME = "application/x-x509-ca-cert"
        const val CERT_PEM_MIME = "application/x-pem-file"
        const val COOKIE_NAME = "sid"
        const val SESSION_LIFETIME_MS = 12L * 60L * 60L * 1_000L
        const val SESSION_MAX_AGE_SECONDS = 12 * 60 * 60
        const val PORT_ATTEMPTS = 6
        const val MAX_PORT = 65_535
        const val MAX_BODY_BYTES = 4 * 1_024 * 1_024
        const val MAX_TITLE_LENGTH = 200
        const val PREVIEW_LENGTH = 180
        const val CERT_PAGE = "cert.html"
        val PUBLIC_ASSETS = setOf(CERT_PAGE, "css/tokens.css")
    }
}
