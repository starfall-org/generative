package org.starfall.generative.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import org.starfall.generative.database.repositories.ServerConnectionProfile
import org.starfall.generative.features.machines.details.ui.MachineDetailsScreen
import org.starfall.generative.features.machines.details.ui.RemoteMachineSettings
import org.starfall.generative.features.machines.list.ui.RemoteMachinesScreen
import org.starfall.generative.features.machines.shared.logic.RemoteMachinesViewModel
import org.starfall.generative.features.machines.shared.ui.terminal.RemoteTerminalScreen
import org.starfall.generative.features.serverconnection.logic.ServerConnections
import org.starfall.generative.shared.model.RemoteMachine
import org.starfall.generative.shared.model.RemoteMachineState
import org.starfall.generative.shared.ui.LoadingIndicator
import org.starfall.generative.shared.ui.screens.ScreenDestination

internal object TerminalRoutes {
    const val RUNTIME = "runtime-terminal/{runtimeId}?directory={directory}"
    const val MACHINE = "terminal/{machineId}"

    fun runtime(id: String, directory: String?): String {
        val route = "runtime-terminal/${Uri.encode(id)}"
        return if (directory == null) route else "$route?directory=${Uri.encode(directory)}"
    }

    fun machine(id: String): String = "terminal/${Uri.encode(id)}"
}

internal sealed interface RemoteMachinePage {
    data class Editor(val machine: RemoteMachine, val isNew: Boolean) : RemoteMachinePage
    data object Settings : RemoteMachinePage
}

internal fun RetainedNavGraphBuilder.terminalScreens(
    navController: NavHostController,
    serverConnections: ServerConnections,
    serverProfilesState: State<List<ServerConnectionProfile>>,
    profilesLoadedState: State<Boolean>,
    remoteMachinesViewModel: RemoteMachinesViewModel,
    machinesState: State<RemoteMachineState>,
) {
    val serverProfiles by serverProfilesState
    val profilesLoaded by profilesLoadedState
    composable(
        TerminalRoutes.RUNTIME,
        arguments = listOf(
            navArgument("runtimeId") { type = NavType.StringType },
            navArgument("directory") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
        )
    ) { entry ->
        val runtimeId = entry.arguments?.getString("runtimeId")
        val directory = entry.arguments?.getString("directory")
        val profile = serverProfiles.firstOrNull { it.id == runtimeId }
        if (profile != null) {
            val access = remember(profile, directory) { serverConnections.terminalAccess(profile, directory) }
            key(access.key, directory) {
                RemoteTerminalScreen(
                    targetId = access.key,
                    targetLabel = access.displayName,
                    owner = access.owner,
                    loadRuntime = access.load,
                    onDismiss = { navController.popBackStack() },
                )
            }
        } else if (profilesLoaded) {
            LaunchedEffect(runtimeId) { navController.popBackStack() }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        }
    }

    composable(
        TerminalRoutes.MACHINE,
        arguments = listOf(navArgument("machineId") { type = NavType.StringType })
    ) { entry ->
        val machineId = entry.arguments?.getString("machineId")
        val machine = machinesState.value.machines.firstOrNull { it.id == machineId }
        if (machine != null) {
            key(machine.id) {
                RemoteTerminalScreen(
                    machine = machine,
                    openTerminal = { selectedMachine, askSecret ->
                        remoteMachinesViewModel.openTerminal(selectedMachine, askSecret = askSecret)
                    },
                    disconnect = remoteMachinesViewModel::disconnect,
                    onDismiss = { navController.popBackStack() }
                )
            }
        } else {
            // Wait for stored machines to load on a cold notification launch.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        }
    }
}

internal fun RetainedNavGraphBuilder.remoteMachineScreens(
    navController: NavHostController,
    serverConnections: ServerConnections,
    remoteMachinesViewModel: RemoteMachinesViewModel,
    machinesState: State<RemoteMachineState>,
    machinePage: MutableState<RemoteMachinePage?>,
    openTerminal: (RemoteMachine) -> Unit,
) {
    val remoteMachineState by machinesState
    var remoteMachinePage by machinePage
    composable(AppDestination.SERVER_CONNECTIONS.route) {
        org.starfall.generative.features.serverconnection.ui.ServerConnectionsScreen(serverConnections,
            onProviders = { navController.navigate("server_inventory/${Uri.encode(it)}/providers") },
            onMcp = { navController.navigate("server_inventory/${Uri.encode(it)}/mcp") },
            onBack = { navController.popBackStack() })
    }
    composable(
        "server_inventory/{connectionId}/{kind}?directory={directory}",
        arguments = listOf(navArgument("directory") {
            type = NavType.StringType
            nullable = true
            defaultValue = null
        })
    ) { entry ->
        val connectionId = entry.arguments?.getString("connectionId").orEmpty()
        val kind = entry.arguments?.getString("kind").orEmpty()
        ServerCatalogDestination(
            service = serverConnections, connectionId = connectionId,
            providers = kind == "providers",
            onBack = { navController.popBackStack() },
            directory = entry.arguments?.getString("directory").takeIf { kind == "mcp" },
        )
    }
    composable(AppDestination.REMOTE_MACHINES.route) {
        // Sub-pages are transient: never restore an editor/settings page on re-entry.
        DisposableEffect(Unit) {
            onDispose {
                remoteMachinePage = null
            }
        }
        ScreenDestination(
            page = remoteMachinePage,
            onClosed = { remoteMachinePage = null }
        ) { selected ->
            when {
                selected is RemoteMachinePage.Editor -> MachineDetailsScreen(
                    initial = selected.machine,
                    state = remoteMachineState,
                    onSave = {
                        remoteMachinesViewModel.saveMachine(it)
                        remoteMachinePage = null
                    },
                    onBack = { remoteMachinePage = null },
                    onRefreshIp = { remoteMachinesViewModel.refreshIp(it) },
                    onFetchUsername = { remoteMachinesViewModel.fetchGCloudUsername(it) },
                    onAuthorizeOAuth = { remoteMachinesViewModel.authorize(it) },
                    onStoreAndroidOAuthToken = { client, token ->
                        remoteMachinesViewModel.storeAndroidOAuthToken(
                            client,
                            token
                        )
                    }
                )

                selected == RemoteMachinePage.Settings -> RemoteMachineSettings(
                    state = remoteMachineState,
                    viewModel = remoteMachinesViewModel,
                    onBack = { remoteMachinePage = null }
                )

                else -> RemoteMachinesScreen(
                    viewModel = remoteMachinesViewModel,
                    onBack = { navController.popBackStack() },
                    onOpenEditor = { machine, isNew ->
                        remoteMachinePage = RemoteMachinePage.Editor(machine, isNew)
                    },
                    onOpenSettings = { remoteMachinePage = RemoteMachinePage.Settings },
                    onOpenTerminal = { machine ->
                        openTerminal(machine)
                    },
                    onOpenFiles = { machine -> navController.navigate(BrowserRoutes.explorer(machine.id)) }
                )
            }
        }
    }
}
