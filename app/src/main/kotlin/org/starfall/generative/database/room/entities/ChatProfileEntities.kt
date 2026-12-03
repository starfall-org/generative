package org.starfall.generative.database.room.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "chat_profiles")
data class ChatProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val icon: String?,
    val sortOrder: Int
)

@Entity(
    tableName = "chat_profile_configs",
    primaryKeys = ["profileId"],
    foreignKeys = [ForeignKey(
        entity = ChatProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class ChatProfileConfigEntity(
    val profileId: String,
    val systemPrompt: String
)

@Entity(
    tableName = "chat_profile_mcp_access",
    primaryKeys = ["profileId", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ChatProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["profileId", "serverId"], unique = true, name = "index_chat_profile_mcp_access_server")]
)
data class ChatProfileMcpAccessEntity(
    val profileId: String,
    val ordinal: Int,
    val serverId: String,
    val enabled: Boolean
)

@Entity(
    tableName = "chat_profile_mcp_tools",
    primaryKeys = ["profileId", "serverId", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ChatProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["profileId", "serverId", "toolName"], unique = true, name = "index_chat_profile_mcp_tools_name")]
)
data class ChatProfileMcpToolEntity(
    val profileId: String,
    val serverId: String,
    val ordinal: Int,
    val toolName: String,
    val enabled: Boolean
)

@Entity(
    tableName = "chat_profile_active_mcp",
    primaryKeys = ["profileId", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ChatProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class ChatProfileActiveMcpEntity(val profileId: String, val ordinal: Int, val serverId: String)

@Entity(
    tableName = "chat_profile_active_model_tools",
    primaryKeys = ["profileId", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ChatProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profileId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class ChatProfileActiveModelToolEntity(val profileId: String, val ordinal: Int, val toolName: String)
