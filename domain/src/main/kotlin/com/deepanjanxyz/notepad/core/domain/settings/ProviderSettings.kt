package com.deepanjanxyz.notepad.core.domain.settings

import kotlinx.coroutines.flow.Flow

data class ProviderSettings(
    val providerId: String,
    val model: String,
    val endpoint: String,
    val enabled: Boolean,
    val hasCredential: Boolean
)

interface ProviderSettingsRepository {
    val settings: Flow<List<ProviderSettings>>

    suspend fun update(
        providerId: String,
        model: String,
        endpoint: String,
        enabled: Boolean
    )

    suspend fun saveCredential(providerId: String, credential: String)
    suspend fun getCredential(providerId: String): String?
    suspend fun clearCredential(providerId: String)
}
