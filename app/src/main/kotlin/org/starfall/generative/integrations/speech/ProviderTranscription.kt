package org.starfall.generative.integrations.speech

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.starfall.generative.shared.helpers.networking.ToolHttp
import org.starfall.generative.shared.helpers.networking.providerBase
import org.starfall.generative.shared.helpers.networking.proxyRoute
import org.starfall.generative.shared.helpers.networking.requireNetworkCredentials
import org.starfall.generative.shared.helpers.networking.withProviderProxy
import org.starfall.generative.shared.model.provider.ModelProvider
import java.util.Locale
import java.util.concurrent.TimeUnit

internal class ProviderTranscription(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(90, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
) {
    /** Resolve and validate routing before microphone access. This transport never logs audio or responses. */
    fun prepare(provider: ModelProvider, modelId: String, language: String): suspend (ByteArray) -> String {
        require(supportsVoiceModel(provider, modelId))
        provider.requireNetworkCredentials()
        val url = (provider.config.customEndpoints[TRANSCRIPTION_ENDPOINT]?.trim()?.takeIf(String::isNotEmpty)
            ?: "${providerBase(provider)}/audio/transcriptions").toHttpUrl()
        require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
        val route = provider.config.proxyRoute()
        val http = ToolHttp(client = route?.let(client::withProviderProxy) ?: client)
        val request = http.request(url.toString(), provider)
        val normalizedLanguage = Locale.forLanguageTag(language.trim()).language
        return { wave ->
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", modelId)
                .addFormDataPart("response_format", "json")
                .addFormDataPart("file", "speech.wav", wave.toRequestBody("audio/wav".toMediaType()))
            if (normalizedLanguage.isNotBlank()) body.addFormDataPart("language", normalizedLanguage)
            val response = http.json(request.post(body.build()).build())
            (response["text"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty().trim()
        }
    }

}
