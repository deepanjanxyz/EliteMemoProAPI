package com.deepanjanxyz.notepad.core.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.Preferences
import com.deepanjanxyz.notepad.core.domain.ipc.IpcAccessRepository
import com.deepanjanxyz.notepad.core.domain.ipc.TrustedCallerIdentity
import java.security.MessageDigest
import kotlinx.coroutines.flow.first

class IpcAccessRepositoryImpl(
    context: Context
) : IpcAccessRepository {
    private val dataStore = context.applicationContext.coreDataStore

    override suspend fun isApproved(identity: TrustedCallerIdentity): Boolean =
        dataStore.data.first()[approvalKey(identity)] ?: false

    override suspend fun setApproved(identity: TrustedCallerIdentity, approved: Boolean) {
        dataStore.edit { it[approvalKey(identity)] = approved }
    }

    private fun approvalKey(identity: TrustedCallerIdentity): Preferences.Key<Boolean> {
        val input = "${identity.packageName}:${identity.approvalKey}".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input)
            .joinToString("") { "%02x".format(it) }
        return booleanPreferencesKey("ipc.approved.$digest")
    }
}
