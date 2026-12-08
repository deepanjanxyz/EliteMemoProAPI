package com.deepanjanxyz.notepad.core.data.memory

import android.content.Context
import androidx.room.Room

object MemoryRepositoryProvider {
    @Volatile
    private var database: CoreDatabase? = null

    fun create(context: Context): MemoryRepositoryImpl {
        val appContext = context.applicationContext
        val instance = database ?: synchronized(this) {
            database ?: Room.databaseBuilder(
                appContext,
                CoreDatabase::class.java,
                DATABASE_NAME
            ).build().also { database = it }
        }
        return MemoryRepositoryImpl(instance.memoryDao())
    }

    private const val DATABASE_NAME = "elite_memo_core.db"
}
