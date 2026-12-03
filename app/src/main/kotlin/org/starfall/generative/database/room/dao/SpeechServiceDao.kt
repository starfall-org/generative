package org.starfall.generative.database.room.dao

import androidx.room.*
import org.starfall.generative.database.room.entities.SpeechServiceEntity
import org.starfall.generative.database.room.entities.SpeechAuthEntity

@Dao
interface SpeechServiceDao {
    @Query("SELECT * FROM speech_services ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllSpeechServices(): List<SpeechServiceEntity>

    @Query("SELECT * FROM speech_services WHERE id = :id")
    suspend fun getServiceById(id: String): SpeechServiceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(service: SpeechServiceEntity)

    @Query("UPDATE speech_services SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int)

    @Query("DELETE FROM speech_services WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM speech_auth WHERE id = :id")
    suspend fun getAuth(id: String): SpeechAuthEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuth(auth: SpeechAuthEntity)

    @Query("DELETE FROM speech_auth WHERE id = :id")
    suspend fun deleteAuth(id: String)
}
