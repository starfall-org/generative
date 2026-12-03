package org.starfall.generative.database.room.dao

import androidx.room.*
import org.starfall.generative.database.room.entities.ConversationMigrationQuarantineEntity
import org.starfall.generative.database.room.entities.ConversationSummaryEntity
import org.starfall.generative.database.room.entities.ConversationEntity
import org.starfall.generative.database.room.entities.MessageEntity
import org.starfall.generative.database.room.entities.MessageVersionEntity
import org.starfall.generative.database.room.entities.MessageVersionFileEntity
import org.starfall.generative.database.room.entities.ToolActivityEntity
import org.starfall.generative.database.room.entities.ToolActivityFileEntity
import org.starfall.generative.shared.model.ConversationListItem

@Dao
interface ConversationDao {
    /**
     * Reads only conversation metadata. Do not add messagesJson or summaryJson
     * to this projection: the list must not fetch or deserialize full history.
     */
    @Query("""
        SELECT c.id, c.title, c.createdAt, c.updatedAt, c.tokenCount, c.providerId, c.modelId,
            c.profileId, c.reasoningEffort,
            EXISTS (SELECT 1 FROM messages m WHERE m.conversationId = c.id)
                OR EXISTS (SELECT 1 FROM conversation_migration_quarantine q
                    WHERE q.conversationId = c.id AND q.payloadKind IN ('messages_json', 'messages_integrity')) AS hasMessages,
            EXISTS (SELECT 1 FROM conversation_summaries s WHERE s.conversationId = c.id)
                OR EXISTS (SELECT 1 FROM conversation_migration_quarantine q
                    WHERE q.conversationId = c.id AND q.payloadKind IN ('summary_json', 'summary_boundary_missing')) AS hasSummary,
            EXISTS (SELECT 1 FROM conversation_migration_quarantine q WHERE q.conversationId = c.id) AS hasMigrationIssue
        FROM conversations c
        ORDER BY c.updatedAt DESC, c.id ASC
    """)
    suspend fun getConversationListItems(): List<ConversationListItem>

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC, id ASC")
    suspend fun getAllConversations(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getConversationById(id: String): ConversationEntity?

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY sequence ASC")
    suspend fun getMessages(conversationId: String): List<MessageEntity>

    @Query("SELECT id FROM messages WHERE conversationId = :conversationId ORDER BY sequence ASC")
    suspend fun getMessageIds(conversationId: String): List<String>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY sequence DESC")
    suspend fun getMessagesNewestFirst(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM message_versions WHERE conversationId = :conversationId AND messageId = :messageId ORDER BY versionIndex ASC")
    suspend fun getMessageVersions(conversationId: String, messageId: String): List<MessageVersionEntity>

    // Projections used for history loading avoid overfilling Android's CursorWindow.
    @Query("""SELECT conversationId, messageId, versionIndex,
        substr(content, 1, 16384) AS content, timestamp,
        substr(reasoningContent, 1, 16384) AS reasoningContent,
        substr(reasoningSignature, 1, 16384) AS reasoningSignature,
        processingFinishedAt, providerId, modelId, modelDisplayName,
        generationInterrupted, substr(generationError, 1, 16384) AS generationError,
        usageInputTokens, usageOutputTokens, usageContextKey, usageMessagesFingerprint,
        reasoningContentOffset, filesContentOffset, mediaContentOffsetsJson, blockOrderJson
        FROM message_versions
        WHERE conversationId = :conversationId AND messageId = :messageId
        ORDER BY versionIndex ASC""")
    suspend fun getMessageVersionsForLoad(conversationId: String, messageId: String): List<MessageVersionEntity>

    @Query("""SELECT substr(content, :start, :size) FROM message_versions WHERE
        conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex""")
    suspend fun getVersionContentChunk(conversationId: String, messageId: String,
        versionIndex: Int, start: Int, size: Int): String?

    @Query("""SELECT substr(reasoningContent, :start, :size) FROM message_versions WHERE
        conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex""")
    suspend fun getVersionReasoningChunk(conversationId: String, messageId: String,
        versionIndex: Int, start: Int, size: Int): String?

    @Query("""SELECT substr(reasoningSignature, :start, :size) FROM message_versions WHERE
        conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex""")
    suspend fun getVersionSignatureChunk(conversationId: String, messageId: String,
        versionIndex: Int, start: Int, size: Int): String?

    @Query("""SELECT substr(generationError, :start, :size) FROM message_versions WHERE
        conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex""")
    suspend fun getVersionErrorChunk(conversationId: String, messageId: String,
        versionIndex: Int, start: Int, size: Int): String?

    @Query("SELECT versionIndex FROM message_versions WHERE conversationId = :conversationId AND messageId = :messageId ORDER BY versionIndex ASC")
    suspend fun getMessageVersionIndexes(conversationId: String, messageId: String): List<Int>

    @Query("SELECT * FROM message_version_files WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex ORDER BY fileIndex ASC")
    suspend fun getMessageVersionFiles(conversationId: String, messageId: String, versionIndex: Int): List<MessageVersionFileEntity>

    // Keep potentially multi-megabyte tool payloads out of a single Android CursorWindow row.
    // Only a short prefix is read (a complete value when it is small); larger payloads are read
    // later, in bounded chunks, by a ToolPayloadSource when something actually needs the text.
    @Query("""SELECT conversationId, messageId, versionIndex, activityIndex, activityId, name,
        wireName, status, summary, substr(arguments, 1, 1024) AS arguments,
        substr(response, 1, 1024) AS response, contentOffset, reasoningOffset,
        inlineMedia, responsePreviewLimit, actionGroup
        FROM tool_activities
        WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex
        ORDER BY activityIndex ASC""")
    suspend fun getToolActivities(conversationId: String, messageId: String, versionIndex: Int): List<ToolActivityEntity>

    /** Code-point lengths of each call's payloads, so a large value need not be read to learn its size. */
    @Query("""SELECT activityIndex, length(arguments) AS argumentsSize, length(response) AS responseSize
        FROM tool_activities
        WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex
        ORDER BY activityIndex ASC""")
    suspend fun getToolPayloadSizes(conversationId: String, messageId: String, versionIndex: Int): List<ToolPayloadSizes>

    /** Rewrites everything but the payload columns, for a call whose payloads are already in this row. */
    @Query("""UPDATE tool_activities SET activityId = :activityId, name = :name, wireName = :wireName,
        status = :status, summary = :summary, contentOffset = :contentOffset, reasoningOffset = :reasoningOffset,
        inlineMedia = :inlineMedia, responsePreviewLimit = :responsePreviewLimit, actionGroup = :actionGroup
        WHERE conversationId = :conversationId AND messageId = :messageId
        AND versionIndex = :versionIndex AND activityIndex = :activityIndex""")
    suspend fun updateToolActivityMetadata(conversationId: String, messageId: String, versionIndex: Int,
        activityIndex: Int, activityId: String, name: String, wireName: String, status: String, summary: String,
        contentOffset: Int, reasoningOffset: Int?, inlineMedia: Boolean, responsePreviewLimit: Int, actionGroup: Int?): Int

    @Query("SELECT activityIndex FROM tool_activities WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex ORDER BY activityIndex ASC")
    suspend fun getToolActivityIndexes(conversationId: String, messageId: String, versionIndex: Int): List<Int>

    @Query("""SELECT substr(arguments, :start, :size) FROM tool_activities WHERE
        conversationId = :conversationId AND messageId = :messageId
        AND versionIndex = :versionIndex AND activityIndex = :activityIndex AND activityId = :activityId""")
    suspend fun getToolArgumentsChunk(conversationId: String, messageId: String,
        versionIndex: Int, activityIndex: Int, activityId: String, start: Int, size: Int): String?

    @Query("""SELECT substr(response, :start, :size) FROM tool_activities WHERE
        conversationId = :conversationId AND messageId = :messageId
        AND versionIndex = :versionIndex AND activityIndex = :activityIndex AND activityId = :activityId""")
    suspend fun getToolResponseChunk(conversationId: String, messageId: String,
        versionIndex: Int, activityIndex: Int, activityId: String, start: Int, size: Int): String?

    @Query("SELECT * FROM tool_activity_files WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex AND activityIndex = :activityIndex ORDER BY fileIndex ASC")
    suspend fun getToolActivityFiles(conversationId: String, messageId: String, versionIndex: Int, activityIndex: Int): List<ToolActivityFileEntity>

    @Query("SELECT * FROM conversation_summaries WHERE conversationId = :conversationId")
    suspend fun getSummary(conversationId: String): ConversationSummaryEntity?

    @Query("""SELECT conversationId, id, substr(content, 1, 16384) AS content,
        throughMessageId, role, createdAt FROM conversation_summaries
        WHERE conversationId = :conversationId""")
    suspend fun getSummaryForLoad(conversationId: String): ConversationSummaryEntity?

    @Query("SELECT substr(content, :start, :size) FROM conversation_summaries WHERE conversationId = :conversationId")
    suspend fun getSummaryContentChunk(conversationId: String, start: Int, size: Int): String?

    @Query("SELECT * FROM conversation_migration_quarantine WHERE conversationId = :conversationId")
    suspend fun getMigrationIssues(conversationId: String): List<ConversationMigrationQuarantineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Update
    suspend fun updateMessage(message: MessageEntity): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Query("UPDATE messages SET sequence = sequence + :offset WHERE conversationId = :conversationId")
    suspend fun shiftMessageSequences(conversationId: String, offset: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessageVersions(versions: List<MessageVersionEntity>)

    @Update
    suspend fun updateMessageVersion(version: MessageVersionEntity): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageVersion(version: MessageVersionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToolActivities(activities: List<ToolActivityEntity>)

    @Update
    suspend fun updateToolActivity(activity: ToolActivityEntity): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertToolActivity(activity: ToolActivityEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessageVersionFiles(files: List<MessageVersionFileEntity>)

    @Query("DELETE FROM message_version_files WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex AND fileIndex NOT IN (:fileIndexes)")
    suspend fun deleteMessageVersionFilesExcept(conversationId: String, messageId: String, versionIndex: Int, fileIndexes: List<Int>)

    @Query("DELETE FROM message_version_files WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex")
    suspend fun deleteMessageVersionFiles(conversationId: String, messageId: String, versionIndex: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToolActivityFiles(files: List<ToolActivityFileEntity>)

    @Query("DELETE FROM tool_activity_files WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex AND activityIndex = :activityIndex AND fileIndex NOT IN (:fileIndexes)")
    suspend fun deleteToolActivityFilesExcept(conversationId: String, messageId: String, versionIndex: Int, activityIndex: Int, fileIndexes: List<Int>)

    @Query("DELETE FROM tool_activity_files WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex AND activityIndex = :activityIndex")
    suspend fun deleteToolActivityFiles(conversationId: String, messageId: String, versionIndex: Int, activityIndex: Int)

    @Query("DELETE FROM message_versions WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex NOT IN (:versionIndexes)")
    suspend fun deleteMessageVersionsExcept(conversationId: String, messageId: String, versionIndexes: List<Int>)

    @Query("DELETE FROM message_versions WHERE conversationId = :conversationId AND messageId = :messageId")
    suspend fun deleteMessageVersions(conversationId: String, messageId: String)

    @Query("DELETE FROM tool_activities WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex AND activityIndex NOT IN (:activityIndexes)")
    suspend fun deleteToolActivitiesExcept(conversationId: String, messageId: String, versionIndex: Int, activityIndexes: List<Int>)

    @Query("DELETE FROM tool_activities WHERE conversationId = :conversationId AND messageId = :messageId AND versionIndex = :versionIndex")
    suspend fun deleteToolActivities(conversationId: String, messageId: String, versionIndex: Int)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId AND id NOT IN (:messageIds)")
    suspend fun deleteMessagesExcept(conversationId: String, messageIds: List<String>)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteAllMessages(conversationId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSummary(summary: ConversationSummaryEntity)

    @Update
    suspend fun updateSummary(summary: ConversationSummaryEntity): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSummaryIfAbsent(summary: ConversationSummaryEntity): Long

    @Query("DELETE FROM conversation_summaries WHERE conversationId = :conversationId AND id != :summaryId")
    suspend fun deleteOtherSummaries(conversationId: String, summaryId: String)

    @Query("DELETE FROM conversation_summaries WHERE conversationId = :conversationId")
    suspend fun deleteSummary(conversationId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMigrationIssue(issue: ConversationMigrationQuarantineEntity)

    @Query("DELETE FROM conversation_migration_quarantine WHERE conversationId = :conversationId")
    suspend fun deleteMigrationIssues(conversationId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(conversation: ConversationEntity)

    @Update
    suspend fun updateConversation(conversation: ConversationEntity): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renameConversation(id: String, title: String, updatedAt: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM conversations WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()

    /** True when any stored conversation still refers to [name] in either relational file table. */
    @Query("""
        SELECT EXISTS(
            SELECT 1 FROM message_version_files WHERE reference = :name OR reference = 'tool-file:' || :name
                OR reference LIKE '%/' || :name OR reference LIKE 'file:%/' || :name OR reference LIKE 'tool-file:%/' || :name
            UNION ALL
            SELECT 1 FROM tool_activity_files WHERE reference = :name OR reference = 'tool-file:' || :name
                OR reference LIKE '%/' || :name OR reference LIKE 'file:%/' || :name OR reference LIKE 'tool-file:%/' || :name
        )
    """)
    suspend fun mentionsFile(name: String): Boolean

    @Query("""
        SELECT reference FROM message_version_files
        UNION ALL
        SELECT reference FROM tool_activity_files
    """)
    suspend fun getAllFileReferences(): List<String>

    @Query("""
        SELECT f.reference FROM message_version_files f
        INNER JOIN messages m ON m.conversationId = f.conversationId AND m.id = f.messageId
        WHERE m.role = 'user'
    """)
    suspend fun getUserFileReferences(): List<String>

    @Query("""
        SELECT f.reference FROM message_version_files f
        INNER JOIN messages m ON m.conversationId = f.conversationId AND m.id = f.messageId
        WHERE m.role != 'user' AND NOT EXISTS (
            SELECT 1 FROM tool_activity_files sent
            INNER JOIN tool_activities t ON t.conversationId = sent.conversationId
                AND t.messageId = sent.messageId AND t.versionIndex = sent.versionIndex
                AND t.activityIndex = sent.activityIndex
            WHERE sent.conversationId = f.conversationId AND sent.messageId = f.messageId
                AND sent.versionIndex = f.versionIndex AND t.wireName = 'send_file'
                AND (sent.reference = f.reference OR sent.reference = 'tool-file:' || f.reference
                    OR f.reference = 'tool-file:' || sent.reference)
        )
        UNION ALL
        SELECT sent.reference FROM tool_activity_files sent
        INNER JOIN tool_activities t ON t.conversationId = sent.conversationId
            AND t.messageId = sent.messageId AND t.versionIndex = sent.versionIndex
            AND t.activityIndex = sent.activityIndex
        WHERE t.wireName != 'send_file'
    """)
    suspend fun getGeneratedFileReferences(): List<String>
}

/** Projection of [ToolActivityEntity] payload lengths; see [ConversationDao.getToolPayloadSizes]. */
data class ToolPayloadSizes(val activityIndex: Int, val argumentsSize: Int, val responseSize: Int)
