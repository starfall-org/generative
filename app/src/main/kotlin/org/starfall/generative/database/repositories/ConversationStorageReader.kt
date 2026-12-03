package org.starfall.generative.database.repositories

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.starfall.generative.shared.model.Conversation
import org.starfall.generative.shared.model.MessageVersion
import org.starfall.generative.shared.model.StoredMessage
import org.starfall.generative.shared.model.ToolActivity
import org.starfall.generative.shared.model.ToolPayload
import org.starfall.generative.database.room.AppDatabase
import org.starfall.generative.database.room.entities.ConversationEntity
import org.starfall.generative.database.room.entities.ToolActivityEntity

internal class ConversationStorageReader(private val db: AppDatabase) {
    private val dao = db.conversationDao()

    suspend fun entityToModel(entity: ConversationEntity): Conversation {
        val issues = dao.getMigrationIssues(entity.id)
        if (issues.isNotEmpty()) throw ConversationMigrationException(entity.id, issues.map { it.errorCode })

        // Materialize nested data newest-first, then restore chronological order for chat/history logic.
        val messages = dao.getMessagesNewestFirst(entity.id).map { message ->
            val versions = dao.getMessageVersionsForLoad(entity.id, message.id).map { version ->
                val payloadSizes = dao.getToolPayloadSizes(entity.id, message.id, version.versionIndex)
                    .associateBy { it.activityIndex }
                val activities = dao.getToolActivities(entity.id, message.id, version.versionIndex).map { activity ->
                    val sizes = checkNotNull(payloadSizes[activity.activityIndex]) {
                        "Missing payload sizes for tool activity ${activity.activityId}"
                    }
                    ToolActivity(
                        id = activity.activityId,
                        name = activity.name,
                        wireName = activity.wireName,
                        status = activity.status,
                        summary = activity.summary,
                        files = dao.getToolActivityFiles(entity.id, message.id, version.versionIndex, activity.activityIndex).map { it.reference },
                        // Payloads stay in storage until something reads them; only short ones are kept.
                        arguments = storedPayload(version.versionIndex, activity, ToolPayloadField.ARGUMENTS,
                            activity.arguments, sizes.argumentsSize),
                        response = storedPayload(version.versionIndex, activity, ToolPayloadField.RESPONSE,
                            activity.response, sizes.responseSize),
                        contentOffset = activity.contentOffset,
                        reasoningOffset = activity.reasoningOffset,
                        inlineMedia = activity.inlineMedia,
                        responsePreviewLimit = activity.responsePreviewLimit,
                        actionGroup = activity.actionGroup
                    )
                }
                MessageVersion(
                    content = readToolText(version.content) { start, size ->
                        dao.getVersionContentChunk(entity.id, message.id, version.versionIndex, start, size)
                    },
                    timestamp = version.timestamp,
                    files = dao.getMessageVersionFiles(entity.id, message.id, version.versionIndex).map { it.reference },
                    toolActivity = activities,
                    reasoningContent = version.reasoningContent?.let { text ->
                        readToolText(text) { start, size ->
                            dao.getVersionReasoningChunk(entity.id, message.id, version.versionIndex, start, size)
                        }
                    },
                    reasoningSignature = version.reasoningSignature?.let { text ->
                        readToolText(text) { start, size ->
                            dao.getVersionSignatureChunk(entity.id, message.id, version.versionIndex, start, size)
                        }
                    },
                    processingFinishedAt = version.processingFinishedAt,
                    providerId = version.providerId,
                    modelId = version.modelId,
                    modelDisplayName = version.modelDisplayName,
                    generationInterrupted = version.generationInterrupted,
                    generationError = version.generationError?.let { text ->
                        readToolText(text) { start, size ->
                            dao.getVersionErrorChunk(entity.id, message.id, version.versionIndex, start, size)
                        }
                    },
                    contextUsage = version.toContextUsage(),
                    reasoningContentOffset = version.reasoningContentOffset,
                    filesContentOffset = version.filesContentOffset,
                    mediaContentOffsets = runCatching {
                        json.decodeFromString(MapSerializer(String.serializer(), Int.serializer()),
                            version.mediaContentOffsetsJson)
                    }.getOrDefault(emptyMap()),
                    blockOrder = runCatching {
                        json.decodeFromString(MapSerializer(String.serializer(), Int.serializer()),
                            version.blockOrderJson)
                    }.getOrDefault(emptyMap())
                )
            }
            StoredMessage(
                id = message.id,
                role = message.role.toChatRole(),
                versions = versions,
                activeVersionIndex = message.activeVersionIndex
            )
        }.asReversed()
        return Conversation(
            id = entity.id,
            title = entity.title,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            messages = messages,
            tokenCount = entity.tokenCount,
            providerId = entity.providerId,
            modelId = entity.modelId,
            profileId = entity.profileId,
            summary = dao.getSummaryForLoad(entity.id)?.let { summary ->
                summary.copy(content = readToolText(summary.content) { start, size ->
                    dao.getSummaryContentChunk(entity.id, start, size)
                }).toModel()
            },
            reasoningEffort = entity.reasoningEffort,
            selectedInstructionIds = entity.selectedInstructionIds?.let(::decodeInstructionIds),
            remoteWorkspaces = runCatching {
                json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), entity.remoteWorkspacesJson)
            }.getOrDefault(emptyMap())
        )
    }

    /** Reassemble TEXT directly from SQLite without ever materializing a huge CursorWindow row. */
    private suspend fun readToolText(prefix: String, chunk: suspend (Int, Int) -> String?): String {
        val chunkSize = 16_384 // SQLite substr() counts Unicode code points, not Kotlin UTF-16 units.
        if (prefix.codePointCount(0, prefix.length) < chunkSize) return prefix
        val result = StringBuilder(prefix)
        var start = chunkSize + 1
        while (true) {
            val part = chunk(start, chunkSize).orEmpty()
            if (part.isEmpty()) break
            result.append(part)
            val length = part.codePointCount(0, part.length)
            start += length
            if (length < chunkSize) break
        }
        return result.toString()
    }

    private fun storedPayload(versionIndex: Int, row: ToolActivityEntity, field: ToolPayloadField,
        prefix: String, size: Int): ToolPayload {
        if (size == 0) return ToolPayload.EMPTY
        val source = RoomToolPayloadSource(db, ToolPayloadKey(row.conversationId, row.messageId, versionIndex,
            row.activityIndex, row.activityId, field, size))
        return if (size <= ToolPayload.SMALL_PAYLOAD_CHARS) ToolPayload.stored(prefix, source)
            else ToolPayload.stored(size, source)
    }
}
