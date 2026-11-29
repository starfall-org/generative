package org.starfall.generative.navigation

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import org.starfall.generative.R
import org.starfall.generative.features.providers.editor.ui.ProviderEditor
import org.starfall.generative.features.providers.list.ui.ProvidersScreen
import org.starfall.generative.features.providers.shared.logic.ConfigurationViewModel
import org.starfall.generative.features.settings.logic.SettingsViewModel
import org.starfall.generative.shared.model.ToolSettings
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.provider.ProviderGroup
import org.starfall.generative.shared.ui.LoadingIndicator

internal data class ProviderEditorPage(val provider: ModelProvider, val isNew: Boolean)

internal fun RetainedNavGraphBuilder.providerScreens(
    navController: NavHostController,
    configurationViewModel: ConfigurationViewModel,
    settingsViewModel: SettingsViewModel,
    appPrefsState: State<AppPreferences>,
    providersState: State<List<ModelProvider>>,
    providerGroupsState: State<List<ProviderGroup>>,
    toolSettingsState: State<ToolSettings>,
    providerDraft: MutableState<ProviderEditorPage?>,
    showChat: () -> Unit,
) {
    val appPrefs by appPrefsState
    val providers by providersState
    val providerGroups by providerGroupsState
    val toolSettings by toolSettingsState
    var pendingNewProvider by providerDraft
    composable("providers/new") {
        val context = LocalContext.current
        val localizedResources = LocalResources.current
        val page = pendingNewProvider
        if (page == null) {
            LaunchedEffect(Unit) { navController.popBackStack() }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        } else {
            // Clear the pending page only once this screen has left composition. Clearing it
            // inside onDismiss made the exiting screen recompose into the `page == null`
            // branch above, whose popBackStack() ran a second time and also popped Providers.
            DisposableEffect(Unit) { onDispose { pendingNewProvider = null } }
            key(page.provider.id) {
                ProviderEditor(
                    initialProvider = page.provider,
                    isNew = page.isNew,
                    onSave = { saved ->
                        configurationViewModel.saveProvider(saved)
                        pendingNewProvider = ProviderEditorPage(saved, false)
                        Toast.makeText(
                            context,
                            localizedResources.getString(R.string.provider_saved),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onDismiss = { navController.popBackStack() },
                    onSaveModels = configurationViewModel::saveProviderModels,
                    onSaveIcon = configurationViewModel::saveProviderIcon,
                    onSaveModelIcon = configurationViewModel::saveModelIcon,
                    onUpdateAuxiliary = configurationViewModel::saveProviderAuxiliaryChange,
                    onAutoCreateProvider = { newProvider ->
                        configurationViewModel.saveProvider(newProvider)
                        pendingNewProvider = ProviderEditorPage(newProvider, false)
                    },
                    onReorderModels = configurationViewModel::reorderProviderModels,
                    onReorderModelsTracked = configurationViewModel::reorderProviderModelsTracked,
                    onAuthorizeProvider = configurationViewModel::authorizeProvider,
                    onCancelProviderAuthorization = configurationViewModel::cancelProviderAuthorization,
                    onClearOAuthCredentials = configurationViewModel::clearOAuthCredentials,
                    onTestConnection = configurationViewModel::testConnection,
                    onFetchModels = configurationViewModel::fetchProviderModels,
                    customImageMediaProfiles = toolSettings.system.values
                        .flatMap { it.imageRequestProfiles.values }
                        .associateBy { it.id },
                    customVideoMediaProfiles = toolSettings.system.values
                        .flatMap { it.videoRequestProfiles.values }
                        .associateBy { it.id }
                )
            }
        }
    }

    composable(
        route = "providers/edit/{providerId}?modelId={modelId}&returnToChat={returnToChat}",
        arguments = listOf(navArgument("modelId") {
            type = NavType.StringType
            nullable = true
            defaultValue = null
        }, navArgument("returnToChat") {
            type = NavType.BoolType
            defaultValue = false
        })
    ) { entry ->
        val context = LocalContext.current
        val localizedResources = LocalResources.current
        val providerId = entry.arguments?.getString("providerId").orEmpty()
        val modelId = entry.arguments?.getString("modelId")
        // Store the origin on this back-stack entry, including across recreation.
        val returnToChat = entry.arguments?.getBoolean("returnToChat") == true
        val dismissEditor: () -> Unit = {
            if (navController.currentBackStackEntry == entry && navController.popBackStack()) {
                if (returnToChat) showChat()
            }
        }
        TargetedEditorContent(
            recordId = providerId,
            title = stringResource(R.string.provider_editor),
            loadingMessage = stringResource(R.string.loading_provider_editor),
            onBack = dismissEditor,
            load = { configurationViewModel.loadProviderForEditor(providerId) }
        ) { provider ->
            key(provider.id) {
                ProviderEditor(
                    initialProvider = provider,
                    isNew = false,
                    initialEditingModelId = modelId,
                    onSave = { saved ->
                        configurationViewModel.saveProvider(saved)
                        Toast.makeText(
                            context,
                            localizedResources.getString(R.string.provider_saved),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onDismiss = dismissEditor,
                    onDelete = configurationViewModel::deleteProvider,
                    onSaveModels = configurationViewModel::saveProviderModels,
                    onSaveIcon = configurationViewModel::saveProviderIcon,
                    onSaveModelIcon = configurationViewModel::saveModelIcon,
                    onUpdateAuxiliary = configurationViewModel::saveProviderAuxiliaryChange,
                    onReorderModels = configurationViewModel::reorderProviderModels,
                    onReorderModelsTracked = configurationViewModel::reorderProviderModelsTracked,
                    onAuthorizeProvider = configurationViewModel::authorizeProvider,
                    onCancelProviderAuthorization = configurationViewModel::cancelProviderAuthorization,
                    onClearOAuthCredentials = configurationViewModel::clearOAuthCredentials,
                    onTestConnection = configurationViewModel::testConnection,
                    onFetchModels = configurationViewModel::fetchProviderModels,
                    customImageMediaProfiles = toolSettings.system.values
                        .flatMap { it.imageRequestProfiles.values }
                        .associateBy { it.id },
                    customVideoMediaProfiles = toolSettings.system.values
                        .flatMap { it.videoRequestProfiles.values }
                        .associateBy { it.id }
                )
            }
        }
    }

    composable(AppDestination.PROVIDERS.route) {
        ProvidersScreen(
            providers = providers,
            providerGroups = providerGroups,
            collapsedSectionsState = appPrefs.providersCollapsedSections,
            onCollapsedSectionsChange = settingsViewModel::setProvidersCollapsedSections,
            isGridView = appPrefs.showProvidersAsGrid,
            onToggleGridView = { configurationViewModel.setShowProvidersAsGrid(it) },
            onOpenProviderEditor = { provider, isNew ->
                if (isNew) {
                    pendingNewProvider = ProviderEditorPage(provider, true)
                    navController.navigate("providers/new")
                } else {
                    navController.navigate("providers/edit/${Uri.encode(provider.id)}")
                }
            },
            onSaveGroup = configurationViewModel::saveProviderGroup,
            onSaveGroupIcon = configurationViewModel::saveProviderGroupIcon,
            onDeleteGroup = { groupId ->
                configurationViewModel.deleteProviderGroup(groupId)
                settingsViewModel.setProvidersCollapsedSections(appPrefs.providersCollapsedSections - groupId)
                settingsViewModel.setModelPickerCollapsedGroups(appPrefs.modelPickerCollapsedGroups - groupId)
            },
            onMoveProviderToGroup = configurationViewModel::moveProviderToGroup,
            onPlaceProviderImmediately = configurationViewModel::queueProviderPlacement,
            onPlaceProviderTracked = configurationViewModel::queueProviderPlacementTracked,
            onReorderRootItemsTracked = configurationViewModel::reorderProviderRootItemsTracked,
            onDeleteProvider = { providerId ->
                configurationViewModel.deleteProvider(providerId)
                settingsViewModel.setModelPickerCollapsedProviders(appPrefs.modelPickerCollapsedProviders - providerId)
            },
            onSetProviderHidden = configurationViewModel::setProviderHidden,
            onReorderProviders = configurationViewModel::reorderProviders,
            onReorderRootItems = configurationViewModel::reorderProviderRootItems,
            onBack = { navController.popBackStack() }
        )
    }
}
