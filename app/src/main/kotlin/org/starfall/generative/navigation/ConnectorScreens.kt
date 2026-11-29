package org.starfall.generative.navigation

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import kotlinx.coroutines.flow.first
import org.starfall.generative.R
import org.starfall.generative.features.home.chat.logic.ChatViewModel
import org.starfall.generative.features.httptools.logic.CustomHttpToolsViewModel
import org.starfall.generative.features.httptools.ui.CustomHttpToolsScreen
import org.starfall.generative.features.httptools.ui.HttpToolEditor
import org.starfall.generative.features.mcp.editor.ui.ServerEditor
import org.starfall.generative.features.mcp.list.ui.ServerListScreen
import org.starfall.generative.features.providers.shared.logic.ConfigurationViewModel
import org.starfall.generative.features.speech.ui.SpeechServicesScreen
import org.starfall.generative.shared.model.CustomHttpTool
import org.starfall.generative.shared.model.McpInfo
import org.starfall.generative.shared.model.SpeechService
import org.starfall.generative.shared.model.ToolDefinition
import org.starfall.generative.shared.model.ToolSettings
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.ui.screens.ScreenDestination

internal fun RetainedNavGraphBuilder.connectorScreens(
    navController: NavHostController,
    viewModel: ChatViewModel,
    configurationViewModel: ConfigurationViewModel,
    customHttpToolsViewModel: CustomHttpToolsViewModel,
    appPrefsState: State<AppPreferences>,
    providersState: State<List<ModelProvider>>,
    toolSettingsState: State<ToolSettings>,
    httpToolsState: State<List<CustomHttpTool>>,
    httpDraft: MutableState<CustomHttpTool?>,
    mcpServersState: State<List<McpInfo>>,
    mcpDraft: MutableState<Pair<McpInfo, Boolean>?>,
    mcpToolsCacheState: State<Map<String, List<ToolDefinition>>>,
    mcpToolErrorsState: State<Map<String, String>>,
    mcpToolsLoadingState: State<Set<String>>,
    speechServicesState: State<List<SpeechService>>,
    activeTestSpeechServiceIdState: State<String?>,
) {
    val appPrefs by appPrefsState
    val providers by providersState
    val toolSettings by toolSettingsState
    val httpTools by httpToolsState
    val mcpServers by mcpServersState
    val mcpToolsCache by mcpToolsCacheState
    val mcpToolErrors by mcpToolErrorsState
    val mcpToolsLoading by mcpToolsLoadingState
    val speechServices by speechServicesState
    val activeTestSpeechServiceId by activeTestSpeechServiceIdState
    var httpEditor by httpDraft
    var mcpEditor by mcpDraft
    composable(AppDestination.CUSTOM_HTTP_TOOLS.route) {
        DisposableEffect(Unit) { onDispose { httpEditor = null } }
        ScreenDestination(page = httpEditor, onClosed = { httpEditor = null }) { tool ->
            if (tool != null) {
                HttpToolEditor(
                    tool = tool, onSave = customHttpToolsViewModel::save,
                    onBack = { httpEditor = null }
                )
            } else {
                CustomHttpToolsScreen(
                    tools = httpTools, onOpenEditor = { httpEditor = it },
                    onSetEnabled = customHttpToolsViewModel::setEnabled,
                    onDelete = customHttpToolsViewModel::delete,
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }

    composable(AppDestination.MCP.route) {
        DisposableEffect(Unit) { onDispose { mcpEditor = null } }
        ScreenDestination(page = mcpEditor, onClosed = { mcpEditor = null }) { page ->
            if (page != null) {
                TargetedEditorContent(
                    recordId = page.first.id,
                    title = stringResource(R.string.mcp_editor),
                    loadingMessage = stringResource(R.string.loading_mcp_server_editor),
                    onBack = { mcpEditor = null },
                    load = { configurationViewModel.loadMcpServerForEditor(page.first.id) },
                    draft = page.first.takeIf { page.second }
                ) { server ->
                    key(server.id) {
                        ServerEditor(
                            initialServer = server,
                            isNew = page.second,
                            onRefreshTools = { configurationViewModel.refreshMcpTools(it) },
                            onAuthorizeOAuth = { configurationViewModel.authorizeMcpOAuth(it) },
                            onClearOAuth = { configurationViewModel.clearMcpOAuth(it) },
                            cachedTools = mcpToolsCache[server.id] ?: server.cachedTools,
                            cachedError = mcpToolErrors[server.id],
                            cachedLoading = server.id in mcpToolsLoading,
                            toolSettings = toolSettings,
                            onSetToolEnabled = viewModel::setMcpToolEnabled,
                            onSetToolParameter = viewModel::setMcpToolParameter,
                            onDismiss = { mcpEditor = null },
                            onSave = { configurationViewModel.saveMcpServer(it) },
                            onSaveIcon = configurationViewModel::saveMcpServerIcon
                        )
                    }
                }
            } else {
                ServerListScreen(
                    mcpServers = mcpServers,
                    isGridView = appPrefs.showMcpAsGrid,
                    onToggleGridView = { configurationViewModel.setShowMcpAsGrid(it) },
                    toolsCache = mcpToolsCache,
                    toolErrors = mcpToolErrors,
                    toolsLoading = mcpToolsLoading,
                    toolSettings = toolSettings,
                    onSetToolEnabled = viewModel::setMcpToolEnabled,
                    onSetMcpEnabled = viewModel::setQuickMcp,
                    onDeleteMcpServer = { configurationViewModel.deleteMcpServer(it) },
                    onReorderMcpServers = configurationViewModel::reorderMcpServers,
                    onOpenEditor = { server, isNew -> mcpEditor = server to isNew },
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }

    composable(AppDestination.SPEECH.route) {
        SpeechServicesScreen(
            speechServices = speechServices,
            isGridView = appPrefs.showSpeechAsGrid,
            onToggleGridView = { configurationViewModel.setShowSpeechAsGrid(it) },
            providers = providers,
            selectedSpeechServiceId = appPrefs.selectedSpeechServiceId,
            onSetTtsProvider = viewModel::selectSpeechService,
            onSaveService = { configurationViewModel.saveSpeechService(it) },
            onSaveServiceIcon = configurationViewModel::saveSpeechServiceIcon,
            onDeleteService = { configurationViewModel.deleteSpeechService(it) },
            onReorderServices = configurationViewModel::reorderSpeechServices,
            onTestVoice = viewModel::testVoice,
            onBack = { navController.popBackStack() },
            activeTestServiceId = activeTestSpeechServiceId,
            onStopPlayback = viewModel::stopSpeaking
        )
    }
}
