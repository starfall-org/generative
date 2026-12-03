package org.starfall.generative.database.room.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import org.starfall.generative.database.room.entities.VoiceServiceEntity

@Dao
interface VoiceServiceDao {
    @Query("SELECT * FROM voice_services ORDER BY sortOrder, id")
    suspend fun snapshot(): List<VoiceServiceEntity>

    @Upsert
    suspend fun save(service: VoiceServiceEntity)

    @Query("DELETE FROM voice_services WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM voice_services")
    suspend fun clear()

    @Query("UPDATE voice_services SET sortOrder = :position WHERE id = :id")
    suspend fun move(id: String, position: Int)
}
