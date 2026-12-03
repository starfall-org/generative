# Voice chat services

Status: implemented in the working tree; verification is tracked below.

## 1. Goal and scope

Add **Voice chat services** alongside **Speech synthesis services** in the AppMenu configuration group. Voice services convert microphone speech to text (STT); speech synthesis services continue to convert text to audio (TTS). Use the existing `ModelType.SPEECH_TO_TEXT` rather than introducing another model type. Do not implement a separate conversation engine, a realtime audio-to-audio protocol, background listening, or server-side microphone access.

The user selects a voice service, enters Voice mode from the chat InputArea, speaks naturally, and has each completed utterance automatically submitted after a configurable silence delay. Manual text input is not present while Voice mode is active. Leaving Voice mode restores the regular composer. App Settings can disable Voice mode and remove its entry button entirely.

## 2. Existing implementation and ownership

Paths below are relative to `app/src/main/kotlin/org/starfall/generative/` unless otherwise stated. Follow `AGENTS.md`, `app/architecture.md`, and `app/maintenance.md`; preserve the working tree and unrelated changes.

| Concern | Existing entry point / reuse |
| --- | --- |
| Configuration menu | `features/menu/ui/AppMenuScreen.kt`, `navigation/SettingsScreens.kt` |
| Service list/editor reference | `features/speech/ui/SpeechServicesScreen.kt`, `SpeechEditor.kt` in the same directory; shared `ListScreenTemplate`, `EditorScreenTemplate`, item cards and selection components |
| Provider catalog | `shared/model/language/ModelType.kt`, `database/repositories/ModelRepository.kt`, `shared/subfeatures/modelpicker/` |
| API integration | `integrations/modelapis/ModelApiAdapterRegistry.kt`, provider-specific adapters and existing networking/authentication configuration |
| Chat composer | `features/home/chat/ui/input/ChatInputAreaUi.kt` (`UserInputArea`), `ChatInterface.kt`, `ChatScreen.kt`, `ChatBackend.kt` in chat UI |
| Message submission | `features/home/chat/logic/ChatViewModel.kt`, `logic/service/ChatMessageActions.kt`, `navigation/AppNavigation.kt`, `navigation/RemoteChatNavigation.kt` |
| Speech playback | `features/home/chat/logic/ChatSpeechCoordinator.kt`, `SpeechPlaybackPipeline.kt`, `integrations/speech/` |
| Preferences | `shared/model/preferences/AppPreferences.kt`, `database/preferences/AppPreferenceKeys.kt`, `AppPreferenceDecoding.kt`, `AppPreferencesRepository.kt`, `features/settings/logic/SettingsViewModel.kt`, `features/settings/ui/AppSettings.kt` |
| Persistence/wiring | `database/repositories/SpeechRepository.kt` and `database/room/` as storage patterns; `appwiring/AppContainer.kt`, `navigation/ConnectorScreens.kt` and `AppNavigation.kt` |

The current tree defines the STT model type and its display label, but no STT execution path was found in the inspected model API integrations. The Android manifest currently has no `RECORD_AUDIO` permission. The existing send/stop slot in `UserInputArea` is visible when `showStop || hasContent`, not only when a send is enabled. Use this actual visibility condition to avoid competing actions.

## Implementation status (2026-12-03)

The implementation checklist below records source-level work, not a device
acceptance certificate. The feature exists; do not reimplement it from this
plan. The catalog intentionally starts empty and requires explicit selection.
System STT uses engine-owned recognition segments; its endpoint timing cannot
be guaranteed and speech between segments may be missed. Provider STT captures
one bounded PCM utterance without those engine restarts.

## 3. Voice services configuration

### Screen and navigation

- [x] Add `Voice chat services` directly below `Speech synthesis services` in the existing configuration `ComponentGroup` in AppMenu. Add `onNavigateToVoice`, a `VOICE` destination, and register `VoiceServicesScreen` in the existing navigation host. Keep the TTS entry and route unchanged.
- [x] Implement `features/voice/ui/VoiceServicesScreen.kt` with the same visual and interaction conventions as `SpeechServicesScreen`: add, search, list/grid, selection indicator, edit, delete, reorder and service test. Keep grid/list preference independent of TTS. Use `VoiceServiceEditor` and the existing editor template, not a new local navigation stack.
- [x] Share generic UI primitives and extract only demonstrably common presentation if needed. Do not copy the entire TTS screen or make the STT feature depend on `features/speech`. Keep each feature's state, validation, repository, test operation and selected service separate.
- [x] Support two source types: `System STT` (Android's installed recognition service) and `Model Providers` (an existing configured STT model). The system option should identify the available recognition service where possible and respect Android's chosen default. Allow choosing another installed service only when discoverable and usable; do not assume all devices have one or that system recognition is offline.
- [x] For a provider service, reuse the shared model picker, scoped to `ModelType.SPEECH_TO_TEXT`; inspect its current text-generation filtering and extend via an explicit filter without changing other callers' defaults. Store provider ID and model ID, not a second copy of provider settings/credentials. Keep provider folders/search/identity behavior. Do not offer unsupported adapters as executable merely because a model is tagged STT.
- [x] Editor fields: name, optional icon consistent with other services, source, provider/model or system engine, optional recognition language (automatic/default when blank). Offer a microphone test that shows recognized text and errors, with no chat submission. Release test capture when leaving the editor and never run it concurrently with Voice mode.
- [x] Use neutral setup states for missing configuration, localized actionable errors for execution failures, English/Vietnamese strings, existing theme/AMOLED and Fluent UI icon conventions. No long help text in normal UI.

### Data and selection

- [x] Define a small `VoiceService` contract and source type in `shared/model/` because configuration, chat, storage and integrations consume them. Suggested fields: stable ID, name, icon, source, provider/model IDs, optional system service component, language, sort order. Do not add STT fields to `SpeechService` or reuse TTS engine enums.
- [x] Add Room entity/DAO and `VoiceRepository` using the existing repository conventions: load once, publish app-owned RAM state through explicit operations, persist through the ordered writer. Use a new schema migration from the actual current database version at implementation time; preserve all existing schema history and data.
- [x] Wire one repository via `AppContainer`. Keep a separate selected voice service ID in preferences. Seed a default System STT service for new and existing installations only if appropriate, idempotently; do not re-create a service the user deleted. If the selected service/model/provider is removed or becomes invalid, stop using it, show a neutral selection state and require an available selection (no silent switch to a paid/cloud service).
- [x] Include voice service data and preferences in the existing backup/export/import/restore flows (`features/appdata/`), retaining compatibility with older backups that have no voice-service field. Validate missing provider references after restore. Never export microphone recordings or duplicate API secrets.

## 4. STT integration

- [x] Put non-UI recognition/recording implementations under `integrations/speech/` (or provider-specific code under `integrations/modelapis/` where appropriate). Expose a small cancellable recognition contract returning partial/final text, speech activity, completion and failure. No database or feature imports in integrations.
- [x] Implement Android `SpeechRecognizer` for system STT, with runtime microphone permission, recognition availability checks, required manifest package visibility for recognition services where applicable, correct main-thread/lifecycle ownership and explicit cancel/destroy. Use system speech activity/end-of-speech signals where supported. Handle engines that end an utterance automatically or do not emit partial results; restart only as needed while active, with bounded retry/backoff for transient failures. Do not assume the platform recognizer supports indefinite continuous sessions or a guaranteed custom silence timeout.
- [x] Implement provider STT through actual supported transcription contracts (initial target: verified OpenAI-compatible audio transcription endpoint where supported). Inspect the configured API types, endpoints, authentication and networking helpers before implementation; honor provider custom endpoint, headers, credential selection, proxy and cancellation. Do not route audio through an ordinary text generation adapter or assume all API types implement the same transcription endpoint.
- [x] For batch STT, use one foreground microphone capture session, lightweight local speech activity detection, a bounded buffer and an audio format accepted by the selected adapter. Keep capture off the UI thread; use short pre-roll/hangover as necessary to avoid clipping words, bound utterance length, discard pure silence, and transcribe each completed utterance once. Prefer platform APIs and small testable logic; no heavy VAD dependency without demonstrated need. Streaming recognition can be added only for adapters with an actual supported contract.
- [x] Request `RECORD_AUDIO` only on explicit Voice mode entry or service test. Handle denial, permanent denial, revoked permissions, absent recognizers, unavailable microphone, network errors, empty results, and interrupted/cancelled requests. Display an actionable error; never send an empty or fabricated transcript. System recognition may use the recognition provider's network services; provider STT uploads speech to the selected API. Do not log audio/transcripts/credentials unnecessarily; clean up temporary files on success, error and cancellation. No persistent raw audio history by default.

## 5. Voice mode in Chat InputArea

### Entry and layout

- [x] Add an icon-only Voice action immediately to the right of the model button in `UserInputArea`'s existing `actionButtons`. Derive send-slot visibility from the existing `showStop || hasContent` condition, including attachments and disabled-but-visible send controls. Show Voice only when enabled, the send/stop slot is hidden, and the composer is in a compatible normal text-chat state. Do not leave an empty slot when hidden.
- [x] Hide Voice while editing a message, using direct image/video generation, importing attachments, submitting, or generating a reply. Preserve existing send/stop behavior and one-line/multiline layout; account for the extra button width in the current sizing logic and share the same action group in both layout variants. Keep text drafts and attachments untouched.
- [x] Tapping Voice requests permission if needed, validates the selected service and current chat backend, dismisses the IME, and enters Voice mode only after successful prerequisites. If no valid service exists, offer a way to configure/select one rather than silently choosing a cloud service.
- [x] Replace the editable InputArea content with a voice-only presentation using the same backdrop/appearance and footer policies: listening indicator, optional read-only live transcript, processing/sending/reply status, and a persistent exit action. Do not render a manual text field, attachment/add controls, or trigger the keyboard from clipboard/IME events while active. The existing message list and ChatAppBar remain intact.
- [x] Back exits Voice mode (respecting existing sheet/dialog Back ownership), and explicit exit restores the regular composer without submitting unfinished speech. Use accessible descriptions and status semantics, not color alone. Keep animation lightweight and avoid a full-screen replacement chat UI.

### Session workflow

- [x] Own the state and timers in a chat-scoped coordinator under `features/home/chat/logic/` (for example `VoiceChatCoordinator`), not in recomposition or a separate chat engine. Inject recognition, clock/timer and existing submit callbacks so it can be tested without a real microphone. Expose read-only state to the UI.
- [x] Suggested states: inactive, starting, listening, awaiting silence, transcribing, submitting, awaiting reply, optionally playing reply, and recoverable error. Use a single session/job owner and per-utterance token to reject callbacks from cancelled sessions. Avoid multiple concurrent recognition/transcription/submission operations.
- [x] On entry, listen automatically without push-to-talk. Start/reset the silence timer on detected speech/end-of-speech activity; while speech continues, do not submit. When the user pauses for the configured delay, finalize the utterance, await a valid final transcript and automatically send once. Never append both partial and final results as separate text. If a system recognizer finalizes earlier than the delay, hold and merge subsequent recognized segments where possible until the silence window ends; document any recognizer limitations rather than pretending its endpointing is configurable. If speech resumes before the silence window ends, cancel the pending send and keep the utterance. Do not use network response latency as the silence clock.
- [x] Submit the recognized text through the existing normal chat callback (`ChatInterface` / `ChatBackend` / `onSendMessageWithSkill`), with no attachments or skill-creation side effect. Follow the active Local, Generative Server or OpenCode backend and its existing readiness checks, message persistence, tool loop, streaming and cancellation. Do not insert messages directly into Room, create parallel remote sessions, or change server protocols for STT. A rejected submit must retain the transcript as recoverable state; retry must be explicit when acceptance is uncertain to avoid duplicate messages.
- [x] For the first implementation, use half-duplex turns: stop listening when submitting or waiting for a reply, then resume automatically when the current reply and any voice playback finish. Never transcribe assistant audio. Do not start capture from unrelated chat events. If reply generation fails or is stopped, return to a recoverable listening/paused state only if the same Voice session remains active.
- [x] Proposed reply behavior: automatically read completed assistant replies in Voice mode using the existing selected Speech synthesis service and playback pipeline (honor existing per-chat TTS settings where applicable). Do not create another TTS client or change normal text-chat playback. If TTS is not available, retain normal text replies and continue STT; surface actual playback failures without deadlocking the session. Automatic playback is a proposed voice-conversation UX, not an explicit user requirement; keep it separable from STT acceptance criteria. No simultaneous speech/barge-in in this phase.
- [x] Scope capture and delayed submissions to the foreground chat and its exact runtime/conversation identity. On exit, navigation away, app background, runtime or conversation switch, disabling Voice mode, permission loss or service invalidation, cancel timers, recording, requests and stale callbacks; do not send buffered speech to a different chat. Retained navigation must not keep recording from a hidden chat. Configuration changes must not duplicate capture or submission; safely stop if ownership cannot be retained. Do not cancel an already accepted chat generation just because Voice mode exits (the existing stop action controls generation); stop any voice-mode-owned playback/capture.

## 6. App Settings and defaults

- [x] Add a Voice chat section to the Preferences tab of `AppSettings`, wired through `SettingsViewModel` and `navigation/SettingsScreens.kt`.
- [x] `Enable voice mode` (proposed default: true, but no microphone access until explicit entry). Turning it off removes the Voice action from InputArea immediately and ends an active Voice session safely. It does not delete voice services or disable normal TTS.
- [x] `Auto-send delay` in seconds (proposed default: 1.5 s; range 0.5–10 s; step 0.5 s). This is silence after speech, not time since entering Voice mode or duration of transcription. Show only when the feature is enabled, use existing number preference controls and validate/clamp persisted values. Keep delay global for predictable behavior; do not introduce per-service override unless requested.
- [x] Add stable preference keys/decoding/setters and include them in the existing preference restore path. Keep active mode, live transcript, microphone ownership and pending timers transient; never restore an active microphone session after process death. Keep the selected service and list/grid preference independent of TTS.

## 7. Implementation order and verification

1. Add the service model, storage/migration, repository, preferences and backup support. Add persistence/default/migration tests before wiring UI.
2. Add AppMenu route, service screen/editor, filtered picker and settings. Test selection, independent STT/TTS state, search, list/grid and localized controls.
3. Implement and test Android STT and provider transcription with fake recognizers and HTTP fixtures; add microphone permission and lifecycle handling. Verify actual endpoint compatibility; do not claim unsupported providers work.
4. Implement the voice coordinator with deterministic coroutine/clock tests for silence reset, final/partial aggregation, exactly-once send, empty results, errors, cancellation, stale events, identity changes and half-duplex sequencing.
5. Wire the common InputArea and existing backend submit path. Add Compose regressions for button placement/visibility (empty, typed, attachment-only, disabled send, generating, settings off), voice-only UI, exit/Back, IME restoration and retained navigation. Cover Local and both remote runtime submit paths; ensure neither media nor normal text chat behavior regresses.
6. Verify device behavior: grant/deny/revoke permission; absent/available system engine; real provider STT and failures; silence, resumed speech, long utterances and repeat turns; TTS echo prevention; background/foreground, rotation, changing chat/runtime and disabling Voice during a pending send. Test a supported real system recognizer because fake tests cannot establish platform endpoint timing.
7. Run `python3 scripts/check_maintenance.py`, then `./gradlew --offline :app:testDebugUnitTest :app:lintDebug` in a provisioned environment. Run relevant connected Android tests and inspect changed/untracked files. Update `app/maintenance.md` with the final ownership/test entry points. Do not commit, push, build an APK or add GitHub Actions without explicit authorization.

Suggested regression locations: `AppMenuScreenGroupUiTest`, `AppPreferencesSchemaTest`, `ChatScreenScenarioRegressionTest`, `ChatInterfaceTest`, `ProviderAdaptersTest`, `FullBackupRestoreResilienceTest`, plus focused new voice-service storage, STT adapter, and coordinator tests. Inspect current test names/contracts before modifying them.

## 8. Acceptance criteria

- Voice chat services sits immediately below Speech synthesis services, in the same group, with independent service selection and familiar UI.
- Both Android system STT and at least one verified provider STT adapter can recognize speech. The provider picker selects STT models from Model Providers, not TTS/chat models or hardcoded providers.
- Voice button is immediately right of the model button and never shares its visible slot with send/stop. Disabling Voice mode in App Settings hides it entirely.
- Entering Voice mode listens automatically, removes manual input, and submits a non-empty utterance exactly once after the configurable silence delay without a separate send tap. Speech resuming within the delay postpones submission where the recognition source supports it.
- Leaving Voice mode restores the ordinary composer; no later callback, timer or recording continues to submit speech. Voice submission follows the selected runtime's established message path.
- Existing TTS, model picker, chat input, attachments, generation, persistence, navigation and appearance behavior remain intact. No unrequested codebase cleanup or server changes.


## Implementation handoff

- Added the separate VoiceService model, Room migration 22 to 23, VoiceRepository, app wiring, preferences, backup/restore support and exported Room schema.
- Added the Voice Services route, configuration menu entry, list and editor with system engine selection, provider STT filtering, service test and English/Vietnamese UI resources.
- Added Android SpeechRecognizer and OpenAI-compatible batch transcription, bounded PCM capture, foreground microphone permission/lifecycle handling and serialized capture ownership.
- Added chat-scoped VoiceChatCoordinator/VoiceUtterance, shared composer integration, existing local/remote submit callbacks, reply playback reuse and explicit exit/retry. The service catalog starts empty; the user explicitly creates/selects a service instead of silently selecting a cloud or system recognizer.
- Added VoiceStorageTest, VoiceTranscriptionTest, VoiceChatCoordinatorTest and extended AppMenuScreenGroupUiTest.
- Provider support is deliberately limited to compatible OpenAI adapters, with HTTP and unauthenticated SOCKS proxy routing. Authenticated SOCKS is rejected rather than installing a process-global authenticator. System recognizer endpoint timing and audio thresholds vary by device; live microphone/remote runtime and TTS behavior still require device validation.
- The detailed checklist above records implemented source work; device acceptance and complete test coverage remain separate. No APK build, commit or push was authorized.

Verification: Kotlin application and unit-test compilation succeeded. 20 focused tests passed (VoiceChatCoordinatorTest 5, VoiceStorageTest 2, VoiceTranscriptionTest 3, AppMenuScreenGroupUiTest 3, ServerConnectionStorageTest 7). The full unit-test run was interrupted before completion; no full-suite result is claimed. The schema-21 server fixture now explicitly types its mixed SQL arguments and expects the current schema version 23. No Android device was connected.

Android lint was started alongside the focused tests but stopped during lintAnalyzeDebug before a new report was generated; lint is not certified. Remaining verification: ./gradlew --offline :app:testDebugUnitTest :app:lintDebug and connected-device microphone/runtime coverage.

## Manual review fixes (2026-12-02)

- Idle Android recognition segments restart without a retry prompt. A failed segment pauses with the confirmed preceding transcript intact; explicit Retry listens for the missing words, does not automatically submit the incomplete utterance, and never treats partial text as final.
- Provider capture completes at its bounded length rather than discarding the recording. A continuously spoken turn is finalized at 45 seconds; an already quiet turn can wait for the configured silence window, and excess trailing silence is trimmed from the WAV. Speech after the capture limit belongs to a later turn; this is not a continuous streaming STT implementation.
- Android endpoint duration hints are best-effort (short engine endpoint followed by the app-owned silence window). Engines may ignore the hints or introduce gaps while restarting; exact endpoint behavior requires connected-device testing.
- Voice reply waiting follows the active Runtime's busy/terminal state rather than a five-minute generation deadline. Playback completion now distinguishes successful, failed and explicitly stopped speech through the existing TTS pipeline; normal TTS callers retain their completion callback contract.
- Removed an identical duplicated Vietnamese provider_custom_endpoints string from lint_translations.xml because it blocked resource merging; retained the existing declaration in strings.xml.
- Verified Kotlin application and test compilation; 36 targeted Voice and speech tests passed (9 coordinator, 5 transcription, 2 storage, 7 TtsHelper, 6 playback pipeline, 7 synthesis). Added eight regression tests. Static maintenance checks passed (864 Kotlin source files, 13 extension files, 29 script tests), and all 255 previously dirty paths remain present. No APK build, commit or push. No connected Android device.

- Android lint was attempted in the same Gradle invocation; canceled during lintAnalyzeDebug before a fresh report was produced. Full lint remains unverified.

## Follow-up review (2026-12-03)

- Voice ownership now also follows the backend's explicit conversation-selection
  revision, including the permission prompt and the first accepted turn from a
  blank chat. Local uses its existing selection token; Generative Server uses
  the workspace generation; OpenCode increments its selection revision on
  directory load, conversation selection and new chat. A first-turn ID may be
  adopted only within the unchanged selection.
- Added regression cases for first-turn misbinding and selecting away/back
  between polling intervals.
- System recognition limitations are shown in the service editor (English and
  Vietnamese); no new engine, recorder or speculative RMS endpoint detector
  was introduced. Validate silence timing and restart gaps on an actual
  installed recognizer. Provider STT remains the alternative for a bounded
  continuous capture.
- Outstanding acceptance: connected microphone/permission/rotation/background,
  real Local/Generative Server/OpenCode turn and playback tests, and full
  Android test/lint verification. Source completion is not a claim these passed.

## Native segmented recognition (2026-12-03)

- Android 13+ now requests the official `EXTRA_SEGMENTED_SESSION` mode with
  the complete-silence extra. The existing engine endpoint hints and app-owned
  auto-send window remain separate; these hints are not guaranteed by Android.
- One native SpeechRecognizer request receives multiple final segments via
  `onSegmentResults`. The integration publishes confirmed text once, distinct
  from partials and the empty `onEndOfSegmentedSession` terminal marker. Chat
  accumulates confirmed results and waits for the terminal callback after
  stopping an active segmented request. The service-test probe displays the
  same confirmed text without duplicates.
- Explicit resumed speech cancels the send timer. A late final for the preceding
  segment does not stop a newer active speech interval. Engines that omit
  activity callbacks can restart the silence window on confirmed results.
  Recognition failure retains confirmed chat text and requires explicit retry;
  never promote an unfinished partial to a final.
- Pre-API-33 devices retain the regular recognition request. A modern engine
  that ignores the extra can complete through `onResults`; an early client
  error before readiness/speech retries once without the extra. Errors after
  capture begins are surfaced rather than silently restarting and losing audio.
  A recognizer is reused within a native segmented request; engines that end
  early still require the existing per-request restart.
- Retained main-thread lifecycle, the microphone mutex, cancellation/destruction,
  the 60-second request bound and 5-second stop bound. No new microphone
  backend, settings, dependencies, storage changes or minSdk increase.
- Added SystemRecognitionSessionTest (API 28/33 request and callback cases) and
  five coordinator regression cases covering segmented finalization, silence,
  delayed callbacks, failure recovery and early termination.
- Device acceptance is still required: engines can ignore segmented mode,
  deliver speech activity late or end the request early. No claim of gapless
  system recognition or exact endpoint timing. See
  https://developer.android.com/reference/android/speech/RecognizerIntent#EXTRA_SEGMENTED_SESSION
  and https://developer.android.com/reference/android/speech/RecognitionListener#onSegmentResults(android.os.Bundle).
