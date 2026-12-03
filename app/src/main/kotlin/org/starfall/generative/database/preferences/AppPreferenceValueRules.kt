package org.starfall.generative.database.preferences

import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.preferences.CODE_BLOCK_MAX_LINES_RANGE
import org.starfall.generative.shared.model.preferences.DEFAULT_WORD_WRAP_COLUMN
import org.starfall.generative.shared.model.preferences.MAX_AUTO_SUMMARY_PERCENT
import org.starfall.generative.shared.model.preferences.MAX_TOOL_CALL_CONCURRENT_LIMIT
import org.starfall.generative.shared.model.preferences.MAX_TOOL_ROUND_LIMIT
import org.starfall.generative.shared.model.preferences.MESSAGE_FONT_SIZE_RANGE
import org.starfall.generative.shared.model.preferences.MIN_AUTO_SUMMARY_PERCENT
import org.starfall.generative.shared.model.preferences.WORD_WRAP_COLUMN_RANGE
import org.starfall.generative.shared.model.preferences.normalizeVoiceDelay

internal val TRANSPARENCY_RANGE = 0f..1f
internal val INPUT_AREA_BLUR_RANGE = 0f..32f
internal val AUTO_SUMMARY_PERCENT_RANGE = MIN_AUTO_SUMMARY_PERCENT..MAX_AUTO_SUMMARY_PERCENT
internal val TOOL_ROUND_LIMIT_RANGE = 1..MAX_TOOL_ROUND_LIMIT
internal val TOOL_CALL_CONCURRENT_LIMIT_RANGE = 1..MAX_TOOL_CALL_CONCURRENT_LIMIT

/** Apply the same rules to stored preferences and to snapshots before publishing or writing them. */
internal fun AppPreferences.normalizedStorageValues(): AppPreferences = copy(
    inputAreaTransparency = inputAreaTransparency.coerceIn(TRANSPARENCY_RANGE),
    inputAreaBlur = inputAreaBlur.coerceIn(INPUT_AREA_BLUR_RANGE),
    itemTransparency = itemTransparency.coerceIn(TRANSPARENCY_RANGE),
    selectedVoiceServiceId = selectedVoiceServiceId?.takeIf { it.isNotBlank() },
    voiceAutoSendDelaySeconds = normalizeVoiceDelay(voiceAutoSendDelaySeconds),
    wordWrapColumn = wordWrapColumn.takeIf { it in WORD_WRAP_COLUMN_RANGE } ?: DEFAULT_WORD_WRAP_COLUMN,
    codeBlockMaxLines = codeBlockMaxLines.coerceIn(CODE_BLOCK_MAX_LINES_RANGE),
    messageFontSize = messageFontSize.coerceIn(MESSAGE_FONT_SIZE_RANGE),
    toolRoundLimit = toolRoundLimit.coerceIn(TOOL_ROUND_LIMIT_RANGE),
    toolCallConcurrentLimit = toolCallConcurrentLimit.coerceIn(TOOL_CALL_CONCURRENT_LIMIT_RANGE),
    autoSummaryPercent = autoSummaryPercent.coerceIn(AUTO_SUMMARY_PERCENT_RANGE),
)
