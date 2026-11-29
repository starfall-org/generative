package org.starfall.generative.shared.model.remote

internal data class RuntimeTerminalOwner(val profileId: String, val credentialRevision: Long)

/** A runtime's server-side sessions can outlive any individual viewer. */
internal interface RuntimeTerminals {
    suspend fun list(): List<RuntimeTerminalEntry>

    /** Attach to an existing session, or create one when [id] is null. */
    suspend fun open(id: String? = null): RemoteTerminalSession

    /** Stop the server-side session. Closing a viewer only detaches it. */
    suspend fun delete(id: String)
}

internal data class RuntimeTerminalEntry(
    val id: String,
    val running: Boolean,
    val title: String? = null,
    val directory: String? = null,
)

internal class RuntimeTerminalUnavailable : Exception()
