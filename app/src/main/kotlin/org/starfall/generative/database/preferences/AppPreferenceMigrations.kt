package org.starfall.generative.database.preferences

import org.starfall.generative.shared.model.preferences.ChatRelations
import org.starfall.generative.shared.model.preferences.SelectedModel
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.starfall.generative.shared.model.AgentSkill
import org.starfall.generative.shared.model.AgentSkills
import org.starfall.generative.shared.model.InstructionLibrary

/** Legacy locale keys are copied only when canonical DataStore values are absent. */
internal fun migrateLegacyLocaleKeys(stored: MutablePreferences) {
    val legacySystem = booleanPreferencesKey("use_system")
    val legacyTag = stringPreferencesKey("tag")
    if (!stored.contains(legacySystem) && !stored.contains(legacyTag)) return
    val currentSystem = booleanPreferencesKey("use_system_language")
    val currentTag = stringPreferencesKey("selected_language")
    if (!stored.contains(currentSystem)) {
        stored[legacySystem]?.let { stored[currentSystem] = it }
    }
    if (!stored.contains(currentTag)) {
        stored[legacyTag]?.let { stored[currentTag] = it }
    }
    stored.remove(legacySystem)
    stored.remove(legacyTag)
}


/** Convert legacy flat preference values inside the caller-owned DataStore transaction. */
internal fun migrateLegacyAppPreferences(preferences: MutablePreferences) {
    val hasLegacySkillList = preferences[PreferenceKeys.AGENT_SKILLS]?.let { raw ->
        runCatching { Json.decodeFromString<AgentSkills>(raw) }.isFailure &&
            runCatching { Json.decodeFromString<List<AgentSkill>>(raw) }.isSuccess
    } ?: false
    val hasLegacyData = preferences.contains(LegacyPreferenceKeys.SIDEBAR) ||
        preferences.contains(LegacyPreferenceKeys.SELECTED_PROFILE_ID) ||
        preferences.contains(LegacyPreferenceKeys.SELECTED_PROVIDER_ID) ||
        preferences.contains(LegacyPreferenceKeys.SELECTED_MODEL_ID) ||
        preferences.contains(LegacyPreferenceKeys.DEFAULT_SYSTEM_PROMPT) ||
        preferences.contains(LegacyPreferenceKeys.LAST_ACTIVE_CONVERSATION_ID) ||
        preferences.contains(LegacyPreferenceKeys.MCP_PRESETS_INITIALIZED) ||
        preferences.contains(LegacyPreferenceKeys.CONTENT_API_PRESET_INITIALIZED) ||
        hasLegacySkillList
    if (!hasLegacyData) return

    val relations = preferences[PreferenceKeys.CHAT_RELATIONS]?.let { raw ->
        runCatching { Json.decodeFromString<ChatRelations>(raw) }.getOrNull()
    } ?: ChatRelations(
        sidebar = decodeSidebar(preferences[LegacyPreferenceKeys.SIDEBAR]),
        lastActiveConversationId = preferences[LegacyPreferenceKeys.LAST_ACTIVE_CONVERSATION_ID],
        mcpPresetsInitialized = preferences[LegacyPreferenceKeys.MCP_PRESETS_INITIALIZED] ?: false,
        contentApiPresetInitialized = preferences[LegacyPreferenceKeys.CONTENT_API_PRESET_INITIALIZED] ?: false
    )
    preferences[PreferenceKeys.CHAT_RELATIONS] = Json.encodeToString(relations)

    val selectedModel = preferences[PreferenceKeys.SELECTED_MODEL]?.let { raw ->
        runCatching { Json.decodeFromString<SelectedModel>(raw) }.getOrNull()
    } ?: SelectedModel(
        providerId = preferences[LegacyPreferenceKeys.SELECTED_PROVIDER_ID] ?: "",
        modelId = preferences[LegacyPreferenceKeys.SELECTED_MODEL_ID] ?: ""
    )
    preferences[PreferenceKeys.SELECTED_MODEL] = Json.encodeToString(selectedModel)

    val library = preferences[PreferenceKeys.INSTRUCTION_LIBRARY]?.let { raw ->
        runCatching { Json.decodeFromString<InstructionLibrary>(raw) }.getOrNull()
    } ?: InstructionLibrary.fromLegacy(preferences[LegacyPreferenceKeys.DEFAULT_SYSTEM_PROMPT] ?: "")
    preferences[PreferenceKeys.INSTRUCTION_LIBRARY] = Json.encodeToString(library)

    val rawSkills = preferences[PreferenceKeys.AGENT_SKILLS]
    val skills = rawSkills?.let { raw ->
        runCatching { Json.decodeFromString<AgentSkills>(raw) }.getOrNull()
            ?: runCatching { AgentSkills(Json.decodeFromString<List<AgentSkill>>(raw)) }.getOrNull()
    } ?: AgentSkills()
    preferences[PreferenceKeys.AGENT_SKILLS] = Json.encodeToString(skills)

    removeLegacyChatRelationKeys(preferences)
    preferences.remove(LegacyPreferenceKeys.SELECTED_PROVIDER_ID)
    preferences.remove(LegacyPreferenceKeys.SELECTED_MODEL_ID)
    preferences.remove(LegacyPreferenceKeys.DEFAULT_SYSTEM_PROMPT)
}

internal fun removeLegacyChatRelationKeys(preferences: androidx.datastore.preferences.core.MutablePreferences) {
    preferences.remove(LegacyPreferenceKeys.SIDEBAR)
    preferences.remove(LegacyPreferenceKeys.LAST_ACTIVE_CONVERSATION_ID)
    preferences.remove(LegacyPreferenceKeys.MCP_PRESETS_INITIALIZED)
    preferences.remove(LegacyPreferenceKeys.CONTENT_API_PRESET_INITIALIZED)
    preferences.remove(LegacyPreferenceKeys.SELECTED_PROFILE_ID)
}
