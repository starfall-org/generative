package org.starfall.generative.features.home.chat.logic.tool

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import org.starfall.generative.shared.subfeatures.media.logic.toolAttachmentReferences
import org.starfall.generative.integrations.modelapis.AiService
import org.starfall.generative.shared.model.ChatRole
import org.starfall.generative.shared.model.AgentSkill
import org.starfall.generative.shared.model.StoredMessage
import org.starfall.generative.shared.model.ToolDefinition
import org.starfall.generative.shared.model.ToolSettings
import org.starfall.generative.shared.model.generation.GenerationEvent
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.helpers.networking.ToolHttp
import org.starfall.generative.shared.helpers.networking.obj
import org.starfall.generative.shared.helpers.networking.str
import org.starfall.generative.shared.helpers.networking.text
import org.starfall.generative.shared.helpers.networking.toolArguments
import org.starfall.generative.features.home.chat.logic.SEND_FILE_TOOL_NAME
import org.starfall.generative.features.home.shared.logic.ToolMessageHistory

/** Rebuilds native tool history and restores attachments before the first request of a generation. */
internal suspend fun restoreToolTurnHistory(
    aiService: AiService,
    http: ToolHttp,
    selectedProvider: ModelProvider,
    model: String,
    messages: List<StoredMessage>,
    tools: List<ToolDefinition>,
    mcpAttachments: McpAttachments,
    settings: () -> ToolSettings,
    skills: List<AgentSkill>,
    createSkillRequested: Boolean,
    sendThinkingContent: Boolean,
    importedAttachments: MutableMap<String, String>,
    history: ToolMessageHistory,
    send: suspend (GenerationEvent) -> Unit
) {
    val attachmentReferences = messages.filter { it.role == ChatRole.USER }.flatMap { it.files }
    if (attachmentReferences.isNotEmpty()) send(GenerationEvent.PreparingAttachments(true))
    val preparedAttachments = aiService.prepareAttachments(selectedProvider, model, attachmentReferences)
    if (attachmentReferences.isNotEmpty()) send(GenerationEvent.PreparingAttachments(false))
    // Rebuild which MCP tools are attached: connect keeps an MCP available for a few user messages, and using it extends that.
    val serverByWireName = tools.mapNotNull { tool -> tool.serverId?.let { tool.name to it } }.toMap()
    messages.forEach { message ->
        if (message.role == ChatRole.USER) mcpAttachments.startUserTurn()
        else if (mcpAttachments.active) message.activeVersion.toolActivity.forEach { activity ->
            if (activity.wireName == CONNECT_MCPS_TOOL_NAME && activity.status == "success") {
                activity.arguments.textOrNull()
                    ?.let { raw -> runCatching { toolArguments(JsonPrimitive(raw)) }.getOrNull() }
                    ?.let(mcpAttachments::replayLoad)
            } else serverByWireName[activity.wireName]?.let(mcpAttachments::markUsed)
        }
        val activities = if (message.role == ChatRole.MODEL) {
            // Connection handshakes are transport state, not conversation.
            // With Send File off, earlier send_file calls are dropped too so the model never sees the tool.
            message.activeVersion.toolActivity.filterNot {
                it.name.endsWith(": connect") ||
                    (!settings().sendFileEnabled && it.wireName == SEND_FILE_TOOL_NAME) ||
                    // On-demand MCP tools are per generation, so earlier list/connect calls must not be replayed.
                    it.wireName in mcpDynamicToolNames ||
                    // Search discovery is per-turn; never replay searches into another task.
                    it.wireName == AGENT_SKILLS_SEARCH_TOOL_NAME ||
                    // A prior skill call is not permission to offer or replay skill
                    // tools for an unrelated new user request.
                    ((it.wireName == ACTIVATE_SKILL_TOOL_NAME ||
                        it.wireName == READ_SKILL_RESOURCE_TOOL_NAME) &&
                        it.nameArgument().let { argumentName ->
                            skills.none { skill -> skill.name == argumentName }
                        }) ||
                    (it.wireName == CREATE_SKILL_TOOL_NAME && !createSkillRequested)
            }
        } else emptyList()
        val replay = replayToolActivities(message.content, activities, http.requireFiles())
        val attachments = if (message.files.isEmpty()) JsonArray(emptyList()) else
            aiService.toolAttachments(message, http.requireFiles(), importedAttachments, preparedAttachments)
        val tail = replay.trailingContent + toolAttachmentReferences(attachments)
        val wireMessages = replay.messages.toMutableList()
        // A stopped reply with no answer text and no tool calls would be an empty assistant message, which providers reject.
        val emptyModelReply = message.role == ChatRole.MODEL && replay.messages.isEmpty() && tail.isBlank()
        if ((replay.messages.isEmpty() && !emptyModelReply) || tail.isNotBlank()) {
            val baseMessage = obj(
                "role" to str(if (message.role == ChatRole.MODEL) "assistant" else "user"),
                "content" to str(tail)
            )
            wireMessages += if (message.files.isEmpty()) baseMessage else
                JsonObject(baseMessage + ("_attachments" to attachments))
        }
        val reasoning = message.reasoningContent?.takeIf {
            sendThinkingContent && message.role == ChatRole.MODEL && it.isNotBlank()
        }
        val lastAssistant = wireMessages.indexOfLast { it.text("role") == "assistant" }
        if (reasoning != null && lastAssistant >= 0) {
            var wireMessage = JsonObject(wireMessages[lastAssistant] + ("reasoning_content" to str(reasoning)))
            message.reasoningSignature?.takeIf { it.isNotBlank() }?.let { signature ->
                wireMessage = JsonObject(wireMessage + ("reasoning_signature" to str(signature)))
            }
            wireMessages[lastAssistant] = wireMessage
        }
        history += wireMessages
    }
}
