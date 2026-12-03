package org.starfall.generative.database.room.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "voice_services")
data class VoiceServiceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val icon: String?,
    val source: String,
    val providerId: String?,
    val modelId: String?,
    val systemComponent: String?,
    val language: String,
    val sortOrder: Int
)
