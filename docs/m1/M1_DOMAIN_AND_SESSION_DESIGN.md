# WordWhisper — M1 Domain Models and Session State Machine

**Status:** Proposed (M1.3 planning specification; **no source files created**)  
**Traceability:** `FR-01`, `FR-02`, `FR-03.4`, `FR-04`, `AC-01`, `AC-02`, `AC-12`, `PAC-05`, `ADR-005`, `ADR-007`, `ADR-008`, `ADR-014`, `RISK-01`, `RISK-02`, `RISK-07`, `RISK-10`.

> **State naming alignment:** Preserves the **7 canonical Phase 0 states** (`IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR` — [`PRODUCT_REQUIREMENTS.md`](../PRODUCT_REQUIREMENTS.md) `FR-01.3`). **`LISTENING`** corresponds to *"Active"*; **`STOPPED`** is the explicit terminal state before resetting to `IDLE`. No unapproved 8th `SessionState` is introduced: transient teardown intent (`PAUSE` vs `STOP`) is carried cleanly via `pendingStopReason: PendingStopReason?` while `state == STOPPING`.

---

## 1. Proposed Domain Models (`core/model`)

Pure-Kotlin immutable models (zero `android.*` imports):

| Model | Fields / Variants | Responsibility |
|---|---|---|
| **`SessionState`** (enum) | `IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR` | Canonical lifecycle state — never reports `PAUSED` or `STOPPED` while FGS teardown is still pending, and never reports `LISTENING` until `Started` is acknowledged for the active attempt. |
| **`PendingStopReason`** (enum) | `PAUSE`, `STOP` | Distinguishes whether an in-flight `STOPPING` teardown finishes into `PAUSED` or `STOPPED` (UI may show *"Pausing…"* / *"Stopping…"* honestly!). |
| **`ReadingSession`** | `id: String` (UUID), `startedAtEpochMs: Long`, `endedAtEpochMs: Long?`, `state: SessionState`, `activeDurationMs: Long`, `wordsAcceptedCount: Int`, `lastSegmentStartedAtMs: Long?` | Tracks one user-started reading session. Never owns dictionary definitions. |
| **`PermissionSnapshot`** | `hasRecordAudio: Boolean`, `hasPostNotifications: Boolean`, `hasOverlayPermission: Boolean`, `isAppVisible: Boolean` | Evaluated synchronously before `Start` and `Resume`. |
| **`RecognitionEvent`** | `rawText: String`, `normalizedWord: String`, `confidence: Float?` (**nullable — never fabricated**), `modelId: String`, `utteranceDurationMs: Long`, `detectedAtEpochMs: Long` | Local validated event emitted by `RecognitionPipeline` (M2/M3). Test-only fakes in M1. |
| **`LookupStatus`** (enum) | `CACHED`, `FETCHED`, `NOT_FOUND`, `OFFLINE`, `RATE_LIMITED`, `ERROR`, `PENDING_M3` | Honest status stored per `SessionWord`; distinguishes recognition from dictionary confirmation. |
| **`SessionError`** (sealed) | `MicPermissionDenied`, `MicPermissionRevoked`, `ForegroundStartRejected(reason)`, `AudioUnavailable`, `CaptureSilenced`, `ServiceInterrupted`, `PersistenceFailure(detail)`, `Unknown(detail)` | Typed actionable errors without raw audio or ambient transcripts. |
| **`SessionSnapshot`** | `session: ReadingSession?`, `activeAttemptId: String?`, `state: SessionState`, `pendingStopReason: PendingStopReason?`, `notificationsReducedMode: Boolean`, `lastError: SessionError?`, `lastAcceptedWord: String?` | Single UI-observable state emitted via `StateFlow`. |
| **`ServiceLifecycleEvent`** (sealed) | `Started`, `StartFailed`, `Paused`, `Stopped`, `FatalError` — **all carry `(sessionId, attemptId)`** | Delivered non-blockingly from `ReadingSessionService` via buffered `Channel`. |

> **Known recognition limitation:** `RecognitionEvent` contains **no speaker identity field** because MVP does not verify speaker identity. Single-token output does not prove user intent — ambient TV, nearby conversations, other speakers, or sentence fragments may trigger false lookups in M2/M3. Dictionary membership must **never** be used to silently autocorrect or validate `normalizedWord`.

---

## 2. Canonical Session State Machine

```text
                             Start (visible + RECORD_AUDIO, new attemptId)
       +-----------------------------------------------------------------------+
       |                                                                       v
    [IDLE] <---- ResetToIdle ----- [STOPPED] <---- ServiceStopped -------- [STOPPING]
       ^                              ^            (pending=STOP)           ^  |  ^
       |                              |                                     |  |  |
       |              Stop from       |                       ServicePaused |  |  | Pause / Stop
       |              PAUSED / ERROR  |                       (pending=PAUSE)  |  | (sets pendingStopReason)
       |                              |                                     |  v  |
       |                          [PAUSED] <--------------------------------+  |  |
       |                           |                                           |  |
       |  Resume (visible +        | (new attemptId)                           |  |
       |  RECORD_AUDIO -> new FGS) +--------------> [STARTING]                 |  |
       |                                              |   |                    |  |
       |                                              |   +-- Started -------->[LISTENING]
       |                                              |      (matching attemptId) |
       |                                              |                           |
       |                                StartFailed --+                           |
       |                                (caller OR svc)   FatalError -------------+
       |                                              v
       +---- ResetToIdle <------------------------ [ERROR]
                                 (Stop -> STOPPED)
```

---

## 3. Valid Transition Table

| # | Current State | Trigger / Event | Preconditions | Next State | Postconditions / Side Effects |
|---|---|---|---|---|---|
| T1 | `IDLE` | `RequestStart(perms)` | `isAppVisible && hasRecordAudio` | `STARTING` | Generate `sessionId` + `attemptId`; persist `ReadingSession(STARTING)`; release `stateMutex`; call `serviceController.startSession(sessionId, attemptId)` (see Section 5 for caller-site failure!). |
| T2 | `STARTING` | `Service.Started(sId, aId)` | `sId == session.id && aId == activeAttemptId` | `LISTENING` | Record `lastSegmentStartedAtMs`; persist `LISTENING`. *(Stale mismatch handled by Section 5!)* |
| T3 | `STARTING` | `StartFailed(sId, aId, err)` *(caller-site OR service-site)* | Matching `sId && aId` | `ERROR` | Clear `activeAttemptId`; set `lastError = err`; persist `ERROR` + `endedAt` (zero dangling `STARTING` row!). |
| T4 | `LISTENING` | `RequestPause` *(or notification `ACTION_PAUSE`)* | Active session | `STOPPING` (`pending = PAUSE`) | **Do NOT publish `PAUSED` yet!** Release `stateMutex`; cancel/detach `lookupScope` (never await!); issue `serviceController.requestPause(sId, aId)` (notification action runs teardown inside service directly). |
| T5 | `STOPPING` (`pending = PAUSE`) | `Service.Paused(sId, aId)` | Matching `sId && aId` | `PAUSED` | Accumulate `activeDurationMs`; clear `activeAttemptId` & `pendingStopReason`; persist `PAUSED`. **UI now honestly reports `PAUSED`!** |
| T6 | `PAUSED` | `RequestResume(perms)` | **`isAppVisible && hasRecordAudio`** | `STARTING` | Generate **new `attemptId`** for existing `session.id`; persist `STARTING`; release `stateMutex`; call `serviceController.startSession(session.id, newAttemptId)`. |
| T7 | `LISTENING` | `RequestStop` *(or notification `ACTION_STOP`)* | Active session | `STOPPING` (`pending = STOP`) | Release `stateMutex`; cancel/detach `lookupScope` (never await!); issue `serviceController.requestStop(sId, aId)`. |
| T8 | `STARTING` | `RequestStop` | Startup in flight | `STOPPING` (`pending = STOP`) | Cancel/detach `lookupScope`; issue `serviceController.requestStop(sId, aId)`. Any late `Started(sId, aId)` is rejected & told to stop (Section 5!). |
| T9 | `STOPPING` (`pending = STOP`) | `Service.Stopped(sId, aId)` *(or `Service.Paused` if Stop raced Pause)* | Matching `sId` | `STOPPED` | Accumulate `activeDurationMs` if started; clear `activeAttemptId` & `pendingStopReason`; persist `STOPPED` + `endedAt`. |
| T10 | `STOPPING` (`pending = PAUSE`) | `RequestStop` *(racing Stop overrides Pause)* | Teardown in flight | `STOPPING` (`pending = STOP`) | Upgrade `pendingStopReason` to `STOP` so final ack lands cleanly in `STOPPED` (never `PAUSED`). |
| T11 | `PAUSED` / `ERROR` | `RequestStop` | FGS already stopped | `STOPPED` | Idempotent finalization: persist `STOPPED` + `endedAt`. |
| T12 | `STARTING` / `LISTENING` / `STOPPING` | `Service.FatalError(sId, aId, err)` | Matching `sId && aId` | `ERROR` | Clear `activeAttemptId` & `pendingStopReason`; cancel/detach `lookupScope`; persist `ERROR` + `endedAt`. |
| T13 | `STOPPED` / `ERROR` | `ResetToIdle` | Terminal state | `IDLE` | Clear in-memory snapshot pointer & `lastError` (DB history preserved). |

### Critical Pause / Resume Policy (Approved Phase 0 — ADR-014)

- **Pause** = service stops & releases `AudioRecord` + clears transient audio buffers + calls `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`, then emits `Service.Paused` → coordinator publishes and persists **`PAUSED`**.
- **Resume** = **foreground-only**. User opens WordWhisper visibly, app checks `RECORD_AUDIO`, generates a fresh `attemptId`, and launches a **new** valid microphone FGS (`PAUSED → STARTING → LISTENING`).
- **Prohibited assumption:** Never assume a background notification action can restart microphone capture.

---

## 4. Explicit Acknowledgement Sequence & Deadlock-Free Locking

```text
User taps Pause (in-app)                User taps Pause (notification)
  |                                       |
  v                                       v
Coordinator locks stateMutex            Service immediately runs:
  LISTENING -> STOPPING(pending=PAUSE)    1. stopAndClearBuffers()
Coordinator UNLOCKS stateMutex            2. stopForeground(REMOVE)
  |-> cancelChildren() on lookupScope     3. stopSelf()
  |-> serviceController.requestPause()    4. eventSink.trySend(Paused(sId, aId))
       |                                        |
       v                                        v
Service runs teardown + trySend(Paused) -> Buffered Channel (AppContainer)
                                                |
                                                v
                                         Coordinator collector locks stateMutex:
                                           STOPPING(pending=PAUSE) -> PAUSED
                                         Coordinator UNLOCKS stateMutex:
                                           persists PAUSED in Room
```

- **Why the UI never lies:** `PAUSED` (and `STOPPED`) is published **only after** `ReadingSessionService` finishes its teardown and emits `Paused` / `Stopped` — **never** before. While tearing down, `state == STOPPING` with `pendingStopReason = PAUSE | STOP`.
- **Why deadlocks cannot happen:** `stateMutex` is held **exclusively** for microsecond-scale pure in-memory reductions. It is **never** held across `serviceController.*`, Room I/O, `lookupScope` cancellation, or waiting on any service event. Service callbacks push via non-blocking `trySend` onto an application-scoped buffered `Channel`.

---

## 5. FGS Start Failure Handling at **Both** Call Sites & Stale-Event Guard

Every `Start` / `Resume` generates a unique **`attemptId` (UUID)** attached to the Intent extras and echoed back in every `ServiceLifecycleEvent`:

| Failure / Race Case | Where Caught | Action & Cleanup | State Transition & Persistence |
|---|---|---|---|
| **1. Caller-site failure:** `ContextCompat.startForegroundService()` throws `SecurityException` or `ForegroundServiceStartNotAllowedException` *before* `onStartCommand()` runs | `AndroidSessionServiceController.startSession(...)` | Returns `StartDispatchResult.Failed(ForegroundStartRejected)` immediately to coordinator; zero service instance exists to clean up. | `STARTING → ERROR(ForegroundStartRejected)`; clears `activeAttemptId`; persists `ERROR` + `endedAt` (**zero dangling `STARTING` row**). |
| **2. Service-site failure:** `ServiceCompat.startForeground()` throws `SecurityException`, `ForegroundServiceStartNotAllowedException`, or `MissingForegroundServiceTypeException` inside `onStartCommand()` | `ReadingSessionService.onStartCommand()` | Calls `stopAndClearBuffers()`, calls `stopSelf()`, emits `ServiceLifecycleEvent.StartFailed(sId, aId, err)` via non-blocking `eventSink.trySend(...)`. | Coordinator checks `sId && aId` match → `STARTING → ERROR`; clears `activeAttemptId`; persists `ERROR` + `endedAt`. |
| **3. Late / stale `Service.Started(sId, oldAttemptId)`:** Arrives after `Stop` during `STARTING`, after `StartFailed`, or after a newer `Resume` attempt | `SessionCoordinator` collector | Sees `state != STARTING` OR `event.attemptId != activeAttemptId`. **Does NOT transition to `LISTENING`!** Immediately dispatches `serviceController.requestStop(event.sessionId, event.attemptId)` so the late service stops cleanly. | State remains unchanged (`STOPPING`/`STOPPED`/`ERROR`/newer attempt); zero orphaned FGS! |
| **4. Late `Service.Paused` / `Service.Stopped` for superseded `attemptId`** | `SessionCoordinator` collector | Ignored harmlessly (idempotent stale ack). | State unchanged. |

---

## 6. Invalid Transitions & Idempotency Rules

| Current State | Trigger | Behavior |
|---|---|---|
| `IDLE` | `Pause` / `Resume` / `Stop` | No-op (typed rejection, zero FGS call). |
| `STARTING` | `Start` / `Resume` / `Pause` | `Start`/`Resume` no-op (prevents double-tap duplicate FGS). `Pause` ignored or treated as `Stop` during startup (recommended: reject until `LISTENING`, while `Stop` cancels cleanly per `T8`). |
| `LISTENING` | `Start` / `Resume` | No-op (idempotent). |
| `PAUSED` | `Pause` | No-op (FGS already stopped). |
| `PAUSED` | `Resume(isAppVisible = false)` | Rejected (`ForegroundRequired`); **zero** FGS start attempt. |
| `PAUSED` | `Resume(hasRecordAudio = false)` | Rejected (`MicPermissionDenied`); prompt rationale in visible UI. |
| `STOPPING` / `STOPPED` | `Start` / `Resume` / `Pause` / duplicate `Stop` | No-op (`Stop` is strictly idempotent). |
| `ERROR` | `Start` / `Resume` / `Pause` | Rejected until explicit `Stop` or `ResetToIdle`. |

---

## 7. Process-Death Recovery & DB Write Failures

- **OS kill / Task Manager stop:** `onStartCommand()` returns **`START_NOT_STICKY`**. On next cold launch, `SessionCoordinator` reconciles orphaned `STARTING`, `LISTENING`, and `STOPPING` rows in Room to **`ERROR(SERVICE_INTERRUPTED)`** (setting `endedAt` if null). `PAUSED` and `STOPPED` rows are untouched. **Never auto-resumes microphone capture.**
- **DB write failure during Pause / Stop / Error:** Catch SQLite exceptions, emit `PersistenceFailure`, and **never** skip or delay service/capture cleanup. Privacy and microphone release always take priority over database writes.
