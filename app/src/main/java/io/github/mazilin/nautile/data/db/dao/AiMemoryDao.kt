package io.github.mazilin.nautile.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import io.github.mazilin.nautile.data.db.entity.AiMemoryEntity

@Dao
interface AiMemoryDao {
    @Query("SELECT * FROM ai_memories ORDER BY id ASC")
    suspend fun list(): List<AiMemoryEntity>

    @Insert
    suspend fun insert(memory: AiMemoryEntity): Long

    @Query("UPDATE ai_memories SET text = :text WHERE id = :id")
    suspend fun update(id: Long, text: String)

    @Query("DELETE FROM ai_memories WHERE id = :id")
    suspend fun delete(id: Long)
}
