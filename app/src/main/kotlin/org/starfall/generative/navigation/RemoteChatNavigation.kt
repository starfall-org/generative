package org.starfall.generative.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import org.starfall.generative.R
import org.starfall.generative.database.repositories.ServerConnectionProfile
import org.starfall.generative.features.home.chat.logic.remote.RemoteWorkspace
import org.starfall.generative.features.home.chat.logic.remote.remoteModelPickerCatalog
import org.starfall.generative.features.home.chat.model.RemoteActionFailure
import org.starfall.generative.features.home.chat.model.RemoteWorkspaceState
import org.starfall.generative.features.home.chat.ui.ChatBackend
import org.starfall.generative.features.home.shared.ui.RemoteQuickActions
import org.starfall.generative.features.home.shared.ui.ServerToolsSheetContent
import org.starfall.generative.features.serverconnection.logic.ServerConnections
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.provider.ProviderGroup

@Composable
internal fun remoteChatBackend(
    remote: RemoteWorkspaceState,
    selectedServer: ServerConnectionProfile?,
    remoteIdentityReady: Boolean,
    connecting: Boolean,
    active: Boolean,
    providerGroups: List<ProviderGroup>,
    appPrefs: AppPreferences,
    conversationId: String?,
    remoteWorkspace: RemoteWorkspace,
    unsupportedRemote: () -> Unit,
): ChatBackend {
    suspend fun sendRemote(connectionId: String?, targetConversationId: String?, text: String, files: List<String>): Boolean {
        val current = remoteWorkspace.state.value
        if (current.connectionId != connectionId || current.conversation?.id != targetConversationId) return false
        val permitted = current.providerId !in current.localProviderIds || selectedServer?.allowLocalProviders == true
        val sent = remoteIdentityReady && permitted && remoteWorkspace.send(text, files)
        val result = remoteWorkspace.state.value
        if (!sent && result.pendingKeys.isEmpty() && result.actionFailure !in setOf(
                RemoteActionFailure.LOCAL_PROVIDER_OAUTH, RemoteActionFailure.LOCAL_PROVIDER_CONNECTION_OPTIONS,
                RemoteActionFailure.LOCAL_PROVIDER_MODEL_OPTIONS, RemoteActionFailure.LOCAL_PROVIDER_CREDENTIALS,
                RemoteActionFailure.ATTACHMENT_UPLOAD_FAILED,
                RemoteActionFailure.GENERATION_FAILED, RemoteActionFailure.CONVERSATION_CREATE_FAILED,
            )
        ) unsupportedRemote()
        return sent
    }

    val remoteError = if (remote.error) when (remote.connectionFailure) {
        org.starfall.generative.features.home.chat.model.RemoteConnectionFailure.UNAUTHORIZED -> stringResource(R.string.server_remote_auth_failed)
        org.starfall.generative.features.home.chat.model.RemoteConnectionFailure.CERTIFICATE -> stringResource(R.string.server_remote_tls_failed)
        org.starfall.generative.features.home.chat.model.RemoteConnectionFailure.INCOMPATIBLE -> stringResource(R.string.server_remote_incompatible)
        org.starfall.generative.features.home.chat.model.RemoteConnectionFailure.CHAT_LOAD_FAILED -> stringResource(R.string.server_remote_chat_load_failed)
        else -> stringResource(R.string.server_remote_offline)
    } else when (remote.actionFailure) {
        RemoteActionFailure.REVISION_CONFLICT -> stringResource(R.string.server_remote_conflict)
        RemoteActionFailure.OPERATION_FAILED -> stringResource(R.string.server_remote_action_failed)
        RemoteActionFailure.GENERATION_FAILED -> stringResource(R.string.server_remote_generation_failed)
        RemoteActionFailure.ATTACHMENT_UPLOAD_FAILED -> stringResource(R.string.server_attachment_upload_failed)
        RemoteActionFailure.CONVERSATION_CREATE_FAILED ->
            stringResource(R.string.server_remote_conversation_create_failed)
        RemoteActionFailure.CONVERSATION_LOAD_FAILED -> stringResource(R.string.server_remote_conversation_load_failed)
        RemoteActionFailure.LOCAL_PROVIDER_OAUTH -> stringResource(R.string.server_remote_local_provider_oauth)
        RemoteActionFailure.LOCAL_PROVIDER_CONNECTION_OPTIONS -> stringResource(R.string.server_remote_local_provider_connection_options)
        RemoteActionFailure.LOCAL_PROVIDER_MODEL_OPTIONS -> stringResource(R.string.server_remote_local_provider_model_options)
        RemoteActionFailure.LOCAL_PROVIDER_CREDENTIALS -> stringResource(R.string.server_remote_local_provider_credentials)
        null -> null
    }
    val combined = remote.providers.takeIf { remoteIdentityReady }.orEmpty()
    val localIds = remote.localProviderIds.takeIf { selectedServer?.allowLocalProviders == true }.orEmpty()
    val visible = combined.filter { it.id !in remote.localProviderIds || it.id in localIds }
    val serverLabel = stringResource(R.string.server_remote_label)
    val (pickerProviders, pickerGroups) = remoteModelPickerCatalog(
        visible, localIds, providerGroups, serverLabel,
    )
    return ChatBackend(
        restoreRemoteViewport = true,
        workspaceStatus = when {
            !active -> null
            connecting -> stringResource(R.string.server_remote_loading)
            remote.loadingConversationId != null -> stringResource(R.string.server_remote_opening_chat)
            else -> null
        },
        sendEnabled = active && remoteIdentityReady && remote.canSubmit,
        isGenerating = remote.running && remoteIdentityReady && active,
        generatingConversationId = remote.conversation?.id.takeIf { remoteIdentityReady },
        chatError = listOfNotNull(remoteError,
            remote.providerDiagnostic?.takeIf { it.isNotBlank() },
            remote.selectedCatalogDiagnostic).distinct().joinToString("\n").ifBlank { null },
        providers = pickerProviders,
        providerGroups = pickerGroups,
        mediaProviders = supportedDirectMediaProviders(visible),
        modelPickerCollapsedGroups = appPrefs.modelPickerCollapsedGroups,
        modelPickerCollapsedProviders = appPrefs.modelPickerCollapsedProviders,
        selectedProviderId = remote.providerId.takeIf { remoteIdentityReady }.orEmpty(),
        selectedModelName = remote.modelId.takeIf { remoteIdentityReady }.orEmpty(),
        workspaceLabel = listOfNotNull(serverLabel, selectedServer?.name).joinToString(" · "),
        onSendMessageWithSkill = { text, files, requested, skillName ->
            if (requested || skillName != null || !remoteIdentityReady) { unsupportedRemote(); false }
            else sendRemote(selectedServer?.id, conversationId, text, files)
        },
        onSendMedia = { unsupportedRemote(); false },
        onMediaModeChange = { type, _, _ -> if (type != null) unsupportedRemote() },
        onResendUserMessage = { unsupportedRemote(); false },
        onStopGenerating = { if (remoteIdentityReady) remoteWorkspace.stop() else unsupportedRemote() },
        onRegenerate = { unsupportedRemote() },
        onRetryFromError = { unsupportedRemote() },
        onEditMessage = { id, content, files ->
            (remoteIdentityReady && remoteWorkspace.editMessage(id, content, files)).also { if (!it) unsupportedRemote() }
        },
        onDeleteMessage = { id -> if (remoteIdentityReady && !remote.openCode) remoteWorkspace.deleteMessage(id) else unsupportedRemote() },
        onDeleteAssistantBlock = { _, _ -> unsupportedRemote() },
        onDeleteMessageVersion = { unsupportedRemote() },
        onEditQueuedMessage = { _, _, _ -> unsupportedRemote(); false },
        onDeleteQueuedMessage = { unsupportedRemote() },
        onSwitchVersion = { _, _ -> unsupportedRemote() },
        onSelectModel = { provider, model ->
            if (remoteIdentityReady && (provider !in remote.localProviderIds || selectedServer?.allowLocalProviders == true))
                remoteWorkspace.selectModel(provider, model) else unsupportedRemote()
        },
        onSetReasoningEffort = { unsupportedRemote() },
        onSetThinkingPassback = { _, _, _ -> unsupportedRemote() },
        onSetModelReasoningEffort = { _, _, _ -> unsupportedRemote() },
        onSetModelTools = { _, _, _ -> unsupportedRemote() },
        onEditModel = { _, _ -> unsupportedRemote() },
        onEditProvider = { unsupportedRemote() },
        onStartConversationSummary = { unsupportedRemote(); false },
        onCancelConversationSummary = { unsupportedRemote() },
        onSummaryRoleChange = { unsupportedRemote() },
        onDeleteSummary = { unsupportedRemote() },
        onReadMessage = { _, _ -> unsupportedRemote() },
    )
}

internal fun remoteQuickActions(
    remote: RemoteWorkspaceState,
    selectedServer: ServerConnectionProfile?,
    remoteIdentityReady: Boolean,
    serverConnections: ServerConnections,
    remoteWorkspace: RemoteWorkspace,
    navController: NavHostController,
): RemoteQuickActions {
    val server = selectedServer?.takeIf {
        remoteIdentityReady && it.id == remote.connectionId
    }
    val directory = remote.openCodeDirectory
    val mcpContent: (@Composable (() -> Unit, () -> Unit) -> Unit)? =
        if (server != null && (server.transport != "opencode" || directory != null)) {
            { onBack, onDismiss ->
                key(server.id, server.credentialRevision) {
                    RuntimeMcpConnectors(
                        service = serverConnections,
                        connectionId = server.id,
                        directory = directory,
                        onBack = onBack,
                        onOpenSettings = {
                            onDismiss()
                            val route = "server_inventory/${Uri.encode(server.id)}/mcp"
                            navController.navigate(if (directory == null) route else
                                "$route?directory=${Uri.encode(directory)}") { launchSingleTop = true }
                        }
                    )
                }
            }
        } else null
    return RemoteQuickActions(
        mcpContent = mcpContent,
        unavailableMessage = if (remote.error) R.string.server_remote_offline else R.string.server_remote_loading,
        attachmentsAvailable = server != null && !remote.error &&
            ((remote.openCode && remote.openCodeDirectory != null) || remote.capabilities.attachmentUpload != null),
        serverToolsContent = if (server != null && !remote.openCode && !remote.connecting) {
            { onBack ->
                key(server.id, server.credentialRevision, remote.capabilities.serverTools, remote.capabilities.serverToolSettings, remote.error) {
                    ServerToolsSheetContent(
                        loadTools = { remoteWorkspace.listTools(server.id) },
                        setToolEnabled = if (remote.capabilities.serverToolSettings) {
                            { id, enabled -> remoteWorkspace.setToolEnabled(server.id, id, enabled) }
                        } else null,
                        onBack = onBack,
                    )
                }
            }
        } else null,
    )
}
