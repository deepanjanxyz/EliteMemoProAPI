package com.deepanjanxyz.notepad.core.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.deepanjanxyz.notepad.core.domain.memory.MutableMemoryConsent
import kotlinx.coroutines.flow.first

class MemoryConsentRepository(
    context: Context
) : MutableMemoryConsent {
    private val dataStore = context.applicationContext.coreDataStore

    override suspend fun isEnabled(): Boolean =
        dataStore.data.first()[MEMORY_ENABLED] ?: false

    override suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[MEMORY_ENABLED] = enabled }
    }

    private companion object {
        val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
    }
}
