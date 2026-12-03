package org.starfall.generative.features.home.drawer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.icons.Icons
import org.starfall.generative.shared.ui.layout.ComponentGroup
import org.starfall.generative.shared.ui.layout.ComponentGroupSlot
import org.starfall.generative.shared.ui.layout.ExtendableContainer
import org.starfall.generative.shared.ui.layout.prominentContainerBorder
import org.starfall.generative.shared.ui.layout.prominentContainerColor
import org.starfall.generative.shared.ui.menus.ContextDropdownMenu
import org.starfall.generative.shared.ui.menus.ContextMenuAction

@Composable
internal fun DrawerQuickShortcuts(
    mediaContent: @Composable () -> Unit = {},
    onExpandMedia: () -> Unit = {},
    modifier: Modifier = Modifier,
    remoteEnabled: Boolean = false,
    workspaceDirectory: String? = null,
    onOpenWorkspace: () -> Unit = {},
    onOpenRuntimeTerminal: (() -> Unit)? = null,
) {
    var mediaExpanded by rememberSaveable(remoteEnabled) { mutableStateOf(false) }
    ComponentGroup(
        modifier = modifier,
        items = listOfNotNull(
            if (remoteEnabled) ComponentGroupSlot("terminal") { itemModifier, shape ->
                DrawerShortcutCard(
                    title = stringResource(R.string.drawer_terminal),
                    modifier = itemModifier.testTag("drawer_terminal_card"),
                    shape = shape,
                    action = Modifier.clickable(enabled = onOpenRuntimeTerminal != null) { onOpenRuntimeTerminal?.invoke() },
                    icon = {
                        SharedIcon(Icons.Outlined.Terminal, null, Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    },
                )
            } else null,
            if (remoteEnabled) ComponentGroupSlot("workspace") { itemModifier, shape ->
                var menuOpen by remember(workspaceDirectory) { mutableStateOf(false) }
                val editLabel = stringResource(R.string.common_edit)
                val action = if (workspaceDirectory != null) {
                    Modifier.combinedClickable(
                        onClick = onOpenWorkspace,
                        onLongClickLabel = editLabel,
                        onLongClick = { menuOpen = true },
                    )
                } else {
                    Modifier.clickable(onClick = onOpenWorkspace)
                }
                DrawerShortcutCard(
                    title = stringResource(when {
                        workspaceDirectory == null -> R.string.drawer_open_workspace
                        else -> R.string.drawer_workspace
                    }),
                    description = workspaceDirectory,
                    modifier = itemModifier.testTag("drawer_workspace_card"),
                    shape = shape,
                    action = action,
                    icon = {
                        SharedIcon(
                            imageVector = FluentUi.Regular.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                ) {
                    ContextDropdownMenu(
                        expanded = menuOpen,
                        actions = listOf(ContextMenuAction(editLabel, onOpenWorkspace, icon = FluentUi.Regular.Edit)),
                        onDismissRequest = { menuOpen = false },
                    )
                }
            } else ComponentGroupSlot("media") { itemModifier, shape ->
                ExtendableContainer(
                    title = stringResource(R.string.drawer_media_short_title),
                    subtitle = stringResource(R.string.settings_storage_description),
                    icon = FluentUi.Regular.Image,
                    expanded = mediaExpanded,
                    onToggle = {
                        mediaExpanded = !mediaExpanded
                        if (mediaExpanded) onExpandMedia()
                    },
                    headerTag = "drawer_media_card",
                    shape = shape,
                    modifier = itemModifier,
                    content = mediaContent
                )
            }
        )
    )
}

@Composable
private fun DrawerShortcutCard(
    title: String,
    modifier: Modifier,
    shape: Shape,
    action: Modifier,
    description: String? = null,
    icon: @Composable () -> Unit,
    menu: @Composable () -> Unit = {},
) {
    Surface(modifier = modifier, shape = shape, color = prominentContainerColor(), border = prominentContainerBorder()) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(shape).then(action).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) { icon() }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (description != null) {
                    Spacer(Modifier.heightIn(min = 2.dp))
                    Text(
                        description, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            SharedIcon(
                imageVector = FluentUi.Regular.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        menu()
    }
}
