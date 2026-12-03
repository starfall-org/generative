package org.starfall.generative.features.home.drawer.ui

import org.starfall.generative.shared.ui.menus.ContextMenuAction
import org.starfall.generative.shared.ui.menus.ContextDropdownMenu
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.database.repositories.ServerConnectionProfile
import org.starfall.generative.shared.model.RemoteMachine
import org.starfall.generative.shared.model.remoteMachineEnabled
import org.starfall.generative.shared.model.selectedRemoteMachine
import org.starfall.generative.features.home.shared.ui.LocalToolControls
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.icons.Icons
import org.starfall.generative.shared.ui.machines.MachineToolsDialog
import org.starfall.generative.shared.ui.layout.ComponentGroup
import org.starfall.generative.shared.ui.layout.ComponentGroupSlot
import org.starfall.generative.shared.ui.layout.ExtendableSelection
import org.starfall.generative.shared.ui.layout.ExtendableSelectionItem

@Composable
internal fun DrawerRemoteControls(
    onOpenRemoteMachines: () -> Unit,
    serverProfiles: List<ServerConnectionProfile> = emptyList(),
    remoteEnabled: Boolean = false,
    remoteConnectionId: String? = null,
    connecting: Boolean = false,
    remoteError: Boolean = false,
    onReconnectServer: () -> Unit = {},
    onSelectRuntime: (String?) -> Unit = {},
    onOpenServerRuntime: () -> Unit = {},
    onOpenTerminal: (RemoteMachine) -> Unit = {},
    onPortForward: (RemoteMachine) -> Unit = {},
    onSaveMachineTools: (RemoteMachine) -> Unit,
    sectionMaxHeight: Dp = 280.dp
) {
    var expandedSection by rememberSaveable(remoteEnabled) { mutableStateOf<String?>(null) }
    val selectedServer = serverProfiles.firstOrNull { remoteEnabled && it.id == remoteConnectionId }
    val localLabel = stringResource(R.string.drawer_runtime_local)
    val computerIcon = Icons.Outlined.Computer
    val runtimeItems = listOf(
        ExtendableSelectionItem<String?>("local", null, localLabel, computerIcon,
            testTag = "drawer_runtime_picker_local")
    ) + serverProfiles.map { profile ->
        ExtendableSelectionItem<String?>(
            key = "server:${profile.id}", value = profile.id, title = profile.name, icon = computerIcon,
            subtitle = profile.endpoint,
            label = if (profile.transport == "opencode") stringResource(R.string.drawer_runtime_opencode) else null,
            testTag = "drawer_runtime_picker_server_${profile.id}"
        )
    }
    ComponentGroup(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        items = listOfNotNull(
            ComponentGroupSlot("runtime") { itemModifier, shape ->
                ExtendableSelection(
                    title = stringResource(R.string.drawer_runtime),
                    placeholder = stringResource(R.string.server_remote_select),
                    icon = computerIcon,
                    items = runtimeItems,
                    selectedKey = if (!remoteEnabled) "local" else selectedServer?.let { "server:${it.id}" },
                    expanded = expandedSection == "runtime",
                    onExpandedChange = { expandedSection = if (it) "runtime" else null },
                    onSelect = onSelectRuntime,
                    shape = shape,
                    modifier = itemModifier.testTag("drawer_server_row"),
                    headerTag = "drawer_server_picker_trigger",
                    listMaxHeight = (sectionMaxHeight - 24.dp).coerceAtLeast(80.dp),
                    headerActions = {
                        if (remoteEnabled && remoteError && selectedServer != null) {
                            IconButton(onClick = onReconnectServer, modifier = Modifier.size(36.dp).testTag("drawer_server_reconnect")) {
                                SharedIcon(FluentUi.Regular.ArrowClockwise, stringResource(R.string.server_connection_reconnect))
                            }
                        }
                        IconButton(onClick = { expandedSection = null; onOpenServerRuntime() }, modifier = Modifier.size(36.dp)) {
                            SharedIcon(FluentUi.Regular.Settings, stringResource(R.string.server_connection_manage),
                                modifier = Modifier.size(18.dp))
                        }
                    },
                    status = {
                        if (connecting) Text(stringResource(R.string.server_remote_loading),
                            style = MaterialTheme.typography.labelSmall)
                        if (remoteEnabled && remoteError) Text(stringResource(R.string.server_connection_offline),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                )
            },
            if (!remoteEnabled) ComponentGroupSlot("remote") { itemModifier, shape ->
                DrawerRemoteAccessControls(
                    onOpenRemoteMachines = onOpenRemoteMachines,
                    onOpenTerminal = onOpenTerminal,
                    onPortForward = onPortForward,
                    onSaveMachineTools = onSaveMachineTools,
                    expanded = expandedSection == "remote",
                    onExpandedChange = { expandedSection = if (it) "remote" else null },
                    listMaxHeight = (sectionMaxHeight - 24.dp).coerceAtLeast(80.dp),
                    modifier = itemModifier,
                    shape = shape
                )
            } else null,
            ComponentGroupSlot("instructions") { itemModifier, shape ->
                DrawerInstructionsSection(
                    expanded = expandedSection == "instructions",
                    onToggle = { expandedSection = if (expandedSection == "instructions") null else "instructions" },
                    maxExpandedHeight = sectionMaxHeight,
                    modifier = itemModifier,
                    shape = shape
                )
            }
        )
    )
}

@Composable
private fun DrawerRemoteAccessControls(
    onOpenRemoteMachines: () -> Unit,
    onOpenTerminal: (RemoteMachine) -> Unit,
    onPortForward: (RemoteMachine) -> Unit,
    onSaveMachineTools: (RemoteMachine) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    listMaxHeight: Dp,
    modifier: Modifier,
    shape: Shape
) {
    val controls = LocalToolControls.current
    val machines = controls.machines
    val selectedMachine = selectedRemoteMachine(controls.settings, machines)
    var machineMenu by remember { mutableStateOf(false) }
    var toolsMachine by remember { mutableStateOf<RemoteMachine?>(null) }

    ExtendableSelection(
        title = stringResource(R.string.drawer_remote_access),
        placeholder = stringResource(R.string.remote_select_server),
        icon = Icons.Outlined.Computer,
        items = machines.map { machine ->
            ExtendableSelectionItem(
                key = machine.id,
                value = machine.id,
                title = machine.name.ifBlank { machine.displayHost },
                icon = if (machine.type.name == "GCLOUD_SHELL") Icons.Outlined.Cloud else Icons.Outlined.Computer,
                subtitle = machine.displayHost,
                testTag = "drawer_machine_picker_item_${machine.id}"
            )
        },
        selectedKey = selectedMachine?.id,
        expanded = expanded,
        onExpandedChange = onExpandedChange,
        onSelect = { controls.selectMachine(it) },
        shape = shape,
        modifier = modifier.testTag("drawer_remote_selected_machine"),
        headerTag = "drawer_machine_picker_trigger",
        listMaxHeight = listMaxHeight,
        emptyMessage = stringResource(R.string.remote_servers_none_configured),
        headerActions = {
            IconButton(onClick = { onExpandedChange(false); onOpenRemoteMachines() }, modifier = Modifier.size(36.dp)) {
                SharedIcon(
                    FluentUi.Regular.Settings,
                    stringResource(R.string.tool_settings_accessibility, stringResource(R.string.drawer_remote_access)),
                    modifier = Modifier.size(18.dp)
                )
            }
            if (selectedMachine != null) {
                Box {
                    IconButton(onClick = { machineMenu = true },
                        modifier = Modifier.size(40.dp)
                            .testTag("drawer_machine_options_${selectedMachine.id}")) {
                        SharedIcon(Icons.Default.MoreVert,
                            stringResource(R.string.common_more_options),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (machineMenu) {
                        val checked = remoteMachineEnabled(controls.settings, selectedMachine)
                        val toggleLabel = stringResource(
                            if (checked) R.string.remote_server_disable_action
                            else R.string.remote_server_enable_action
                        )
                        ContextDropdownMenu(
                            expanded = true,
                            actions = listOf(
                                ContextMenuAction(
                                    label = toggleLabel,
                                    onClick = { controls.setMachine(selectedMachine.id, !checked) },
                                    icon = Icons.Outlined.Computer,
                                    trailingContent = {
                                        Switch(
                                            checked = checked,
                                            onCheckedChange = { controls.setMachine(selectedMachine.id, it) },
                                            modifier = Modifier.testTag("drawer_machine_switch_" + selectedMachine.id)
                                                .semantics { contentDescription = toggleLabel }
                                        )
                                    }
                                ),
                                ContextMenuAction(
                                    label = stringResource(R.string.remote_server_open_terminal),
                                    onClick = { onOpenTerminal(selectedMachine) },
                                    iconRes = Icons.Outlined.Terminal
                                ),
                                ContextMenuAction(
                                    label = stringResource(R.string.remote_port_forward),
                                    onClick = { onPortForward(selectedMachine) },
                                    icon = Icons.Outlined.Hub
                                ),
                                ContextMenuAction(
                                    label = stringResource(R.string.common_tools),
                                    onClick = { toolsMachine = selectedMachine },
                                    icon = FluentUi.Regular.WrenchScrewdriver
                                ),
                                ContextMenuAction(
                                    label = stringResource(R.string.remote_server_unset_action),
                                    onClick = { controls.selectMachine(null) },
                                    icon = Icons.Outlined.LinkOff
                                )
                            ),
                            onDismissRequest = { machineMenu = false }
                        )
                    }
                }
            }
        }
    )

    toolsMachine?.let { machine ->
        MachineToolsDialog(
            machine = machine,
            onDismiss = { toolsMachine = null },
            onSave = { updated ->
                onSaveMachineTools(updated)
                toolsMachine = null
            }
        )
    }
}
