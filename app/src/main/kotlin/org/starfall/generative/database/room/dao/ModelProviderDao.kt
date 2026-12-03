package org.starfall.generative.database.room.dao

import androidx.room.*
import org.starfall.generative.database.room.entities.ModelProviderEntity
import org.starfall.generative.database.room.entities.ProviderAuthEntity
import org.starfall.generative.database.room.entities.ProviderModelSelectionEntity
import org.starfall.generative.database.room.entities.ProviderModelConfigurationEntity
import org.starfall.generative.database.room.entities.ProviderModelValueEntity
import org.starfall.generative.database.room.entities.ProviderCatalogModelEntity
import org.starfall.generative.database.room.entities.ProviderCatalogToolEntity

@Dao
interface ModelProviderDao {
    @Query("SELECT * FROM model_providers ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllProviders(): List<ModelProviderEntity>

    @Query("SELECT * FROM model_providers WHERE id = :id")
    suspend fun getProviderById(id: String): ModelProviderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(provider: ModelProviderEntity)

    @Query("UPDATE model_providers SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int)

    @Query("UPDATE model_providers SET groupId = :groupId WHERE id = :id")
    suspend fun updateGroup(id: String, groupId: String?)

    @Query("UPDATE model_providers SET groupId = :groupId, sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateGroupAndSortOrder(id: String, groupId: String?, sortOrder: Int)

    @Query("SELECT * FROM model_providers WHERE groupId = :groupId ORDER BY sortOrder ASC, id ASC")
    suspend fun getProvidersByGroup(groupId: String): List<ModelProviderEntity>

    @Query("SELECT * FROM model_providers WHERE groupId IS NULL ORDER BY sortOrder ASC, id ASC")
    suspend fun getUngroupedProviders(): List<ModelProviderEntity>

    @Query("UPDATE model_providers SET groupId = NULL WHERE groupId = :groupId")
    suspend fun clearGroup(groupId: String)

    @Query("DELETE FROM model_providers WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM provider_auth WHERE id = :id")
    suspend fun getAuth(id: String): ProviderAuthEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuth(auth: ProviderAuthEntity)

    @Query("DELETE FROM provider_auth WHERE id = :id")
    suspend fun deleteAuth(id: String)

    @Query("SELECT * FROM provider_model_selection WHERE providerId = :providerId ORDER BY ordinal ASC")
    suspend fun getModelSelection(providerId: String): List<ProviderModelSelectionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertModelSelection(items: List<ProviderModelSelectionEntity>)

    @Query("DELETE FROM provider_model_selection WHERE providerId = :providerId")
    suspend fun deleteModelSelection(providerId: String)

    @Query("SELECT * FROM provider_model_configurations WHERE providerId = :providerId ORDER BY ordinal ASC")
    suspend fun getModelConfigurations(providerId: String): List<ProviderModelConfigurationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertModelConfigurations(items: List<ProviderModelConfigurationEntity>)

    @Query("DELETE FROM provider_model_configurations WHERE providerId = :providerId")
    suspend fun deleteModelConfigurations(providerId: String)

    @Query("SELECT * FROM provider_model_values WHERE providerId = :providerId ORDER BY modelId ASC, listKind ASC, ordinal ASC")
    suspend fun getModelValues(providerId: String): List<ProviderModelValueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertModelValues(items: List<ProviderModelValueEntity>)

    @Query("DELETE FROM provider_model_values WHERE providerId = :providerId")
    suspend fun deleteModelValues(providerId: String)

    @Query("SELECT * FROM provider_catalog_models WHERE providerId = :providerId ORDER BY ordinal ASC")
    suspend fun getCatalogModels(providerId: String): List<ProviderCatalogModelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCatalogModels(items: List<ProviderCatalogModelEntity>)

    @Query("DELETE FROM provider_catalog_models WHERE providerId = :providerId")
    suspend fun deleteCatalogModels(providerId: String)

    @Query("SELECT * FROM provider_catalog_tools WHERE providerId = :providerId ORDER BY modelOrdinal ASC, ordinal ASC")
    suspend fun getCatalogTools(providerId: String): List<ProviderCatalogToolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCatalogTools(items: List<ProviderCatalogToolEntity>)

    @Query("DELETE FROM provider_catalog_tools WHERE providerId = :providerId")
    suspend fun deleteCatalogTools(providerId: String)
}
