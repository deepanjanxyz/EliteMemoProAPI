package com.deepanjanxyz.notepad.core.data.memory

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [MemoryEntryEntity::class],
    version = 1,
    exportSchema = true
)
abstract class CoreDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao
}
