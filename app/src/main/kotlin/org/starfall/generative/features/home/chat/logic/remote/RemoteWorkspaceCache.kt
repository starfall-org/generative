package org.starfall.generative.features.home.chat.logic.remote

import kotlinx.coroutines.CancellationException
import org.starfall.generative.integrations.generativeserver.RemoteCacheScope
import org.starfall.generative.integrations.generativeserver.RemoteConversationCache
import org.starfall.generative.integrations.generativeserver.*

internal suspend fun <T> cacheOrNull(action: suspend () -> T): T? = try { action() }
catch (e: CancellationException) { throw e }
catch (_: Exception) { null }

/** Best-effort access to the existing owner-scoped disk cache, never swallowing cancellation. */
internal class RemoteWorkspaceCache(private val cache: RemoteConversationCache?) {
    suspend fun cached(id: String, owner: RemoteCacheScope?): ServerSnapshot? =
        if (owner == null || cache == null) null else cacheOrNull { cache.snapshot(owner, id) }
    suspend fun store(snapshot: ServerSnapshot, owner: RemoteCacheScope?) {
        if (owner != null && cache != null) cacheOrNull { cache.save(owner, snapshot) }
    }
    suspend fun storeList(items: List<SessionListItem>, owner: RemoteCacheScope?) {
        if (owner != null && cache != null) cacheOrNull {
            cache.saveList(owner, items)
            cache.prune(owner, items.mapTo(mutableSetOf()) { it.id })
        }
    }
    suspend fun list(owner: RemoteCacheScope?): List<SessionListItem>? =
        if (owner == null || cache == null) null else cacheOrNull { cache.list(owner) }

    suspend fun remove(owner: RemoteCacheScope?, id: String) {
        if (owner != null && cache != null) cacheOrNull { cache.remove(owner, id) }
    }
}
