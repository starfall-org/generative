package org.starfall.generative.navigation

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import org.starfall.generative.database.preferences.AppPreferencesRepository
import org.starfall.generative.database.repositories.VoiceRepository
import org.starfall.generative.features.voice.ui.VoiceServicesScreen
import org.starfall.generative.integrations.speech.VoiceRecognition
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.provider.ProviderGroup
import org.starfall.generative.shared.state.LocalWriteErrors

internal fun RetainedNavGraphBuilder.voiceScreens(
    navController: NavHostController,
    repository: VoiceRepository,
    recognition: VoiceRecognition,
    preferences: AppPreferencesRepository,
    appPrefs: State<AppPreferences>,
    providers: State<List<ModelProvider>>,
    groups: State<List<ProviderGroup>>,
) {
    composable(AppDestination.VOICE.route) {
        val services by repository.allServices.collectAsStateWithLifecycle(emptyList())
        val scope = rememberCoroutineScope()
        VoiceServicesScreen(services, appPrefs.value.selectedVoiceServiceId, providers.value, groups.value,
            recognition, appPrefs.value.showVoiceAsGrid,
            onGridChange = { grid -> scope.launch(LocalWriteErrors.handler) { preferences.setShowVoiceAsGrid(grid) } },
            onSelect = { id -> scope.launch(LocalWriteErrors.handler) { preferences.setSelectedVoiceServiceId(id) } },
            onSave = { service -> scope.launch(LocalWriteErrors.handler) { repository.save(service) } },
            onDelete = { id -> scope.launch(LocalWriteErrors.handler) {
                repository.delete(id)
                if (preferences.currentPreferences?.selectedVoiceServiceId == id) preferences.setSelectedVoiceServiceId(null)
            } },
            onReorder = repository::reorder,
            onBack = { navController.popBackStack() })
    }
}
