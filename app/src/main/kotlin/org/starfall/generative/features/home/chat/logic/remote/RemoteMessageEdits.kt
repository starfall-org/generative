package org.starfall.generative.features.home.chat.logic.remote

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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
