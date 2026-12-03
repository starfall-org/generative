package org.starfall.generative.shared.model.preferences

import kotlin.math.roundToInt

const val DEFAULT_VOICE_AUTO_SEND_DELAY_SECONDS = 1.5f
const val MIN_VOICE_AUTO_SEND_DELAY_SECONDS = 0.5f
const val MAX_VOICE_AUTO_SEND_DELAY_SECONDS = 10f

fun normalizeVoiceDelay(seconds: Float): Float =
    if (seconds.isFinite()) {
        (seconds.coerceIn(MIN_VOICE_AUTO_SEND_DELAY_SECONDS, MAX_VOICE_AUTO_SEND_DELAY_SECONDS) * 2)
            .roundToInt() / 2f
    } else DEFAULT_VOICE_AUTO_SEND_DELAY_SECONDS
