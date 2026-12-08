package com.deepanjanxyz.notepad.core.data.memory

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryDao {
    @Query(
        "SELECT * FROM memory_entries " +
            "WHERE :query = '' OR content LIKE '%' || :query || '%' " +
            "ORDER BY updatedAt DESC"
    )
    fun observe(query: String): Flow<List<MemoryEntryEntity>>

    @Insert
    suspend fun insert(entry: MemoryEntryEntity): Long

    @Update
    suspend fun update(entry: MemoryEntryEntity)

    @Query("DELETE FROM memory_entries WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM memory_entries")
    suspend fun clear()
}
