package org.starfall.generative.features.home.chat.logic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.starfall.generative.features.home.chat.model.VoiceChatPhase
import org.starfall.generative.features.home.chat.model.VoiceChatProblem
import org.starfall.generative.features.home.chat.model.VoiceChatReply
import org.starfall.generative.features.home.chat.model.VoiceChatRuntime
import org.starfall.generative.features.home.chat.model.VoiceChatState

/** One foreground owner. Backend submission is admitted only for the chat that started the utterance. */
internal class VoiceChatCoordinator(private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow<VoiceChatState?>(null)
    val state = mutableState.asStateFlow()
    private var owner: Session? = null

    private class Session(val identity: Any, val selectionRevision: Any, var conversationId: String?) {
        lateinit var job: Job
        val retry = Channel<Unit>(Channel.CONFLATED)
        var acceptedFirstTurn = false

        fun owns(runtime: VoiceChatRuntime?): Boolean {
            if (runtime == null || runtime.identity != identity || runtime.selectionRevision != selectionRevision) return false
            if (conversationId == null && acceptedFirstTurn && runtime.conversationId != null) {
                conversationId = runtime.conversationId
                acceptedFirstTurn = false
            }
            return conversationId == runtime.conversationId
        }
    }

    fun start(
        system: Boolean,
        silenceMillis: Long,
        recognize: RecognizeVoiceSegment,
        runtime: () -> VoiceChatRuntime?,
        submit: suspend (String) -> Boolean,
        playReply: suspend (VoiceChatReply) -> Unit,
    ) {
        val initial = runtime()?.takeIf { it.ready && !it.busy } ?: return
        if (owner != null) return
        val session = Session(initial.identity, initial.selectionRevision, initial.conversationId)
        owner = session
        set(session, VoiceChatState(if (initial.speaking) VoiceChatPhase.PLAYING else VoiceChatPhase.LISTENING))
        session.job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                coroutineScope {
                    val monitor = launch {
                        while (true) {
                            val current = runtime()
                            if (!session.owns(current) || current == null) break
                            if (state.value?.phase in capturePhases &&
                                (!current.ready || current.busy || current.speaking)) break
                            delay(80)
                        }
                        this@coroutineScope.coroutineContext[Job]?.cancel()
                    }
                    try {
                        while (true) {
                            val chat = runtime()
                            if (!session.owns(chat) || chat == null) break
                            if (chat.busy || chat.speaking) {
                                set(session, VoiceChatState(if (chat.speaking) VoiceChatPhase.PLAYING else VoiceChatPhase.REPLY))
                                delay(80)
                                continue
                            }
                            if (!chat.ready) {
                                pause(session, VoiceChatState(VoiceChatPhase.ERROR, problem = VoiceChatProblem.REPLY))
                                continue
                            }
                            val text = captureVoiceUtterance(
                                system, silenceMillis, recognize,
                                publish = { set(session, it) },
                                recover = { failure, confirmed ->
                                    pause(session, VoiceChatState(VoiceChatPhase.ERROR, confirmed, failure = failure))
                                },
                            )
                            val before = submitTranscript(session, text, runtime, submit) ?: break
                            set(session, VoiceChatState(VoiceChatPhase.REPLY, text))
                            // The owning runtime decides when a generation has finished.
                            val after = awaitReply(session, runtime) ?: break
                            session.acceptedFirstTurn = false
                            if (after.failed) {
                                pause(session, VoiceChatState(VoiceChatPhase.ERROR, problem = VoiceChatProblem.REPLY))
                                continue
                            }
                            after.reply?.takeIf { it.id != before.reply?.id && it.text.isNotBlank() }?.let { reply ->
                                set(session, VoiceChatState(VoiceChatPhase.PLAYING))
                                try {
                                    playReply(reply)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    pause(session, VoiceChatState(VoiceChatPhase.ERROR, problem = VoiceChatProblem.PLAYBACK))
                                }
                            }
                        }
                    } finally {
                        monitor.cancel()
                    }
                }
            } finally {
                session.retry.close()
                if (owner === session) {
                    owner = null
                    mutableState.value = null
                }
            }
        }
        session.job.start()
    }

    private val capturePhases = setOf(VoiceChatPhase.LISTENING, VoiceChatPhase.SILENCE, VoiceChatPhase.TRANSCRIBING)

    private suspend fun submitTranscript(
        session: Session,
        text: String,
        runtime: () -> VoiceChatRuntime?,
        submit: suspend (String) -> Boolean,
    ): VoiceChatRuntime? {
        while (true) {
            val before = runtime()
            if (!session.owns(before) || before == null) return null
            set(session, VoiceChatState(VoiceChatPhase.SENDING, text))
            val accepted = if (before.ready && !before.busy && !before.speaking) try {
                submit(text)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            } else false
            if (accepted) {
                session.acceptedFirstTurn = before.conversationId == null
                return before
            }
            // A network or backend refusal can be ambiguous. Never replay the transcript on its own.
            pause(session, VoiceChatState(VoiceChatPhase.ERROR, text, problem = VoiceChatProblem.SEND))
        }
    }

    private suspend fun awaitReply(session: Session, runtime: () -> VoiceChatRuntime?): VoiceChatRuntime? {
        while (true) {
            val current = runtime()
            if (!session.owns(current) || current == null) return null
            if (!current.busy) return current
            delay(80)
        }
    }

    private suspend fun pause(session: Session, error: VoiceChatState) {
        set(session, error)
        session.retry.receive()
    }

    fun retry() {
        if (state.value?.phase == VoiceChatPhase.ERROR) owner?.retry?.trySend(Unit)
    }

    fun exit() {
        val previous = owner ?: return
        owner = null
        mutableState.value = null
        previous.job.cancel()
    }

    private fun set(session: Session, value: VoiceChatState) {
        if (owner === session) mutableState.value = value
    }
}
