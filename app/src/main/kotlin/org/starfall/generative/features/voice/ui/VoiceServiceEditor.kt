package org.starfall.generative.features.voice.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.integrations.speech.VoiceRecognition
import org.starfall.generative.integrations.speech.supportsVoiceModel
import org.starfall.generative.integrations.speech.validVoiceLanguage
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.provider.ProviderGroup
import org.starfall.generative.shared.subfeatures.icons.ui.IconPickerRow
import org.starfall.generative.shared.subfeatures.icons.ui.providerInitials
import org.starfall.generative.shared.subfeatures.modelpicker.ui.ModelPickerSheet
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.icons.Icons
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.shared.ui.inputs.LiteralKeyboardOptions
import org.starfall.generative.shared.ui.inputs.OutlinedTextField
import org.starfall.generative.shared.ui.inputs.SelectionDropdown
import org.starfall.generative.shared.ui.layout.fadingVerticalScroll
import org.starfall.generative.shared.ui.screens.EditorScreenTemplate

@Composable
internal fun VoiceServiceEditor(
    initial: VoiceService,
    isNew: Boolean,
    focusTest: Boolean,
    providers: List<ModelProvider>,
    groups: List<ProviderGroup>,
    recognition: VoiceRecognition,
    onBack: () -> Unit,
    onSave: (VoiceService) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var pickerOpen by remember { mutableStateOf(false) }
    var iconBusy by remember { mutableStateOf(false) }
    val provider = providers.firstOrNull { it.id == draft.providerId }
    val target = recognition.target(draft, providers)
    val engines = remember(recognition) { recognition.systemEngines() }
    val systemLabel = stringResource(R.string.voice_system)
    val providersLabel = stringResource(R.string.model_providers)
    val defaultEngine = stringResource(R.string.voice_system_default)
    val unavailable = stringResource(R.string.voice_system_unavailable)
    EditorScreenTemplate(
        title = stringResource(if (focusTest) R.string.voice_test
            else if (isNew) R.string.voice_add_service else R.string.voice_edit_service),
        onBack = onBack,
        actions = {
            if (!focusTest) IconButton(
                enabled = draft.name.isNotBlank() && target != null && !iconBusy,
                onClick = {
                    onSave(draft.copy(name = draft.name.trim(), language = draft.language.trim(),
                        providerId = draft.providerId.takeIf { draft.source == VoiceSource.PROVIDER },
                        modelId = draft.modelId.takeIf { draft.source == VoiceSource.PROVIDER },
                        systemComponent = draft.systemComponent.takeIf { draft.source == VoiceSource.SYSTEM }))
                }
            ) { SharedIcon(Icons.Default.Save, stringResource(R.string.common_save)) }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().consumeWindowInsets(padding)
                .fadingVerticalScroll(rememberScrollState()).padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (focusTest) Text(draft.name, style = MaterialTheme.typography.titleMedium)
            if (!focusTest) {
                OutlinedTextField(draft.name, { draft = draft.copy(name = it) },
                    label = { Text(stringResource(R.string.speech_service_name)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                IconPickerRow(image = draft.icon, onChange = { draft = draft.copy(icon = it) },
                    text = providerInitials(draft.name), fallback = FluentUi.Regular.PersonVoice,
                    onBusyChange = { iconBusy = it }, matchName = provider?.name ?: draft.name,
                    defaultImage = provider?.icon, faviconBaseUrl = provider?.baseUrl.orEmpty())
                SelectionDropdown(stringResource(R.string.voice_source),
                    listOf(VoiceSource.SYSTEM to systemLabel, VoiceSource.PROVIDER to providersLabel), draft.source,
                    { draft = draft.copy(source = it) })
                if (draft.source == VoiceSource.SYSTEM) {
                    val options = listOf<Pair<String?, String>>(null to defaultEngine) + engines.map { (component, label) -> component to label }
                    SelectionDropdown<String?>(stringResource(R.string.voice_system_engine), options, draft.systemComponent,
                        { draft = draft.copy(systemComponent = it) },
                        enabled = engines.isNotEmpty(), displayValue = when {
                            draft.systemComponent != null -> engines[draft.systemComponent] ?: unavailable
                            recognition.isSystemAvailable(null) -> recognition.defaultEngineLabel() ?: defaultEngine
                            else -> unavailable
                        })
                    Text(stringResource(R.string.voice_system_timing_limit),
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    OutlinedButton(onClick = { pickerOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (target != null && provider != null) {
                            val displayName = provider.config.modelConfigs[draft.modelId]?.displayName
                                ?.takeIf { it.isNotBlank() } ?: draft.modelId.orEmpty()
                            "${provider.name} / $displayName"
                        } else stringResource(R.string.voice_select_model))
                    }
                }
                OutlinedTextField(draft.language, { draft = draft.copy(language = it) },
                    label = { Text(stringResource(R.string.voice_language)) },
                    placeholder = { Text(stringResource(R.string.voice_language_default)) },
                    singleLine = true, keyboardOptions = LiteralKeyboardOptions, modifier = Modifier.fillMaxWidth(),
                    isError = !validVoiceLanguage(draft.language),
                    supportingText = if (validVoiceLanguage(draft.language)) null else {
                        { Text(stringResource(R.string.voice_error_language)) }
                    })
            }
            VoiceServiceTest(target, recognition)
        }
    }
    if (pickerOpen) {
        ModelPickerSheet(
            providers = providers,
            providerGroups = groups,
            selectedProviderId = draft.providerId.orEmpty(),
            selectedModelId = draft.modelId.orEmpty(),
            conversationReasoningEffort = null,
            onSelectModel = { providerId, modelId ->
                draft = draft.copy(providerId = providerId, modelId = modelId)
                pickerOpen = false
            },
            onSetReasoningEffort = {},
            modelFilter = { candidate, modelId, _ -> supportsVoiceModel(candidate, modelId) },
            showReasoningEffort = false,
            onDismiss = { pickerOpen = false }
        )
    }
}
