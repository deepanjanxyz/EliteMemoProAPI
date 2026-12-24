package com.deepanjanxyz.notepad.core.webui

import kotlinx.serialization.Serializable

/** Structured summary of a note returned by `GET /api/notes`. */
@Serializable
data class WebNoteSummaryDto(
    val id: String,
    val title: String,
    val label: String,
    val updatedAt: Long,
    val colorIndex: Int,
    val pinned: Boolean,
    val archived: Boolean,
    val tags: String,
    val preview: String
)

@Serializable
data class WebNoteListResponse(
    val notes: List<WebNoteSummaryDto>,
    val editable: Boolean
)

/** Full note payload returned by `GET /api/note?id=...`. */
@Serializable
data class WebNoteDetailDto(
    val id: String,
    val title: String,
    val content: String,
    val label: String,
    val colorIndex: Int,
    val pinned: Boolean,
    val archived: Boolean,
    val tags: String,
    val editable: Boolean
)

@Serializable
data class TitleUpdateRequest(
    val id: String = "",
    val title: String = ""
)

@Serializable
data class ErrorResponse(
    val error: String
)

@Serializable
data class HealthResponse(
    val status: String,
    val engine: String,
    val httpsActive: Boolean,
    val notes: Int
)

/** Live certificate status exposed by `GET /api/cert/status` and IPC status payloads. */
@Serializable
data class CertificateStatusDto(
    val httpsActive: Boolean,
    val fingerprint: String,
    val subject: String,
    val issuer: String,
    val notBefore: String,
    val notAfter: String,
    val sanAddresses: List<String>,
    val isCaValid: Boolean,
    val ipAddress: String,
    val downloadDerUrl: String = "/cert",
    val downloadPemUrl: String = "/cert.pem"
)
