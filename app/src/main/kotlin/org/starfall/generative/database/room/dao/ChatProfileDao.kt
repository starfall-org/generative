package org.starfall.generative.database.room.dao

import androidx.room.*
import org.starfall.generative.database.room.entities.ChatProfileEntity
import org.starfall.generative.database.room.entities.ChatProfileConfigEntity
import org.starfall.generative.database.room.entities.ChatProfileMcpAccessEntity
import org.starfall.generative.database.room.entities.ChatProfileMcpToolEntity
import org.starfall.generative.database.room.entities.ChatProfileActiveMcpEntity
import org.starfall.generative.database.room.entities.ChatProfileActiveModelToolEntity

@Dao
interface ChatProfileDao {
    @Query("SELECT * FROM chat_profiles ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllProfiles(): List<ChatProfileEntity>

    @Query("SELECT * FROM chat_profiles WHERE id = :id")
    suspend fun getProfileById(id: String): ChatProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(profile: ChatProfileEntity)

    @Query("UPDATE chat_profiles SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int)

    @Query("DELETE FROM chat_profiles WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM chat_profile_configs WHERE profileId = :profileId")
    suspend fun getConfig(profileId: String): ChatProfileConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConfig(config: ChatProfileConfigEntity)

    @Query("SELECT * FROM chat_profile_mcp_access WHERE profileId = :profileId ORDER BY ordinal ASC")
    suspend fun getMcpAccess(profileId: String): List<ChatProfileMcpAccessEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMcpAccess(items: List<ChatProfileMcpAccessEntity>)

    @Query("DELETE FROM chat_profile_mcp_access WHERE profileId = :profileId")
    suspend fun deleteMcpAccess(profileId: String)

    @Query("SELECT * FROM chat_profile_mcp_tools WHERE profileId = :profileId ORDER BY serverId ASC, ordinal ASC")
    suspend fun getMcpTools(profileId: String): List<ChatProfileMcpToolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMcpTools(items: List<ChatProfileMcpToolEntity>)

    @Query("DELETE FROM chat_profile_mcp_tools WHERE profileId = :profileId")
    suspend fun deleteMcpTools(profileId: String)

    @Query("SELECT * FROM chat_profile_active_mcp WHERE profileId = :profileId ORDER BY ordinal ASC")
    suspend fun getActiveMcp(profileId: String): List<ChatProfileActiveMcpEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActiveMcp(items: List<ChatProfileActiveMcpEntity>)

    @Query("DELETE FROM chat_profile_active_mcp WHERE profileId = :profileId")
    suspend fun deleteActiveMcp(profileId: String)

    @Query("SELECT * FROM chat_profile_active_model_tools WHERE profileId = :profileId ORDER BY ordinal ASC")
    suspend fun getActiveModelTools(profileId: String): List<ChatProfileActiveModelToolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActiveModelTools(items: List<ChatProfileActiveModelToolEntity>)

    @Query("DELETE FROM chat_profile_active_model_tools WHERE profileId = :profileId")
    suspend fun deleteActiveModelTools(profileId: String)
}
