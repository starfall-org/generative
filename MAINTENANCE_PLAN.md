# Maintenance plan

Goal: make small, safe changes possible for maintainers and agents with limited context, without changing the app's behavior or introducing new architecture.

## Sequence

- [x] Establish a baseline: preserve unrelated working-tree edits; record architecture checks and existing hotspots.
- [x] Improve discovery: a concise starting guide in AGENTS.md and a capability-to-source/test map under app/.
- [x] Make existing architecture rules executable: catch upward dependencies and missing boundaries, with offline regression tests and one local command for static validation.
- [x] Split multi-responsibility Room DAO source into files named after their interfaces; regroup generic and phase-numbered entity files by responsibility. Preserve packages, declarations, SQL and schema.
- [ ] Verify declaration equivalence, static checks, and available Android lint/unit tests; report blocked or failing checks without hiding them.
- [x] Review the ten planned hotspots and extract cohesive responsibilities while retaining the current state owners and public contracts.

## Baseline

At the start of this pass (2026-12-02), HEAD was `b82ec2fd` with 93 pre-existing changed/untracked entries. Both import-boundary checks passed. Main Kotlin sources totaled about 109,260 lines across 810 files; 33 files exceeded 500 lines. The existing modifications were not reverted or staged. Static rules added in this pass found no current violations.

## Constraints

No UI redesign, new framework, dependencies, schema changes, protocol changes, or wholesale rewrites. Do not revert existing edits. Do not commit/push/build an APK without authorization. The 500-line target is a guide, not a reason to fragment cohesive code.

## Completed changes and scope

- The source/test map identifies 60 existing test files; their names were checked against the repository.
- Seven DAO interfaces were moved into named files; 24 Room entity declarations were regrouped by domain. All declarations were compared against HEAD and matched exactly, except surrounding whitespace. Package names, Room schema history and migration SQL were not changed.
- The offline runner checks all application import boundaries currently encoded, standalone extensions, script regressions and tracked-diff whitespace. It is not a Kotlin parser or an Android test substitute.

## Verification results (2026-12-02)

- Static maintenance checks passed: 821 Kotlin sources, 13 extension files, 29 Python tests, tracked diff whitespace. Newly created maintenance files were also checked separately.
- Room declarations match HEAD; schema snapshots unchanged.
- Kotlin and Room KSP compilation succeeded. All 1,775 Android unit tests passed (334 test classes, no errors, failures or skips).
- Android lint was started but canceled during `:app:lintAnalyzeDebug` after the combined Gradle run exceeded eight minutes. No fresh lint report was produced; run `./gradlew --offline :app:lintDebug` to complete the remaining check. No APK assembled, no device tests, no commit or push.

## Second pass: source refactoring

The original hotspot files were reduced from 7,401 to 6,231 lines. This is a reduction in the size of the files a maintainer must read, not a claim that total application source lines decreased. Moved code stays in the owning layer and package.

| Original owner | Extracted responsibility / entry point |
| --- | --- |
| AppPreferencesRepository | AppPreferenceKeys, AppPreferenceDecoding, AppPreferenceMigrations |
| ToolChatViewModel | RemoteToolDefinitions, ToolResultMapping, ToolTurnHistory; configured media dispatch now belongs to the existing ToolMediaGenerationService |
| ChatViewModel | ChatGenerationRegistry (one registry of per-conversation instances and observers), ChatStateMapping |
| ChatGeneration | ChatGenerationResponse (response/version mapping and tool logging) |
| ChatConversationCoordinator | ConversationWriteBarrier (write admission, serialization and restore synchronization) |
| RemoteWorkspace | RemoteMessageEdits, RemoteWorkspaceCache (owner-scoped access with cancellation preserved) |
| ModelRepository | ProviderCatalogState (RAM-only catalog ordering and merge operations) |
| ConversationRepository | ConversationStorageReader, ConversationStorageMapping (read/chunk/convert only; writes and transaction ownership remain in the repository) |
| AppNavigation | RuntimeProfileBinding (credential identity and connection readiness) |
| ChatInputAreaUi | ChatClipboardListener (clipboard image import using the existing coroutine scope) |

The extracted responsibilities do not introduce another ViewModel, database, runtime session or navigation host. The original repository retains storage ownership, the chat coordinator retains selection and queue ownership, and the original input composable retains the composer draft. No GitHub Actions changes.

## Regression checks by ownership

1. AppPreferencesRepository: preserve one DataStore owner, durable key strings, defaults, `ImmediateState` and migration order. Verify AppPreferencesSchemaTest, AppLanguageSelectionTest and MigratedStringPreferencesTest.
2. ToolChatViewModel and ChatViewModel: preserve tool dispatch, per-conversation generation, cancellation and history replay. Do not add another ViewModel or duplicate state owner. Verify ToolRuntimeTest, ToolChatIntegrationTest, ChatViewModelSelectionTest and ChatStreamRetentionTest.
3. ChatGeneration and ChatConversationCoordinator: preserve stream completion, cancellation, errors, retry and write/restore admission. Verify ChatGenerationTest, ChatScreenScenarioRegressionTest and ConversationIncrementalPersistenceTest.
4. RemoteWorkspace: preserve local/Generative Server/OpenCode boundaries, session identity, cache and completion behavior. Reuse protocol adapters; do not implement remote event normalization in UI. Verify RemoteWorkspaceTest, OpenCodeWorkspaceTest, RemoteConversationCacheTest and GenerativeServerSessionsTest.
5. AppNavigation and ChatInputAreaUi: keep one navigation host and preserve IME composition, retained state, clipboard grants and Back ownership. Verify HomeNavigationGestureUiTest, AppSheetAnchorsTest and ChatScreenScenarioRegressionTest.
6. ModelRepository and ConversationRepository: keep RAM-first updates, serial persistence and payload chunking intact. Do not change Room schema merely to reorganize code. Verify ProviderDatabaseConflictTest, ConversationIncrementalPersistenceTest, ConversationDeletionIntegrityTest and ToolPayloadCacheTest.

Do not consider a file unfinished only because it exceeds 500 lines. Further splitting must improve actual ownership and be supported by tests. In particular, the tool execution loop, navigation graph, composer rendering, runtime stream state machine, and preference write methods should not be mechanically fragmented or given additional state owners merely to satisfy the soft size target.

## Second-pass verification

- Static maintenance checks: passed (838 main Kotlin sources, 13 extension files, 29 Python tests).
- Kotlin/Room KSP and Android unit-test compilation passed. Full Android unit-test run: 1,774 of 1,775 passed; one failure in `ContextUsageFlowTest` at the immediate database reload after `busy` became false.
- Corrected the test to await the existing `ChatGeneration.awaitPersistence()` before reloading, without changing production completion or persistence semantics. Focused rerun passed (1 test, 0 failures/errors/skips). The full suite was not rerun after the test-only correction. The combined Gradle command was canceled during lint model generation after focused testing completed; lint remains unverified.
- All 63 preference key declarations match the original. Room schema snapshots and GitHub Actions are unchanged. No APK assembled, device tests, commit or push.

## Follow-up risk review (2026-12-03)

- Fixed application Room singleton initialization by checking the instance again
  while holding the existing lock; added a concurrent-caller regression test.
  No schema or migration changes in this follow-up.
- Fixed Voice ownership across conversation-selection changes using existing
  Local/Generative Server revision tokens and an OpenCode selection revision.
  See PLAN.md for the first-turn and device acceptance details.
- Bounded SSH STDIO frame read/write waits to 30 seconds, matching the existing
  TCP and WebSocket frame timeout; cancellation closes the leased exec stream.
  Added shared framed-transport tests for cancellation, reconnect/authentication
  and non-replay of ambiguous writes.
- Checked the sibling Generative Server source and client API contract: protocol
  5, TLS 1.3 TCP with SHA-256 leaf certificate fingerprint, HTTPS/WSS with SPKI
  pin, four-byte big-endian framing and 4 MiB limit, SSH enrollment and cursor
  polling. No server source changes were made. Live TLS/SSH/mobile interoperability
  is still unverified; do not weaken trust checks to get a connection working.
- Proxy Configuration now states the local OpenAI-compatible transport scope and
  unauthenticated SOCKS5 limitation. Preserve authenticated SOCKS5 settings for
  server-side adapters that negotiate support; do not silently discard them.
- User excluded the P0 full-suite/lint rerun. The original verification checkbox
  remains open; do not infer a clean full run from focused/static checks.

- Follow-up verification: offline maintenance checks passed (870 main Kotlin files, 13 extension files, 29 script tests); tracked diff whitespace passed. The bounded focused Gradle run reached compileDebugKotlin but timed out before unit-test results; no fresh Android test or lint success is claimed. ADB listed no device.
