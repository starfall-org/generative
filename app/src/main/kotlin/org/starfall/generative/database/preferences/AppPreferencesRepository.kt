package org.starfall.generative.database.preferences

import org.starfall.generative.shared.model.preferences.normalizeVoiceDelay
import org.starfall.generative.shared.model.preferences.WordWrapMode
import org.starfall.generative.shared.model.preferences.MessageFontFamily
import org.starfall.generative.shared.model.preferences.CodeBlockDisplayMode
import org.starfall.generative.shared.model.preferences.ToolCallStrategy
import org.starfall.generative.shared.model.preferences.InstructionSelectionMode
import org.starfall.generative.shared.model.preferences.UNFILED_INSTRUCTION_SCOPE
import org.starfall.generative.shared.model.preferences.ScreenWakelockMode
import org.starfall.generative.shared.model.preferences.CODE_BLOCK_MAX_LINES_RANGE
import org.starfall.generative.shared.model.preferences.MESSAGE_FONT_SIZE_RANGE
import org.starfall.generative.shared.model.preferences.WORD_WRAP_COLUMN_RANGE
import org.starfall.generative.shared.model.preferences.ChatRelations
import org.starfall.generative.shared.model.preferences.SelectedModel
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.preferences.UserProfile
import org.starfall.generative.shared.model.preferences.McpAttachmentSettings
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.starfall.generative.shared.model.AgentSkill
import org.starfall.generative.shared.model.AgentSkills
import org.starfall.generative.shared.model.DEFAULT_AGENT_SKILL_ID
import org.starfall.generative.shared.model.InstructionLibrary
import org.starfall.generative.shared.model.SidebarOrganization
import org.starfall.generative.shared.model.normalizeAgentSkillName
import org.starfall.generative.integrations.files.AgentSkillsStore
import org.starfall.generative.shared.model.logging.DebugLogCategory
import org.starfall.generative.shared.model.logging.DebugLogLevel
import org.starfall.generative.shared.state.ImmediateState
import org.starfall.generative.shared.model.preferences.CustomPalette

internal val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_preferences",
    produceMigrations = { context -> listOf(
        SharedPreferencesMigration(context, "notification_permission"),
        SharedPreferencesMigration(context, "app_locale")
    ) }
)

class AppPreferencesRepository(private val context: Context) {

    private val agentSkillsStore = AgentSkillsStore(context)
    // Bundled SKILL.md is the single source of truth; never write or remove it in user storage.
    private val bundledCreateSkill = agentSkillsStore.readBundledCreateSkill(context)

    private fun skillsWithBundledDefault(userSkills: List<AgentSkill>): AgentSkills =
        AgentSkills(listOf(bundledCreateSkill) + userSkills.filterNot {
            it.id == DEFAULT_AGENT_SKILL_ID || it.name == DEFAULT_AGENT_SKILL_ID
        })

    private val schemaMigrationMutex = Mutex()
    @Volatile private var legacySchemaMigrated = false

    private val storedPreferences: Flow<AppPreferences> = context.dataStore.data
        .onStart {
            migrateLegacyLocalePreferences()
            migrateLegacyPreferenceSchema()
            migrateLegacyAgentSkills()
        }
        .map { preferences -> decodePreferences(preferences) }

    /** Convert the one-time SharedPreferencesMigration keys into canonical DataStore keys. */
    private suspend fun migrateLegacyLocalePreferences() {
        context.dataStore.edit { migrateLegacyLocaleKeys(it) }
    }

    private fun decodePreferences(
        preferences: Preferences,
        includeCustomization: Boolean = preferences[PreferenceKeys.CUSTOMIZATION_ENABLED] ?: true
    ): AppPreferences = decodeAppPreferences(preferences, includeCustomization, ::agentSkillsFromFiles)

    /** Full-fidelity export retains saved appearance even while rendering is disabled. */
    suspend fun backupSnapshot(): AppPreferences =
        decodePreferences(context.dataStore.data.first(), includeCustomization = true)

    /** Startup cleanup must retain the user's stored logo even if the UI hides it. */
    suspend fun storedFeaturesLogoImage(): String? {
        val stored = context.dataStore.data.first()
        return stored[PreferenceKeys.FEATURES_LOGO_IMAGE]
            ?: stored[PreferenceKeys.USER_PROFILE]?.let { raw ->
                runCatching { Json.decodeFromString<UserProfile>(raw).photo }.getOrNull()
            }
    }

    /** Collapses the previous flat DataStore keys into the current grouped schema once. */
    private suspend fun migrateLegacyPreferenceSchema() = schemaMigrationMutex.withLock {
        if (legacySchemaMigrated) return@withLock
        context.dataStore.edit { migrateLegacyAppPreferences(it) }
        legacySchemaMigrated = true
    }

    private fun agentSkillsFromFiles(): AgentSkills {
        val stored = agentSkillsStore.readBlocking()
            .filterNot { it.id == DEFAULT_AGENT_SKILL_ID }
        return skillsWithBundledDefault(stored)
    }

    /** Moves the former DataStore skill list to standard agent-skills directories once. */
    private suspend fun migrateLegacyAgentSkills() {
        val raw = context.dataStore.data.first()[PreferenceKeys.AGENT_SKILLS] ?: return
        val legacy = decodeAgentSkills(raw)
        val migrated = legacy.skills
            .filterNot { it.id == DEFAULT_AGENT_SKILL_ID ||
                normalizeAgentSkillName(it.name) == DEFAULT_AGENT_SKILL_ID }
            .map { skill ->
                val name = normalizeAgentSkillName(skill.name)
                skill.copy(
                    id = name,
                    name = name,
                    description = skill.description.ifBlank {
                        "Reusable skill for ${skill.name.ifBlank { name }}."
                    }.take(AgentSkillsStore.MAX_DESCRIPTION_LENGTH)
                )
            }
        // File-backed skills take precedence if an earlier version stored the same name
        // in both places. Never discard folders migrated from the old files directory.
        val alreadySaved = agentSkillsStore.readBlocking()
        val savedNames = alreadySaved.mapTo(mutableSetOf()) { it.name }
        agentSkillsStore.replaceAll(alreadySaved + migrated.filter { it.name !in savedNames })
        context.dataStore.edit { it.remove(PreferenceKeys.AGENT_SKILLS) }
    }

    private suspend fun updateChatRelations(transform: (ChatRelations) -> ChatRelations) {
        state.mutate({ it.copy(chatRelations = transform(it.chatRelations)) }) {
            context.dataStore.edit { preferences ->
                val updated = transform(decodeChatRelations(preferences))
                preferences[PreferenceKeys.CHAT_RELATIONS] = Json.encodeToString(updated)
                removeLegacyChatRelationKeys(preferences)
            }
        }
    }

    private val state = ImmediateState(storedPreferences)
    val appPreferencesFlow: Flow<AppPreferences> = state.flow
    internal val currentPreferences: AppPreferences? get() = state.value

    suspend fun updateSidebar(transform: (SidebarOrganization) -> SidebarOrganization) {
        updateChatRelations { relations ->
            val sidebar = transform(relations.sidebar)
            val validFolders = sidebar.folders.mapTo(mutableSetOf()) { it.id }
            relations.copy(
                sidebar = sidebar,
                folderInstructionSelections = relations.folderInstructionSelections.filterKeys {
                    it == UNFILED_INSTRUCTION_SCOPE || it in validFolders
                }
            )
        }
    }

    suspend fun setSelectedModel(providerId: String, modelId: String) {
        val selected = SelectedModel(providerId = providerId, modelId = modelId)
        state.mutate({ it.copy(selectedModel = selected) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.SELECTED_MODEL] = Json.encodeToString(selected)
                preferences.remove(LegacyPreferenceKeys.SELECTED_PROVIDER_ID)
                preferences.remove(LegacyPreferenceKeys.SELECTED_MODEL_ID)
                preferences.remove(LegacyPreferenceKeys.SELECTED_PROFILE_ID)
            }
        }
    }

    suspend fun setSelectedSpeechServiceId(serviceId: String?) {
        state.mutate({ it.copy(selectedSpeechServiceId = serviceId) }) {
            context.dataStore.edit { preferences ->
                if (serviceId.isNullOrBlank()) preferences.remove(PreferenceKeys.SELECTED_SPEECH_SERVICE_ID)
                else preferences[PreferenceKeys.SELECTED_SPEECH_SERVICE_ID] = serviceId
            }
        }
    }

    suspend fun setSelectedVoiceServiceId(id: String?) {
        val selected = id?.takeIf { it.isNotBlank() }
        state.mutate({ it.copy(selectedVoiceServiceId = selected) }) {
            context.dataStore.edit {
                if (selected == null) it.remove(PreferenceKeys.SELECTED_VOICE_SERVICE_ID)
                else it[PreferenceKeys.SELECTED_VOICE_SERVICE_ID] = selected
            }
        }
    }

    suspend fun setShowVoiceAsGrid(isGrid: Boolean) {
        state.mutate({ it.copy(showVoiceAsGrid = isGrid) }) {
            context.dataStore.edit { it[PreferenceKeys.SHOW_VOICE_AS_GRID] = isGrid }
        }
    }

    suspend fun setVoiceModeEnabled(enabled: Boolean) {
        state.mutate({ it.copy(voiceModeEnabled = enabled) }) {
            context.dataStore.edit { it[PreferenceKeys.VOICE_MODE_ENABLED] = enabled }
        }
    }

    suspend fun setVoiceAutoSendDelay(seconds: Float) {
        val delay = normalizeVoiceDelay(seconds)
        state.mutate({ it.copy(voiceAutoSendDelaySeconds = delay) }) {
            context.dataStore.edit { it[PreferenceKeys.VOICE_AUTO_SEND_DELAY] = delay }
        }
    }

    suspend fun setThemeMode(mode: String) {
        state.mutate({ it.copy(themeMode = if (mode == "AMOLED") "DARK" else mode, useAmoled = it.useAmoled || mode == "AMOLED") }) {
            context.dataStore.edit { preferences ->
                if (preferences[PreferenceKeys.THEME_MODE] == "AMOLED" &&
                    preferences[PreferenceKeys.USE_AMOLED] == null
                ) {
                    preferences[PreferenceKeys.USE_AMOLED] = true
                }
                preferences[PreferenceKeys.THEME_MODE] = if (mode == "AMOLED") "DARK" else mode
                if (mode == "AMOLED") preferences[PreferenceKeys.USE_AMOLED] = true
            }
        }
    }

    suspend fun setUseAmoled(useAmoled: Boolean) {
        state.mutate({ it.copy(useAmoled = useAmoled) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.USE_AMOLED] = useAmoled
            }
        }
    }
    suspend fun setItemTransparency(value: Float) {
        val adjusted = value.coerceIn(TRANSPARENCY_RANGE)
        state.mutate({ it.copy(itemTransparency = adjusted) }) {
            context.dataStore.edit { it[PreferenceKeys.ITEM_TRANSPARENCY] = adjusted }
        }
    }

    suspend fun setInputAreaTransparency(value: Float) {
        val adjusted = value.coerceIn(TRANSPARENCY_RANGE)
        state.mutate({ it.copy(inputAreaTransparency = adjusted) }) {
            context.dataStore.edit { it[PreferenceKeys.INPUT_AREA_TRANSPARENCY] = adjusted }
        }
    }

    suspend fun setInputAreaBlur(value: Float) {
        val adjusted = value.coerceIn(INPUT_AREA_BLUR_RANGE)
        state.mutate({ it.copy(inputAreaBlur = adjusted) }) {
            context.dataStore.edit { it[PreferenceKeys.INPUT_AREA_BLUR] = adjusted }
        }
    }

    suspend fun setCustomizationEnabled(enabled: Boolean) {
        state.mutate({ current ->
            if (enabled) current.copy(customizationEnabled = true)
            else AppPreferences().let { defaults ->
                current.copy(
                    customizationEnabled = false,
                    useDynamicColor = defaults.useDynamicColor,
                    colorSchemeName = defaults.colorSchemeName,
                    customPalette = defaults.customPalette,
                    itemTransparency = defaults.itemTransparency,
                    inputAreaTransparency = defaults.inputAreaTransparency,
                    inputAreaBlur = defaults.inputAreaBlur,
                    featuresLogoImage = current.userProfile.photo,
                    userProfile = defaults.userProfile.copy(photo = current.userProfile.photo)
                )
            }
        }) {
            context.dataStore.edit { it[PreferenceKeys.CUSTOMIZATION_ENABLED] = enabled }
        }
    }

    suspend fun setUseDynamicColor(useDynamic: Boolean) {
        state.mutate({ it.copy(useDynamicColor = useDynamic) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.USE_DYNAMIC_COLOR] = useDynamic
            }
        }
    }

    suspend fun updateUserProfile(transform: (UserProfile) -> UserProfile) {
        val current = state.value?.userProfile ?: AppPreferences().userProfile
        val updated = transform(current)
        state.mutate({ it.copy(userProfile = updated, featuresLogoImage = updated.photo) }) {
            context.dataStore.edit { preferences ->
                val persisted = preferences[PreferenceKeys.USER_PROFILE]?.let { raw ->
                    runCatching { Json.decodeFromString<UserProfile>(raw) }.getOrNull()
                } ?: current
                val merged = transform(persisted)
                preferences[PreferenceKeys.USER_PROFILE] = Json.encodeToString(merged)
                if (merged.photo.isNullOrBlank()) preferences.remove(PreferenceKeys.FEATURES_LOGO_IMAGE)
                else preferences[PreferenceKeys.FEATURES_LOGO_IMAGE] = merged.photo
            }
        }
    }

    suspend fun setFeaturesLogoImage(image: String?) = updateUserProfile { it.copy(photo = image) }

    /** Persist the entire palette and activate it atomically; cancelling the editor writes nothing. */
    suspend fun setCustomPalette(palette: CustomPalette) {
        state.mutate({ it.copy(customPalette = palette, colorSchemeName = "CUSTOM", useDynamicColor = false) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.CUSTOM_PALETTE] = Json.encodeToString(palette)
                preferences[PreferenceKeys.COLOR_SCHEME_NAME] = "CUSTOM"
                preferences[PreferenceKeys.USE_DYNAMIC_COLOR] = false
            }
        }
    }

    suspend fun setColorSchemeName(scheme: String) {
        state.mutate({ it.copy(colorSchemeName = scheme) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.COLOR_SCHEME_NAME] = scheme
            }
        }
    }

    suspend fun setContinueLastConversation(enable: Boolean) {
        state.mutate({ it.copy(continueLastConversation = enable) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.CONTINUE_LAST_CONVERSATION] = enable
            }
        }
    }

    suspend fun setLastActiveConversationId(conversationId: String?) {
        // Store an empty string for an explicit clear, distinct from never having recorded a choice.
        updateChatRelations { it.copy(lastActiveConversationId = conversationId.orEmpty()) }
    }

    suspend fun setPersistSelectedModel(enable: Boolean) {
        state.mutate({ it.copy(persistSelectedModel = enable) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.PERSIST_SELECTED_MODEL] = enable
            }
        }
    }

    suspend fun setInstructionSelectionMode(mode: InstructionSelectionMode) {
        state.mutate({ it.copy(instructionSelectionMode = mode) }) {
            context.dataStore.edit { it[PreferenceKeys.INSTRUCTION_SELECTION_MODE] = mode.value }
        }
    }

    suspend fun setFolderInstructionSelection(folderKey: String, selectedIds: Set<String>) {
        updateChatRelations { relations ->
            relations.copy(folderInstructionSelections = relations.folderInstructionSelections + (folderKey to selectedIds))
        }
    }

    suspend fun setInstructionLibrary(library: InstructionLibrary) {
        val instructions = library.instructions.distinctBy { it.id }
        val cleaned = library.copy(
            instructions = instructions,
            selectedIds = library.selectedIds.intersect(instructions.map { it.id }.toSet())
        )
        state.mutate({ it.copy(instructionLibrary = cleaned) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.INSTRUCTION_LIBRARY] = Json.encodeToString(cleaned)
                preferences.remove(LegacyPreferenceKeys.DEFAULT_SYSTEM_PROMPT)
            }
        }
    }

    suspend fun setAgentSkills(skills: List<AgentSkill>) {
        val cleaned = skills
            .filterNot { it.id == DEFAULT_AGENT_SKILL_ID ||
                normalizeAgentSkillName(it.name) == DEFAULT_AGENT_SKILL_ID }
            .mapNotNull { skill ->
                val name = normalizeAgentSkillName(skill.name)
                val content = skill.content.trim()
                if (content.isBlank()) return@mapNotNull null
                skill.copy(
                    id = name,
                    name = name,
                    content = content,
                    description = skill.description.trim().ifBlank {
                        "Reusable skill for $name."
                    }.take(AgentSkillsStore.MAX_DESCRIPTION_LENGTH)
                )
            }
            .distinctBy { it.name }
        val group = skillsWithBundledDefault(cleaned)
        state.mutate({ it.copy(agentSkills = group) }) {
            agentSkillsStore.replaceAll(cleaned)
            context.dataStore.edit { it.remove(PreferenceKeys.AGENT_SKILLS) }
        }
    }

    suspend fun setTtsReadCodeBlocks(enable: Boolean) {
        state.mutate({ it.copy(ttsReadCodeBlocks = enable) }) {
            context.dataStore.edit { it[PreferenceKeys.TTS_READ_CODE_BLOCKS] = enable }
        }
    }

    suspend fun setAutoScroll(enable: Boolean) {
        state.mutate({ it.copy(autoScroll = enable) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.AUTO_SCROLL] = enable
            }
        }
    }

    suspend fun setEnableVibration(enable: Boolean) {
        state.mutate({ it.copy(enableVibration = enable) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.ENABLE_VIBRATION] = enable
            }
        }
    }

    suspend fun setHideStatusBar(hide: Boolean) {
        state.mutate({ it.copy(hideStatusBar = hide) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.HIDE_STATUS_BAR] = hide
            }
        }
    }

    suspend fun setHideNavigationBar(hide: Boolean) {
        state.mutate({ it.copy(hideNavigationBar = hide) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.HIDE_NAVIGATION_BAR] = hide
            }
        }
    }

    suspend fun setDebugMode(debug: Boolean) {
        state.mutate({ it.copy(debugMode = debug) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.DEBUG_MODE] = debug
            }
        }
    }

    suspend fun setDebugLogLevel(level: DebugLogLevel) {
        state.mutate({ it.copy(debugLogLevel = level) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.DEBUG_LOG_LEVEL] = level.name
            }
        }
    }

    suspend fun setDebugLogCategories(categories: Set<DebugLogCategory>) {
        state.mutate({ it.copy(debugLogCategories = categories) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.DEBUG_LOG_CATEGORIES] = categories.map { it.value }.toSet()
            }
        }
    }

    suspend fun setSelectedLanguage(lang: String) {
        state.mutate({ it.copy(selectedLanguage = lang) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.SELECTED_LANGUAGE] = lang
            }
        }
    }

    /** Update locale preferences together; Compose applies the change without recreating Activity. */
    suspend fun setAppLanguage(useSystem: Boolean, tag: String) {
        state.mutate({ it.copy(useSystemLanguage = useSystem, selectedLanguage = tag) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.USE_SYSTEM_LANGUAGE] = useSystem
                preferences[PreferenceKeys.SELECTED_LANGUAGE] = tag
            }
        }
    }

    suspend fun setShowProfilesAsGrid(isGrid: Boolean) {
        state.mutate({ it.copy(showProfilesAsGrid = isGrid) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.SHOW_PROFILES_AS_GRID] = isGrid
            }
        }
    }

    suspend fun setShowProvidersAsGrid(isGrid: Boolean) {
        state.mutate({ it.copy(showProvidersAsGrid = isGrid) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.SHOW_PROVIDERS_AS_GRID] = isGrid
            }
        }
    }

    suspend fun setShowMcpAsGrid(isGrid: Boolean) {
        state.mutate({ it.copy(showMcpAsGrid = isGrid) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.SHOW_MCP_AS_GRID] = isGrid
            }
        }
    }

    suspend fun setShowSpeechAsGrid(isGrid: Boolean) {
        state.mutate({ it.copy(showSpeechAsGrid = isGrid) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.SHOW_SPEECH_AS_GRID] = isGrid
            }
        }
    }

    suspend fun setProvidersCollapsedSections(ids: Set<String>) {
        state.mutate({ it.copy(providersCollapsedSections = ids) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.PROVIDERS_COLLAPSED_SECTIONS] = ids
            }
        }
    }

    suspend fun setModelPickerCollapsedGroups(ids: Set<String>) {
        state.mutate({ it.copy(modelPickerCollapsedGroups = ids) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.MODEL_PICKER_COLLAPSED_GROUPS] = ids
            }
        }
    }

    suspend fun setModelPickerCollapsedProviders(ids: Set<String>) {
        state.mutate({ it.copy(modelPickerCollapsedProviders = ids) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.MODEL_PICKER_COLLAPSED_PROVIDERS] = ids
            }
        }
    }

    suspend fun setMcpPresetsInitialized(initialized: Boolean) {
        updateChatRelations { it.copy(mcpPresetsInitialized = initialized) }
    }

    suspend fun setContentApiPresetInitialized(initialized: Boolean) {
        updateChatRelations { it.copy(contentApiPresetInitialized = initialized) }
    }

    suspend fun setLatexMode(mode: String) {
        state.mutate({ it.copy(latexMode = mode) }) {
            context.dataStore.edit { preferences ->
                preferences[PreferenceKeys.LATEX_MODE] = mode
            }
        }
    }
    suspend fun setWordWrapMode(mode: WordWrapMode) {
        state.mutate({ it.copy(wordWrapMode = mode) }) {
            context.dataStore.edit { it[PreferenceKeys.WORD_WRAP_MODE] = mode.value }
        }
    }

    suspend fun setWordWrapColumn(column: Int) {
        require(column in WORD_WRAP_COLUMN_RANGE)
        state.mutate({ it.copy(wordWrapColumn = column) }) {
            context.dataStore.edit { it[PreferenceKeys.WORD_WRAP_COLUMN] = column }
        }
    }

    suspend fun setCodePreviewEnabled(enabled: Boolean) {
        state.mutate({ it.copy(codePreviewEnabled = enabled) }) {
            context.dataStore.edit { it[PreferenceKeys.CODE_PREVIEW_ENABLED] = enabled }
        }
    }

    suspend fun setCodeBlockDisplayMode(mode: CodeBlockDisplayMode) {
        state.mutate({ it.copy(codeBlockDisplayMode = mode) }) {
            context.dataStore.edit { it[PreferenceKeys.CODE_BLOCK_DISPLAY_MODE] = mode.value }
        }
    }

    suspend fun setCodeBlockMaxLines(lines: Int) {
        require(lines in CODE_BLOCK_MAX_LINES_RANGE)
        state.mutate({ it.copy(codeBlockMaxLines = lines) }) {
            context.dataStore.edit { it[PreferenceKeys.CODE_BLOCK_MAX_LINES] = lines }
        }
    }

    suspend fun setCodeBlockIncludeUndefined(enabled: Boolean) {
        state.mutate({ it.copy(codeBlockIncludeUndefined = enabled) }) {
            context.dataStore.edit { it[PreferenceKeys.CODE_BLOCK_INCLUDE_UNDEFINED] = enabled }
        }
    }

    suspend fun setMessageFontSize(size: Int) {
        require(size in MESSAGE_FONT_SIZE_RANGE)
        state.mutate({ it.copy(messageFontSize = size) }) {
            context.dataStore.edit { it[PreferenceKeys.MESSAGE_FONT_SIZE] = size }
        }
    }

    suspend fun setMessageFontSizeCustom(enabled: Boolean) {
        state.mutate({ it.copy(messageFontSizeCustom = enabled) }) {
            context.dataStore.edit { it[PreferenceKeys.MESSAGE_FONT_SIZE_CUSTOM] = enabled }
        }
    }

    suspend fun setToolRoundLimitEnabled(enabled: Boolean) {
        state.mutate({ it.copy(toolRoundLimitEnabled = enabled) }) {
            context.dataStore.edit { it[PreferenceKeys.TOOL_ROUND_LIMIT_ENABLED] = enabled }
        }
    }

    suspend fun setToolRoundLimit(limit: Int) {
        require(limit in TOOL_ROUND_LIMIT_RANGE)
        state.mutate({ it.copy(toolRoundLimit = limit) }) {
            context.dataStore.edit { it[PreferenceKeys.TOOL_ROUND_LIMIT] = limit }
        }
    }

    suspend fun setToolCallStrategy(strategy: ToolCallStrategy) {
        state.mutate({ it.copy(toolCallStrategy = strategy) }) {
            context.dataStore.edit { it[PreferenceKeys.TOOL_CALL_STRATEGY] = strategy.value }
        }
    }

    suspend fun setToolCallConcurrentLimit(limit: Int) {
        require(limit in TOOL_CALL_CONCURRENT_LIMIT_RANGE)
        state.mutate({ it.copy(toolCallConcurrentLimit = limit) }) {
            context.dataStore.edit { it[PreferenceKeys.TOOL_CALL_CONCURRENT_LIMIT] = limit }
        }
    }

    suspend fun setMcpAttachments(settings: McpAttachmentSettings) {
        val normalized = settings.normalized()
        state.mutate({ it.copy(mcpAttachments = normalized) }) {
            context.dataStore.edit { it[PreferenceKeys.MCP_ATTACHMENTS] = McpAttachmentSettings.encode(normalized) }
        }
    }

    suspend fun setAutoSummaryEnabled(enabled: Boolean) {
        state.mutate({ it.copy(autoSummaryEnabled = enabled) }) {
            context.dataStore.edit { it[PreferenceKeys.AUTO_SUMMARY_ENABLED] = enabled }
        }
    }

    suspend fun setSummarySuggestionEnabled(enabled: Boolean) {
        state.mutate({ it.copy(summarySuggestionEnabled = enabled) }) {
            context.dataStore.edit { it[PreferenceKeys.SUMMARY_SUGGESTION_ENABLED] = enabled }
        }
    }

    suspend fun setAutoSummaryPercent(percent: Int) {
        require(percent in AUTO_SUMMARY_PERCENT_RANGE)
        state.mutate({ it.copy(autoSummaryPercent = percent) }) {
            context.dataStore.edit { it[PreferenceKeys.AUTO_SUMMARY_PERCENT] = percent }
        }
    }

    suspend fun setScreenWakelockMode(mode: ScreenWakelockMode) {
        state.mutate({ it.copy(screenWakelockMode = mode) }) {
            context.dataStore.edit { it[PreferenceKeys.SCREEN_WAKELOCK_MODE] = mode.value }
        }
    }

    suspend fun setMessageFontFamily(family: MessageFontFamily) {
        state.mutate({ it.copy(messageFontFamily = family) }) {
            context.dataStore.edit { it[PreferenceKeys.MESSAGE_FONT_FAMILY] = family.value }
        }
    }

    /** Replaces the complete preference snapshot during a full application restore. */
    suspend fun replace(snapshot: AppPreferences, skillFiles: Map<String, File> = emptyMap()) {
        val restoredSkills = snapshot.agentSkills.skills
            .filterNot { it.id == DEFAULT_AGENT_SKILL_ID ||
                normalizeAgentSkillName(it.name) == DEFAULT_AGENT_SKILL_ID }
            .map { skill ->
                val name = normalizeAgentSkillName(skill.name)
                skill.copy(
                    id = name,
                    name = name,
                    content = skill.content.trim(),
                    description = skill.description.trim().ifBlank { "Reusable skill for $name." }
                        .take(AgentSkillsStore.MAX_DESCRIPTION_LENGTH)
                )
            }
            .filter { it.content.isNotBlank() }
            .distinctBy { it.name }
        val preferences = snapshot.normalizedStorageValues().copy(agentSkills = skillsWithBundledDefault(restoredSkills))
        state.mutate({ preferences }) {
            agentSkillsStore.replaceAll(restoredSkills, skillFiles)
            context.dataStore.edit { stored ->
                val notificationRequest = stored[backgroundNotificationRequestedKey]
                stored.clear()
                notificationRequest?.let { stored[backgroundNotificationRequestedKey] = it }
                stored[PreferenceKeys.CHAT_RELATIONS] = Json.encodeToString(preferences.chatRelations)
                stored[PreferenceKeys.SELECTED_MODEL] = Json.encodeToString(preferences.selectedModel)
                preferences.selectedSpeechServiceId?.let { stored[PreferenceKeys.SELECTED_SPEECH_SERVICE_ID] = it }
                stored[PreferenceKeys.CUSTOMIZATION_ENABLED] = preferences.customizationEnabled
                stored[PreferenceKeys.THEME_MODE] = preferences.themeMode
                stored[PreferenceKeys.USE_AMOLED] = preferences.useAmoled
                stored[PreferenceKeys.USE_DYNAMIC_COLOR] = preferences.useDynamicColor
                stored[PreferenceKeys.COLOR_SCHEME_NAME] = preferences.colorSchemeName
                stored[PreferenceKeys.CUSTOM_PALETTE] = Json.encodeToString(preferences.customPalette)
                stored[PreferenceKeys.INPUT_AREA_TRANSPARENCY] = preferences.inputAreaTransparency
                stored[PreferenceKeys.INPUT_AREA_BLUR] = preferences.inputAreaBlur
                stored[PreferenceKeys.ITEM_TRANSPARENCY] = preferences.itemTransparency
                stored[PreferenceKeys.INSTRUCTION_LIBRARY] = Json.encodeToString(preferences.instructionLibrary)
                stored[PreferenceKeys.INSTRUCTION_SELECTION_MODE] = preferences.instructionSelectionMode.value
                stored[PreferenceKeys.CONTINUE_LAST_CONVERSATION] = preferences.continueLastConversation
                stored[PreferenceKeys.PERSIST_SELECTED_MODEL] = preferences.persistSelectedModel
                stored[PreferenceKeys.AUTO_SCROLL] = preferences.autoScroll
                stored[PreferenceKeys.TTS_READ_CODE_BLOCKS] = preferences.ttsReadCodeBlocks
                stored[PreferenceKeys.ENABLE_VIBRATION] = preferences.enableVibration
                stored[PreferenceKeys.HIDE_STATUS_BAR] = preferences.hideStatusBar
                stored[PreferenceKeys.HIDE_NAVIGATION_BAR] = preferences.hideNavigationBar
                stored[PreferenceKeys.DEBUG_MODE] = preferences.debugMode
                stored[PreferenceKeys.DEBUG_LOG_CATEGORIES] = preferences.debugLogCategories.map { it.value }.toSet()
                stored[PreferenceKeys.DEBUG_LOG_LEVEL] = preferences.debugLogLevel.name
                stored[PreferenceKeys.SELECTED_LANGUAGE] = preferences.selectedLanguage
                stored[PreferenceKeys.USE_SYSTEM_LANGUAGE] = preferences.useSystemLanguage
                preferences.featuresLogoImage?.let { stored[PreferenceKeys.FEATURES_LOGO_IMAGE] = it }
                stored[PreferenceKeys.USER_PROFILE] = Json.encodeToString(preferences.userProfile)
                stored[PreferenceKeys.SHOW_PROFILES_AS_GRID] = preferences.showProfilesAsGrid
                stored[PreferenceKeys.SHOW_PROVIDERS_AS_GRID] = preferences.showProvidersAsGrid
                stored[PreferenceKeys.SHOW_MCP_AS_GRID] = preferences.showMcpAsGrid
                preferences.selectedVoiceServiceId?.let {
                    stored[PreferenceKeys.SELECTED_VOICE_SERVICE_ID] = it
                }
                stored[PreferenceKeys.SHOW_VOICE_AS_GRID] = preferences.showVoiceAsGrid
                stored[PreferenceKeys.VOICE_MODE_ENABLED] = preferences.voiceModeEnabled
                stored[PreferenceKeys.VOICE_AUTO_SEND_DELAY] = preferences.voiceAutoSendDelaySeconds
                stored[PreferenceKeys.SHOW_SPEECH_AS_GRID] = preferences.showSpeechAsGrid
                stored[PreferenceKeys.PROVIDERS_COLLAPSED_SECTIONS] = preferences.providersCollapsedSections
                stored[PreferenceKeys.MODEL_PICKER_COLLAPSED_GROUPS] = preferences.modelPickerCollapsedGroups
                stored[PreferenceKeys.MODEL_PICKER_COLLAPSED_PROVIDERS] = preferences.modelPickerCollapsedProviders
                stored[PreferenceKeys.LATEX_MODE] = preferences.latexMode
                stored[PreferenceKeys.WORD_WRAP_MODE] = preferences.wordWrapMode.value
                stored[PreferenceKeys.WORD_WRAP_COLUMN] = preferences.wordWrapColumn
                stored[PreferenceKeys.CODE_PREVIEW_ENABLED] = preferences.codePreviewEnabled
                stored[PreferenceKeys.CODE_BLOCK_DISPLAY_MODE] = preferences.codeBlockDisplayMode.value
                stored[PreferenceKeys.CODE_BLOCK_MAX_LINES] = preferences.codeBlockMaxLines
                stored[PreferenceKeys.CODE_BLOCK_INCLUDE_UNDEFINED] = preferences.codeBlockIncludeUndefined
                stored[PreferenceKeys.MESSAGE_FONT_SIZE] = preferences.messageFontSize
                stored[PreferenceKeys.MESSAGE_FONT_SIZE_CUSTOM] = preferences.messageFontSizeCustom
                stored[PreferenceKeys.MESSAGE_FONT_FAMILY] = preferences.messageFontFamily.value
                stored[PreferenceKeys.TOOL_ROUND_LIMIT_ENABLED] = preferences.toolRoundLimitEnabled
                stored[PreferenceKeys.TOOL_ROUND_LIMIT] = preferences.toolRoundLimit
                stored[PreferenceKeys.TOOL_CALL_STRATEGY] = preferences.toolCallStrategy.value
                stored[PreferenceKeys.TOOL_CALL_CONCURRENT_LIMIT] = preferences.toolCallConcurrentLimit
                stored[PreferenceKeys.MCP_ATTACHMENTS] = McpAttachmentSettings.encode(preferences.mcpAttachments)
                stored[PreferenceKeys.SCREEN_WAKELOCK_MODE] = preferences.screenWakelockMode.value
                stored[PreferenceKeys.AUTO_SUMMARY_ENABLED] = preferences.autoSummaryEnabled
                stored[PreferenceKeys.SUMMARY_SUGGESTION_ENABLED] = preferences.summarySuggestionEnabled
                stored[PreferenceKeys.AUTO_SUMMARY_PERCENT] = preferences.autoSummaryPercent
            }
        }
    }

}
