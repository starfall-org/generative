package org.starfall.generative.database.room.dao

import androidx.room.*
import org.starfall.generative.database.room.entities.ProviderGroupEntity

@Dao
interface ProviderGroupDao {
    @Query("SELECT * FROM provider_groups WHERE id = :id")
    suspend fun getGroupById(id: String): ProviderGroupEntity?

    @Query("SELECT * FROM provider_groups ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllGroupsOnce(): List<ProviderGroupEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(group: ProviderGroupEntity)

    @Query("UPDATE provider_groups SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int)

    @Query("DELETE FROM provider_groups WHERE id = :id")
    suspend fun deleteById(id: String)
}
