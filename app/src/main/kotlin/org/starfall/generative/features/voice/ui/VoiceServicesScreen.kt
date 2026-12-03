package org.starfall.generative.features.voice.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.extensions.launcher.Launcher
import org.starfall.generative.integrations.speech.VoiceRecognition
import org.starfall.generative.integrations.speech.supportsVoiceModel
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.provider.ProviderGroup
import org.starfall.generative.shared.subfeatures.icons.ui.EntityIcon
import org.starfall.generative.shared.subfeatures.icons.ui.providerInitials
import org.starfall.generative.shared.ui.dialogs.Dialog
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.icons.Icons
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.shared.ui.layout.prominentContainerBorder
import org.starfall.generative.shared.ui.lists.FadeGridListContent
import org.starfall.generative.shared.ui.lists.FadingLazyVerticalGrid
import org.starfall.generative.shared.ui.lists.ItemCard
import org.starfall.generative.shared.ui.lists.moved
import org.starfall.generative.shared.ui.menus.ItemContextMenu
import org.starfall.generative.shared.ui.screens.ListScreenTemplate
import org.starfall.generative.shared.ui.screens.ScreenDestination
import java.util.UUID

private data class VoiceEditorPage(val service: VoiceService, val isNew: Boolean, val test: Boolean = false)

@Composable
fun VoiceServicesScreen(
    services: List<VoiceService>,
    selectedId: String?,
    providers: List<ModelProvider>,
    providerGroups: List<ProviderGroup>,
    recognition: VoiceRecognition,
    isGrid: Boolean,
    onGridChange: (Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onSave: (VoiceService) -> Unit,
    onDelete: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
    onBack: () -> Unit,
) = with(Launcher) {
    var editor by remember { mutableStateOf<VoiceEditorPage?>(null) }
    var deleting by remember { mutableStateOf<VoiceService?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var ordered by remember(services) { mutableStateOf(services) }
    val providersById = remember(providers) { providers.associateBy { it.id } }
    val systemLabel = stringResource(R.string.voice_system)
    val defaultName = stringResource(R.string.voice_service_default_name)
    val engines = remember(recognition) { recognition.systemEngines() }

    ScreenDestination(editor, onClosed = { editor = null }) { page ->
        if (page != null) {
            VoiceServiceEditor(page.service, page.isNew, page.test, providers, providerGroups, recognition,
                onBack = { editor = null }, onSave = { onSave(it); editor = null })
        } else {
            ListScreenTemplate(
                title = stringResource(R.string.voice_services),
                onBack = onBack,
                searchQuery = query,
                onSearchQueryChange = { query = it },
                isGrid = isGrid,
                onGridChange = onGridChange,
                bottomPadding = 8.dp,
                primaryActions = {
                    IconButton(onClick = {
                        editor = VoiceEditorPage(VoiceService(UUID.randomUUID().toString(), defaultName,
                            sortOrder = (services.maxOfOrNull { it.sortOrder } ?: -1) + 1), isNew = true)
                    }) {
                        SharedIcon(Icons.Default.Add, stringResource(R.string.voice_add_service))
                    }
                }
            ) { padding ->
                FadeGridListContent(isGrid, Modifier.fillMaxSize()) { grid ->
                    val gridState = rememberLazyGridState()
                    val drag = rememberState<String>()
                    var beforeDrag by remember { mutableStateOf<List<VoiceService>?>(null) }
                    val visible = ordered.filter { service ->
                        listOf(service.name, service.modelId.orEmpty(), service.language,
                            providersById[service.providerId]?.name ?: systemLabel,
                            engines[service.systemComponent].orEmpty()).any { it.contains(query.trim(), true) }
                    }
                    Host(drag, Modifier.fillMaxSize(), preview = { item ->
                        ordered.firstOrNull { it.id == item.item.data }?.let { service ->
                            VoiceServiceCard(service, service.name, grid, service.id == selectedId,
                                providersById[service.providerId], onEdit = {}, onDelete = {})
                        }
                    }) {
                        if (visible.isEmpty()) {
                            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                                Text(stringResource(if (query.isBlank()) R.string.voice_no_services
                                    else R.string.content_list_no_results))
                            }
                        } else FadingLazyVerticalGrid(
                            columns = GridCells.Fixed(if (grid) 2 else 1),
                            state = gridState,
                            modifier = Modifier.fillMaxSize().autoScroll(drag, gridState),
                            contentPadding = padding,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(visible, key = VoiceService::id) { service ->
                                val provider = providersById[service.providerId]
                                val available = when (service.source) {
                                    VoiceSource.PROVIDER -> provider?.let { supportsVoiceModel(it, service.modelId.orEmpty()) } == true
                                    VoiceSource.SYSTEM -> recognition.isSystemAvailable(service.systemComponent)
                                }
                                val subtitle = when (service.source) {
                                    VoiceSource.PROVIDER -> provider?.name ?: stringResource(R.string.model_providers)
                                    VoiceSource.SYSTEM -> engines[service.systemComponent] ?: systemLabel
                                }
                                val modifier = Modifier.animateItem()
                                    .dragSource(drag, service.id, service.id,
                                        onDragStart = { beforeDrag = ordered },
                                        onDragEnd = { outcome ->
                                            if (outcome.accepted) onReorder(ordered.map(VoiceService::id))
                                            else beforeDrag?.let { ordered = it }
                                            beforeDrag = null
                                        })
                                    .dropTarget(drag, "slot:${service.id}", accepts = { it.key != service.id },
                                        onDragEnter = { item ->
                                            val from = ordered.indexOfFirst { it.id == item.item.data }
                                            val to = ordered.indexOfFirst { it.id == service.id }
                                            if (from >= 0 && to >= 0 && from != to) ordered = ordered.moved(from, to)
                                        }, onDrop = { true })
                                    .dropTarget(drag, "self:${service.id}", priority = 5,
                                        accepts = { it.key == service.id }, onDrop = { beforeDrag != ordered })
                                VoiceServiceCard(service, subtitle, grid, available && service.id == selectedId,
                                    provider, modifier, available,
                                    onSelect = { onSelect(service.id) },
                                    onTest = { editor = VoiceEditorPage(service, isNew = false, test = true) },
                                    onEdit = { editor = VoiceEditorPage(service, isNew = false) },
                                    onDelete = { deleting = service })
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { service ->
        Dialog(onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.voice_delete_service)) },
            content = { Text(service.name) },
            buttons = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) }
                TextButton(onClick = { onDelete(service.id); deleting = null }) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            })
    }
}

@Composable
private fun VoiceServiceCard(
    service: VoiceService,
    subtitle: String,
    grid: Boolean,
    selected: Boolean,
    provider: ModelProvider?,
    modifier: Modifier = Modifier,
    available: Boolean = false,
    onSelect: () -> Unit = {},
    onTest: () -> Unit = {},
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    ItemCard(
        isGrid = grid,
        onClick = onEdit,
        modifier = modifier,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else prominentContainerBorder(1.5.dp),
        icon = {
            EntityIcon(service.icon ?: provider?.icon, modifier = Modifier.size(42.dp),
                text = providerInitials(service.name), fallback = FluentUi.Regular.PersonVoice)
        },
        actions = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (available) {
                    IconButton(onClick = onTest, modifier = Modifier.size(36.dp)) {
                        SharedIcon(FluentUi.Regular.PersonVoice, stringResource(R.string.voice_test))
                    }
                }
                ItemContextMenu(
                    onEdit = onEdit, onDelete = onDelete, deleteColor = MaterialTheme.colorScheme.error,
                    firstActionText = stringResource(R.string.voice_select).takeIf { available && !selected },
                    firstActionImageVector = FluentUi.Regular.PersonVoice.takeIf { available && !selected },
                    onFirstAction = onSelect.takeIf { available && !selected }
                )
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(service.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
                if (selected) SharedIcon(Icons.Default.Check, stringResource(R.string.common_selected),
                    modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            service.modelId?.takeIf { service.source == VoiceSource.PROVIDER }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
