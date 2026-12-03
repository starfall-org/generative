package org.starfall.generative.navigation

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.State
import org.starfall.generative.database.repositories.ServerConnectionProfile
import org.starfall.generative.features.serverconnection.logic.ServerConnections
import org.starfall.generative.features.home.chat.logic.remote.RemoteWorkspace
import org.starfall.generative.features.home.chat.model.RemoteWorkspaceState

internal data class RuntimeProfileBinding(
    val profiles: State<List<ServerConnectionProfile>>,
    val loaded: State<Boolean>,
    val selectedServer: ServerConnectionProfile?,
    val selectedIdentity: Pair<String, Long>?,
    val identityReady: Boolean,
    val connecting: Boolean
)

@Composable
internal fun rememberRuntimeProfileBinding(
    serverConnections: ServerConnections,
    remoteWorkspace: RemoteWorkspace,
    remote: RemoteWorkspaceState
): RuntimeProfileBinding {
    val serverProfilesState = remember { mutableStateOf<List<ServerConnectionProfile>>(emptyList()) }
    val profilesLoadedState = remember { mutableStateOf(false) }
    var serverProfiles by serverProfilesState
    var profilesLoaded by profilesLoadedState
    LaunchedEffect(serverConnections) { serverConnections.profiles.collect { serverProfiles = it; profilesLoaded = true } }
    val selectedServer = serverProfiles.firstOrNull { it.id == remote.connectionId }
    val selectedIdentity = selectedServer?.let { it.id to it.credentialRevision }
    var boundRemoteIdentity by remember { mutableStateOf<Pair<String, Long>?>(null) }
    LaunchedEffect(remote.connectionId, selectedIdentity, profilesLoaded) {
        val id = remote.connectionId
        if (id == null) {
            boundRemoteIdentity = null
            return@LaunchedEffect
        }
        if (!profilesLoaded || remoteWorkspace.state.value.connectionId != id) return@LaunchedEffect
        if (selectedIdentity == null) {
            remoteWorkspace.profileRemoved()
        } else {
            // Re-pairing a profile can change credentials without changing its ID.
            if (boundRemoteIdentity?.first == id && boundRemoteIdentity != selectedIdentity) {
                remoteWorkspace.enable(id)
            }
            boundRemoteIdentity = selectedIdentity
        }
    }
    val remoteIdentityReady = selectedIdentity != null && boundRemoteIdentity == selectedIdentity
    val connecting = remote.restoring || remote.connecting || (remote.enabled && !remote.error && !remoteIdentityReady)
    return RuntimeProfileBinding(serverProfilesState, profilesLoadedState, selectedServer,
        selectedIdentity, remoteIdentityReady, connecting)
}
