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
| **`ServiceLifecycleEvent`** (sealed) | `Started`, `StartFailed`, `PauseRequested`, `StopRequested`, `Paused`, `Stopped`, `FatalError` — **all carry `(sessionId, attemptId)`** | Delivered non-blockingly in FIFO order from `ReadingSessionService` via buffered `Channel`. |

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
| T4 | `LISTENING` | `RequestPause` *(in-app)* OR `Service.PauseRequested(sId, aId)` *(notification `ACTION_PAUSE`, matching `sId && aId`)* | Active session | `STOPPING` (`pending = PAUSE`) | **Do NOT publish `PAUSED` yet!** Release `stateMutex`; cancel/detach `lookupScope` (never await!). For in-app path, call `serviceController.requestPause(sId, aId)`. For notification path, service has already validated `sId && aId`, emitted `PauseRequested` first into FIFO `Channel`, and begun its own teardown. |
| T5 | `STOPPING` (`pending = PAUSE`) | `Service.Paused(sId, aId)` | **`sId == session.id && aId == activeAttemptId`** | `PAUSED` | Accumulate `activeDurationMs`; clear `activeAttemptId` & `pendingStopReason`; persist `PAUSED`. **UI now honestly reports `PAUSED`!** *(Stale `attemptId` ignored!)* |
| T6 | `PAUSED` | `RequestResume(perms)` | **`isAppVisible && hasRecordAudio`** | `STARTING` | Generate **new `attemptId`** for existing `session.id`; persist `STARTING`; release `stateMutex`; call `serviceController.startSession(session.id, newAttemptId)`. |
| T7 | `LISTENING` | `RequestStop` *(in-app)* OR `Service.StopRequested(sId, aId)` *(notification `ACTION_STOP`, matching `sId && aId`)* | Active session | `STOPPING` (`pending = STOP`) | Release `stateMutex`; cancel/detach `lookupScope` (never await!). For in-app path, call `serviceController.requestStop(sId, aId)`. For notification path, service emits `StopRequested` first in FIFO order before teardown. |
| T8 | `STARTING` | `RequestStop` OR `Service.StopRequested(sId, aId)` *(matching `sId && aId`)* | Startup in flight | `STOPPING` (`pending = STOP`) | Cancel/detach `lookupScope`; for in-app path, call `serviceController.requestStop(sId, aId)`. Any late `Started(sId, aId)` is rejected & told to stop (Section 5!). |
| T9 | `STOPPING` (`pending = STOP`) | `Service.Stopped(sId, aId)` *(or raced `Service.Paused(sId, aId)`)* | **`sId == session.id && aId == activeAttemptId`** | `STOPPED` | Accumulate `activeDurationMs` if started; clear `activeAttemptId` & `pendingStopReason`; persist `STOPPED` + `endedAt`. *(Strict identity check prevents stale `A1` events from finalizing `A2`!)* |
| T10 | `STOPPING` (`pending = PAUSE`) | `RequestStop` OR `Service.StopRequested(sId, aId)` *(matching `sId && aId`)* | Teardown in flight | `STOPPING` (`pending = STOP`) | Upgrade `pendingStopReason` to `STOP` so final ack lands cleanly in `STOPPED` (never `PAUSED`). |
| T11 | `PAUSED` / `ERROR` | `RequestStop` | FGS already stopped | `STOPPED` | Idempotent finalization: persist `STOPPED` + `endedAt`. |
| T12 | `STARTING` / `LISTENING` / `STOPPING` | `Service.FatalError(sId, aId, err)` | **`sId == session.id && aId == activeAttemptId`** | `ERROR` | Clear `activeAttemptId` & `pendingStopReason`; cancel/detach `lookupScope`; persist `ERROR` + `endedAt`. |
| T13 | `STOPPED` / `ERROR` | `ResetToIdle` | Terminal state | `IDLE` | Clear in-memory snapshot pointer & `lastError` (DB history preserved). |

> **Strict identity invariant (all lifecycle events):** Every transition consuming a `ServiceLifecycleEvent` (`T2`, `T3`, `T4` notification, `T5`, `T7` notification, `T8` notification, `T9`, `T10` notification, `T12`) **must** verify **both** `event.sessionId == currentSession.id` **and** `event.attemptId == activeAttemptId`. The *only* coordinator path acting on a non-matching event is Section 5's stale-`Started` cleanup (which dispatches `requestStop(staleSId, staleAId)` without mutating coordinator state).
>
> **Idempotency note for FIFO `PauseRequested` / `StopRequested`:** If an in-app `RequestPause` / `RequestStop` already transitioned the coordinator into `STOPPING(PAUSE | STOP)`, a subsequent matching `PauseRequested` / `StopRequested` is an idempotent no-op.

### Critical Pause / Resume Policy (Approved Phase 0 — ADR-014)

- **Pause** = service validates `(sId, aId)`, pushes `PauseRequested`, stops & releases `AudioRecord` + clears transient audio buffers + calls `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelfResult(startId)`, then pushes `Service.Paused` → coordinator publishes and persists **`PAUSED`**.
- **Resume** = **foreground-only**. User opens WordWhisper visibly, app checks `RECORD_AUDIO`, generates a fresh `attemptId`, and launches a **new** valid microphone FGS (`PAUSED → STARTING → LISTENING`).
- **Prohibited assumption:** Never assume a background notification action can restart microphone capture.

---

## 4. Explicit Acknowledgement Sequence & Deadlock-Free Locking

```text
In-app Pause                             Notification ACTION_PAUSE(sId, aId)
  |                                        |
  v                                        v
Coordinator locks stateMutex:            Service validates (sId==owned && aId==owned && !isTearingDown):
  LISTENING -> STOPPING(pending=PAUSE)     - Stale? Ignore & return START_NOT_STICKY (never stopSelfResult!)
Coordinator UNLOCKS stateMutex:            - Match? Set isTearingDown = true, then:
  |-> cancelChildren() on lookupScope        1. eventSink.trySend(PauseRequested(sId, aId))
  |-> serviceController.requestPause()       2. recognitionPipeline.stopAndClearBuffers()
       |                                     3. stopForeground(STOP_FOREGROUND_REMOVE)
       v                                     4. clear owned IDs; stopSelfResult(startId)
Service validates & runs steps 1-5 --------> 5. eventSink.trySend(Paused(sId, aId))
                                                |
                                                v
                                         FIFO Buffered Channel (AppContainer)
                                                |
                                                v
                                         Coordinator collector (strict sId && aId match):
                                           - PauseRequested: LISTENING -> STOPPING(pending=PAUSE)
                                             (idempotent no-op if already STOPPING(PAUSE))
                                           - Paused: STOPPING(pending=PAUSE) -> PAUSED
                                             (UI reports PAUSED ONLY now!) -> persist PAUSED
```

*(Identical FIFO two-event ordering applies to notification `ACTION_STOP`: `StopRequested(sId, aId)` → `STOPPING(pending=STOP)` → `Stopped(sId, aId)` → `STOPPED` + `endedAt`.)*

- **Why the UI never lies:** `PAUSED` (and `STOPPED`) is published **only after** `ReadingSessionService` finishes its teardown and emits `Paused` / `Stopped` matching both `sessionId` and `attemptId`. Notification-originated Pause/Stop visibly enters `STOPPING` first via FIFO `PauseRequested` / `StopRequested`.
- **Why deadlocks cannot happen:** `stateMutex` is held **exclusively** for microsecond-scale pure in-memory reductions. It is **never** held across `serviceController.*`, Room I/O, `lookupScope` cancellation, or waiting on any service event. Service callbacks push via non-blocking `trySend` onto an application-scoped FIFO buffered `Channel`.

---

## 5. FGS Start Failure Handling, Stale-Event Guard & Service-Side Attempt Protection

Every `Start` / `Resume` generates a unique **`attemptId` (UUID)** attached to Intent extras and echoed in every `ServiceLifecycleEvent`. Android reuses one `ReadingSessionService` component instance, so the service tracks `(ownedSessionId, ownedAttemptId, ownedStartId, isTearingDown)` on the main thread:

| Service-Side Intent Guard (`onStartCommand(intent, flags, startId)`) | Rule |
|---|---|
| `intent == null` or missing `(sessionId, attemptId)` | Do not start capture; call `stopSelfResult(startId)` (if nothing active) and return `START_NOT_STICKY`. |
| `ACTION_START(sId, aId)` — same `(sId, aId)` already owned & active | Idempotent no-op (do not duplicate `Started` or restart capture); return `START_NOT_STICKY`. |
| `ACTION_START(sId, aId)` — different older attempt still owned | Supersede cleanly: run `stopAndClearBuffers()`, emit `Stopped(oldSId, oldAId)`, then bind `(sId, aId, startId)`, set `isTearingDown = false`, call `ServiceCompat.startForeground(...)`, and emit `Started(sId, aId)`. |
| `ACTION_PAUSE(sId, aId)` / `ACTION_STOP(sId, aId)` — **stale/mismatched** (`sId != ownedSessionId \|\| aId != ownedAttemptId \|\| isTearingDown`) | **IGNORE COMPLETELY!** Do **not** call `stopAndClearBuffers()`, `stopForeground()`, `stopSelf()`, or **`stopSelfResult(startId)`** *(calling `stopSelfResult(startId)` on a late stale intent that carries the newest `startId` would accidentally kill the newer active attempt!)*. Simply return `START_NOT_STICKY`. |
| `ACTION_PAUSE(sId, aId)` / `ACTION_STOP(sId, aId)` — **matching active attempt** | Set `isTearingDown = true`; push `PauseRequested`/`StopRequested`; run `stopAndClearBuffers()`; call `stopForeground(STOP_FOREGROUND_REMOVE)`; clear owned IDs; push `Paused`/`Stopped`; call **`stopSelfResult(startId)`** (protects any newer queued `ACTION_START` with a higher `startId`!). |

| Coordinator Failure / Race Case | Where Caught | Action & Cleanup | State Transition & Persistence |
|---|---|---|---|
| **1. Caller-site failure:** `startForegroundService()` throws before `onStartCommand()` runs | `AndroidSessionServiceController.startSession(...)` | Returns `StartDispatchResult.Failed(ForegroundStartRejected)`; no service instance exists. | `STARTING → ERROR(ForegroundStartRejected)`; clears `activeAttemptId`; persists `ERROR` + `endedAt`. |
| **2. Service-site failure:** `ServiceCompat.startForeground()` throws inside `onStartCommand()` | `ReadingSessionService.onStartCommand()` | Runs `stopAndClearBuffers()`, clears owned IDs, calls `stopSelfResult(startId)`, pushes `StartFailed(sId, aId, err)`. | Strict `sId && aId` match → `STARTING → ERROR`; clears `activeAttemptId`; persists `ERROR` + `endedAt`. |
| **3. Late / stale `Service.Started(sId, oldAttemptId)`** | `SessionCoordinator` collector | Sees `state != STARTING \|\| sId != session.id \|\| aId != activeAttemptId`. Does **not** enter `LISTENING`. Dispatches `serviceController.requestStop(event.sessionId, event.attemptId)`. *(Service-side guard ensures this stops only `oldAttemptId`, never a newer `A2`!)* | State unchanged; zero orphaned FGS! |
| **4. Late `Paused`/`Stopped`/`PauseRequested`/`StopRequested`/`StartFailed`/`FatalError` for superseded `attemptId`** | `SessionCoordinator` collector | Fails strict `sId && aId` check → **ignored harmlessly**. | Active attempt (e.g., `A2`) remains intact until its own matching acknowledgement arrives! |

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
