package com.deepanjanxyz.notepad.core.data.memory

import com.deepanjanxyz.notepad.core.domain.memory.MemoryEntry
import com.deepanjanxyz.notepad.core.domain.memory.MemoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class MemoryRepositoryImpl(
    private val memoryDao: MemoryDao
) : MemoryRepository {
    override fun observe(query: String): Flow<List<MemoryEntry>> =
        memoryDao.observe(query.trim()).map { entries -> entries.map(MemoryEntryEntity::toDomain) }

    override suspend fun save(entry: MemoryEntry): Long =
        if (entry.id <= 0L) {
            memoryDao.insert(MemoryEntryEntity.fromDomain(entry))
        } else {
            memoryDao.update(MemoryEntryEntity.fromDomain(entry))
            entry.id
        }

    override suspend fun delete(id: Long) = memoryDao.delete(id)

    override suspend fun clear() = memoryDao.clear()
}
