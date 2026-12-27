# WordWhisper — M1 Project Structure and Component Boundaries

**Status:** Proposed (M1.2 planning specification; **no source files created**)  
**Architecture Baseline:** Aligned with [`docs/SYSTEM_ARCHITECTURE.md`](../SYSTEM_ARCHITECTURE.md) (v1.2).  
**Module Strategy:** **Single Gradle module (`:app`)** — package boundaries are mandatory; multi-module splitting is deferred until justified.

---

## 1. Proposed Single-Module Package Layout

Base package (illustrative): `com.wordwhisper.app`

```text
app/src/main/java/com/wordwhisper/app/
├── WordWhisperApplication.kt         // Initializes AppContainer (NEVER starts mic/FGS)
├── di/
│   └── AppContainer.kt               // Manual constructor DI composition root (ADR-012)
├── core/
│   ├── model/                        // Pure Kotlin domain models & typed events (no Android imports)
│   │   ├── ReadingSession.kt
│   │   ├── SessionState.kt
│   │   ├── SessionError.kt
│   │   ├── RecognitionEvent.kt
│   │   ├── ServiceLifecycleEvent.kt  // Typed events emitted by ReadingSessionService
│   │   ├── DictionaryModels.kt
│   │   ├── SavedWord.kt
│   │   ├── SessionWordRecord.kt
│   │   └── PermissionSnapshot.kt
│   ├── database/                     // Room v1 schema, entities, DAOs, converters, migrations
│   │   ├── WordWhisperDatabase.kt
│   │   ├── entity/
│   │   ├── dao/
│   │   └── converter/
│   ├── network/                      // Placeholder boundary only in M1 (no HTTP client; M3)
│   └── preferences/                  // Optional DataStore wrapper (deferred unless needed)
├── domain/                           // Pure Kotlin use cases, contracts & state machine (JVM-testable)
│   ├── session/
│   │   ├── SessionStateMachine.kt
│   │   ├── SessionServiceController.kt // Abstraction for sending Start/Pause/Stop commands to FGS
│   │   └── SessionCoordinator.kt       // Event consumer, async lookup, persistence, dispatch
│   └── repository/                     // Pure Kotlin repository & provider interfaces
│       ├── DictionaryProvider.kt
│       ├── DictionaryCacheRepository.kt
│       ├── SavedVocabularyRepository.kt
│       └── SessionHistoryRepository.kt
├── data/                             // Room-backed repository implementations (no HTTP in M1)
│   ├── RoomDictionaryCacheRepository.kt
│   ├── RoomSavedVocabularyRepository.kt
│   └── RoomSessionHistoryRepository.kt
├── audio/                            // Interface only in M1 (Android AudioRecord impl in M2)
│   └── AudioInputSource.kt
├── recognition/                      // Interfaces/no-op stub only in M1 (no VAD/STT/network!)
│   ├── VoiceActivityDetector.kt
│   ├── SpeechRecognizer.kt
│   └── RecognitionPipeline.kt        // Emits Flow<RecognitionEvent> — NEVER calls network/DB
├── service/                          // Microphone FGS lifecycle & ongoing notice ONLY
│   ├── ReadingSessionService.kt      // Owns its own startForeground / stopForeground / stopSelf
│   ├── AndroidSessionServiceController.kt // Implements SessionServiceController via Intents
│   ├── NotificationChannels.kt       // Channel IDs & registration helper
│   ├── OngoingSessionNotification.kt // Ongoing mic notice (Pause & Stop actions only)
│   └── ServiceActionContract.kt      // Explicit internal action/extra constants
├── presentation/                     // Pure UI/presentation routing contract
│   └── ResultPresenter.kt            // Interface only in M1 (overlay/result notif in M4)
└── feature/
    ├── session/                      // Compose Home/Session screen, ViewModel, permission rationale
    ├── notebook/                     // Minimal placeholder route (full UX in M6)
    └── settings/                     // Minimal placeholder route (disclosures / prefs)
```

> **Note:** Listing `.kt` filenames describes the **proposed future M1 structure only**. Zero `.kt` files exist in this planning PR.

---

## 2. Strict Component Responsibility Boundaries

| Component | Owns / Allowed | Explicitly Forbidden |
|---|---|---|
| **`ReadingSessionService`** (`service`) | **Exclusively owns** its own `ServiceCompat.startForeground()`, `stopForeground(STOP_FOREGROUND_REMOVE)`, `stopSelfResult(startId)` (generic `stopSelf()` is prohibited for attempt teardown), serialized single-lane command queue (`serviceCommandChannel`), capture/buffer cleanup via **generation-scoped non-blocking `AtomicReference` CAS `CaptureResourceReleaser` instances** (`activeReleaser.release()`, plus `recognitionPipeline.stopAndClearBuffers(generation)` / `emergencyClearBuffersSync(generation)`), and ongoing notification (Pause & Stop actions). Delivers typed `ServiceLifecycleEvent`s via **`submitServiceEvent(...)`** (backed by `Channel.UNLIMITED`). | **NO** dictionary networking/HTTP. **NO** Room/DAO/repository writes. **NO** floating card/overlay UI. **NO** word-result notifications. **NO** `BOOT_COMPLETED` start. |
| **`AndroidSessionServiceController`** (`service`) | Thin command adapter implementing `SessionServiceController`. Wraps `ContextCompat.startForegroundService(...)` in `try/catch` (catching caller-site `SecurityException` / `ForegroundServiceStartNotAllowedException`) and sends internal `ACTION_PAUSE` / `ACTION_STOP` intents carrying `(sessionId, attemptId, attemptSeq)`. | Must **never** call `stopForeground()`, `stopSelf()`, or `stopSelfResult()` itself, never persist DB state, and never hold a direct reference to a `Service` instance. |
| **`RecognitionPipeline`** (`recognition`) | Local-only audio-to-event contract (no-op stub in M1; VAD/STT/validation/confidence/dedup in M2–M3). Emits typed `RecognitionEvent`s. Supports **generation-scoped** capture handles (`start(generation)`, `stopAndClearBuffers(generation)`, `emergencyClearBuffersSync(generation)`) backed by one **non-blocking `AtomicReference` CAS `CaptureResourceReleaser` per `AttemptIdentity`** — never a single global mutable releaser! Stale cleanup can never release a newer attempt's resources. | **NO** network calls. **NO** database writes. **NO** dictionary-based autocorrection. **NO** UI references. **NO** speaker-ID claims. |
| **`SessionCoordinator`** (`domain/session`) | Single source of truth (`StateFlow<SessionSnapshot>`); allocates monotonic `attemptSeq: Long` (`AtomicLong` per process); serializes `startSession(...)` dispatches under `commandDispatchMutex`; tracks `activeAttemptDispatchState` (`PENDING_DISPATCH` / `DISPATCHED`) to block `T15` before `A1`'s initial dispatch; drives `SessionStateMachine` (`T1`–`T15`, Hardened Option A + `T15` dispatch-failure recovery); tracks bounded `finalizedAttempts` keyed by `AttemptIdentity`; consumes `ServiceLifecycleEvent`s via `Channel.UNLIMITED` FIFO sink; runs async lookups on decoupled `lookupScope`; persists via the 3 repositories; dispatches results to `ResultPresenter`. | Must **never** call `stopForeground()`, `stopSelf()`, or `stopSelfResult()` directly. Must **never** hold `stateMutex` while issuing service commands or awaiting callbacks. Must **never** block Pause/Stop on a pending lookup job. Must **never** correlate old-attempt failures by `sessionId` alone. |
| **`DictionaryCacheRepository`** (`data`) | Reusable definition cache CRUD + `clearCache()`. | Must **never** delete saved vocabulary or session history. |
| **`SavedVocabularyRepository`** (`data`) | Explicitly user-saved word CRUD + offline search. | Must **never** delete session history or corrupt cached entries. |
| **`SessionHistoryRepository`** (`data`) | `ReadingSession` lifecycle persistence + `SessionWord` event log + session deletion. | Must **never** own reusable dictionary definitions or delete saved vocabulary. |
| **Compose UI (`feature/*`)** | Renders `StateFlow<SessionSnapshot>`, handles permission rationale & pre-session disclosure, dispatches user Start/Pause/Resume/Stop intents from visible `Activity`. | Never owns `AudioRecord`, STT engine, or `Service` lifecycle directly. |
| **`ResultPresenter`** (`presentation`) | In M1: no-op/in-app state sink. (In M4: screen-on overlay vs. screen-off notification vs. local-save-only under `POST_NOTIFICATIONS` denial.) | Never wakes display; never uses TTS; never runs coupled inside `ReadingSessionService`. |

---

## 3. Component Communication & Lifecycle Ownership Diagram

```text
  [Compose UI (Visible Activity)]
        |  user intents: Start / Pause / Resume / Stop
        v
  [SessionCoordinator]   (owns stateMutex, lifecycleScope, separate lookupScope)
    |   ^    |   |  |
    |   |    |   |  +---> [DictionaryCacheRepository]  (reusable definitions)
    |   |    |   |  +---> [SavedVocabularyRepository]  (user bookmarks + snapshot)
    |   |    |   |  +---> [SessionHistoryRepository]   (sessions + word events)
    |   |    |   +------> [ResultPresenter]            (in-app M1; overlay/notif M4)
    |   |    |
    |   |    +--(async lookupScope)--> [DictionaryProvider] (interface M1; HTTP M3)
    |   |
    |   +--(Channel.UNLIMITED FIFO, non-blocking trySend)------------------+
    |                                                                       |
    +--(typed commands with sessionId, attemptId, attemptSeq)               |
        |                                                                   |
        v                                                                   |
  [SessionServiceController] --(Intent + try/catch)--> [ReadingSessionService]
                                                        (single-lane command queue;
                                                         ONLY owner of:
                                                         - startForeground()
                                                         - stopForeground()
                                                         - stopSelfResult(startId)
                                                         - capture/buffer cleanup
                                                         - ongoing Pause/Stop notice)
                                                              |
                                                              v
                                                     [RecognitionPipeline]
                                                      (stub M1; local-only M2–M3)
```

### Notification-Originating Pause / Stop Event Delivery (FIFO Two-Event Protocol & Non-Dropping Policy)

- **Standardized event delivery interface (`AppContainer`):** `ReadingSessionService` submits lifecycle events exclusively through **`submitServiceEvent(event: ServiceLifecycleEvent)`**, which performs a non-blocking `trySend(...)` onto the `AppContainer`-owned **`Channel<ServiceLifecycleEvent>(capacity = Channel.UNLIMITED)`** (strictly FIFO, kept open for the process lifetime). Lifecycle events are rare and tiny (tens per hour, never per audio frame), so memory risk is negligible and **`trySend()` cannot drop an acknowledgement due to buffer overflow**. The implementation still checks `ChannelResult.isSuccess` and logs a non-content error if unexpectedly closed (never silently swallowing a failed send).

When the user taps **Pause** or **Stop** inside the ongoing notification:
1. The `PendingIntent` (`FLAG_IMMUTABLE`) targets `ReadingSessionService` directly with `ACTION_PAUSE` or `ACTION_STOP` (carrying **`sessionId`, `attemptId`, and `attemptSeq`**).
2. `onStartCommand()` enqueues the command into the service's **single-lane FIFO `serviceCommandChannel`** (`Channel.UNLIMITED`, processed sequentially by one coroutine on `Dispatchers.Main.immediate`) — zero concurrent teardown/start interleaving is possible even when `stopAndClearBuffers(generation)` suspends!
3. When dequeued, the service validates **`ownedAttempt == AttemptIdentity(sessionId, attemptId, attemptSeq) && !isTearingDown`**. If stale/mismatched, the service **ignores the intent completely** (never touches a newer active attempt and never calls `stopSelfResult(startId)` on a stale intent's `startId`!).
4. If matching and active, the service executes strictly in order:
   - Sets `isTearingDown = true` and `activeTeardownReason = TeardownReason.PAUSE | TeardownReason.STOP`.
   - Calls **`submitServiceEvent(PauseRequested(ownedAttempt, ts, mono))`** (or `StopRequested`).
   - Awaits `activeReleaser.release()` (generation-scoped non-blocking `AtomicReference` CAS `CaptureResourceReleaser`, returning `cleanupOutcome`).
   - Calls `stopForeground(STOP_FOREGROUND_REMOVE)` and sets `isForeground = false`.
   - Calls **`submitServiceEvent(Paused(ownedAttempt, cleanupOutcome, ts, mono))`** (or `Stopped`) **strictly BEFORE** calling `stopSelfResult(startId)` and sets `terminalAckSent = true`!
   - Clears `ownedAttempt`, `ownedStartId`, `activeReleaser = null`, `activeTeardownReason`, and sets `isTearingDown = false`.
   - Calls **`stopSelfResult(startId)`** last (returns `false` safely if Android already delivered a newer `ACTION_START` with a higher `startId`).
5. `SessionCoordinator`'s application-scoped collector consumes the events **strictly in FIFO order**:
   - `PauseRequested(identity, ts, mono)` → transitions `LISTENING → STOPPING(pending = PAUSE)` (if not already `STOPPING`), cancels/detaches `lookupScope` (never awaits it).
   - `Paused(identity, cleanupOutcome, ts, mono)` → transitions `STOPPING(pending = PAUSE) → PAUSED`, finalizes once (accumulating duration or marking `INDETERMINATE`), and persists `PAUSED` to Room.
   - *(Identical sequence for `StopRequested` → `STOPPING(pending = STOP)` → `Stopped` → `STOPPED` (`isClosed = true`) + `endedAt`.)*
6. **No Room/DB work or HTTP calls ever occur inside `ReadingSessionService`.**

---

## 4. Non-Blocking & Deadlock-Free Execution Rules

1. **Two decoupled coroutine scopes** in `SessionCoordinator`:
   - `lifecycleScope`: serializes state transitions via `stateMutex` and processes `ServiceLifecycleEvent`s.
   - `lookupScope`: runs asynchronous dictionary lookup jobs (stubbed in M1, live HTTPS in M3).
2. **Never hold `stateMutex` across external calls or waits:**
   - Acquire `stateMutex` **only** to validate precondition, compute next state, capture `(sessionId, attemptId)`, and emit `SessionSnapshot`.
   - **Release `stateMutex` immediately** before calling `serviceController.*`, persisting to Room, cancelling `lookupScope`, or waiting for any service event.
   - Incoming `submitServiceEvent(...)` calls enter the `Channel.UNLIMITED` FIFO sink without acquiring `stateMutex` on the caller thread — making callback deadlocks and buffer-full drops structurally impossible.
3. **Zero blocking on `lookupScope`:** On Pause or Stop, `lookupScope.coroutineContext.cancelChildren()` is fired without `join()`ing. A hung network lookup adds **0 ms** to microphone teardown.

---

## 5. Representative Interface Contracts (Logical Design — Not Source Code)

```text
// domain/session/SessionServiceController.kt
interface SessionServiceController {
    // Caller-site startForegroundService(); MUST catch SecurityException /
    // ForegroundServiceStartNotAllowedException and return StartDispatchResult.Failed
    fun startSession(sessionId: String, attemptId: String, attemptSeq: Long): StartDispatchResult
    fun requestPause(sessionId: String, attemptId: String, attemptSeq: Long)
    fun requestStop(sessionId: String, attemptId: String, attemptSeq: Long)
}

sealed interface StartDispatchResult {
    data object Dispatched : StartDispatchResult
    data class Failed(val error: SessionError) : StartDispatchResult
}

// core/model/ServiceLifecycleEvent.kt (submitted via submitServiceEvent -> FIFO Channel.UNLIMITED)
data class AttemptIdentity(
    val sessionId: String,
    val attemptId: String,
    val attemptSeq: Long
)

enum class DurationStatus { KNOWN, INDETERMINATE }

enum class CleanupOutcome {
    RELEASED,
    ALREADY_RELEASED,
    NOT_STARTED,
    FAILED,
    IN_FLIGHT_UNCONFIRMED
}

sealed interface ServiceLifecycleEvent {
    val identity: AttemptIdentity
    val eventTimestampEpochMs: Long?
    val eventMonotonicMs: Long?

    data class Started(override val identity: AttemptIdentity, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
    data class StartFailed(override val identity: AttemptIdentity, val error: SessionError, val cleanupOutcome: CleanupOutcome, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
    data class AttemptSuperseded(
        override val identity: AttemptIdentity,
        val replacedByAttemptId: String,
        val replacedByAttemptSeq: Long,
        val cleanupOutcome: CleanupOutcome,
        override val eventTimestampEpochMs: Long?,
        override val eventMonotonicMs: Long?
    ) : ServiceLifecycleEvent
    data class PauseRequested(override val identity: AttemptIdentity, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
    data class StopRequested(override val identity: AttemptIdentity, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
    data class Paused(override val identity: AttemptIdentity, val cleanupOutcome: CleanupOutcome, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
    data class Stopped(override val identity: AttemptIdentity, val cleanupOutcome: CleanupOutcome, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
    data class FatalError(override val identity: AttemptIdentity, val error: SessionError, val cleanupOutcome: CleanupOutcome, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
    // NOT proof of successful cleanup unless cleanupOutcome in {RELEASED, ALREADY_RELEASED, NOT_STARTED}
    data class ServiceDestroyed(override val identity: AttemptIdentity, val error: SessionError, val cleanupOutcome: CleanupOutcome, override val eventTimestampEpochMs: Long?, override val eventMonotonicMs: Long?) : ServiceLifecycleEvent
}

// recognition/CaptureResourceReleaser.kt — ONE instance per AttemptIdentity (NO global mutable releaser!)
// Non-blocking lock-free AtomicReference<ReleaseState> CAS (NO @Synchronized monitor!).
class CaptureResourceReleaser(
    val generation: AttemptIdentity,
    private val releaseAction: () -> Unit
) {
    // IDLE -> RELEASING -> RELEASED | FAILED (never resets back to IDLE!)
    // Non-winning caller observing RELEASING immediately sets destroyRequested=true
    // and returns IN_FLIGHT_UNCONFIRMED without blocking or calling releaseAction().
    fun release(): CleanupOutcome
    val isDestroyRequested: Boolean
}

// recognition/RecognitionPipeline.kt (stub in M1; local VAD/STT in M2–M3)
interface RecognitionPipeline {
    val events: Flow<RecognitionEvent>
    suspend fun start(generation: AttemptIdentity, releaser: CaptureResourceReleaser)
    suspend fun stopAndClearBuffers(generation: AttemptIdentity): CleanupOutcome   // No-op (ALREADY_RELEASED) if stale generation!
    fun emergencyClearBuffersSync(generation: AttemptIdentity): CleanupOutcome       // Non-blocking CAS; stale generation safe!
}

// Service-internal command channel payload (independent capture callbacks MUST enqueue CaptureFailureCmd
// instead of submitting FatalError directly to SessionCoordinator!)
sealed interface ServiceCommand {
    data class StartCmd(val identity: AttemptIdentity, val startId: Int) : ServiceCommand
    data class PauseCmd(val identity: AttemptIdentity, val startId: Int) : ServiceCommand
    data class StopCmd(val identity: AttemptIdentity, val startId: Int) : ServiceCommand
    data class CaptureFailureCmd(
        val identity: AttemptIdentity,
        val error: SessionError,
        val eventTimestampEpochMs: Long?,
        val eventMonotonicMs: Long?
    ) : ServiceCommand
}

// domain/repository/DictionaryProvider.kt (interface only in M1; HTTP impl in M3)
interface DictionaryProvider {
    val providerId: String
    suspend fun lookup(normalizedWord: String): ProviderResult
}

// domain/session/SessionCoordinator.kt
interface SessionCoordinator {
    val uiState: StateFlow<SessionSnapshot>
    suspend fun requestStart(permissions: PermissionSnapshot)
    suspend fun requestPause()          // Sends command via SessionServiceController; never awaits lookupScope
    suspend fun requestResume(permissions: PermissionSnapshot) // Visible Activity only; rejects closed sessions
    // Hardened Option A same-session supersession (T15) — allowed ONLY from STARTING (with
    // activeAttemptDispatchState == DISPATCHED!) or LISTENING when session is not closed,
    // targetSessionId matches current session, activeAttempt is complete, and
    // expectedSupersededAttempt == null. Rejected during STOPPING (TeardownInProgress) or
    // before A1's initial dispatch (InitialDispatchPending). Returns DispatchFailed if
    // startSession(A2) throws post-commit (finalizes A2, triggers A1 STOP recovery).
    suspend fun requestSupersedingAttempt(targetSessionId: String, permissions: PermissionSnapshot): SupersedeRequestResult
    suspend fun requestStop()           // Idempotent; permanently closes session; never awaits lookupScope
    fun submitServiceEvent(event: ServiceLifecycleEvent) // Non-blocking trySend into Channel.UNLIMITED (non-dropping)
}

sealed interface SupersedeRequestResult {
    data object Dispatched : SupersedeRequestResult
    data class Rejected(val reason: SupersedeRejectionReason) : SupersedeRequestResult
    data class DispatchFailed(val error: SessionError) : SupersedeRequestResult
}

enum class SupersedeRejectionReason {
    TeardownInProgress,
    InvalidState,
    SessionMismatch,
    IncompleteAttemptIdentity,
    InitialDispatchPending,
    SupersessionAlreadyPending,
    PermissionOrVisibilityMissing
}
```

---

## 6. Dependency Direction Rule

- `feature/*` → `domain/*` → `core/model/*`
- `data/*` → `domain/repository/*` + `core/database/*` + `core/model/*`
- `service/*` → `core/model/*` + `recognition/*` (interface) + `SessionServiceController` impl + `submitServiceEvent(...)` (`Channel.UNLIMITED`)
- **`core/model/*` and `domain/*` contain zero `android.*` imports** (100% JVM unit-testable).
- **Single-module rationale:** Zero inter-module Gradle boilerplate, faster initial setup, clean Room/KSP/Compose wiring; revisit multi-module split only if build time or team size warrants it post-M3.
