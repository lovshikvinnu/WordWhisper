# WordWhisper — M1 Project Structure and Component Boundaries

**Status:** Proposed (M1.2 planning specification; **no source files created**)  
**Architecture Baseline:** Aligned with [`docs/SYSTEM_ARCHITECTURE.md`](../SYSTEM_ARCHITECTURE.md) (v1.2).  
**Module Strategy:** **Single Gradle module (`:app`)** — package boundaries are mandatory; multi-module splitting is explicitly deferred until justified by scale or build-time pain.

---

## 1. Proposed Single-Module Package Layout

Base package (illustrative): `com.wordwhisper.app`

```text
app/src/main/java/com/wordwhisper/app/
├── WordWhisperApplication.kt         // Initializes AppContainer (NEVER starts mic/FGS)
├── di/
│   └── AppContainer.kt               // Manual constructor DI composition root (ADR-012)
├── core/
│   ├── model/                        // Pure Kotlin domain models & typed results (no Android imports)
│   │   ├── ReadingSession.kt
│   │   ├── SessionState.kt
│   │   ├── SessionEvent.kt
│   │   ├── SessionError.kt
│   │   ├── RecognitionEvent.kt
│   │   ├── DictionaryModels.kt
│   │   ├── SavedWord.kt
│   │   ├── SessionWordRecord.kt
│   │   └── PermissionSnapshot.kt
│   ├── database/                     // Room v1 schema, entities, DAOs, converters, migrations
│   │   ├── WordWhisperDatabase.kt
│   │   ├── entity/
│   │   ├── dao/
│   │   └── converter/
│   ├── network/                      // Placeholder boundary only in M1 (no HTTP client yet; M3)
│   └── preferences/                  // Optional DataStore wrapper (e.g., disclosure acknowledgement)
├── domain/                           // Pure Kotlin use cases & state machine (JVM-testable)
│   ├── session/
│   │   ├── SessionStateMachine.kt
│   │   └── SessionCoordinator.kt     // Event consumer, async lookup, persistence, dispatch
│   └── repository/                   // Repository & provider interfaces (pure Kotlin)
│       ├── DictionaryProvider.kt
│       ├── DictionaryCacheRepository.kt
│       ├── SavedVocabularyRepository.kt
│       └── SessionHistoryRepository.kt
├── data/                             // Room-backed repository implementations (no HTTP in M1)
│   ├── RoomDictionaryCacheRepository.kt
│   ├── RoomSavedVocabularyRepository.kt
│   └── RoomSessionHistoryRepository.kt
├── audio/                            // Interfaces only in M1 (Android AudioRecord impl in M2)
│   └── AudioInputSource.kt
├── recognition/                      // Interfaces/no-op stub only in M1 (no VAD/STT/network!)
│   ├── VoiceActivityDetector.kt
│   ├── SpeechRecognizer.kt
│   └── RecognitionPipeline.kt        // Emits Flow<RecognitionEvent> — NEVER calls network/DB
├── service/                          // Microphone FGS lifecycle & ongoing notice ONLY
│   ├── ReadingSessionService.kt      // Stub FGS in M1 (no STT/audio capture yet)
│   ├── NotificationChannels.kt       // Channel IDs & registration helper
│   ├── OngoingSessionNotification.kt // Ongoing mic notice (Pause & Stop actions only)
│   └── ServiceActionContract.kt      // Explicit internal action constants (no exported triggers)
├── presentation/                     // Pure UI/presentation routing contract
│   └── ResultPresenter.kt            // Interface only in M1 (overlay/result notif in M4)
└── feature/
    ├── session/                      // Compose Home/Session screen, ViewModel, permission rationale
    ├── notebook/                     // Minimal placeholder route (full UX in M6)
    └── settings/                     // Minimal placeholder route (disclosures / prefs)
```

> **Note:** Listing `.kt` filenames above describes the **proposed future M1 implementation structure only**. Zero `.kt` files exist in this planning PR.

---

## 2. Strict Component Responsibility Boundaries

| Component | Owns / Allowed | Explicitly Forbidden |
|---|---|---|
| **`ReadingSessionService`** (`service`) | Calling `startForeground()` promptly; holding active stub capture lifecycle (real `AudioRecord` in M2); reacting to Pause/Stop/interruption signals; cleaning up capture/buffers; removing ongoing notification on Pause/Stop. | **NO** dictionary networking/HTTP. **NO** Room writes directly (reports lifecycle events to coordinator). **NO** floating card/overlay UI. **NO** word-result notifications. **NO** `BOOT_COMPLETED` start. |
| **`RecognitionPipeline`** (`recognition`) | Local-only audio-to-event contract (no-op stub in M1; VAD/STT/validation/confidence/dedup in M2–M3). Emits typed `RecognitionEvent`s. | **NO** network calls. **NO** database writes. **NO** dictionary-based autocorrection. **NO** UI references. **NO** speaker-ID claims. |
| **`SessionCoordinator`** (`domain/session`) | Single source of truth (`StateFlow<SessionUiSnapshot>`); drives `SessionStateMachine`; consumes `RecognitionEvent`s; launches async cache-first dictionary lookups on its **own decoupled coroutine scope**; coordinates persistence via the three repositories; dispatches results to `ResultPresenter`. | Must **never** block Pause/Stop or `ReadingSessionService` teardown on a pending dictionary lookup job. Must **never** silently resume microphone capture. |
| **`DictionaryCacheRepository`** (`data`) | Reusable definition cache CRUD + `clearCache()`. | Must **never** delete saved vocabulary or session history. |
| **`SavedVocabularyRepository`** (`data`) | Explicitly user-saved word CRUD + offline search. | Must **never** delete session history or corrupt cached entries. |
| **`SessionHistoryRepository`** (`data`) | `ReadingSession` lifecycle persistence + `SessionWord` event log + session deletion. | Must **never** own reusable dictionary definitions or delete saved vocabulary. |
| **Compose UI (`feature/*`)** | Renders `StateFlow` snapshots, handles permission rationale dialogs, triggers explicit Start/Pause/Resume/Stop intents from visible `Activity`. | Never owns `AudioRecord`, STT engine, or `Service` lifecycle directly. |
| **`ResultPresenter`** (`presentation`) | In M1: no-op/in-app state sink. (In M4: routes screen-on overlay vs. screen-off notification vs. local-save-only under `POST_NOTIFICATIONS` denial.) | Never wakes display; never uses TTS; never runs inside `ReadingSessionService` as coupled UI logic. |

---

## 3. Component Communication & Decoupling Diagram

```text
  [Compose UI (Visible Activity)]
        |  user intents: Start / Pause / Resume / Stop
        v
  [SessionCoordinator] <------------------------------ [ReadingSessionService]
    |   ^    |   |                                       (mic FGS — stub in M1)
    |   |    |   +---(start/stop commands)------------->  - startForeground()
    |   |    |                                            - ongoing Pause/Stop notice
    |   |    +---(async, SEPARATE lookupScope)---+        - capture/buffer cleanup
    |   |                                        |        - NO HTTP / NO Result UI
    |   | (Flow<RecognitionEvent>)               v
    |   +---- [RecognitionPipeline]     [DictionaryProvider]
    |           (stub in M1;             (interface only in M1;
    |            local-only, no HTTP)     HTTP adapter in M3)
    |
    +---> [DictionaryCacheRepository]   (reusable definitions)
    +---> [SavedVocabularyRepository]   (user bookmarks + snapshot)
    +---> [SessionHistoryRepository]    (sessions + word events)
    +---> [ResultPresenter]             (in-app state in M1; overlay/notif in M4)
```

### Non-Blocking Pause / Stop Rule (Key Architectural Invariant)

1. `SessionCoordinator` maintains **two distinct coroutine scopes/supervisors**:
   - `lifecycleScope`: handles serialized state transitions (`Mutex`/single-threaded dispatcher) and service start/pause/stop commands.
   - `lookupScope`: handles asynchronous dictionary lookup jobs (stubbed in M1, live HTTPS in M3).
2. On **Pause** or **Stop**, `lifecycleScope` **immediately**:
   - invokes service/capture teardown (`AudioRecord` stop/release + buffer clear in M2; stub teardown in M1),
   - calls `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`, and
   - persists `PAUSED` or `STOPPED`.
3. In-flight jobs in `lookupScope` are cancelled (`lookupScope.coroutineContext.cancelChildren()`) or left to complete harmlessly — they are **never `join()`ed on the Pause/Stop path**. A hung DNS/HTTP call therefore adds **0 ms** of blocking delay to microphone release!

---

## 4. Representative Interface Contracts (Logical Design — Not Source Code)

```text
// domain/repository/DictionaryProvider.kt (interface only in M1; HTTP impl in M3)
interface DictionaryProvider {
    val providerId: String
    suspend fun lookup(normalizedWord: String): ProviderResult
}

// recognition/RecognitionPipeline.kt (stub in M1; local VAD/STT in M2–M3)
interface RecognitionPipeline {
    val events: Flow<RecognitionEvent>
    suspend fun start()
    suspend fun stopAndClearBuffers()   // MUST zero/discard transient audio buffers
}

// domain/session/SessionCoordinator.kt
interface SessionCoordinator {
    val uiState: StateFlow<SessionSnapshot>
    suspend fun requestStart(permissions: PermissionSnapshot)
    suspend fun requestPause()          // Never awaits lookupScope
    suspend fun requestResume(permissions: PermissionSnapshot) // Visible Activity only
    suspend fun requestStop()           // Idempotent; never awaits lookupScope
    fun onServiceEvent(event: ServiceLifecycleEvent)
}

// presentation/ResultPresenter.kt (in-app sink in M1; overlay/notif router in M4)
interface ResultPresenter {
    suspend fun present(result: AcceptedWordResult, context: PresentationContext)
    fun clearActivePresentation()
}
```

---

## 5. Dependency Direction Rule & Anti-Patterns Prohibited

- `feature/*` → `domain/*` → `core/model/*`
- `data/*` → `domain/repository/*` + `core/database/*` + `core/model/*`
- `service/*` → `core/model/*` + `recognition/*` (interface) + callback/event sink into `SessionCoordinator`
- **`core/model/*` and `domain/*` must contain zero `android.*` imports**, keeping business logic and `SessionStateMachine` 100% JVM unit-testable.
- **No circular dependencies** between `service` and `SessionCoordinator`: `ReadingSessionService` emits typed `ServiceLifecycleEvent`s (`Started`, `StartFailed`, `PauseRequested`, `StopRequested`, `PermissionRevoked`, `CaptureSilenced`, `Destroyed`) rather than calling repositories or HTTP clients.
- **No premature abstraction:** One `:app` module, one `AppContainer`, direct constructor injection, zero EventBus/reflection magic.

---

## 6. Why Single-Module Over Multi-Module for M1

- **Pros:** Zero inter-module Gradle script duplication, faster initial setup, straightforward Room/KSP/Compose wiring, easier code review in early milestones.
- **Cons:** Package boundaries are enforced by discipline/code review rather than compiler visibility across Gradle modules.
- **Revisit trigger:** Split into `:core:model`, `:core:database`, `:feature:*` only if clean-build times or contributor count justify it post-M3.
