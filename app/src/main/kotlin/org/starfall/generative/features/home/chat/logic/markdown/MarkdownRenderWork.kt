package org.starfall.generative.features.home.chat.logic.markdown

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Shared budget for visible and speculative Markdown/TeX work, including suspending library parsers. */
internal object MarkdownRenderWork {
    private val permit = Semaphore(1)

    suspend fun <T> run(work: suspend () -> T): T = withContext(Dispatchers.Default) {
        // Release the permit before resuming the caller, whose UI dispatcher may be paused.
        permit.withPermit { work() }
    }

    /**
     * Speculative preparation must never enqueue ahead of visible Markdown or TeX.
     * A cache miss is harmless here: the visible renderer can prepare on demand.
     */
    suspend fun <T : Any> trySpeculative(work: suspend () -> T): T? = withContext(Dispatchers.Default) {
        if (!permit.tryAcquire()) return@withContext null
        try {
            work()
        } finally {
            permit.release()
        }
    }
}
