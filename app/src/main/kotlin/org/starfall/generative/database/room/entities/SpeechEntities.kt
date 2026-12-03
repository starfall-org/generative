package org.starfall.generative.database.room.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "speech_services",
    foreignKeys = [ForeignKey(
        entity = SpeechAuthEntity::class,
        parentColumns = ["id"],
        childColumns = ["authId"],
        onDelete = ForeignKey.SET_NULL,
        onUpdate = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["authId"], name = "index_speech_services_authId")]
)
data class SpeechServiceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val provider: String,
    val modelId: String?,
    val voice: String,
    val speed: Float,
    val pitch: Float,
    val sortOrder: Int,
    val icon: String?,
    val instructions: String,
    val responseFormat: String,
    val languageCode: String,
    val authId: String?
)

@Entity(tableName = "speech_auth")
data class SpeechAuthEntity(
    @androidx.room.PrimaryKey val id: String,
    val encryptedApiKey: String,
    val cipherVersion: Int,
    val updatedAt: Long
)
