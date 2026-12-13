package org.starfall.generative

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.starfall.generative.integrations.generativeserver.GenerativeServerCodec
import org.starfall.generative.integrations.generativeserver.ServerProvider
import org.starfall.generative.integrations.generativeserver.catalogConfiguration
import org.starfall.generative.integrations.generativeserver.catalogMcp
import org.starfall.generative.shared.model.McpAuthMethod
import org.starfall.generative.shared.model.McpProtocol

class ServerCatalogMappingTest {
    private val json = GenerativeServerCodec.json

    @Test fun providerKeepsModelsAndConnectionMetadata() {
        val provider = json.decodeFromString<ServerProvider>(
            """{"id":"p","name":"P","type":"openai","custom_model_id":false,"key_selection_required":false,"keys":[],
            "base_url":"https://example.com/v1","auth_method":"bearer_token",
            "models":[{"id":"m","name":"Model","availability":"available","text_generation":true,"context_limit":1000}]}"""
        )
        assertEquals("https://example.com/v1", provider.baseUrl)
        assertEquals("bearer_token", provider.authMethod)
        val config = provider.catalogConfiguration()
        assertEquals(listOf("m"), config.modelIds)
        assertEquals("Model", config.modelConfigs.getValue("m").displayName)
        assertEquals(1000, config.modelConfigs.getValue("m").contextWindowTokens)
    }

    @Test fun mcpKeepsProtocolUrlAndAuthMethod() {
        val server = json.parseToJsonElement(
            """{"id":"s","name":"S","protocol":"sse","url":"https://example.com/sse","auth":{"method":"BEARER_TOKEN"}}"""
        ).jsonObject.catalogMcp()!!
        assertEquals(McpProtocol.SSE, server.protocol)
        assertEquals("https://example.com/sse", server.url)
        assertEquals(McpAuthMethod.BEARER_TOKEN, server.auth.method)
    }

    @Test fun exportedProviderDecodesWithCredentials() {
        val provider = json.decodeFromString(
            org.starfall.generative.shared.model.provider.ModelProvider.serializer(),
            """{"id":"p","name":"P","type":"openai","baseUrl":"https://example.com/v1","sortOrder":0,
            "auth":{"method":"platform_default","value":"secret"},
            "config":{"maxTokens":4000,"multipleApiKeys":true,"apiKeys":[{"id":"k","label":"L","value":"other"}],
            "headers":{"X-A":"b"},"modelIds":["m"],"modelConfigs":{"m":{"displayName":"M"}}}}"""
        )
        assertEquals("secret", provider.auth.token)
        assertEquals("other", provider.config.apiKeys.single().value)
        assertEquals("https://example.com/v1", provider.baseUrl)
    }
}
