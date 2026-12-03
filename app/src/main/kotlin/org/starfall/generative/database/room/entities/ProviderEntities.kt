package org.starfall.generative.database.room.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "provider_groups")
data class ProviderGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sortOrder: Int,
    val icon: String?
)

@Entity(
    tableName = "model_providers",
    foreignKeys = [ForeignKey(
        entity = ProviderAuthEntity::class,
        parentColumns = ["id"],
        childColumns = ["authId"],
        onDelete = ForeignKey.SET_NULL,
        onUpdate = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["authId"], name = "index_model_providers_authId")]
)
data class ModelProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String,
    val baseUrl: String,
    val icon: String?,
    val sortOrder: Int,
    val groupId: String?,
    val authId: String?,
    val supportStream: Boolean,
    val responsesApi: Boolean,
    val customListModelsUrl: String?,
    val maxTokens: Int,
    val multipleApiKeys: Boolean,
    val modelSelectionMode: String
)

@Entity(
    tableName = "provider_auth",
    indices = [Index(value = ["updatedAt"], name = "index_provider_auth_updatedAt")]
)
data class ProviderAuthEntity(
    @androidx.room.PrimaryKey val id: String,
    val encryptedPayload: String,
    val payloadVersion: Int,
    val cipherVersion: Int,
    val state: String,
    val updatedAt: Long
)

@Entity(
    tableName = "provider_model_selection",
    primaryKeys = ["providerId", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ModelProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["providerId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["providerId", "modelId"], name = "index_provider_model_selection_model")]
)
data class ProviderModelSelectionEntity(
    val providerId: String,
    val ordinal: Int,
    val modelId: String
)

@Entity(
    tableName = "provider_model_configurations",
    primaryKeys = ["providerId", "modelId"],
    foreignKeys = [ForeignKey(
        entity = ModelProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["providerId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["providerId", "ordinal"], unique = true, name = "index_provider_model_configurations_order")]
)
data class ProviderModelConfigurationEntity(
    val providerId: String,
    val modelId: String,
    val ordinal: Int,
    val temperature: Double?,
    val topP: Double?,
    val topK: Int?,
    val supportStream: Boolean?,
    val displayName: String,
    val contextWindowTokens: Int,
    val modelType: String,
    val supportsVision: Boolean,
    val supportsVideoInput: Boolean,
    val supportsAudioInput: Boolean,
    val supportsThinking: Boolean,
    val reasoningEffort: String?,
    val thinkingLevel: String?,
    val supportsToolCalls: Boolean,
    val legacySendThinkingContent: Boolean?,
    val thinkingPassback: String?,
    val icon: String?,
    /** Image/video API integration selected for this model. */
    val mediaApiType: String,
    /** Reusable custom media profile selected for this model. */
    val mediaRequestProfileId: String
)

@Entity(
    tableName = "provider_model_values",
    primaryKeys = ["providerId", "modelId", "listKind", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ProviderModelConfigurationEntity::class,
        parentColumns = ["providerId", "modelId"],
        childColumns = ["providerId", "modelId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["providerId", "modelId", "listKind"], name = "index_provider_model_values_list")]
)
data class ProviderModelValueEntity(
    val providerId: String,
    val modelId: String,
    val listKind: String,
    val ordinal: Int,
    val value: String
)

@Entity(
    tableName = "provider_catalog_models",
    primaryKeys = ["providerId", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ModelProviderEntity::class,
        parentColumns = ["id"],
        childColumns = ["providerId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["providerId", "modelId"], name = "index_provider_catalog_models_model")]
)
data class ProviderCatalogModelEntity(
    val providerId: String,
    val ordinal: Int,
    val modelId: String,
    val displayName: String,
    val icon: String?,
    val catalogProviderId: String,
    val inputText: Boolean,
    val inputImage: Boolean,
    val inputVideo: Boolean,
    val inputEmbed: Boolean,
    val inputAudio: Boolean,
    val inputOthers: String?,
    val outputText: Boolean,
    val outputImage: Boolean,
    val outputVideo: Boolean,
    val outputEmbed: Boolean,
    val outputAudio: Boolean,
    val outputOthers: String?
)

@Entity(
    tableName = "provider_catalog_tools",
    primaryKeys = ["providerId", "modelOrdinal", "ordinal"],
    foreignKeys = [ForeignKey(
        entity = ProviderCatalogModelEntity::class,
        parentColumns = ["providerId", "ordinal"],
        childColumns = ["providerId", "modelOrdinal"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class ProviderCatalogToolEntity(
    val providerId: String,
    val modelOrdinal: Int,
    val ordinal: Int,
    val toolName: String
)
