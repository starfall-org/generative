package org.starfall.generative.database.room.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "structured_json_documents",
    indices = [Index(value = ["ownerType", "ownerId", "fieldName"], unique = true, name = "index_structured_json_documents_owner")]
)
data class StructuredJsonDocumentEntity(
    @androidx.room.PrimaryKey val id: String,
    val ownerType: String,
    val ownerId: String,
    val fieldName: String
)

@Entity(
    tableName = "structured_json_nodes",
    primaryKeys = ["documentId", "nodeId"],
    foreignKeys = [ForeignKey(
        entity = StructuredJsonDocumentEntity::class,
        parentColumns = ["id"],
        childColumns = ["documentId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["documentId", "parentNodeId", "ordinal"], name = "index_structured_json_nodes_order")]
)
data class StructuredJsonNodeEntity(
    val documentId: String,
    val nodeId: Int,
    val parentNodeId: Int?,
    val ordinal: Int,
    val objectKey: String?,
    val nodeKind: String,
    val scalarValue: String?
)
