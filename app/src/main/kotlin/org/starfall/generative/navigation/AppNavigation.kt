package org.starfall.generative.navigation

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.starfall.generative.R
import org.starfall.generative.features.appdata.logic.AppDataTransferService
import org.starfall.generative.features.home.chat.logic.ChatViewModel
import org.starfall.generative.features.home.chat.logic.VoiceChatCoordinator
import org.starfall.generative.features.home.chat.ui.input.LocalChatVoiceControls
import org.starfall.generative.features.home.chat.logic.contextWindowStatus
import org.starfall.generative.features.home.chat.ui.ChatBackend
import org.starfall.generative.features.home.chat.ui.ChatScreen
import org.starfall.generative.features.home.chat.ui.LocalChatAttachmentSelection
import org.starfall.generative.features.home.chat.ui.RemoteKeyDialog
import org.starfall.generative.features.home.chat.ui.RetainedChatConversations
import org.starfall.generative.features.home.chat.ui.RetainedChatPages
import org.starfall.generative.features.home.drawer.ui.ConversationSideDrawer
import org.starfall.generative.features.home.drawer.ui.WorkspaceDirectoryDialog
import org.starfall.generative.features.home.shared.ui.InstructionControls
import org.starfall.generative.features.home.shared.ui.LocalInstructionControls
import org.starfall.generative.features.home.shared.ui.LocalRemoteQuickActions
import org.starfall.generative.features.home.shared.ui.LocalToolControls
import org.starfall.generative.features.home.shared.ui.ToolControls
import org.starfall.generative.features.httptools.logic.CustomHttpToolsViewModel
import org.starfall.generative.features.machines.list.ui.PortForwardDialog
import org.starfall.generative.features.machines.shared.logic.RemoteMachinesViewModel
import org.starfall.generative.features.providers.shared.logic.ConfigurationViewModel
import org.starfall.generative.features.serverconnection.logic.runtimeDisplayName
import org.starfall.generative.features.settings.logic.SettingsViewModel
import org.starfall.generative.features.storage.ui.MediaStorageGrid
import org.starfall.generative.features.storage.ui.StorageScreen
import org.starfall.generative.shared.model.ConversationListItem
import org.starfall.generative.shared.model.CustomHttpTool
import org.starfall.generative.shared.model.McpInfo
import org.starfall.generative.shared.model.RemoteMachine
import org.starfall.generative.shared.model.language.ModelType
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.provider.ProviderGroup
import org.starfall.generative.shared.subfeatures.media.logic.ToolFiles
import org.starfall.generative.shared.ui.code.LocalOpenCodePreview
import org.starfall.generative.shared.ui.theme.modalScrimColor

enum class AppDestination(val route: String) {
    CHAT("chat"),
    PROVIDERS("providers"),
    MCP("mcp"),
    CUSTOM_HTTP_TOOLS("custom_http_tools"),
    SPEECH("speech"),
    VOICE("voice"),
    ACCESSIBILITY("accessibility"),
    ACCESSIBILITY_CONFIGURATION("accessibility_configuration"),
    FEATURES("features"),
    CUSTOMIZATION("user_profile"),
    CHAT_OPTIONS("chat_options"),
    TOOLS_EDITOR("system_tools"),
    STORAGE("storage"),
    REMOTE_MACHINES("remote_machines"),
    SERVER_RUNTIME("server_connections"),
    MENU("menu"),
    APP_SETTINGS("AppSettings"),
    DEVELOPER_OPTIONS("developer_options"),
    LAUNCHER_DRAG_TEST("launcher_drag_test"),
    PROVIDERS_DEMO("providers_demo"),
    ICONS("Icons"),
    APP_DATA("AppData"),
    ABOUT("About"),
}

/** Longest a chat selection waits for the drawer to finish closing before it is applied anyway. */
private const val DRAWER_CLOSE_WAIT_MS = 700L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppNavigation(
    viewModel: ChatViewModel,
    configurationViewModel: ConfigurationViewModel,
    settingsViewModel: SettingsViewModel,
    remoteMachinesViewModel: RemoteMachinesViewModel,
    serverConnections: org.starfall.generative.features.serverconnection.logic.ServerConnections,
    remoteWorkspace: org.starfall.generative.features.home.chat.logic.remote.RemoteWorkspace,
    toolFiles: ToolFiles,
    appDataTransfer: AppDataTransferService,
    pendingTerminalMachineId: String? = null,
    onTerminalLaunchHandled: () -> Unit = {},
    pendingAppDeepLink: AppDeepLinkRequest? = null,
    onAppDeepLinkHandled: (Long) -> Unit = {},
    pendingExternalShare: ExternalShareRequest? = null,
    onExternalShareHandled: (Long) -> Unit = {},
    customHttpToolsViewModel: CustomHttpToolsViewModel,
    voiceRepository: org.starfall.generative.database.repositories.VoiceRepository,
    voiceRecognition: org.starfall.generative.integrations.speech.VoiceRecognition,
    voicePreferences: org.starfall.generative.database.preferences.AppPreferencesRepository,
    resetApplicationData: () -> Boolean,
) {
    val httpToolsState = customHttpToolsViewModel.tools.collectAsStateWithLifecycle()
    val httpTools by httpToolsState
    val httpDraft = remember { mutableStateOf<CustomHttpTool?>(null) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerFocusManager = LocalFocusManager.current
    // Opening the sidebar (button or swipe) takes focus away from the chat input.
    LaunchedEffect(drawerState.targetValue) {
        if (drawerState.targetValue == DrawerValue.Open) drawerFocusManager.clearFocus(force = true)
    }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val voiceCoordinator = remember(coroutineScope) { VoiceChatCoordinator(coroutineScope) }
    val remote by remoteWorkspace.state.collectAsStateWithLifecycle()
    if (remote.pendingKeys.isNotEmpty()) {
        RemoteKeyDialog(remote.pendingKeys, remoteWorkspace::selectKey, remoteWorkspace::dismissKeySelection)
    }
    val remoteActive = remote.enabled || remote.restoring
    val runtimeBinding = rememberRuntimeProfileBinding(serverConnections, remoteWorkspace, remote)
    val serverProfilesState = runtimeBinding.profiles
    val profilesLoadedState = runtimeBinding.loaded
    val serverProfiles by serverProfilesState
    val selectedServer = runtimeBinding.selectedServer
    val selectedIdentity = runtimeBinding.selectedIdentity
    val remoteIdentityReady = runtimeBinding.identityReady
    val connecting = runtimeBinding.connecting
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val chatOnTop = navBackStackEntry?.destination?.route?.let { it == AppDestination.CHAT.route } ?: true
    fun showChat() {
        navController.popBackStack(AppDestination.CHAT.route, inclusive = false)
    }
    fun navigate(destination: AppDestination) {
        if (destination != AppDestination.CHAT) voiceCoordinator.exit()
        if (destination == AppDestination.CHAT) {
            showChat()
        } else if (destination == AppDestination.FEATURES &&
            navController.popBackStack(AppDestination.FEATURES.route, inclusive = false)
        ) {
            // Existing Menu entry remains alive until it is popped.
        } else {
            navController.navigate(destination.route) { launchSingleTop = true }
        }
    }

    fun startNewChat() {
        voiceCoordinator.exit()
        if (remote.restoring || (remoteActive && !remoteIdentityReady)) return
        if (remoteActive) remoteWorkspace.newChat() else viewModel.startNewChat()
        navigate(AppDestination.CHAT)
    }

    fun startTemporaryChat() {
        voiceCoordinator.exit()
        // A temporary chat is never stored, so it only exists on this device.
        if (remoteActive) remoteWorkspace.disable()
        viewModel.startTemporaryChat()
        navigate(AppDestination.CHAT)
    }

    fun openConfiguration(destination: AppDestination) {
        voiceCoordinator.exit()
        navController.navigate(destination.route) { launchSingleTop = true }
    }

    fun openTerminal(machine: RemoteMachine) {
        navController.navigate(TerminalRoutes.machine(machine.id)) { launchSingleTop = true }
    }

    fun openSkillsSettings() {
        navController.navigate("${AppDestination.CHAT_OPTIONS.route}?tab=skills") { launchSingleTop = true }
    }

    fun openInstructions(instructionId: String? = null) {
        val route = buildString {
            append(AppDestination.CHAT_OPTIONS.route)
            append("?tab=instructions")
            instructionId?.let { append("&instructionId=${Uri.encode(it)}") }
        }
        navController.navigate(route) { launchSingleTop = true }
    }

    val conversations: List<ConversationListItem> by viewModel.conversations.collectAsStateWithLifecycle()
    val availableChatIds = remember(conversations) { conversations.mapTo(mutableSetOf()) { it.id } }
    val currentConvState = viewModel.currentConversation.collectAsStateWithLifecycle()
    val loadingConversationId by viewModel.loadingConversationId.collectAsStateWithLifecycle()
    // Streaming republishes the conversation about 20 times a second. Reading it in this function would
    // recompose the drawer, navigation and every CompositionLocal below on each tick, which slows the whole
    // app. Only values that rarely change are derived here; the chat screen reads the conversation itself.
    val currentConvId by remember { derivedStateOf { currentConvState.value?.id } }
    val currentConvModel by remember { derivedStateOf { currentConvState.value?.let { it.providerId to it.modelId } } }
    val currentConvInstructionIds by remember { derivedStateOf { currentConvState.value?.selectedInstructionIds } }
    val retainedChats = remember { RetainedChatPages() }
    // A re-pair can reuse a connection ID but changes its server-side identity.
    // Never retain pages from the previous paired identity (even for equal chat IDs).
    val remoteChatPages = remember { mutableMapOf<Pair<Triple<String, String, String>, String?>, RetainedChatPages>() }
    val remoteChatIdentity = Triple(remote.connectionId.orEmpty(),
        serverProfiles.firstOrNull { it.id == remote.connectionId }?.clientId.orEmpty(),
        serverProfiles.firstOrNull { it.id == remote.connectionId }?.pin.orEmpty())
    val remoteChatScope = remoteChatIdentity to remote.openCodeDirectory
    val retainedRemoteChats = remember(remoteChatScope) {
        remoteChatPages.getOrPut(remoteChatScope) { RetainedChatPages() }
    }
    val chatWorkspaceSavedState = rememberSaveableStateHolder()
    val drawerSavedState = rememberSaveableStateHolder()
    val remoteStateKey = "remote:$remoteChatIdentity"
    // Re-pairing preserves a profile ID, not the old owner's draft or drawer state.
    // Forget both the old composed pages and their saved-state snapshots after rotation.
    LaunchedEffect(remoteChatIdentity) {
        remoteChatPages.keys.filter { it.first.first == remoteChatIdentity.first && it.first != remoteChatIdentity }.forEach { old ->
            chatWorkspaceSavedState.removeState("remote:$old")
            drawerSavedState.removeState("remote:${old.first}")
            remoteChatPages.remove(old)
        }
    }
    val chatAttachments = remember(currentConvId) { retainedChats.selection(currentConvId) }
    val mcpDraft = remember { mutableStateOf<Pair<McpInfo, Boolean>?>(null) }
    val providerDraft = remember { mutableStateOf<ProviderEditorPage?>(null) }
    val isGenerating: Boolean by viewModel.isGenerating.collectAsStateWithLifecycle()
    val generatingConversationIds by viewModel.generatingConversationIds.collectAsStateWithLifecycle()
    val generatingConversationId = currentConvId.takeIf { isGenerating }
    val chatError by viewModel.chatError.collectAsStateWithLifecycle()
    val speakingMessageId by viewModel.speakingMessageId.collectAsStateWithLifecycle()
    val activeTestSpeechServiceIdState = viewModel.activeTestSpeechServiceId.collectAsStateWithLifecycle()
    val summaryProgress by viewModel.summaryProgress.collectAsStateWithLifecycle()
    val contextWindowStatus by viewModel.contextWindowStatus.collectAsStateWithLifecycle()
    val appPrefsState = settingsViewModel.preferences.collectAsStateWithLifecycle()
    val appPrefs: AppPreferences by appPrefsState
    val providersState = viewModel.providers.collectAsStateWithLifecycle()
    val providers: List<ModelProvider> by providersState
    val providerGroupsState = configurationViewModel.providerGroups.collectAsStateWithLifecycle()
    val providerGroups: List<ProviderGroup> by providerGroupsState
    LaunchedEffect(remote.connectionId, remote.capabilities.mobileProviders, selectedServer, providers) {
        val id = remote.connectionId ?: return@LaunchedEffect
        val allowed = selectedServer?.takeIf { it.id == id }?.allowLocalProviders == true
        remoteWorkspace.setLocalProviders(id, if (allowed) providers.sortedWith(
            compareBy<ModelProvider> { it.sortOrder }.thenBy { it.id }) else emptyList())
    }
    val mcpServersState = viewModel.mcpServers.collectAsStateWithLifecycle()
    val mcpServers: List<McpInfo> by mcpServersState
    val speechServicesState = configurationViewModel.speechServices.collectAsStateWithLifecycle()
    val mcpToolsCacheState = configurationViewModel.mcpToolsCache.collectAsStateWithLifecycle()
    val mcpToolErrorsState = configurationViewModel.mcpToolErrors.collectAsStateWithLifecycle()
    val mcpToolsLoadingState = configurationViewModel.mcpToolsLoading.collectAsStateWithLifecycle()
    val machinesState = remoteMachinesViewModel.state.collectAsStateWithLifecycle()
    val remoteMachineState by machinesState
    val machinePage = remember { mutableStateOf<RemoteMachinePage?>(null) }
    var drawerPortForwardMachine by remember { mutableStateOf<RemoteMachine?>(null) }
    LaunchedEffect(pendingTerminalMachineId, remoteMachineState.machines) {
        val machine = remoteMachineState.machines.firstOrNull { it.id == pendingTerminalMachineId }
        if (machine != null) {
            openTerminal(machine)
            onTerminalLaunchHandled()
        }
    }

    val toolSettingsState = viewModel.toolSettings.collectAsStateWithLifecycle()
    val toolSettings by toolSettingsState

    val queuedMessages by viewModel.queuedMessages.collectAsStateWithLifecycle()
    val importedProviderId by configurationViewModel.importedProviderId.collectAsStateWithLifecycle()
    val providerImportFailed by configurationViewModel.providerImportFailed.collectAsStateWithLifecycle()
    val localizedResources = LocalResources.current
    val backupDocuments = rememberBackupDocuments(appDataTransfer, viewModel)
    // The app preference is the default for new chats. Existing chats keep showing
    // the model they last used, independently of that default.
    val conversationModel =
        currentConvModel?.takeIf { (_, modelId) -> appPrefs.persistSelectedModel && modelId.isNotBlank() }
            ?.let { (conversationProviderId, conversationModelId) ->
                providers.firstOrNull { provider ->
                    provider.id == conversationProviderId &&
                            provider.config.modelIds?.contains(conversationModelId) != false &&
                            (provider.config.modelConfigs[conversationModelId]?.modelType
                                ?: ModelType.TEXT_GENERATION) == ModelType.TEXT_GENERATION
                }?.let { conversationProviderId to conversationModelId }
            }
    val chatProviderId = conversationModel?.first ?: appPrefs.selectedModel.providerId
    val chatModelId = conversationModel?.second ?: appPrefs.selectedModel.modelId
    val voiceControls = rememberVoiceChatControls(
        coordinator = voiceCoordinator,
        enabled = appPrefs.voiceModeEnabled,
        foreground = chatOnTop && drawerState.targetValue == DrawerValue.Closed && !drawerState.isOpen,
        repository = voiceRepository,
        preferences = voicePreferences,
        recognition = voiceRecognition,
        viewModel = viewModel,
        runtime = {
            val latest = remoteWorkspace.state.value
            when {
                navController.currentDestination?.route != AppDestination.CHAT.route ||
                    drawerState.targetValue != DrawerValue.Closed || drawerState.isOpen -> null
                !latest.enabled && !latest.restoring -> viewModel.localVoiceRuntime()
                else -> selectedServer?.takeIf { remoteIdentityReady }?.let { profile ->
                    remoteWorkspace.voiceRuntime(profile.id, profile.credentialRevision, viewModel.voicePlaybackActive)
                }
            }
        },
        openServices = { openConfiguration(AppDestination.VOICE) },
    )
    LaunchedEffect(Unit) {
        org.starfall.generative.shared.state.LocalWriteErrors.errors.collect {
            Toast.makeText(context, R.string.save_change_failed, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(Unit) {
        org.starfall.generative.shared.state.LocalChatReadErrors.errors.collect {
            Toast.makeText(context, R.string.open_chat_failed, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(importedProviderId) {
        importedProviderId?.let { id ->
            navController.navigate("providers/edit/$id") { launchSingleTop = true }
            configurationViewModel.providerImportOpened(id)
        }
    }
    LaunchedEffect(providerImportFailed) {
        if (providerImportFailed) {
            Toast.makeText(context, localizedResources.getString(R.string.provider_import_failed), Toast.LENGTH_LONG).show()
            configurationViewModel.clearProviderImportFailed()
        }
    }
    HandleAppEntryRequests(
        pendingAppDeepLink, onAppDeepLinkHandled, pendingExternalShare, onExternalShareHandled, remoteActive,
        viewModel, configurationViewModel, toolFiles, retainedChats,
        onResetMcpEditor = { mcpDraft.value = null }, navigate = ::navigate, remoteWorkspace = remoteWorkspace,
    )

    CompositionLocalProvider(
        org.starfall.generative.shared.ui.code.LocalCodeRenderingPreferences provides appPrefs,
        LocalOpenCodePreview provides { language, code ->
            openCodePreview(context, navController, language, code)
        },
        org.starfall.generative.shared.ui.layout.LocalItemTransparency provides appPrefs.itemTransparency,
        org.starfall.generative.shared.ui.background.LocalProfileModalImages provides
            org.starfall.generative.shared.ui.background.ProfileModalImages(
                appPrefs.userProfile.sheetBackground, appPrefs.userProfile.dialogBackground,
                appPrefs.userProfile.sheetTransparency, appPrefs.userProfile.dialogTransparency
            ),
        org.starfall.generative.shared.ui.layout.LocalInputAreaAppearance provides
            org.starfall.generative.shared.ui.layout.InputAreaAppearance(appPrefs.inputAreaTransparency, appPrefs.inputAreaBlur),
        LocalChatAttachmentSelection provides chatAttachments,
        LocalInstructionControls provides InstructionControls(
            library = appPrefs.instructionLibraryForSelection(currentConvInstructionIds, currentConvId),
            setInstructionEnabled = viewModel::setInstructionEnabled,
            openInstructions = { openInstructions() },
            editInstruction = { instructionId -> openInstructions(instructionId) }
        ),
        LocalToolControls provides ToolControls(
            servers = mcpServers,
            customHttpTools = httpTools,
            setCustomHttpTool = customHttpToolsViewModel::setEnabled,
            openCustomHttpTools = { openConfiguration(AppDestination.CUSTOM_HTTP_TOOLS) },
            machines = remoteMachineState.machines,
            settings = toolSettings,
            providers = providers,
            setSystem = viewModel::setSystemTool,
            setMcp = viewModel::setQuickMcp,
            setMachines = viewModel::setMachinesEnabled,
            setMachine = { machineId, enabled ->
                viewModel.setMachineEnabled(machineId, enabled, remoteMachineState.machines.map { it.id })
            },
            selectMachine = { machineId ->
                viewModel.selectRemoteMachine(machineId, remoteMachineState.machines.map { it.id })
            },
            setMachineTool = viewModel::setMachineToolEnabled,
            setSendFile = viewModel::setSendFileEnabled,
            setWebSearch = viewModel::setWebSearchEnabled,
            setSearchTools = viewModel::setSearchToolsEnabled,
            setAgentSkillsSearch = viewModel::setAgentSkillsSearchEnabled
        )
    ) {
        val focusManager = LocalFocusManager.current
        LaunchedEffect(chatOnTop) {
            if (!chatOnTop) focusManager.clearFocus(force = true)
        }
        Box(Modifier.fillMaxSize()) {
            RetainedNavHost(
                navController = navController,
                startDestination = AppDestination.CHAT.route,
                menuBackground = {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        org.starfall.generative.shared.ui.background.ProfileBackground(
                            appPrefs.userProfile.menuBackground,
                            transparency = appPrefs.userProfile.menuTransparency
                        )
                    }
                }
            ) {
                    composable(AppDestination.CHAT.route) {
                        // Keep the drawer visible until the Chat exit animation finishes.
                        // Once Chat is parked, use a closed drawer so it cannot intercept Back.
                        // Do not override the dialog Back dispatcher used by Chat BottomSheets.
                        val inactiveDrawer = rememberDrawerState(DrawerValue.Closed)
                        val visibleDrawer = if (LocalRetainedScreenVisible.current) drawerState else inactiveDrawer
                        val drawerScrim = modalScrimColor(DrawerDefaults.scrimColor)
                        ModalNavigationDrawer(
                                drawerState = visibleDrawer,
                                gesturesEnabled = chatOnTop,
                                scrimColor = drawerScrim,
                                drawerContent = {
                                    drawerSavedState.SaveableStateProvider(if (remoteActive) remoteStateKey else "local") {
                                    var workspaceDialogOpen by rememberSaveable(selectedIdentity) { mutableStateOf(false) }
                                    ConversationSideDrawer(
                                        conversations = if (remoteActive) remote.items.takeIf { remoteIdentityReady }.orEmpty() else conversations,
                                        providers = if (remoteActive) remote.providers.takeIf { remoteIdentityReady }.orEmpty() else providers,
                                        currentConversationId = if (remoteActive) (remote.loadingConversationId ?: remote.conversation?.id).takeIf { remoteIdentityReady } else currentConvId,
                                        isOpen = visibleDrawer.isOpen,
                                        generatingConversationIds = if (remoteActive) emptySet() else generatingConversationIds,
                                        organization = appPrefs.chatRelations.sidebar,
                                        backgroundImage = appPrefs.userProfile.drawerBackground,
                                        backgroundTransparency = appPrefs.userProfile.drawerTransparency,
                                        onUpdateOrganization = { update -> settingsViewModel.updateSidebar(update) },
                                        onDeleteConversations = { ids ->
                                            if (remoteActive) {
                                                if (remoteIdentityReady) {
                                                    ids.forEach(remoteWorkspace::delete)
                                                    settingsViewModel.updateSidebar { it.removeChats(ids) }
                                                }
                                            } else {
                                                viewModel.deleteConversations(ids, chatAttachments.attachments.value)
                                                retainedChats.discard(ids)
                                            }
                                        },
                                        onSelectConversation = { item ->
                                            voiceCoordinator.exit()
                                            navigate(AppDestination.CHAT)
                                            if (remoteActive) {
                                                if (remoteIdentityReady) remoteWorkspace.select(item.id)
                                            } else {
                                                // Let the drawer settle before composing a local history.
                                                coroutineScope.launch {
                                                    withTimeoutOrNull(DRAWER_CLOSE_WAIT_MS) {
                                                        snapshotFlow { drawerState.isClosed }.first { it }
                                                    }
                                                    val current = remoteWorkspace.state.value
                                                    if (!current.enabled && !current.restoring) viewModel.selectConversation(item.id)
                                                }
                                            }
                                        },
                                        onNewChat = {
                                            startNewChat()
                                        },
                                        onRenameConversation = { id, newTitle ->
                                            if (remoteActive) { if (remoteIdentityReady) remoteWorkspace.rename(id, newTitle) }
                                            else viewModel.renameConversation(id, newTitle)
                                        },
                                        onSuggestConversationTitle = if (remoteActive) null else viewModel::suggestConversationTitle,
                                        onDeleteConversation = {
                                            if (remoteActive) {
                                                if (remoteIdentityReady) {
                                                    remoteWorkspace.delete(it)
                                                    settingsViewModel.updateSidebar { org -> org.removeChats(setOf(it)) }
                                                }
                                            } else {
                                                viewModel.deleteConversations(setOf(it), chatAttachments.attachments.value)
                                                retainedChats.discard(setOf(it))
                                            }
                                        },
                                        onNavigateToSettings = {
                                            navigate(AppDestination.FEATURES)
                                        },
                                        featuresLogoImage = appPrefs.featuresLogoImage,
                                        onCloseDrawer = {
                                            coroutineScope.launch { drawerState.close() }
                                        },
                                        mediaContent = { MediaStorageGrid(toolFiles) },
                                        onOpenRemoteMachines = {
                                            openConfiguration(AppDestination.REMOTE_MACHINES)
                                        },
                                        serverProfiles = serverProfiles, remoteEnabled = remoteActive, remoteError = remote.error,
                                        remoteConnectionId = remote.connectionId,
                                        connecting = connecting,
                                        onReconnectServer = { selectedServer?.let { remoteWorkspace.enable(it.id) } },
                                        onSelectRuntime = { id ->
                                            voiceCoordinator.exit()
                                            if (id == null) {
                                                remoteWorkspace.disable()
                                            } else if (remoteWorkspace.state.value.connectionId != id) {
                                                remoteWorkspace.enable(id)
                                            }
                                        },
                                        onOpenServerRuntime = { openConfiguration(AppDestination.SERVER_RUNTIME) },
                                        onPortForward = { machine ->
                                            drawerPortForwardMachine = machine
                                            coroutineScope.launch { drawerState.close() }
                                        },
                                        onOpenTerminal = { machine ->
                                            openTerminal(machine)
                                        },
                                        onSaveMachineTools = remoteMachinesViewModel::saveMachineTools,
                                        workspaceDirectory = remote.workspaceDirectory.takeIf { remoteIdentityReady },
                                        onOpenWorkspace = { workspaceDialogOpen = true },
                                        runtimeTitle = selectedServer?.runtimeDisplayName,
                                        onOpenRuntimeTerminal = selectedServer?.takeIf { remoteIdentityReady }?.let { profile ->
                                            {
                                                navController.navigate(TerminalRoutes.runtime(profile.id, remote.terminalDirectory)) {
                                                    launchSingleTop = true
                                                }
                                            }
                                        },
                                    )
                                    if (remoteActive && visibleDrawer.isOpen && workspaceDialogOpen) {
                                        val id = remote.connectionId
                                        val browseAvailable = id != null && remoteIdentityReady && !connecting &&
                                            (remote.openCode || remote.capabilities.workspaceBrowsing)
                                        WorkspaceDirectoryDialog(
                                            initialDirectory = remote.workspaceDirectory.takeIf { remoteIdentityReady },
                                            loadDirectories = if (browseAvailable && id != null) {
                                                { path -> remoteWorkspace.workspaceDirectories(id, path) }
                                            } else null,
                                            unavailableMessage = stringResource(when {
                                                connecting -> R.string.server_remote_loading
                                                remote.error -> R.string.server_connection_offline
                                                else -> R.string.drawer_workspace_unavailable
                                            }),
                                            confirmEnabled = !remote.openCode || (!remote.busy && !remote.running),
                                            onConfirm = { path -> remoteWorkspace.selectWorkspaceDirectory(checkNotNull(id), path) },
                                            onDismiss = { workspaceDialogOpen = false },
                                        )
                                    }
                                    }
                                }
                            ) {
                        Box(Modifier.fillMaxSize()) {
                        listOf(false, true).forEach { remotePage ->
                        val visible = remoteActive == remotePage
                        Box(Modifier.fillMaxSize().layout { measurable, constraints ->
                            if (visible) { val placeable = measurable.measure(constraints); layout(placeable.width, placeable.height) { placeable.place(0, 0) } }
                            else layout(0, 0) { }
                        }) {
                        ChatWorkspaceState(chatWorkspaceSavedState, remotePage, remoteChatScope.toString()) {
                        RetainedChatConversations(
                            state = if (remotePage) retainedRemoteChats else retainedChats,
                            conversation = if (remotePage) remote.conversation.takeIf { remoteIdentityReady } else currentConvState.value,
                            availableIds = if (remotePage) remote.items.takeIf { remoteIdentityReady }?.mapTo(mutableSetOf()) { it.id }.orEmpty() else availableChatIds,
                            foreground = chatOnTop && visible,
                            keepOverlayState = navBackStackEntry?.destination?.route == BrowserRoutes.CODE_PREVIEW,
                            awaitingConversation = remotePage && (connecting || remote.loadingConversationId != null),
                            restoreChatState = remotePage
                        ) { chatPage, pageActive ->
                    val active = pageActive && visible
                    val backend = if (remotePage) {
                        remoteChatBackend(remote, selectedServer, remoteIdentityReady, connecting, active,
                            providerGroups, appPrefs, chatPage?.id, remoteWorkspace,
                            localModelActions = remember(configurationViewModel, navController) {
                                RemoteLocalModelActions(
                                    setThinkingPassback = configurationViewModel::setThinkingPassback,
                                    setModelReasoningEffort = configurationViewModel::setModelReasoningEffort,
                                    setModelTools = configurationViewModel::setModelTools,
                                    editModel = { providerId, modelId ->
                                        navController.navigate("providers/edit/${Uri.encode(providerId)}?modelId=${Uri.encode(modelId)}&returnToChat=true") {
                                            launchSingleTop = true
                                        }
                                    },
                                    editProvider = { providerId ->
                                        navController.navigate("providers/edit/${Uri.encode(providerId)}?returnToChat=true") { launchSingleTop = true }
                                    },
                                )
                            },
                            speakingMessageId = speakingMessageId.takeIf { active },
                            onReadMessage = { messageId, text ->
                                voiceCoordinator.exit()
                                viewModel.speakText(text, messageId)
                            })
                    } else {
                        ChatBackend(
                            loadingConversationId = loadingConversationId.takeIf { active },
                            activeStream = viewModel.activeStreamForCurrentConversation.takeIf { active },
                            isGenerating = isGenerating && active,
                            generatingConversationId = generatingConversationId.takeIf { active },
                            chatError = chatError.takeIf { active },
                            providers = providers,
                            mediaProviders = supportedDirectMediaProviders(providers),
                            providerGroups = providerGroups,
                            modelPickerCollapsedGroups = appPrefs.modelPickerCollapsedGroups,
                            modelPickerCollapsedProviders = appPrefs.modelPickerCollapsedProviders,
                            onModelPickerCollapsedGroupsChange = settingsViewModel::setModelPickerCollapsedGroups,
                            onModelPickerCollapsedProvidersChange = settingsViewModel::setModelPickerCollapsedProviders,
                            selectedProviderId = chatProviderId,
                            selectedModelName = chatModelId,
                            onSendMedia = viewModel::sendMedia,
                            onMediaModeChange = viewModel::setComposerMedia,
                            onResendUserMessage = viewModel::resendUserMessage,
                            onSendMessage = { text, files -> viewModel.sendMessage(text, files) },
                            onSendMessageWithSkill = { text, files, requested, skillName -> viewModel.sendMessage(text, files, requested, skillName) },
                            onStopGenerating = viewModel::stopGeneration,
                            onRegenerate = { messageId ->
                                voiceCoordinator.exit()
                                viewModel.regenerateMessage(messageId)
                            },
                            onRetryFromError = viewModel::retryFromError,
                            onEditMessage = viewModel::editMessage,
                            onDeleteMessage = viewModel::deleteMessage,
                            onDeleteAssistantBlock = viewModel::deleteAssistantBlock,
                            onDeleteMessageVersion = viewModel::deleteMessageVersion,
                            queuedMessages = queuedMessages.takeIf { active }.orEmpty(),
                            onEditQueuedMessage = viewModel::editQueuedMessage,
                            onDeleteQueuedMessage = viewModel::deleteQueuedMessage,
                            onSwitchVersion = viewModel::switchMessageVersion,
                            onSelectModel = viewModel::selectModel,
                            summaryProgress = summaryProgress.takeIf { active },
                            contextWindowStatus = contextWindowStatus.takeIf { active },
                            onSetReasoningEffort = viewModel::setConversationReasoningEffort,
                            onSetThinkingPassback = configurationViewModel::setThinkingPassback,
                            onSetModelReasoningEffort = configurationViewModel::setModelReasoningEffort,
                            onSetModelTools = configurationViewModel::setModelTools,
                            onEditModel = { providerId, modelId ->
                                navController.navigate("providers/edit/${Uri.encode(providerId)}?modelId=${Uri.encode(modelId)}&returnToChat=true") {
                                    launchSingleTop = true
                                }
                            },
                            onEditProvider = { providerId ->
                                navController.navigate("providers/edit/${Uri.encode(providerId)}?returnToChat=true") { launchSingleTop = true }
                            },
                            onStartConversationSummary = viewModel::startConversationSummary,
                            onCancelConversationSummary = viewModel::cancelConversationSummary,
                            onSummaryRoleChange = viewModel::setSummaryRole,
                            onDeleteSummary = viewModel::deleteConversationSummary,
                            speakingMessageId = speakingMessageId.takeIf { active },
                            onReadMessage = { messageId, text ->
                                voiceCoordinator.exit()
                                viewModel.speakText(text, messageId)
                            },
                            dynamicModels = rememberLocalChatModels(
                                providers = providers, foreground = active && chatOnTop,
                                fetch = configurationViewModel::fetchOllamaModels,
                            ),
                        )
                    }
                    val remoteQuickActions = if (remotePage) remoteQuickActions(
                        remote, selectedServer, remoteIdentityReady, serverConnections, remoteWorkspace, navController
                    ) else null
                    CompositionLocalProvider(
                        LocalRemoteQuickActions provides remoteQuickActions,
                        LocalChatVoiceControls provides voiceControls.takeIf { active && chatOnTop },
                    ) {
                        ChatScreen(
                            backend = backend,
                            conversation = chatPage,
                            backgroundImage = appPrefs.userProfile.chatBackground,
                            backgroundTransparency = appPrefs.userProfile.chatTransparency,
                            isDrawerOpening = drawerState.targetValue == DrawerValue.Open || drawerState.isOpen,
                            agentSkills = if (remotePage) emptyList() else appPrefs.agentSkills.skills,
                            onOpenSkillsSettings = if (remotePage) null else ::openSkillsSettings,
                            featuresLogoImage = appPrefs.featuresLogoImage,
                            autoScroll = appPrefs.autoScroll,
                            onOpenDrawer = {
                                voiceCoordinator.exit()
                                coroutineScope.launch { drawerState.open() }
                            },
                            onNewChat = { startNewChat() },
                            onOpenTemporaryChat = { startTemporaryChat() },
                            onOpenSettings = { navigate(AppDestination.FEATURES) },
                            onOpenFeatureToolsSettings = { openConfiguration(AppDestination.TOOLS_EDITOR) },
                            onOpenMcpConnectorsSettings = { openConfiguration(AppDestination.MCP) },
                        )
                    }
                        }
                        }
                        }
                        }
                        }
                            }
                    }
                    terminalScreens(navController, serverConnections, serverProfilesState, profilesLoadedState,
                        remoteMachinesViewModel, machinesState)
                    providerScreens(navController, configurationViewModel, settingsViewModel, appPrefsState, providersState,
                        providerGroupsState, toolSettingsState, providerDraft, ::showChat)
                    connectorScreens(navController, viewModel, configurationViewModel, customHttpToolsViewModel,
                        appPrefsState, providersState, toolSettingsState, httpToolsState, httpDraft, mcpServersState, mcpDraft,
                        mcpToolsCacheState, mcpToolErrorsState, mcpToolsLoadingState, speechServicesState, activeTestSpeechServiceIdState)
                    voiceScreens(navController, voiceRepository, voiceRecognition, voicePreferences,
                        appPrefsState, providersState, providerGroupsState)
                    toolScreens(navController, viewModel, configurationViewModel, settingsViewModel, appPrefsState,
                        providersState, providerGroupsState, toolSettingsState, mcpServersState, speechServicesState,
                        voiceRepository, voiceRecognition, voicePreferences)
                    composable(AppDestination.STORAGE.route) {
                        StorageScreen(
                            store = toolFiles,
                            onBack = { navController.popBackStack() },
                            onBrowseFiles = { navController.navigate(BrowserRoutes.explorer()) }
                        )
                    }
                    browserScreens(navController)
                    remoteMachineScreens(navController, serverConnections, remoteMachinesViewModel, machinesState,
                        machinePage, ::openTerminal)
                    settingsScreens(navController, appPrefsState, settingsViewModel, viewModel::setPersistSelectedModel,
                        ::openConfiguration, ::showChat)
                    appDataScreen(navController, backupDocuments, { conversations.size }, { providers.size },
                        onClearAllConversations = {
                            retainedChats.trimToFraction(0f)
                            viewModel.clearAllConversations(chatAttachments.attachments.value)
                        },
                        onResetAllData = {
                            if (!runCatching(resetApplicationData).getOrDefault(false)) {
                                Toast.makeText(context, localizedResources.getString(R.string.settings_factory_reset_failed),
                                    Toast.LENGTH_LONG).show()
                            }
                        },
                        onRepairProviders = configurationViewModel::repairCorruptProviders)
                    aboutAndLegacyMenuScreens(navController)
            }
        }
    }
    drawerPortForwardMachine?.let { selected ->
        val machine = remoteMachineState.machines.firstOrNull { it.id == selected.id }
        if (machine == null) {
            LaunchedEffect(selected.id) { drawerPortForwardMachine = null }
        } else {
            val activeForwards by remoteMachinesViewModel.forwardedPorts.collectAsStateWithLifecycle()
            PortForwardDialog(
                machine = machine,
                activeForwards = activeForwards[machine.id].orEmpty(),
                onDismiss = { drawerPortForwardMachine = null },
                onStop = {
                    drawerPortForwardMachine = null
                    remoteMachinesViewModel.stopPortForward(machine.id) { result ->
                        val message = result.fold(
                            onSuccess = { localizedResources.getString(R.string.remote_server_port_forward_stopped) },
                            onFailure = { it.message ?: it.toString() }
                        )
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                },
                onSaveAndStart = { updated ->
                    drawerPortForwardMachine = null
                    remoteMachinesViewModel.saveMachineAndStartPortForward(updated) { result ->
                        val message = result.fold(
                            onSuccess = { localizedResources.getString(R.string.remote_server_port_forward_started) },
                            onFailure = { it.message ?: it.toString() }
                        )
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
            )
        }
    }
    BackHandler(enabled = chatOnTop && drawerState.isOpen && drawerPortForwardMachine == null) {
        coroutineScope.launch { drawerState.close() }
    }
}
