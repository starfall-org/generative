package org.starfall.generative

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.starfall.generative.features.home.chat.logic.remote.editRemoteConversation
import org.starfall.generative.features.home.chat.logic.remote.resetRemoteConversationAt
import org.starfall.generative.features.home.chat.logic.remote.withActiveVersion
import org.starfall.generative.features.home.chat.logic.remote.withoutActiveVersion

class RemoteMessageResetTest {
    private fun conversation(summaryThrough: String?) = Json.parseToJsonElement(
        """{"id":"c","messages":[{"id":"u1"},{"id":"a1"},{"id":"u2"},{"id":"a2"}]""" +
            (summaryThrough?.let { ""","summary":{"id":"s","through_message_id":"$it"}""" } ?: "") + "}"
    ).jsonObject

    private fun ids(json: kotlinx.serialization.json.JsonObject) =
        (json["messages"] as JsonArray).map { it.jsonObject["id"]!!.jsonPrimitive.content }

    @Test fun resetDropsTheMessageAndEverythingAfterIt() {
        assertEquals(listOf("u1", "a1"), ids(resetRemoteConversationAt(conversation(null), "u2")))
        assertTrue(resetRemoteConversationAt(conversation(null), "u1")["messages"]!!.jsonArray.isEmpty())
    }

    @Test fun resetKeepsSummaryOnlyWhileItsBoundaryRemains() {
        assertTrue("summary" in resetRemoteConversationAt(conversation("a1"), "u2"))
        assertFalse("summary" in resetRemoteConversationAt(conversation("a2"), "u2"))
    }

    @Test(expected = IllegalArgumentException::class) fun unknownMessageIsRejected() {
        resetRemoteConversationAt(conversation(null), "missing")
    }

    private val versioned = Json.parseToJsonElement(
        """{"id":"c","title":"t","created_at":1,"updated_at":1,"server_extra":"keep","messages":[
            {"id":"u1","role":"user","extra":1,"versions":[{"content":"q"}]},
            {"id":"a1","role":"model","active_version_index":1,"versions":[{"content":"one"},{"content":"two"}]}]}"""
    ).jsonObject

    private fun activeIndex(json: kotlinx.serialization.json.JsonObject) =
        json["messages"]!!.jsonArray[1].jsonObject["active_version_index"]!!.jsonPrimitive.content.toInt()

    @Test fun switchingVersionEditsOnlyThatMessageAndKeepsUnknownFields() {
        val result = editRemoteConversation(versioned) { it.withActiveVersion("a1", 0) }
        assertEquals(0, activeIndex(result))
        assertEquals("keep", result["server_extra"]!!.jsonPrimitive.content)
        assertEquals(versioned["messages"]!!.jsonArray[0], result["messages"]!!.jsonArray[0])
    }

    @Test fun deletingTheOnlyVersionRemovesTheMessage() {
        val result = editRemoteConversation(versioned) { it.withoutActiveVersion("u1") }
        assertEquals(listOf("a1"), ids(result))
    }

    @Test fun deletingOneOfSeveralVersionsKeepsTheMessage() {
        val result = editRemoteConversation(versioned) { it.withoutActiveVersion("a1") }
        assertEquals(listOf("u1", "a1"), ids(result))
        assertEquals(1, result["messages"]!!.jsonArray[1].jsonObject["versions"]!!.jsonArray.size)
    }
}
