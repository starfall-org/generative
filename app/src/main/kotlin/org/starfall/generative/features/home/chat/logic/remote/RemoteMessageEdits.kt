package org.starfall.generative.features.home.chat.logic.remote

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.starfall.generative.features.home.chat.logic.service.deleteAssistantBlock
import org.starfall.generative.features.home.chat.logic.withUpdatedMessageStructure
import org.starfall.generative.integrations.generativeserver.GenerativeServerCodec
import org.starfall.generative.shared.model.ChatRole
import org.starfall.generative.shared.model.Conversation
import org.starfall.generative.shared.model.ConversationSummary
import org.starfall.generative.shared.model.StoredMessage

internal fun editRemoteMessage(conversation: JsonObject, id: String, content: String): JsonObject {
    val messages = conversation.getValue("messages") as JsonArray
    var found = false
    val edited = messages.map { element ->
        val message = element.jsonObject
        if (message["id"]?.jsonPrimitive?.content != id) element else {
            found = true
            val versions = message.getValue("versions") as JsonArray
            val active = message["active_version_index"]?.jsonPrimitive?.intOrNull ?: 0
            require(active in versions.indices)
            val changed = versions.mapIndexed { index, value -> if (index == active) JsonObject(value.jsonObject + ("content" to JsonPrimitive(content))) else value }
            JsonObject(message + ("versions" to JsonArray(changed)))
        }
    }
    require(found)
    return JsonObject(conversation + ("messages" to JsonArray(edited)))
}

internal fun deleteRemoteMessage(conversation: JsonObject, id: String): JsonObject {
    val messages = conversation.getValue("messages") as JsonArray
    val remaining = messages.filter { it.jsonObject["id"]?.jsonPrimitive?.content != id }
    require(remaining.size != messages.size)
    return JsonObject(conversation + ("messages" to JsonArray(remaining)))
}

/** Keep only the messages before [id]; drops a summary whose boundary message was removed. */
internal fun resetRemoteConversationAt(conversation: JsonObject, id: String): JsonObject {
    val messages = conversation.getValue("messages") as JsonArray
    val index = messages.indexOfFirst { it.jsonObject["id"]?.jsonPrimitive?.content == id }
    require(index >= 0)
    val kept = messages.take(index)
    val boundary = (conversation["summary"] as? JsonObject)?.get("through_message_id")?.jsonPrimitive?.content
    val keepSummary = boundary == null || kept.any { it.jsonObject["id"]?.jsonPrimitive?.content == boundary }
    val base = if (keepSummary) conversation else JsonObject(conversation - "summary")
    return JsonObject(base + ("messages" to JsonArray(kept)))
}

/**
 * Apply a [Conversation]-level edit to a server conversation without losing fields the app does not
 * model: untouched messages keep their original JSON and edited ones are overlaid on it.
 */
internal fun editRemoteConversation(raw: JsonObject, transform: (Conversation) -> Conversation): JsonObject {
    val json = GenerativeServerCodec.json
    val original = json.decodeFromString<Conversation>(raw.toString())
    val edited = transform(original)
    if (edited == original) return raw
    val rawMessages = (raw["messages"] as JsonArray).associateBy { it.jsonObject["id"]?.jsonPrimitive?.content }
    val originals = original.messages.associateBy { it.id }
    val messages = edited.messages.map { message ->
        val source = rawMessages[message.id]?.jsonObject
        if (source != null && originals[message.id] == message) source
        else JsonObject((source ?: JsonObject(emptyMap())) +
            json.encodeToJsonElement(StoredMessage.serializer(), message).jsonObject)
    }
    var result = JsonObject(raw + ("messages" to JsonArray(messages)))
    if (edited.summary != original.summary) {
        result = edited.summary?.let {
            JsonObject(result + ("summary" to json.encodeToJsonElement(ConversationSummary.serializer(), it)))
        } ?: JsonObject(result - "summary")
    }
    return result
}

private fun Conversation.summaryAfterEdit(changedIndex: Int, messages: List<StoredMessage>): ConversationSummary? {
    val current = summary ?: return null
    val boundary = this.messages.indexOfFirst { it.id == current.throughMessageId }
    if (boundary < 0 || changedIndex <= boundary) return null
    return current.takeIf { candidate -> messages.any { it.id == candidate.throughMessageId } }
}

private fun Conversation.withEditedMessages(index: Int, messages: List<StoredMessage>): Conversation =
    withUpdatedMessageStructure(messages).copy(summary = summaryAfterEdit(index, messages))

internal fun Conversation.withActiveVersion(messageId: String, versionIndex: Int): Conversation {
    val index = messages.indexOfFirst { it.id == messageId }
    val message = messages.getOrNull(index)?.takeIf { versionIndex in it.versions.indices } ?: return this
    return withEditedMessages(index, messages.toMutableList().apply { this[index] = message.copy(activeVersionIndex = versionIndex) })
}

/** Removes the active version, or the whole message when it is the only one. */
internal fun Conversation.withoutActiveVersion(messageId: String): Conversation {
    val index = messages.indexOfFirst { it.id == messageId }
    val message = messages.getOrNull(index) ?: return this
    val updated = messages.toMutableList()
    if (message.versions.size <= 1) updated.removeAt(index) else {
        val versions = message.versions.toMutableList().apply { removeAt(message.activeVersionIndex.coerceIn(indices)) }
        updated[index] = message.copy(versions = versions, activeVersionIndex = message.activeVersionIndex.coerceAtMost(versions.lastIndex))
    }
    return withEditedMessages(index, updated)
}

/** Deleting a block records the result as a new active version, like the local chat does. */
internal fun Conversation.withoutAssistantBlock(messageId: String, blockNumber: Int, timestamp: Long): Conversation {
    val index = messages.indexOfFirst { it.id == messageId && it.role == ChatRole.MODEL }
    val message = messages.getOrNull(index) ?: return this
    val changed = deleteAssistantBlock(message.activeVersion, blockNumber)
    if (changed == message.activeVersion) return this
    val versions = message.versions + changed.copy(timestamp = timestamp.toString())
    return withEditedMessages(index, messages.toMutableList().apply {
        this[index] = message.copy(versions = versions, activeVersionIndex = versions.lastIndex)
    })
}

internal fun editRemoteReasoningEffort(conversation: JsonObject, effort: String?): JsonObject =
    JsonObject(if (effort.isNullOrBlank()) conversation - "reasoning_effort"
        else conversation + ("reasoning_effort" to JsonPrimitive(effort)))
