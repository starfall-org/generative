package org.starfall.generative.database.room.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "mcp_servers",
    foreignKeys = [ForeignKey(
        entity = McpAuthEntity::class,
        parentColumns = ["id"],
        childColumns = ["authId"],
        onDelete = ForeignKey.SET_NULL,
        onUpdate = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["authId"], name = "index_mcp_servers_authId")]
)
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val url: String?,
    val icon: String?,
    val sortOrder: Int,
    val authId: String?,
    val cacheState: String
)

@Entity(tableName = "mcp_auth")
data class McpAuthEntity(
    @androidx.room.PrimaryKey val id: String,
    val encryptedPayload: String,
    val payloadVersion: Int,
    val cipherVersion: Int,
    val state: String,
    val updatedAt: Long
)

@Entity(
    tableName = "mcp_tool_caches",
    primaryKeys = ["serverId"],
    foreignKeys = [ForeignKey(
        entity = McpServerEntity::class,
        parentColumns = ["id"],
        childColumns = ["serverId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class McpToolCacheEntity(
    val serverId: String,
    val state: String
)

@Entity(
    tableName = "mcp_cached_tools",
    primaryKeys = ["serverId", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = McpServerEntity::class,
        parentColumns = ["id"],
        childColumns = ["serverId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class McpCachedToolEntity(
    val serverId: String,
    val ordinal: Int,
    val name: String,
    val description: String,
    val toolServerId: String?,
    val originalName: String,
    val remoteMachineId: String?
)
