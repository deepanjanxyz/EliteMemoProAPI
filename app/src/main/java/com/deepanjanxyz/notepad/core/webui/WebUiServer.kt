package com.deepanjanxyz.notepad.core.webui

import android.content.Context
import android.os.PowerManager
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receiveParameters
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Embedded Kotlin + Ktor (CIO) HTTPS server for the Elite Memo Pro browser workspace.
 *
 * Uses Kotlin Coroutines for non-blocking I/O, kotlinx.serialization for JSON DTOs,
 * and kotlinx.html for server-rendered sign-in pages. Preserves all existing endpoints
 * and forwards note writes back to the main app over the AIDL bridge.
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

    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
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

    /** Starts the Ktor CIO HTTPS server and returns the URL to open in a browser. */
    @Synchronized
    fun start(): String {
        if (!credentials.hasPassword()) {
            throw IllegalStateException("Set a password before starting the browser view.")
        }
        if (running) return address()

        val keyStore = tls.serverKeyStore()
        val keyAlias = tls.keyAlias()
        val keyPassword = tls.keyPassword()
        val preferred = credentials.port()
        var lastError: Throwable? = null

        for (port in preferred until (preferred + PORT_ATTEMPTS).coerceAtMost(MAX_PORT + 1)) {
            try {
                val engine = embeddedServer(
                    factory = CIO,
                    configure = {
                        connectionIdleTimeoutSeconds = CONNECTION_IDLE_SECONDS
                        sslConnector(
                            keyStore = keyStore,
                            keyAlias = keyAlias,
                            keyStorePassword = { keyPassword },
                            privateKeyPassword = { keyPassword }
                        ) {
                            host = BIND_HOST
                            this.port = port
                        }
                    },
                    module = { configureModule() }
                )
                engine.start(wait = false)
                server = engine
                activePort = port
                running = true
                holdWakeLock()
                return address()
            } catch (error: IOException) {
                lastError = error
            } catch (error: Exception) {
                lastError = error
            }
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
            runCatching { current.stop(GRACE_PERIOD_MS, STOP_TIMEOUT_MS) }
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

    private fun Application.configureModule() {
        install(DefaultHeaders) {
            header(HttpHeaders.CacheControl, "no-store")
            header("X-Content-Type-Options", "nosniff")
            header("X-Frame-Options", "DENY")
            header("Referrer-Policy", "no-referrer")
        }
        install(ContentNegotiation) {
            json(jsonCodec)
        }
        install(StatusPages) {
            exception<Throwable> { call, cause ->
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ErrorResponse(cause.message ?: "Internal server error")
                )
            }
        }

        routing {
            get("/login") {
                call.respondText(WebUiHtml.loginPage(failed = false), ContentType.Text.Html)
            }

            post("/login") {
                val params = call.receiveParameters()
                val password = params["password"].orEmpty()
                if (password.isEmpty() || !credentials.verify(password)) {
                    call.respondText(
                        WebUiHtml.loginPage(failed = true),
                        ContentType.Text.Html,
                        HttpStatusCode.Unauthorized
                    )
                    return@post
                }
                val token = UUID.randomUUID().toString()
                sessions[token] = System.currentTimeMillis() + SESSION_LIFETIME_MS
                call.response.cookies.append(sessionCookie(token, maxAgeSeconds = SESSION_MAX_AGE_SECONDS))
                call.respondRedirect("/", permanent = false)
            }

            post("/logout") {
                call.request.cookies[COOKIE_NAME]?.let(sessions::remove)
                call.response.cookies.append(sessionCookie("", maxAgeSeconds = 0))
                call.respondRedirect("/login", permanent = false)
            }

            // Certificate download & status endpoints remain accessible for setup before sign-in.
            get("/cert") {
                val der = tls.certificateDer()
                if (der.isEmpty()) {
                    call.respondText("Not found", status = HttpStatusCode.NotFound)
                } else {
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        "attachment; filename=\"elite-memo-ca.crt\""
                    )
                    call.respondBytes(der, ContentType.parse(CERT_DER_MIME), HttpStatusCode.OK)
                }
            }

            get("/cert.pem") {
                val pem = tls.certificatePem()
                if (pem.isBlank()) {
                    call.respondText("Not found", status = HttpStatusCode.NotFound)
                } else {
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        "attachment; filename=\"elite-memo-ca.pem\""
                    )
                    call.respondText(pem, ContentType.parse(CERT_PEM_MIME), HttpStatusCode.OK)
                }
            }

            get("/api/cert/status") {
                call.respond(certificateStatus())
            }

            get("/api/health") {
                call.respond(
                    HealthResponse(
                        status = "ok",
                        engine = "ktor-cio",
                        httpsActive = running,
                        notes = store.size
                    )
                )
            }

            get("/api/notes") {
                if (!requireAuth(call)) return@get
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

            get("/api/note") {
                if (!requireAuth(call)) return@get
                val id = call.request.queryParameters["id"].orEmpty()
                val note = store.get(id)
                if (note == null) {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Note not found."))
                    return@get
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

            post("/api/note") {
                if (!requireAuth(call)) return@post
                val body = call.receiveText()
                if (body.length > MAX_BODY_BYTES) {
                    call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("Request too large."))
                    return@post
                }
                val handler = writeHandler
                if (handler == null) {
                    call.respond(
                        HttpStatusCode.ServiceUnavailable,
                        ErrorResponse("Elite Memo Pro is not connected.")
                    )
                    return@post
                }
                val reply = withContext(Dispatchers.IO) { handler(body) }
                if (reply == null) {
                    call.respond(
                        HttpStatusCode.ServiceUnavailable,
                        ErrorResponse("Elite Memo Pro did not answer.")
                    )
                    return@post
                }
                if (reply.startsWith(WebUiWriteBridge.ERROR_PREFIX)) {
                    call.respond(
                        HttpStatusCode.Conflict,
                        ErrorResponse(reply.removePrefix(WebUiWriteBridge.ERROR_PREFIX))
                    )
                    return@post
                }
                call.respondText(reply, ContentType.Application.Json, HttpStatusCode.OK)
            }

            post("/api/title") {
                if (!requireAuth(call)) return@post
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
                    return@post
                }
                val saved = withContext(Dispatchers.IO) {
                    store.updateTitle(payload.id, payload.title.trim())
                }
                call.respondText(
                    "{}",
                    ContentType.Application.Json,
                    if (saved) HttpStatusCode.OK else HttpStatusCode.Conflict
                )
            }

            // Static assets pushed by the main app. Certificate setup page stays public.
            get("/") {
                if (!isSignedIn(call)) {
                    call.respondRedirect("/login", permanent = false)
                    return@get
                }
                serveAsset(call, WebUiAssets.INDEX)
            }

            get("/{path...}") {
                val segments = call.parameters.getAll("path").orEmpty()
                val path = segments.joinToString("/").trimStart('/')
                if (path.isEmpty()) {
                    if (!isSignedIn(call)) {
                        call.respondRedirect("/login", permanent = false)
                        return@get
                    }
                    serveAsset(call, WebUiAssets.INDEX)
                    return@get
                }
                if (!PUBLIC_ASSETS.contains(path) && !isSignedIn(call)) {
                    call.respondRedirect("/login", permanent = false)
                    return@get
                }
                serveAsset(call, path)
            }
        }
    }

    private suspend fun serveAsset(call: ApplicationCall, name: String) {
        val bytes = assets.get(name)
        if (bytes == null) {
            call.respondText("Not found", status = HttpStatusCode.NotFound)
        } else {
            call.respondBytes(bytes, contentTypeFor(name), HttpStatusCode.OK)
        }
    }

    private suspend fun requireAuth(call: ApplicationCall): Boolean {
        if (isSignedIn(call)) return true
        call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Authentication required."))
        return false
    }

    private fun isSignedIn(call: ApplicationCall): Boolean {
        val token = call.request.cookies[COOKIE_NAME] ?: return false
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

    private companion object {
        const val BIND_HOST = "0.0.0.0"
        const val CERT_DER_MIME = "application/x-x509-ca-cert"
        const val CERT_PEM_MIME = "application/x-pem-file"
        const val COOKIE_NAME = "sid"
        const val SESSION_LIFETIME_MS = 12L * 60L * 60L * 1_000L
        const val SESSION_MAX_AGE_SECONDS = 12 * 60 * 60
        const val CONNECTION_IDLE_SECONDS = 45
        const val GRACE_PERIOD_MS = 500L
        const val STOP_TIMEOUT_MS = 1_500L
        const val PORT_ATTEMPTS = 6
        const val MAX_PORT = 65_535
        const val MAX_BODY_BYTES = 64 * 1_024
        const val MAX_TITLE_LENGTH = 200
        const val PREVIEW_LENGTH = 180
        val PUBLIC_ASSETS = setOf("cert.html", "css/tokens.css")
    }
}
