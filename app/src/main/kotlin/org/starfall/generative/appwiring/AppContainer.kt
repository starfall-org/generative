package org.starfall.generative.appwiring

import org.starfall.generative.features.httptools.logic.CustomHttpToolsViewModel
import org.starfall.generative.database.repositories.CustomHttpToolRepository


import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.stringPreferencesKey
import org.starfall.generative.database.preferences.RemoteTerminalPreferenceStore
import org.starfall.generative.database.preferences.remoteTerminalInputModePreferenceKey
import org.starfall.generative.BuildConfig
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.starfall.generative.integrations.mcp.McpOAuthService
import org.starfall.generative.integrations.mcp.McpService
import org.starfall.generative.features.providers.shared.logic.ConfigurationViewModel
import org.starfall.generative.features.machines.shared.logic.RemoteMachinesViewModel
import org.starfall.generative.features.appdata.logic.AppDataTransferService
import org.starfall.generative.integrations.remote.RemoteMachineService
import org.starfall.generative.features.settings.logic.SettingsViewModel
import org.starfall.generative.integrations.modelapis.AiService
import org.starfall.generative.integrations.generativeserver.ServerAttachmentSource
import org.starfall.generative.integrations.opencode.OPEN_CODE_MAX_ATTACHMENT_BYTES
import org.starfall.generative.shared.subfeatures.media.logic.AttachmentResolver
import org.starfall.generative.shared.subfeatures.media.logic.ToolFiles
import org.starfall.generative.integrations.files.AgentSkillsStore
import org.starfall.generative.shared.subfeatures.icons.logic.IconStore
import org.starfall.generative.shared.subfeatures.logging.logic.DebugLog
import org.starfall.generative.integrations.speech.SpeechAudioPlayer
import org.starfall.generative.integrations.speech.SpeechSynthesisService
import org.starfall.generative.integrations.speech.TtsHelper
import org.starfall.generative.shared.helpers.networking.ToolHttp
import org.starfall.generative.shared.model.remote.RuntimeTerminalOwner
import org.starfall.generative.shared.subfeatures.terminal.RemoteTerminalSessions
import org.starfall.generative.shared.model.AgentSkill
import org.starfall.generative.shared.model.DEFAULT_AGENT_SKILL_ID
import org.starfall.generative.shared.model.normalizeAgentSkillName
import org.starfall.generative.database.repositories.ConversationRepository
import org.starfall.generative.database.repositories.McpRepository
import org.starfall.generative.database.repositories.ModelRepository
import org.starfall.generative.database.repositories.ProfileRepository
import org.starfall.generative.database.repositories.SpeechRepository
import org.starfall.generative.database.repositories.VoiceRepository
import org.starfall.generative.database.room.AppDatabase
import org.starfall.generative.database.preferences.AppPreferencesRepository
import org.starfall.generative.database.preferences.ToolSettingsStore
import org.starfall.generative.database.preferences.NotificationPermissionStore
import org.starfall.generative.R
import org.starfall.generative.features.home.chat.logic.tool.ToolChatLabels
import org.starfall.generative.features.home.chat.logic.tool.ToolChatViewModel
import org.starfall.generative.features.home.chat.logic.ChatViewModel
import org.starfall.generative.features.home.chat.logic.markdown.PersistentMarkdownAstCache

/** Application-scoped dependencies. ViewModels receive only their required dependencies. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val appMainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val database = AppDatabase.getInstance(appContext)
    private val aiService = AiService(appContext, remoteAttachmentStore =
        org.starfall.generative.database.repositories.RemoteAttachmentRepository(database.remoteAttachmentDao()))
    val toolFiles = ToolFiles(appContext)
    private val toolHttp = ToolHttp(toolFiles)
    private val mcpOAuth = McpOAuthService(appContext, toolHttp, contentApiMcpUrl = BuildConfig.CONTENT_API_MCP_URL)
    private val mcpService = McpService(toolHttp, mcpOAuth, contentApiMcpUrl = BuildConfig.CONTENT_API_MCP_URL)
    private val conversations = ConversationRepository(database, File(appContext.noBackupFilesDir, "pending-conversation-saves"), toolFiles)
    private val profiles = ProfileRepository(database)
    private val icons = IconStore(appContext)
    private val providers = ModelRepository(database, aiService, icons)
    private val mcp = McpRepository(database, mcpService, icons, mcpOAuth, BuildConfig.CONTENT_API_MCP_URL)
    private val httpTools = CustomHttpToolRepository(database)
    val remoteMachineService = RemoteMachineService(appContext, clearTerminalInputMode = { id ->
        RemoteTerminalPreferenceStore.getInstance(appContext).updateAndWait {
            it.remove(stringPreferencesKey(remoteTerminalInputModePreferenceKey(id)))
        }
    })
    val serverConnections = org.starfall.generative.database.repositories.ServerConnectionRepository(database)
    private val openCodeAttachmentCache by lazy { ToolFiles(File(appContext.cacheDir, "opencode_attachments")) }
    private val remoteChatCache = org.starfall.generative.integrations.generativeserver.RemoteConversationCache(File(appContext.cacheDir, "serverside-chats"))
    private val serverClientFactory = ServerConnectionClientFactory(serverConnections, remoteMachineService)
    val serverConnectionService = org.starfall.generative.features.serverconnection.logic.ServerConnections(serverConnections, serverClientFactory::create, remoteChatCache, remoteMachineService, providers, mcp)
    private val remoteWorkspacePreferences = org.starfall.generative.database.preferences.RemoteWorkspacePreferences(appContext)
    val remoteWorkspace = org.starfall.generative.features.home.chat.logic.remote.RemoteWorkspace(
        { id -> org.starfall.generative.integrations.generativeserver.GenerativeServerSessions(serverClientFactory.create(id)) },
        appMainScope,
        remoteWorkspacePreferences::lastSession, remoteWorkspacePreferences::setLastSession,
        remoteWorkspacePreferences::activeConnection, { id ->
            if (id != null && serverConnections.profile(id)?.selected == false) serverConnectionService.select(id)
            remoteWorkspacePreferences.setActiveConnection(id)
        }, remoteChatCache,
        { id -> serverConnections.profile(id)?.let {
            org.starfall.generative.integrations.generativeserver.RemoteCacheScope(it.id, it.clientId, it.serverId, it.pin)
        } }, resolveLocalProvider = providers::resolveProvider,
        openCodeFactory = { id ->
            serverConnections.openCodeConnection(id)?.let {
                org.starfall.generative.integrations.opencode.OpenCodeApi(
                    it.profile.endpoint, it.credentials
                )
            }
        }, resolveAttachment = { resolveServerAttachment(it) },
        resolveOpenCodeAttachment = { resolveServerAttachment(it, includeOpenCodeFiles = true) },
        restoreOpenCodeAttachment = ::restoreOpenCodeAttachment,
        loadWorkspaceDirectory = { id -> workspaceOwner(id)?.let { remoteWorkspacePreferences.directory(it) } },
        saveWorkspaceDirectory = { id, path ->
            remoteWorkspacePreferences.setDirectory(checkNotNull(workspaceOwner(id)), path)
        })

    private suspend fun workspaceOwner(id: String): String? = serverConnections.profile(id)?.let {
        listOf(it.id, it.transport, it.endpoint, it.clientId, it.serverId, it.pin, it.sshMachineId).joinToString("\u0000")
    }

    private fun resolveServerAttachment(reference: String, includeOpenCodeFiles: Boolean = false): ServerAttachmentSource? {
        val uri = Uri.parse(reference)
        val path = when (uri.scheme) {
            null -> reference
            "file" -> uri.path ?: return null
            else -> return null
        }
        val file = File(path).takeIf { it.isAbsolute }?.canonicalFile ?: return null
        val name = toolFiles.nameOf(file.path)
        val isUpload = name != null && file.parentFile == ToolFiles.uploadStorageDirectory(appContext).canonicalFile
        val isOpenCodeFile = includeOpenCodeFiles && (
            (name != null && file.parentFile == toolFiles.directory.canonicalFile && toolFiles.isGeneratedMedia(name)) ||
                (file.parentFile == openCodeAttachmentCache.directory.canonicalFile &&
                    openCodeAttachmentCache.nameOf(file.path) != null)
        )
        if (!isUpload && !isOpenCodeFile) return null
        val metadata = AttachmentResolver(appContext).metadata(file.path) ?: return null
        return ServerAttachmentSource(file, metadata.mimeType, metadata.sizeBytes)
    }
    private suspend fun restoreOpenCodeAttachment(data: String, mime: String): String = withContext(Dispatchers.IO) {
        val bytes = Base64.getDecoder().decode(data)
        val name = openCodeAttachmentCache.save(bytes.inputStream(), mime, OPEN_CODE_MAX_ATTACHMENT_BYTES)
        File(openCodeAttachmentCache.directory, name).absolutePath
    }

    private val speech = SpeechRepository(database)
    val voice = VoiceRepository(database)
    val voiceRecognition = org.starfall.generative.integrations.speech.VoiceRecognition(appContext, providers::resolveProvider)
    val preferences = AppPreferencesRepository(appContext)
    private val toolSettings = ToolSettingsStore(appContext)
    val notificationPermissionStore = NotificationPermissionStore(appContext)

    val appDataTransfer = AppDataTransferService(
        appContext, providers, mcp, speech, profiles, conversations, preferences, toolSettings,
        icons, toolFiles, remoteMachineService, httpTools, voice
    )
    private val defaultDataInitializer = DefaultDataInitializer(providers, mcp, speech, preferences, icons)

    suspend fun initializeLocalData() {
        conversations.recoverPendingSaves()
        defaultDataInitializer.initialize()
    }

    init {
        PersistentMarkdownAstCache.get(appContext)
        appMainScope.launch {
            serverConnectionService.profiles.collect { profiles ->
                val owners = profiles.mapTo(mutableSetOf()) { RuntimeTerminalOwner(it.id, it.credentialRevision) }
                RemoteTerminalSessions.syncRuntimeOwners(owners)
            }
        }
        // Keep the debug log's on/off state and scopes in step with App settings, from process start.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            preferences.appPreferencesFlow.collect { DebugLog.configure(it.debugMode, it.debugLogCategories, it.debugLogLevel) }
        }
        aiService.providerLoader = providers::resolveProvider
        mcpService.serverLoader = mcp::resolveServer
    }

    private val skillStore = AgentSkillsStore(appContext)

    internal val chatSession by lazy {
        ChatSession(appContext) { trackRequest ->
            ChatViewModel(
                conversations,
                providers,
                mcp,
                preferences,
                ToolChatViewModel(toolHttp, mcpService, aiService, remoteMachineService, toolChatLabels(appContext),
                    customHttpTools = httpTools::snapshot,
                    saveSkill = { name, description, content ->
                        val cleanName = normalizeAgentSkillName(name)
                        require(cleanName != DEFAULT_AGENT_SKILL_ID) {
                            "The bundled create-skill skill cannot be overwritten"
                        }
                        val cleanDescription = description.trim().take(1024)
                        val cleanContent = content.trim().take(32000)
                        require(cleanName.isNotBlank() && cleanDescription.isNotBlank() && cleanContent.isNotBlank()) {
                            "Skill name, description and content are required"
                        }
                        val skill = AgentSkill(
                            cleanName, cleanName, cleanContent, cleanDescription
                        )
                        val current = preferences.appPreferencesFlow.first().agentSkills.skills
                        require(current.none { it.name == cleanName }) {
                            "A skill named $cleanName already exists"
                        }
                        preferences.setAgentSkills(current + skill)
                        skill
                    },
                    // Re-discover from files for each agent turn (including external SKILL.md edits).
                    availableSkills = { listOf(skillStore.readBundledCreateSkill(appContext)) + skillStore.readBlocking() },
                    skillResources = { name -> skillStore.listResources(appContext, name) },
                    readSkillResource = { name, path -> skillStore.readResource(appContext, name, path) }),
                toolSettings,
                speech,
                TtsHelper(appContext),
                SpeechSynthesisService(providers::resolveProvider),
                SpeechAudioPlayer(appContext),
                toolFiles,
                onRequestStarted = trackRequest,
                speechNotification = org.starfall.generative.integrations.speech.SpeechPlaybackNotification(appContext)
            )
        }
    }

    val viewModelFactory = viewModelFactory {
        initializer { ChatSessionHandle(chatSession) }
        initializer { ConfigurationViewModel(profiles, providers, mcp, speech, preferences) }
        initializer { CustomHttpToolsViewModel(httpTools) }
        initializer { SettingsViewModel(preferences) }
        initializer { RemoteMachinesViewModel(remoteMachineService) }
    }
}

/** Localized tool status labels; English sources live in strings.xml. */
private fun toolChatLabels(context: Context) = ToolChatLabels(
    toolsReady = context.getString(R.string.tool_status_ready),
    gettingMcpServers = context.getString(R.string.tool_status_getting_mcp_servers),
    connectingMcpServers = context.getString(R.string.tool_status_connecting_mcp_servers),
    stopped = context.getString(R.string.tool_status_stopped),
    fileSent = context.getString(R.string.tool_summary_file_sent),
    mediaDisplayed = { count -> context.getString(R.string.tool_summary_media_displayed, count) },
    roundLimit = { rounds -> context.getString(R.string.tool_round_limit_reached, rounds) },
)
