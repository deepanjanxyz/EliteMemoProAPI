package com.deepanjanxyz.notepad.core.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.deepanjanxyz.notepad.core.domain.settings.ProviderSettings
import com.deepanjanxyz.notepad.core.domain.settings.ProviderSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class ProviderSettingsRepositoryImpl(
    context: Context
) : ProviderSettingsRepository {
    private val dataStore = context.applicationContext.coreDataStore
    private val cipher = AndroidKeystoreCipher()

    override val settings: Flow<List<ProviderSettings>> = dataStore.data.map { preferences ->
        preferences[PROVIDER_IDS].orEmpty()
            .sorted()
            .map { providerId ->
                ProviderSettings(
                    providerId = providerId,
                    model = preferences[modelKey(providerId)].orEmpty(),
                    endpoint = preferences[endpointKey(providerId)].orEmpty(),
                    enabled = preferences[enabledKey(providerId)] == ENABLED,
                    hasCredential = !preferences[credentialKey(providerId)].isNullOrBlank()
                )
            }
    }

    override suspend fun update(
        providerId: String,
        model: String,
        endpoint: String,
        enabled: Boolean
    ) {
        validateProviderId(providerId)
        dataStore.edit { preferences ->
            preferences[PROVIDER_IDS] = preferences[PROVIDER_IDS].orEmpty() + providerId
            preferences[modelKey(providerId)] = model.trim()
            preferences[endpointKey(providerId)] = endpoint.trim()
            preferences[enabledKey(providerId)] = if (enabled) ENABLED else DISABLED
        }
    }

    override suspend fun saveCredential(providerId: String, credential: String) {
        validateProviderId(providerId)
        require(credential.isNotBlank()) { "Provider credential must not be blank." }
        val encrypted = cipher.encrypt(credential.trim())
        dataStore.edit { preferences ->
            preferences[PROVIDER_IDS] = preferences[PROVIDER_IDS].orEmpty() + providerId
            preferences[credentialKey(providerId)] = encrypted
        }
    }

    override suspend fun getCredential(providerId: String): String? {
        validateProviderId(providerId)
        val encrypted = dataStore.data.first()[credentialKey(providerId)]
            ?.takeIf(String::isNotBlank)
            ?: return null
        return cipher.decrypt(encrypted)
    }

    override suspend fun clearCredential(providerId: String) {
        validateProviderId(providerId)
        dataStore.edit { it.remove(credentialKey(providerId)) }
    }

    private fun validateProviderId(providerId: String) {
        require(PROVIDER_ID_PATTERN.matches(providerId)) { "Invalid provider ID." }
    }

    private companion object {
        val PROVIDER_IDS = stringSetPreferencesKey("provider_ids")
        val PROVIDER_ID_PATTERN = Regex("[a-z][a-z0-9_]{0,63}")
        const val ENABLED = "enabled"
        const val DISABLED = "disabled"

        fun modelKey(providerId: String) = stringPreferencesKey("provider.$providerId.model")
        fun endpointKey(providerId: String) = stringPreferencesKey("provider.$providerId.endpoint")
        fun enabledKey(providerId: String) = stringPreferencesKey("provider.$providerId.enabled")
        fun credentialKey(providerId: String) =
            stringPreferencesKey("provider.$providerId.credential_encrypted")
    }
}
