package org.starfall.generative.features.home.chat.logic

import org.starfall.generative.shared.model.ChatRole
import org.starfall.generative.shared.model.Conversation
import org.starfall.generative.shared.model.ConversationListItem
import org.starfall.generative.shared.model.DEFAULT_TITLE_GENERATION_MIN_MESSAGES
import org.starfall.generative.shared.model.DEFAULT_TITLE_GENERATION_MIN_WORDS
import org.starfall.generative.shared.model.MIN_TITLE_GENERATION_MIN_MESSAGES
import org.starfall.generative.shared.model.MIN_TITLE_GENERATION_MIN_WORDS
import org.starfall.generative.features.home.chat.model.ActiveChatStreamState

internal fun shouldGenerateConversationTitle(
    userText: String,
    messageCount: Int,
    minimumWords: Int = DEFAULT_TITLE_GENERATION_MIN_WORDS,
    minimumMessages: Int = DEFAULT_TITLE_GENERATION_MIN_MESSAGES
): Boolean {
    val wordTrigger = minimumWords > MIN_TITLE_GENERATION_MIN_WORDS &&
        userText.trim().split(Regex("\\s+")).count { it.isNotEmpty() } >= minimumWords
    val messageTrigger = messageCount >= minimumMessages.coerceAtLeast(MIN_TITLE_GENERATION_MIN_MESSAGES)
    return wordTrigger || messageTrigger
}

internal fun Conversation.startedWithDirectMedia(): Boolean =
    messages.firstOrNull { it.role == ChatRole.MODEL }?.activeVersion?.toolActivity?.any {
        it.name == "generate_image" || it.name == "generate_video"
    } == true

internal fun Conversation.asConversationListItem() = ConversationListItem(
    id = id,
    title = title,
    createdAt = createdAt,
    updatedAt = updatedAt,
    tokenCount = tokenCount,
    providerId = providerId,
    modelId = modelId,
    profileId = profileId,
    reasoningEffort = reasoningEffort,
    hasMessages = messages.isNotEmpty(),
    hasSummary = summary != null
)

/** Keep live generations across navigation, and only the mounted conversation's frozen handoff. */
internal fun retainChatStreams(
    streams: Map<String, ActiveChatStreamState>,
    currentConversationId: String?
): Map<String, ActiveChatStreamState> = streams.filter { (id, stream) ->
    id == currentConversationId || !stream.stopSignal.isFrozen
}
