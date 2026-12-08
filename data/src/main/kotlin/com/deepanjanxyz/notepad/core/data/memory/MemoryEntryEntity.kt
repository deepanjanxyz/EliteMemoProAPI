package com.deepanjanxyz.notepad.core.data.memory

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.deepanjanxyz.notepad.core.domain.memory.MemoryEntry

@Entity(tableName = "memory_entries")
data class MemoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toDomain() = MemoryEntry(id, content, createdAt, updatedAt)

    companion object {
        fun fromDomain(entry: MemoryEntry) =
            MemoryEntryEntity(entry.id, entry.content, entry.createdAt, entry.updatedAt)
    }
}
