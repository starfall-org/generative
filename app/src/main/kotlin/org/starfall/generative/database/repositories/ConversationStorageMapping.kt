package org.starfall.generative.database.repositories

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import org.starfall.generative.shared.model.ChatRole
import org.starfall.generative.shared.model.Conversation
import org.starfall.generative.shared.model.ConversationSummary
import org.starfall.generative.shared.model.generation.ContextUsageSnapshot
import org.starfall.generative.shared.model.generation.TokenUsage
import org.starfall.generative.database.room.entities.ConversationEntity
import org.starfall.generative.database.room.entities.ConversationSummaryEntity
import org.starfall.generative.database.room.entities.MessageVersionEntity

internal fun modelToEntity(conversation: Conversation) = ConversationEntity(
    id = conversation.id,
    title = conversation.title,
    createdAt = conversation.createdAt,
    updatedAt = conversation.updatedAt,
    tokenCount = conversation.tokenCount,
    providerId = conversation.providerId,
    modelId = conversation.modelId,
    profileId = conversation.profileId,
    reasoningEffort = conversation.reasoningEffort,
    selectedInstructionIds = conversation.selectedInstructionIds?.let(::encodeInstructionIds),
    remoteWorkspacesJson = json.encodeToString(
        MapSerializer(String.serializer(), String.serializer()), conversation.remoteWorkspaces)
)

private fun encodeInstructionIds(ids: Set<String>): String =
    json.encodeToString(SetSerializer(String.serializer()), ids)

// A damaged value falls back to the library default instead of making the chat unreadable.
internal fun decodeInstructionIds(raw: String): Set<String>? =
    runCatching { json.decodeFromString(SetSerializer(String.serializer()), raw) }.getOrNull()

internal fun MessageVersionEntity.toContextUsage(): ContextUsageSnapshot? {
    val inputTokens = usageInputTokens ?: return null
    val contextKey = usageContextKey ?: return null
    val messagesFingerprint = usageMessagesFingerprint ?: return null
    return ContextUsageSnapshot(
        usage = TokenUsage(inputTokens, usageOutputTokens),
        contextKey = contextKey,
        messagesFingerprint = messagesFingerprint
    ).validated()
}

internal fun ContextUsageSnapshot.validated(): ContextUsageSnapshot? = takeIf {
    usage.isValid && contextKey.isNotBlank() && messagesFingerprint.isNotBlank()
}

internal fun ConversationSummaryEntity.toModel() = ConversationSummary(
    id = id,
    content = content,
    throughMessageId = throughMessageId,
    role = runCatching { org.starfall.generative.shared.model.SummaryRole.valueOf(role) }
        .getOrDefault(org.starfall.generative.shared.model.SummaryRole.SYSTEM),
    createdAt = createdAt
)

internal fun String.toChatRole() = when (this) {
    "user" -> ChatRole.USER
    "model" -> ChatRole.MODEL
    "system" -> ChatRole.SYSTEM
    else -> throw IllegalStateException("Unknown persisted chat role: $this")
}

internal val ChatRole.persistedValue: String
    get() = when (this) {
        ChatRole.USER -> "user"
        ChatRole.MODEL -> "model"
        ChatRole.SYSTEM -> "system"
    }
