package org.starfall.generative.database.repositories

import androidx.room.withTransaction
import org.starfall.generative.database.room.AppDatabase
import org.starfall.generative.database.room.entities.VoiceServiceEntity
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.state.ImmediateState
import org.starfall.generative.shared.state.upsert

class VoiceRepository(private val db: AppDatabase) {
    private val dao = db.voiceServiceDao()
    private val ordering = compareBy(VoiceService::sortOrder, VoiceService::id)
    private val state = ImmediateState(load = {
        dao.snapshot().map {
            VoiceService(it.id, it.name, it.icon, VoiceSource.valueOf(it.source),
                it.providerId, it.modelId, it.systemComponent, it.language, it.sortOrder)
        }
    })
    val allServices = state.flow
    val currentServices: List<VoiceService>? get() = state.value

    suspend fun save(service: VoiceService) {
        state.mutate({ it.upsert(service, VoiceService::id).sortedWith(ordering) }) {
            dao.save(service.toEntity())
        }
    }

    suspend fun delete(id: String) {
        state.mutate({ it.filterNot { item -> item.id == id } }) { dao.delete(id) }
    }

    fun reorder(ids: List<String>) {
        val positions = ids.withIndex().associate { it.value to it.index }
        state.enqueue({ items ->
            items.map { item -> positions[item.id]?.let { item.copy(sortOrder = it) } ?: item }
                .sortedWith(ordering)
        }) {
            db.withTransaction { positions.forEach { (id, index) -> dao.move(id, index) } }
        }
    }

    suspend fun replaceAll(services: List<VoiceService>) {
        val catalog = services.distinctBy(VoiceService::id).sortedWith(ordering)
        state.mutate({ catalog }) {
            db.withTransaction {
                dao.clear()
                catalog.forEach { dao.save(it.toEntity()) }
            }
        }
    }

    private fun VoiceService.toEntity() =
        VoiceServiceEntity(id, name, icon, source.name, providerId, modelId, systemComponent, language, sortOrder)
}
