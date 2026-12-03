package org.starfall.generative.database.preferences

import org.starfall.generative.shared.model.preferences.DEFAULT_VOICE_AUTO_SEND_DELAY_SECONDS
import org.starfall.generative.shared.model.preferences.WordWrapMode
import org.starfall.generative.shared.model.preferences.MessageFontFamily
import org.starfall.generative.shared.model.preferences.CodeBlockDisplayMode
import org.starfall.generative.shared.model.preferences.ToolCallStrategy
import org.starfall.generative.shared.model.preferences.InstructionSelectionMode
import org.starfall.generative.shared.model.preferences.ScreenWakelockMode
import org.starfall.generative.shared.model.preferences.DEFAULT_WORD_WRAP_COLUMN
import org.starfall.generative.shared.model.preferences.DEFAULT_MESSAGE_FONT_SIZE
import org.starfall.generative.shared.model.preferences.DEFAULT_CODE_BLOCK_MAX_LINES
import org.starfall.generative.shared.model.preferences.DEFAULT_AUTO_SUMMARY_PERCENT
import org.starfall.generative.shared.model.preferences.DEFAULT_TOOL_ROUND_LIMIT
import org.starfall.generative.shared.model.preferences.DEFAULT_TOOL_CALL_CONCURRENT_LIMIT
import org.starfall.generative.shared.model.preferences.ChatRelations
import org.starfall.generative.shared.model.preferences.SelectedModel
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.preferences.UserProfile
import org.starfall.generative.shared.model.preferences.McpAttachmentSettings
import androidx.datastore.preferences.core.*
import kotlinx.serialization.json.Json
import org.starfall.generative.shared.model.AgentSkill
import org.starfall.generative.shared.model.AgentSkills
import org.starfall.generative.shared.model.InstructionLibrary
import org.starfall.generative.shared.model.SidebarOrganization
import org.starfall.generative.shared.model.logging.DebugLogCategory
import org.starfall.generative.shared.model.logging.DebugLogLevel
import org.starfall.generative.shared.model.preferences.CustomPalette

/** Disabled customization ignores appearance images but keeps the profile photo available. */
internal fun decodeAppPreferences(
    preferences: Preferences,
    includeCustomization: Boolean,
    agentSkillsFromFiles: () -> AgentSkills
): AppPreferences {
    val defaults = AppPreferences()
    // Theme mode and AMOLED are general appearance settings, not Customization overrides.
    val storedThemeMode = preferences[PreferenceKeys.THEME_MODE] ?: "SYSTEM"
    val legacyAmoled = storedThemeMode == "AMOLED"
    return AppPreferences(
        chatRelations = decodeChatRelations(preferences),
        selectedModel = decodeSelectedModel(preferences),
        selectedSpeechServiceId = preferences[PreferenceKeys.SELECTED_SPEECH_SERVICE_ID],
        customizationEnabled = preferences[PreferenceKeys.CUSTOMIZATION_ENABLED] ?: true,
        themeMode = if (legacyAmoled) "DARK" else storedThemeMode,
        useAmoled = preferences[PreferenceKeys.USE_AMOLED] ?: legacyAmoled,
        useDynamicColor = if (includeCustomization) preferences[PreferenceKeys.USE_DYNAMIC_COLOR] ?: true else defaults.useDynamicColor,
        colorSchemeName = when (if (includeCustomization) preferences[PreferenceKeys.COLOR_SCHEME_NAME] else null) {
            "ORANGE", "SUNSET" -> "ORANGE"
            "VIOLET" -> "VIOLET"
            "CUSTOM" -> "CUSTOM"
            else -> "SLATE" // Old blue/green/red/monochrome choices are retired.
        },
        customPalette = (if (includeCustomization) preferences[PreferenceKeys.CUSTOM_PALETTE] else null)?.let { raw ->
            runCatching { Json.decodeFromString<CustomPalette>(raw) }.getOrNull()
        } ?: CustomPalette(),
        inputAreaTransparency = (if (includeCustomization) preferences[PreferenceKeys.INPUT_AREA_TRANSPARENCY] else null)
            ?: defaults.inputAreaTransparency,
        inputAreaBlur = (if (includeCustomization) preferences[PreferenceKeys.INPUT_AREA_BLUR] else null)
            ?: defaults.inputAreaBlur,
        itemTransparency = (if (includeCustomization) preferences[PreferenceKeys.ITEM_TRANSPARENCY] else null)
            ?: defaults.itemTransparency,
        instructionLibrary = decodeInstructionLibrary(preferences),
        instructionSelectionMode = InstructionSelectionMode.fromValue(preferences[PreferenceKeys.INSTRUCTION_SELECTION_MODE]),
        agentSkills = agentSkillsFromFiles(),
        continueLastConversation = preferences[PreferenceKeys.CONTINUE_LAST_CONVERSATION] ?: false,
        persistSelectedModel = preferences[PreferenceKeys.PERSIST_SELECTED_MODEL] ?: true,
        autoScroll = preferences[PreferenceKeys.AUTO_SCROLL] ?: false,
        ttsReadCodeBlocks = preferences[PreferenceKeys.TTS_READ_CODE_BLOCKS] ?: false,
        enableVibration = preferences[PreferenceKeys.ENABLE_VIBRATION] ?: false,
        hideStatusBar = preferences[PreferenceKeys.HIDE_STATUS_BAR] ?: false,
        hideNavigationBar = preferences[PreferenceKeys.HIDE_NAVIGATION_BAR] ?: false,
        debugMode = preferences[PreferenceKeys.DEBUG_MODE] ?: false,
        debugLogCategories = DebugLogCategory.fromStored(preferences[PreferenceKeys.DEBUG_LOG_CATEGORIES]),
        debugLogLevel = DebugLogLevel.fromStored(preferences[PreferenceKeys.DEBUG_LOG_LEVEL]),
        selectedLanguage = preferences[PreferenceKeys.SELECTED_LANGUAGE] ?: "en",
        useSystemLanguage = preferences[PreferenceKeys.USE_SYSTEM_LANGUAGE] ?: true,
        featuresLogoImage = preferences[PreferenceKeys.FEATURES_LOGO_IMAGE]?.takeIf { it.isNotBlank() },
        userProfile = if (includeCustomization) preferences[PreferenceKeys.USER_PROFILE]?.let { raw ->
            runCatching { Json.decodeFromString<UserProfile>(raw) }.getOrNull()
        } ?: UserProfile(photo = preferences[PreferenceKeys.FEATURES_LOGO_IMAGE]) else defaults.userProfile.copy(
            photo = preferences[PreferenceKeys.FEATURES_LOGO_IMAGE]?.takeIf { it.isNotBlank() }
        ),
        showProfilesAsGrid = preferences[PreferenceKeys.SHOW_PROFILES_AS_GRID] ?: true,
        showProvidersAsGrid = preferences[PreferenceKeys.SHOW_PROVIDERS_AS_GRID] ?: false,
        showMcpAsGrid = preferences[PreferenceKeys.SHOW_MCP_AS_GRID] ?: false,
        selectedVoiceServiceId = preferences[PreferenceKeys.SELECTED_VOICE_SERVICE_ID],
        showVoiceAsGrid = preferences[PreferenceKeys.SHOW_VOICE_AS_GRID] ?: false,
        voiceModeEnabled = preferences[PreferenceKeys.VOICE_MODE_ENABLED] ?: true,
        voiceAutoSendDelaySeconds = preferences[PreferenceKeys.VOICE_AUTO_SEND_DELAY]
            ?: DEFAULT_VOICE_AUTO_SEND_DELAY_SECONDS,
        showSpeechAsGrid = preferences[PreferenceKeys.SHOW_SPEECH_AS_GRID] ?: false,
        providersCollapsedSections = preferences[PreferenceKeys.PROVIDERS_COLLAPSED_SECTIONS].orEmpty(),
        modelPickerCollapsedGroups = preferences[PreferenceKeys.MODEL_PICKER_COLLAPSED_GROUPS].orEmpty(),
        modelPickerCollapsedProviders = preferences[PreferenceKeys.MODEL_PICKER_COLLAPSED_PROVIDERS].orEmpty(),
        latexMode = preferences[PreferenceKeys.LATEX_MODE]?.takeIf { it == "OFF" } ?: "AUTO", // legacy "ON" now means AUTO
        wordWrapMode = WordWrapMode.fromValue(preferences[PreferenceKeys.WORD_WRAP_MODE]),
        wordWrapColumn = preferences[PreferenceKeys.WORD_WRAP_COLUMN] ?: DEFAULT_WORD_WRAP_COLUMN,
        codePreviewEnabled = preferences[PreferenceKeys.CODE_PREVIEW_ENABLED] ?: true,
        codeBlockDisplayMode = CodeBlockDisplayMode.fromValue(preferences[PreferenceKeys.CODE_BLOCK_DISPLAY_MODE]),
        codeBlockMaxLines = preferences[PreferenceKeys.CODE_BLOCK_MAX_LINES] ?: DEFAULT_CODE_BLOCK_MAX_LINES,
        codeBlockIncludeUndefined = preferences[PreferenceKeys.CODE_BLOCK_INCLUDE_UNDEFINED] ?: false,
        messageFontSize = preferences[PreferenceKeys.MESSAGE_FONT_SIZE] ?: DEFAULT_MESSAGE_FONT_SIZE,
        // Users who already picked a non-default size keep it.
        messageFontSizeCustom = preferences[PreferenceKeys.MESSAGE_FONT_SIZE_CUSTOM]
            ?: (preferences[PreferenceKeys.MESSAGE_FONT_SIZE]?.let { it != DEFAULT_MESSAGE_FONT_SIZE } ?: false),
        messageFontFamily = MessageFontFamily.fromValue(preferences[PreferenceKeys.MESSAGE_FONT_FAMILY]),
        toolRoundLimitEnabled = preferences[PreferenceKeys.TOOL_ROUND_LIMIT_ENABLED] ?: false,
        toolRoundLimit = preferences[PreferenceKeys.TOOL_ROUND_LIMIT] ?: DEFAULT_TOOL_ROUND_LIMIT,
        toolCallStrategy = ToolCallStrategy.fromValue(preferences[PreferenceKeys.TOOL_CALL_STRATEGY]),
        toolCallConcurrentLimit = preferences[PreferenceKeys.TOOL_CALL_CONCURRENT_LIMIT] ?: DEFAULT_TOOL_CALL_CONCURRENT_LIMIT,
        mcpAttachments = McpAttachmentSettings.decode(preferences[PreferenceKeys.MCP_ATTACHMENTS]),
        screenWakelockMode = ScreenWakelockMode.fromValue(preferences[PreferenceKeys.SCREEN_WAKELOCK_MODE]),
        autoSummaryEnabled = preferences[PreferenceKeys.AUTO_SUMMARY_ENABLED] ?: true,
        summarySuggestionEnabled = preferences[PreferenceKeys.SUMMARY_SUGGESTION_ENABLED] ?: true,
        autoSummaryPercent = preferences[PreferenceKeys.AUTO_SUMMARY_PERCENT] ?: DEFAULT_AUTO_SUMMARY_PERCENT
    ).normalizedStorageValues()
}

internal fun decodeChatRelations(preferences: Preferences): ChatRelations {
    preferences[PreferenceKeys.CHAT_RELATIONS]?.let { raw ->
        runCatching { Json.decodeFromString<ChatRelations>(raw) }.getOrNull()?.let { return it }
    }
    return ChatRelations(
        sidebar = decodeSidebar(preferences[LegacyPreferenceKeys.SIDEBAR]),
        lastActiveConversationId = preferences[LegacyPreferenceKeys.LAST_ACTIVE_CONVERSATION_ID],
        mcpPresetsInitialized = preferences[LegacyPreferenceKeys.MCP_PRESETS_INITIALIZED] ?: false,
        contentApiPresetInitialized = preferences[LegacyPreferenceKeys.CONTENT_API_PRESET_INITIALIZED] ?: false
    )
}

internal fun decodeSelectedModel(preferences: Preferences): SelectedModel =
    preferences[PreferenceKeys.SELECTED_MODEL]?.let { raw ->
        runCatching { Json.decodeFromString<SelectedModel>(raw) }.getOrNull()
    } ?: SelectedModel(
        providerId = preferences[LegacyPreferenceKeys.SELECTED_PROVIDER_ID] ?: "",
        modelId = preferences[LegacyPreferenceKeys.SELECTED_MODEL_ID] ?: ""
    )

internal fun decodeInstructionLibrary(preferences: Preferences): InstructionLibrary =
    preferences[PreferenceKeys.INSTRUCTION_LIBRARY]?.let { raw ->
        runCatching { Json.decodeFromString<InstructionLibrary>(raw) }.getOrNull()
    } ?: InstructionLibrary.fromLegacy(preferences[LegacyPreferenceKeys.DEFAULT_SYSTEM_PROMPT] ?: "")

internal fun decodeAgentSkills(raw: String?): AgentSkills = raw?.let { value ->
    runCatching { Json.decodeFromString<AgentSkills>(value) }.getOrNull()
        ?: runCatching { AgentSkills(Json.decodeFromString<List<AgentSkill>>(value)) }.getOrNull()
} ?: AgentSkills()

internal fun decodeSidebar(raw: String?): SidebarOrganization = raw?.let {
    runCatching { Json.decodeFromString<SidebarOrganization>(it) }.getOrNull()
} ?: SidebarOrganization()
