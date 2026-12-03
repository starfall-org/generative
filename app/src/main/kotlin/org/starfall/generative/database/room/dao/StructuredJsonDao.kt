package org.starfall.generative.database.room.dao

import androidx.room.*
import org.starfall.generative.database.room.entities.StructuredJsonDocumentEntity
import org.starfall.generative.database.room.entities.StructuredJsonNodeEntity

@Dao
interface StructuredJsonDao {
    @Query("SELECT * FROM structured_json_documents WHERE ownerType = :ownerType AND ownerId = :ownerId AND fieldName = :fieldName LIMIT 1")
    suspend fun getDocument(ownerType: String, ownerId: String, fieldName: String): StructuredJsonDocumentEntity?

    @Query("SELECT * FROM structured_json_nodes WHERE documentId = :documentId ORDER BY nodeId ASC")
    suspend fun getNodes(documentId: String): List<StructuredJsonNodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(document: StructuredJsonDocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodes(nodes: List<StructuredJsonNodeEntity>)

    @Query("DELETE FROM structured_json_documents WHERE id = :documentId")
    suspend fun deleteDocument(documentId: String)
}
