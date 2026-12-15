# Maintenance entry points

Read [AGENTS.md](../AGENTS.md) for mandatory rules and [architecture.md](architecture.md) for design. This is a lookup map, not a second architecture specification. Follow actual callers when a name or path changes.

## Find the owner before editing

Paths below are relative to `app/src/main/kotlin/org/starfall/generative/`. Tests named below are under `app/src/test/java/org/starfall/generative/` unless otherwise indicated. Search for the class or file name rather than reading the entire project.

| Task | Start with | Relevant existing tests |
| --- | --- | --- |
| Chat send, stream, retry, cancellation | `features/home/chat/logic/ChatViewModel.kt`, `ChatGeneration.kt` in the same directory, `logic/service/ChatMessageActions.kt`; `ChatGenerationRegistry.kt` owns active generations, `ChatGenerationResponse.kt` maps responses | ChatGenerationTest, ChatStreamRetentionTest, ChatScreenScenarioRegressionTest |
| Chat UI, scrolling, composer, Back | `features/home/chat/ui/ChatScreen.kt`, `ChatInterface.kt`, `ChatMessageList.kt`, `input/` (clipboard import in `ChatClipboardListener.kt`) | ChatInterfaceTest, ChatOpeningScrollTest, ChatSentMessageScrollTest, ChatStreamingScrollPerformanceRegressionTest, HomeNavigationGestureUiTest |
| Markdown streaming/rendering | `features/home/chat/logic/markdown/`, `features/home/chat/ui/markdown/` | MarkdownRenderWorkTest, PersistentMarkdownAstCacheTest, StableMarkdownPrefixTest, StreamingMarkdownPreparationTest |
| Chat persistence and tool payloads | `database/repositories/ConversationRepository.kt`, `ConversationSaveJournal.kt`, `ToolPayloadStorage.kt` in the same directory; `database/room/dao/ConversationDao.kt`; `ConversationStorageReader.kt` / `ConversationStorageMapping.kt` in repositories; `features/home/chat/logic/service/ConversationWriteBarrier.kt` for restore/write admission | ConversationIncrementalPersistenceTest, ConversationSaveJournalTest, ConversationDeletionIntegrityTest, ToolPayloadCacheTest |
| Summary and context | `features/home/chat/logic/ConversationSummaryCoordinator.kt`, `ContextWindowLogic.kt`, `logic/service/ChatModelContextCoordinator.kt` | ConversationSummaryGenerationTest, ConversationContextUsageStorageTest, ConversationContextUsageMigrationTest |
| Model Providers and picker | `features/providers/`, `shared/subfeatures/modelpicker/`, `database/repositories/ModelRepository.kt`, `ProviderCatalogState.kt` in the same directory | ProviderImportTest, ProviderDatabaseConflictTest, ProviderFolderExpansionTest, ModelPickerSelectionVisibilityTest |
| Provider API adapters | `integrations/modelapis/AiService.kt`, `ModelApiAdapterRegistry.kt`, provider-specific packages | ProviderAdaptersTest, ProviderTokenUsageTest, DeviceCodeProvidersContractTest |
| Runtime configuration and catalog | `features/serverconnection/ui/ServerRuntimeScreen.kt`, `ServerRuntimeEditor.kt` in the same directory, `navigation/RuntimeScreens.kt`, `navigation/ServerCatalogDestination.kt` | ServerConnectionStorageTest, ServerConnectionProgramUiTest, ServerConnectionMenuTest |
| Runtime chat and workspaces | `features/home/chat/logic/remote/`, `navigation/RemoteChatNavigation.kt`, `integrations/generativeserver/`, `integrations/opencode/`; `RemoteWorkspaceCache.kt` / `RemoteMessageEdits.kt` in remote logic | RemoteWorkspaceTest, OpenCodeWorkspaceTest, RemoteConversationCacheTest, ChatWorkspaceStateTest |
| Generative Server protocol | `integrations/generativeserver/GenerativeServerProtocol.kt`, `GenerativeServerSessions.kt`, `ServerProviderOptions.kt`, `GenerativeServerMobileProvider.kt` in the same directory | GenerativeServerProtocolTest, GenerativeServerSessionsTest, GenerativeServerMobileProviderTest, GenerativeServerDataTransportTest, GenerativeServerSshTransportTest |
| OpenCode protocol | `integrations/opencode/OpenCodeApi.kt`, `OpenCodeChat.kt`, `OpenCodeReplyEvents.kt`, `OpenCodeProviderConfig.kt` in the same directory | OpenCodeApiTest, OpenCodeAuthenticationTest, OpenCodeProviderConfigTest |
| MCP and tool execution | `features/mcp/`, `integrations/mcp/`, `features/home/chat/logic/tool/` (history replay in `ToolTurnHistory.kt`, machine schemas in `RemoteToolDefinitions.kt`); configured media dispatch in `features/home/shared/logic/ToolMediaGenerationService.kt` | McpToolLoopTest, McpTransportCompatibilityTest, ToolRuntimeTest, ToolChatIntegrationTest |
| SSH, SFTP and terminal | `features/machines/`, `integrations/remote/`, `shared/subfeatures/terminal/` | RemoteMachineTest, RemoteIdentityPermissionsTest, RemoteTerminalInputTest, RemoteTerminalBackgroundTest |
| Speech (reached via App Menu → Accessibility, `features/menu/ui/AccessibilityMenuScreen.kt`) | `features/speech/`, `integrations/speech/`, `features/home/chat/logic/SpeechPlaybackPipeline.kt` | SpeechPlaybackPipelineTest, SpeechSynthesisTest, SpeechChunksTest |
| Voice chat / STT | `features/voice/`, `integrations/speech/VoiceRecognition.kt`, `database/repositories/VoiceRepository.kt`, `features/home/chat/logic/VoiceChatCoordinator.kt`, `VoiceUtterance.kt`, `features/home/chat/ui/input/VoiceInputArea.kt`, `navigation/VoiceChatNavigation.kt` | VoiceStorageTest, VoiceTranscriptionTest, VoiceChatCoordinatorTest, SystemRecognitionSessionTest, AppMenuScreenGroupUiTest, AccessibilityMenuScreenTest |
| Settings and preferences | `features/settings/logic/SettingsViewModel.kt`, `shared/model/preferences/`, `database/preferences/AppPreferencesRepository.kt`, `AppPreferenceKeys.kt`, `AppPreferenceDecoding.kt`, `AppPreferenceValueRules.kt`, and `AppPreferenceMigrations.kt` in the same directory, `shared/state/preferences/` | AppPreferencesSchemaTest, AppLanguageSelectionTest, MigratedStringPreferencesTest |
| Appearance, shared UI and inputs | `shared/ui/theme/`, `shared/ui/screens/`, `shared/ui/dialogs/`, `shared/ui/sheets/`, `shared/ui/inputs/` | AppSheetAnchorsTest, UserProfileBackgroundTransparencyTest, InputAreaAppearanceTest |
| Backup, restore, migration | `features/appdata/logic/AppDataTransferService.kt`, `database/room/migrations/`, `app/schemas/` (repository-relative) | FullBackupRestoreResilienceTest, ZipAppDataTransferTest, LegacyAppDataImportTest, AppDatabaseSingletonTest |
| App navigation and dependency wiring | `navigation/AppNavigation.kt`, `navigation/RuntimeProfileBinding.kt`, related route-group files in `navigation/`, `appwiring/AppContainer.kt` | BrowserScreenNavigationTest, HomeNavigationGestureUiTest, ChatWorkspaceStateTest |

## Server Runtime MCP compatibility

The Generative Server contract in `~/generative-server/docs/client-api-surface.md`
currently advertises `chat_features.mcp_runtime_sources.generation_tool_loop: false`;
`internal/chatsession/run.go` rejects nonempty `mcpSources` during generation.
The device-local `allowLocalMcpConnectors` preference is independent of provider
selection, defaults to false and is not a runtime grant. The editor remains
disabled until generation support and the transient handoff are implemented
together. Explicit tool RPCs and catalog imports are not substitutes.

When a generation contract is available, negotiate support for both provider
sources, preserve local connector IDs with the `local:` prefix in grants,
settings and profile access, and carry only the selected connectors and
credentials in the transient runtime configuration. Reconfiguration must
remove local entries when the preference is off; never persist them on the
server through automatic imports. Preserve permissions, enabled states and
parameter overrides. Leave OpenCode and local chat paths unchanged.

## Voice ownership and transport limits

Voice may adopt the first generated conversation ID only while both the runtime
identity and backend selection revision remain unchanged. Local's selection
token and Generative Server's workspace generation already exist. OpenCode
owns its selection revision. `ChatViewModel.localVoiceRuntime()` and
`RemoteWorkspace.voiceRuntime()` expose readiness to the navigation layer.
Do not replace the revisions with polling only of the
conversation ID. System SpeechRecognizer endpointing/restart gaps depend on
the installed engine. API 33+ requests segmented recognition; the native
listener publishes confirmed segments separately from the terminal result.
Chat owns the send timer and retains confirmed segments on failure. Never
send a partial or restart an active segmented request for each segment result.
Older engines, ignored extras and early mode rejection use regular recognition;
provider STT remains the bounded continuous-capture alternative.

The framed Server transport owns authentication, serialized exchange,
cancellation and frame bounds. A failed or cancelled RPC must close its
connection; an ambiguous write must never be replayed. Only read-only event
polling reconnects automatically from the last cursor. Keep the current trust
and pairing boundaries (TCP/STDIO versus HTTP/WS).

## Follow the data flow

- UI event → feature state holder/coordinator → repository or integration → explicit state update → Compose renders. Do not implement network or persistence logic in a composable.
- Room-backed data: app-owned in-memory state → serial persistence; Room is not a reactive source of UI refresh. Keep `shared/state/ImmediateState.kt` and repository contracts intact.
- Remote chat: selected runtime → workspace/session identity → protocol adapter → streamed events → final state/cache. Do not mix local conversation IDs with remote session IDs. Inspect event completion before changing UI to fix a missing completed message.
- Preferences: model in `shared/model/preferences/` → repository in `database/preferences/` → application-owned preference state. Keep the DataStore owner, durable key strings and migration semantics.
- Provider/MCP reuse: share UI components, not feature state or credentials. Keep local and remote ownership explicit.

## Safe editing loop

1. Run `git status --short`. Preserve existing changes. Find the implementation and its callers (`git grep -n 'SymbolName'`).
2. Read the relevant architecture rule and tests. For bugs, identify the failing invariant before editing. Never add a parallel implementation just to bypass the owner.
3. Make one focused change. Preserve persisted keys, protocol fields, cancellation, and UI behavior unless requested otherwise. Add a regression test for changed behavior.
4. Run the quick check below. Review `git diff --stat` and the actual diff, including newly created files.
5. Run Android checks when the toolchain is available. Report what passed, failed, or was not run. No commit, push, or APK build without permission.

## Verification commands

From the repository root (Python 3.10+ and Git, no Android SDK required):

```sh
python3 scripts/check_maintenance.py
```

This runs import-boundary checks, extension checks, offline script tests and tracked-diff whitespace checks. It does not compile Kotlin, verify all architecture rules, or check untracked-file whitespace. Inspect newly created files separately.

On a provisioned Android environment:

```sh
./gradlew --offline :app:testDebugUnitTest :app:lintDebug
# Example of a focused unit-test run:
./gradlew --offline :app:testDebugUnitTest --tests '*ConversationIncrementalPersistenceTest'
```

Omit `--offline` only when dependency access is permitted and necessary. See [CONTRIBUTING.md](../CONTRIBUTING.md) for toolchain setup. Use a connected device for lifecycle/Back/rotation/IME behavior when appropriate. Static checks alone are not evidence of working Android behavior.

## High-risk invariants

Do not change these accidentally while cleaning up: schema history, encryption aliases, durable preferences, backup compatibility, ordered persistence, tool payload chunking, coroutine cancellation, runtime session identity, protocol negotiation, navigation Back ownership, Compose input composition, and theme/appearance policy. See [MAINTENANCE_PLAN.md](../MAINTENANCE_PLAN.md) for remaining refactoring priorities. Update this map when ownership changes.
