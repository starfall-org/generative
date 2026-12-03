@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package org.starfall.generative.features.home.chat.ui.input

import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import org.starfall.generative.R
import org.starfall.generative.shared.subfeatures.media.logic.ToolFiles
import org.starfall.generative.features.home.chat.logic.input.MAX_CLIPBOARD_IMAGE_BYTES
import org.starfall.generative.features.home.chat.logic.input.clipboardImageUris
import android.content.Context
import android.content.res.Resources
import kotlinx.coroutines.CoroutineScope

/** Imports pasted image URIs while their grants are valid, without consuming ordinary text. */
@Composable
internal fun rememberChatClipboardListener(
    context: Context,
    coroutineScope: CoroutineScope,
    localizedResources: Resources,
    temporaryChatId: String?,
    clipboardSessionKey: String?,
    onAddClipboardImages: (List<String>) -> Unit,
    onSubmissionFailed: (String) -> Unit,
    onImportCountChange: (Int) -> Unit = {}
): ReceiveContentListener {
    val latestLocalizedResources by rememberUpdatedState(localizedResources)
    val toolFiles = remember(context) { ToolFiles(context) }
    val latestOnAddClipboardImages by rememberUpdatedState(onAddClipboardImages)
    val latestOnSubmissionFailed by rememberUpdatedState(onSubmissionFailed)
    val latestImportCountChange by rememberUpdatedState(onImportCountChange)
    val latestTemporaryChatId by rememberUpdatedState(temporaryChatId)
    val latestClipboardSessionKey by rememberUpdatedState(clipboardSessionKey)
    return remember(context, toolFiles, coroutineScope) {
        ReceiveContentListener { content ->
            val clip = content.clipEntry.clipData
            val images = clipboardImageUris(clip) { uri -> context.contentResolver.getType(uri) }
            if (images.isEmpty()) {
                content // Let Compose handle ordinary text pastes.
            } else {
                val sessionId = latestTemporaryChatId
                val sessionKey = latestClipboardSessionKey
                // Clipboard URI grants are temporary, so copy the bytes into app-private storage.
                latestImportCountChange(1)
                coroutineScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    try {
                        val fileContext = sessionId?.let { org.starfall.generative.shared.subfeatures.media.logic.TemporaryChatFiles(it) }
                            ?: kotlin.coroutines.EmptyCoroutineContext
                        val (saved, failures) = withContext(Dispatchers.IO + fileContext) {
                            val saved = mutableListOf<String>()
                            var failures = 0
                            images.forEach { uri ->
                                val reference = try {
                                    val mime = context.contentResolver.getType(uri)
                                        ?: (0 until clip.description.mimeTypeCount)
                                            .map { clip.description.getMimeType(it) }
                                            .firstOrNull { it.startsWith("image/") }
                                    context.contentResolver.openInputStream(uri)?.use { input ->
                                        toolFiles.saveUpload(input, mime, MAX_CLIPBOARD_IMAGE_BYTES)
                                    }?.let { name -> toolFiles.resolve(name)?.absolutePath }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    null
                                }
                                if (reference != null) saved += reference else failures++
                            }
                            saved to failures
                        }
                        if (latestTemporaryChatId == sessionId && latestClipboardSessionKey == sessionKey) {
                            if (saved.isNotEmpty()) latestOnAddClipboardImages(saved.distinct())
                            if (failures > 0) {
                                latestOnSubmissionFailed(
                                    latestLocalizedResources.getString(R.string.media_image_open_failed)
                                )
                            }
                        }
                    } finally {
                        if (latestClipboardSessionKey == sessionKey) latestImportCountChange(-1)
                    }
                }
                // Only consume image URIs; text and unrelated items still reach the text field.
                content.consume { item -> item.uri != null && item.uri in images }
            }
        }
    }
}
