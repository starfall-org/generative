package org.starfall.generative.features.home.drawer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.starfall.generative.R
import org.starfall.generative.features.home.shared.model.WorkspaceDirectoryListing
import org.starfall.generative.features.home.shared.model.parentWorkspacePath
import org.starfall.generative.shared.ui.dialogs.AlertDialog
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.shared.ui.inputs.OutlinedTextField
import org.starfall.generative.shared.ui.menus.DropdownMenuItem
import org.starfall.generative.shared.ui.menus.ExposedDropdownMenu

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceDirectoryDialog(
    initialDirectory: String?,
    loadDirectories: (suspend (String?) -> WorkspaceDirectoryListing)?,
    unavailableMessage: String,
    confirmEnabled: Boolean,
    onConfirm: suspend (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var requestedPath by rememberSaveable { mutableStateOf(initialDirectory) }
    var browseSiblings by rememberSaveable { mutableStateOf(initialDirectory != null) }
    var expanded by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var listing by remember { mutableStateOf<WorkspaceDirectoryListing?>(null) }
    var listingSiblings by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }

    LaunchedEffect(loadDirectories != null, requestedPath, browseSiblings, reload) {
        val load = loadDirectories ?: return@LaunchedEffect
        listing = null
        listingSiblings = false
        loadFailed = false
        try {
            val parent = requestedPath?.takeIf { browseSiblings }?.let(::parentWorkspacePath)
            val siblings = parent?.let {
                try {
                    load(it).takeIf { page -> page.children.any { folder -> folder.path == requestedPath } }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            listingSiblings = siblings != null
            listing = siblings ?: load(requestedPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    fun browse(path: String) {
        listing = null
        listingSiblings = false
        loadFailed = false
        saveFailed = false
        browseSiblings = false
        requestedPath = path
    }

    val selectedPath = if (listingSiblings) requestedPath else listing?.path ?: requestedPath
    val parent = if (listingSiblings) listing?.path else selectedPath?.let(::parentWorkspacePath)
    val loading = listing == null && !loadFailed
    AlertDialog(
        title = { Text(stringResource(if (initialDirectory == null) R.string.drawer_open_workspace else R.string.drawer_edit_workspace)) },
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !saving, dismissOnClickOutside = !saving),
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.common_cancel)) }
        },
        confirmButton = {
            if (loadDirectories != null) {
                TextButton(
                    enabled = confirmEnabled && listing != null && !saving && selectedPath != null,
                    onClick = {
                        val path = checkNotNull(selectedPath)
                        saving = true
                        saveFailed = false
                        scope.launch {
                            try {
                                onConfirm(path)
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                saveFailed = true
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(if (initialDirectory == null) R.string.drawer_workspace_open else R.string.common_save))
                }
            }
        },
        text = {
            if (loadDirectories == null) {
                Text(unavailableMessage)
            } else {
                Column {
                    ExposedDropdownMenuBox(
                        expanded = expanded && !saving,
                        onExpandedChange = { if (!saving) expanded = it },
                    ) {
                        OutlinedTextField(
                            value = selectedPath.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            label = { Text(stringResource(R.string.explorer_folder)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded && !saving) },
                            modifier = Modifier.fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = !saving)
                                .testTag("workspace-directory"),
                        )
                        ExposedDropdownMenu(expanded && !saving, onDismissRequest = { expanded = false }) {
                            if (parent != null && !loading) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.drawer_workspace_parent)) },
                                    leadingIcon = { SharedIcon(FluentUi.Regular.ArrowUp, null) },
                                    onClick = { browse(parent) },
                                )
                            }
                            listing?.children.orEmpty().forEach { directory ->
                                DropdownMenuItem(
                                    text = { Text(directory.name) },
                                    leadingIcon = { SharedIcon(FluentUi.Regular.Folder, null) },
                                    onClick = { browse(directory.path) },
                                )
                            }
                            if (loading || listing?.children?.isEmpty() == true) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(if (loading) R.string.drawer_workspace_loading else R.string.drawer_workspace_empty)) },
                                    enabled = false,
                                    onClick = {},
                                )
                            }
                            if (loadFailed) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.common_retry)) },
                                    leadingIcon = { SharedIcon(FluentUi.Regular.ArrowClockwise, null) },
                                    onClick = { loadFailed = false; reload++ },
                                )
                            }
                        }
                    }
                    if (loadFailed || saveFailed) {
                        Text(
                            stringResource(if (loadFailed) R.string.drawer_workspace_load_failed else R.string.drawer_workspace_save_failed),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
    )
}
