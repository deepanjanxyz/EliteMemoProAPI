package com.deepanjanxyz.notepad.core.domain.memory

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

data class MemoryEntry(
    val id: Long = 0L,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long
) {
    init {
        require(content.isNotBlank()) { "Memory content must not be blank." }
    }
}

interface MemoryRepository {
    fun observe(query: String = ""): Flow<List<MemoryEntry>>
    suspend fun save(entry: MemoryEntry): Long
    suspend fun delete(id: Long)
    suspend fun clear()
}

interface MemoryConsent {
    suspend fun isEnabled(): Boolean
}

interface MutableMemoryConsent : MemoryConsent {
    suspend fun setEnabled(enabled: Boolean)
}

class AuthorizedMemory(
    private val repository: MemoryRepository,
    private val consent: MemoryConsent
) {
    fun observe(query: String = ""): Flow<List<MemoryEntry>> = flow {
        if (consent.isEnabled()) {
            emitAll(repository.observe(query))
        } else {
            emit(emptyList())
        }
    }

    suspend fun save(entry: MemoryEntry): Long {
        check(consent.isEnabled()) { "Memory storage has not been enabled by the user." }
        return repository.save(entry)
    }

    suspend fun delete(id: Long) = repository.delete(id)

    suspend fun clear() = repository.clear()
}
