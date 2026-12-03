package org.starfall.generative.database.repositories

import org.starfall.generative.shared.state.upsert
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.provider.ProviderGroup
import org.starfall.generative.shared.model.provider.ProviderPlacement
import org.starfall.generative.shared.model.provider.ProviderRootOrderItem

internal data class ProviderCatalogState(val providers: List<ModelProvider>, val groups: List<ProviderGroup>)
internal val providerOrder = compareBy<ModelProvider> { it.sortOrder }.thenBy { it.id }

/** Compact the destination order before appending, including legacy Int.MAX_VALUE ranks. */
internal fun ProviderCatalogState.appendProvider(provider: ModelProvider): ProviderCatalogState {
    val destination = buildList {
        providers.filter { it.id != provider.id && it.groupId == provider.groupId }
            .forEach { add(Triple(it.id, false, it.sortOrder)) }
        if (provider.groupId == null) groups.forEach { add(Triple(it.id, true, it.sortOrder)) }
    }.sortedWith(compareBy<Triple<String, Boolean, Int>> { it.third }.thenBy { if (it.second) 0 else 1 }.thenBy { it.first })
    val providerRanks = destination.mapIndexedNotNull { index, item -> if (item.second) null else item.first to index }.toMap()
    val groupRanks = destination.mapIndexedNotNull { index, item -> if (item.second) item.first to index else null }.toMap()
    val placed = provider.copy(sortOrder = destination.size)
    return copy(
        providers = providers.filterNot { it.id == provider.id }.map { p ->
            providerRanks[p.id]?.let { p.copy(sortOrder = it) } ?: p
        }.plus(placed).sortedWith(providerOrder),
        groups = groups.map { g -> groupRanks[g.id]?.let { g.copy(sortOrder = it) } ?: g }.sortedBy { it.sortOrder }
    )
}

internal fun ProviderCatalogState.saveProviderDraft(provider: ModelProvider): ProviderCatalogState {
    val previous = providers.firstOrNull { it.id == provider.id }
    return if ((previous == null && provider.sortOrder == Int.MAX_VALUE) ||
        (previous != null && previous.groupId != provider.groupId)) appendProvider(provider)
    else copy(providers = providers.upsert(provider) { it.id }.sortedWith(providerOrder))
}

internal fun ProviderCatalogState.placeProvider(placement: ProviderPlacement): ProviderCatalogState {
    if (providers.none { it.id == placement.providerId } ||
        (placement.groupId != null && groups.none { it.id == placement.groupId })) return this
    var members = providers.map { if (it.id == placement.providerId) it.copy(groupId = placement.groupId) else it }
    val actualRoot = providerRootOrder(members, groups)
    val root = placement.rootOrder.filter { it in actualRoot }.distinct() + actualRoot.filter { it !in placement.rootOrder }
    val rootRanks = root.withIndex().associate { it.value to it.index }
    members = members.map { p ->
        rootRanks[ProviderRootOrderItem(p.id, false)]?.let { p.copy(sortOrder = it) } ?: p
    }
    placement.groupOrders.forEach { (groupId, requested) ->
        val actual = members.filter { it.groupId == groupId }.sortedWith(providerOrder).map { it.id }
        val order = requested.filter { it in actual }.distinct() + actual.filter { it !in requested }
        val ranks = order.withIndex().associate { it.value to it.index }
        members = members.map { p -> if (p.groupId == groupId) p.copy(sortOrder = ranks.getValue(p.id)) else p }
    }
    return copy(providers = members.sortedWith(providerOrder), groups = groups.map { g ->
        g.copy(sortOrder = rootRanks.getValue(ProviderRootOrderItem(g.id, true)))
    }.sortedBy { it.sortOrder })
}

internal fun providerRootOrder(providers: List<ModelProvider>, groups: List<ProviderGroup>): List<ProviderRootOrderItem> =
    (groups.map { Triple(ProviderRootOrderItem(it.id, true), it.sortOrder, 0) } +
        providers.filter { it.groupId == null }.map { Triple(ProviderRootOrderItem(it.id, false), it.sortOrder, 1) })
        .sortedWith(compareBy<Triple<ProviderRootOrderItem, Int, Int>> { it.second }.thenBy { it.third }.thenBy { it.first.id })
        .map { it.first }

internal fun ProviderCatalogState.mergeImport(importedProviders: List<ModelProvider>, importedGroups: List<ProviderGroup>?): ProviderCatalogState {
    val mergedGroups = (groups + importedGroups.orEmpty()).associateBy { it.id }.values.toList()
    val groupIds = mergedGroups.mapTo(hashSetOf()) { it.id }
    val previousById = providers.associateBy { it.id }
    val restored = importedProviders.map { provider ->
        val previous = previousById[provider.id]
        when {
            // Old backups cannot restore a complete layout. Preserve the local organization
            // for existing providers rather than overwriting it with missing/stale group IDs.
            importedGroups == null && previous != null -> provider.copy(groupId = previous.groupId, sortOrder = previous.sortOrder)
            provider.groupId != null && provider.groupId !in groupIds -> provider.copy(groupId = null)
            else -> provider
        }
    }
    return ProviderCatalogState(
        providers = (providers + restored).associateBy { it.id }.values.sortedWith(providerOrder),
        groups = mergedGroups.sortedWith(compareBy<ProviderGroup> { it.sortOrder }.thenBy { it.id })
    )
}

internal fun ProviderCatalogState.withSavedModels(providerId: String, modelIds: List<String>, modelConfigs: Map<String, org.starfall.generative.shared.model.language.ModelConfiguration>) =
    copy(providers = providers.map { provider ->
        if (provider.id == providerId) provider.copy(config = provider.config.copy(
            modelIds = modelIds, modelConfigs = modelConfigs)) else provider
    })
