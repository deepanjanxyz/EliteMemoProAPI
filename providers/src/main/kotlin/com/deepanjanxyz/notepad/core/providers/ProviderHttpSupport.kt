package com.deepanjanxyz.notepad.core.providers

import com.deepanjanxyz.notepad.core.domain.ai.AiProviderException
import com.deepanjanxyz.notepad.core.domain.ai.ProviderFailureKind
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpStatusCode
import java.io.IOException

internal fun requireCredential(apiKey: String?, providerName: String): String =
    apiKey?.trim()?.takeIf(String::isNotEmpty)
        ?: throw AiProviderException(
            ProviderFailureKind.INVALID_CONFIGURATION,
            "$providerName requires an API credential."
        )

internal fun endpointUrl(configuredEndpoint: String, defaultEndpoint: String, path: String): String {
    val base = configuredEndpoint.trim().ifEmpty { defaultEndpoint }.trimEnd('/')
    if (!base.startsWith("https://")) {
        throw AiProviderException(
            ProviderFailureKind.INVALID_CONFIGURATION,
            "Provider endpoints must use HTTPS."
        )
    }
    return if (base.endsWith(path)) base else "$base$path"
}

internal fun responseFailure(status: HttpStatusCode): AiProviderException {
    val kind = when (status) {
        HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden -> ProviderFailureKind.AUTHENTICATION
        HttpStatusCode.TooManyRequests -> ProviderFailureKind.RATE_LIMITED
        else -> ProviderFailureKind.HTTP
    }
    return AiProviderException(kind, "Provider request failed (HTTP ${status.value}).")
}

internal suspend fun <T> providerRequest(
    providerName: String,
    request: suspend () -> T
): T = try {
    request()
} catch (exception: HttpRequestTimeoutException) {
    throw AiProviderException(
        ProviderFailureKind.NETWORK,
        "$providerName request timed out.",
        exception
    )
} catch (exception: IOException) {
    throw AiProviderException(
        ProviderFailureKind.NETWORK,
        "$providerName request failed due to a network error.",
        exception
    )
}
