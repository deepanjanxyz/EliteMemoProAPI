package com.deepanjanxyz.notepad.core.domain.memory

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AuthorizedMemoryTest {
    @Test
    fun memoryStartsDisabledAndRequiresExplicitConsentToSave() = runBlocking {
        val repository = TestMemoryRepository()
        val consent = TestMemoryConsent()
        val memory = AuthorizedMemory(repository, consent)
        val entry = MemoryEntry(content = "Use dark theme", createdAt = 1L, updatedAt = 1L)

        assertEquals(emptyList<MemoryEntry>(), memory.observe().first())
        assertThrows(IllegalStateException::class.java) {
            runBlocking { memory.save(entry) }
        }
        assertEquals(0, repository.entries.size)

        consent.setEnabled(true)
        memory.save(entry)
        assertEquals("Use dark theme", memory.observe().first().single().content)
    }

    private class TestMemoryRepository : MemoryRepository {
        val entries = mutableListOf<MemoryEntry>()

        override fun observe(query: String): Flow<List<MemoryEntry>> =
            flowOf(
                entries.filter { query.isBlank() || it.content.contains(query, ignoreCase = true) }
            )

        override suspend fun save(entry: MemoryEntry): Long {
            entries += entry.copy(id = entries.size + 1L)
            return entries.last().id
        }

        override suspend fun delete(id: Long) {
            entries.removeAll { it.id == id }
        }

        override suspend fun clear() {
            entries.clear()
        }
    }

    private class TestMemoryConsent : MutableMemoryConsent {
        private var enabled = false

        override suspend fun isEnabled(): Boolean = enabled

        override suspend fun setEnabled(enabled: Boolean) {
            this.enabled = enabled
        }
    }
}
