package com.deepanjanxyz.notepad.core.data.settings

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore

internal const val CORE_DATASTORE_NAME = "elite_memo_core_settings"

internal val Context.coreDataStore by preferencesDataStore(name = CORE_DATASTORE_NAME)
