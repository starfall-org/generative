package org.starfall.generative.database.room.dao

import androidx.room.*
import org.starfall.generative.database.room.entities.McpServerEntity
import org.starfall.generative.database.room.entities.McpAuthEntity
import org.starfall.generative.database.room.entities.McpToolCacheEntity
import org.starfall.generative.database.room.entities.McpCachedToolEntity

@Dao
interface McpServerDao {
    @Query("SELECT * FROM mcp_servers ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllServers(): List<McpServerEntity>

    @Query("SELECT * FROM mcp_servers WHERE id = :id")
    suspend fun getServerById(id: String): McpServerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(server: McpServerEntity)

    @Query("UPDATE mcp_servers SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM mcp_auth WHERE id = :id")
    suspend fun getAuth(id: String): McpAuthEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuth(auth: McpAuthEntity)

    @Query("DELETE FROM mcp_auth WHERE id = :id")
    suspend fun deleteAuth(id: String)

    @Query("SELECT * FROM mcp_tool_caches WHERE serverId = :serverId")
    suspend fun getToolCache(serverId: String): McpToolCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToolCache(cache: McpToolCacheEntity)

    @Query("DELETE FROM mcp_cached_tools WHERE serverId = :serverId")
    suspend fun deleteCachedTools(serverId: String)

    @Query("SELECT * FROM mcp_cached_tools WHERE serverId = :serverId ORDER BY ordinal ASC")
    suspend fun getCachedTools(serverId: String): List<McpCachedToolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCachedTools(tools: List<McpCachedToolEntity>)
}
