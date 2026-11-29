package org.starfall.generative.features.serverconnection.logic

import org.starfall.generative.database.repositories.ServerConnectionProfile
import org.starfall.generative.integrations.generativeserver.GenerativeRuntimeTerminals
import org.starfall.generative.integrations.generativeserver.GenerativeServerClient
import org.starfall.generative.integrations.generativeserver.GenerativeServerSessions
import org.starfall.generative.shared.model.remote.RuntimeTerminalOwner
import org.starfall.generative.shared.model.remote.RuntimeTerminals
import org.starfall.generative.shared.model.remote.RuntimeTerminalUnavailable

internal val ServerConnectionProfile.runtimeDisplayName: String
    get() = if (transport == "opencode") "OpenCode" else name

internal class RuntimeTerminalAccess(
    val key: String,
    val owner: RuntimeTerminalOwner,
    val displayName: String,
    val load: suspend () -> RuntimeTerminals,
)

internal suspend fun generativeRuntimeTerminals(
    clientFactory: suspend () -> GenerativeServerClient,
    directory: String?,
): RuntimeTerminals {
    val api = GenerativeServerSessions(clientFactory())
    val operations = try { api.terminalOperations() } finally { api.close() }
    if (!operations.containsAll(setOf("terminal.list", "terminal.create", "terminal.read", "terminal.input", "terminal.resize"))) {
        throw RuntimeTerminalUnavailable()
    }
    val close = when {
        "terminal.delete" in operations -> "terminal.delete"
        "terminal.close" in operations -> "terminal.close"
        else -> throw RuntimeTerminalUnavailable()
    }
    return GenerativeRuntimeTerminals(clientFactory, directory, close)
}
