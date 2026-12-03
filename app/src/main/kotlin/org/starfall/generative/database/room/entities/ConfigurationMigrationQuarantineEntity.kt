package org.starfall.generative.database.room.entities

import androidx.room.Entity

@Entity(tableName = "configuration_migration_quarantine")
data class ConfigurationMigrationQuarantineEntity(
    @androidx.room.PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ownerType: String,
    val ownerId: String,
    val fieldName: String,
    val rawValue: String?,
    val errorCode: String
)
