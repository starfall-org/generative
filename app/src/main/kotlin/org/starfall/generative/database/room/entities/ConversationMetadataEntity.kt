package org.starfall.generative.database.room.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "conversations",
    indices = [Index(value = ["updatedAt", "id"], name = "index_conversations_updatedAt")]
)
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val tokenCount: Int?,
    val providerId: String,
    val modelId: String,
    val profileId: String?,
    val reasoningEffort: String?,
    /** JSON array of the instruction ids switched on for this chat; null while it follows the library default. */
    @ColumnInfo(name = "selectedPromptIds") val selectedInstructionIds: String? = null,
    @ColumnInfo(defaultValue = "'{}'") val remoteWorkspacesJson: String = "{}"
)
