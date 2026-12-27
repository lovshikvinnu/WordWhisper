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
| **`SupersedeRequestResult`** (sealed) | `Dispatched` \| `Rejected(reason: SupersedeRejectionReason)` where `reason` ∈ `{TeardownInProgress, InvalidState, PermissionOrVisibilityMissing}` | Typed outcome returned by `SessionCoordinator.requestSupersedingAttempt(permissions)`. |
| **`TeardownReason`** (enum, service-internal) | `PAUSE`, `STOP`, `SUPERSEDE` | Distinguishes ordinary user Pause/Stop teardowns from supersession handover inside `ReadingSessionService` so `onDestroy()` never emits a misleading `Stopped(old)` during handover. |
| **`ReadingSession`** | `id: String` (UUID), `startedAtEpochMs: Long`, `endedAtEpochMs: Long?`, `state: SessionState`, `activeDurationMs: Long`, `wordsAcceptedCount: Int`, `lastSegmentStartedAtMs: Long?` | Tracks one user-started reading session. Never owns dictionary definitions. |
| **`PermissionSnapshot`** | `hasRecordAudio: Boolean`, `hasPostNotifications: Boolean`, `hasOverlayPermission: Boolean`, `isAppVisible: Boolean` | Evaluated synchronously before `Start` and `Resume`. |
| **`RecognitionEvent`** | `rawText: String`, `normalizedWord: String`, `confidence: Float?` (**nullable — never fabricated**), `modelId: String`, `utteranceDurationMs: Long`, `detectedAtEpochMs: Long` | Local validated event emitted by `RecognitionPipeline` (M2/M3). Test-only fakes in M1. |
| **`LookupStatus`** (enum) | `CACHED`, `FETCHED`, `NOT_FOUND`, `OFFLINE`, `RATE_LIMITED`, `ERROR`, `PENDING_M3` | Honest status stored per `SessionWord`; distinguishes recognition from dictionary confirmation. |
| **`SessionError`** (sealed) | `MicPermissionDenied`, `MicPermissionRevoked`, `ForegroundStartRejected(reason)`, `SessionMismatch`, `AudioUnavailable`, `CaptureSilenced`, `ServiceInterrupted`, `PersistenceFailure(detail)`, `Unknown(detail)` | Typed actionable errors without raw audio or ambient transcripts. |
| **`SessionSnapshot`** | `session: ReadingSession?`, `activeAttemptId: String?`, `activeAttemptSeq: Long?`, `expectedSupersededAttemptId: String?`, `expectedSupersededAttemptSeq: Long?`, `lastCompletedTeardownSeq: Long?`, `state: SessionState`, `pendingStopReason: PendingStopReason?`, `notificationsReducedMode: Boolean`, `lastError: SessionError?`, `lastAcceptedWord: String?` | Single UI-observable state emitted via `StateFlow`. |
| **`ServiceLifecycleEvent`** (sealed) | `Started`, `StartFailed`, `AttemptSuperseded`, `PauseRequested`, `StopRequested`, `Paused`, `Stopped`, `FatalError` | Delivered non-blockingly via **`submitServiceEvent(...)`** (`Channel.UNLIMITED`, FIFO). |

> **Known recognition limitation:** `RecognitionEvent` contains **no speaker identity field** because MVP does not verify speaker identity. Single-token output does not prove user intent — ambient TV, nearby conversations, other speakers, or sentence fragments may trigger false lookups in M2/M3. Dictionary membership must **never** be used to silently autocorrect or validate `normalizedWord`.

---

## 2. Canonical Session State Machine

```text
                             Start (visible + RECORD_AUDIO, new attemptId + attemptSeq)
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
       |  Resume (visible +        | (new attemptId + higher attemptSeq)       |  |
       |  RECORD_AUDIO -> new FGS) +--------------> [STARTING]                 |  |
       |                                              |   |                    |  |
       |                                              |   +-- Started -------->[LISTENING]
       |                                              |      (matching tuple)     |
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
| T1 | `IDLE` | `RequestStart(perms)` | `isAppVisible && hasRecordAudio` | `STARTING` | Generate `sessionId`, `attemptId` (UUID), and monotonic **`attemptSeq: Long`** (`AppContainer` `AtomicLong.incrementAndGet()`); persist `ReadingSession(STARTING)`; release `stateMutex`; call `serviceController.startSession(sessionId, attemptId, attemptSeq)`. |
| T2 | `STARTING` | `Service.Started(sId, aId, seq)` | `sId == session.id && aId == activeAttemptId && seq == activeAttemptSeq` | `LISTENING` | Record `lastSegmentStartedAtMs`; persist `LISTENING`. *(Stale mismatch handled by Section 5!)* |
| T3 | `STARTING` | `StartFailed(sId, aId, seq, err)` *(caller-site OR service-site)* | Matching `(sId, aId, seq)` | `ERROR` | Clear `activeAttemptId` & `activeAttemptSeq`; set `lastError = err`; persist `ERROR` + `endedAt` (zero dangling `STARTING` row!). |
| T4 | `LISTENING` | `RequestPause` *(in-app)* OR `Service.PauseRequested(sId, aId, seq)` *(notification `ACTION_PAUSE`)* | Active session + matching `(sId, aId, seq)` for event | `STOPPING` (`pending = PAUSE`) | **Do NOT publish `PAUSED` yet!** Release `stateMutex`; cancel/detach `lookupScope` (never await!). For in-app path, call `serviceController.requestPause(sId, aId, seq)`. For notification path, service has already queued teardown & emitted `PauseRequested` first into FIFO `Channel.UNLIMITED`. |
| T5 | `STOPPING` (`pending = PAUSE`) | `Service.Paused(sId, aId, seq)` | **`sId == session.id && aId == activeAttemptId && seq == activeAttemptSeq`** | `PAUSED` | Accumulate `activeDurationMs`; clear `activeAttemptId`, `activeAttemptSeq` & `pendingStopReason`; persist `PAUSED`. **UI now honestly reports `PAUSED`!** |
| T6 | `PAUSED` | `RequestResume(perms)` | **`isAppVisible && hasRecordAudio`** | `STARTING` | Generate **new `attemptId`** and strictly higher **`attemptSeq`** for existing `session.id`; persist `STARTING`; release `stateMutex`; call `serviceController.startSession(session.id, newAttemptId, newAttemptSeq)`. |
| T7 | `LISTENING` | `RequestStop` *(in-app)* OR `Service.StopRequested(sId, aId, seq)` *(notification `ACTION_STOP`)* | Active session + matching `(sId, aId, seq)` for event | `STOPPING` (`pending = STOP`) | Release `stateMutex`; cancel/detach `lookupScope` (never await!). For in-app path, call `serviceController.requestStop(sId, aId, seq)`. For notification path, service emits `StopRequested` first in FIFO order before teardown. |
| T8 | `STARTING` | `RequestStop` OR `Service.StopRequested(sId, aId, seq)` | Startup in flight + matching `(sId, aId, seq)` for event | `STOPPING` (`pending = STOP`) | Cancel/detach `lookupScope`; for in-app path, call `serviceController.requestStop(sId, aId, seq)`. Late `Started(sId, aId, seq)` is rejected & told to stop (Section 5!). |
| T9 | `STOPPING` (`pending = STOP`) | `Service.Stopped(sId, aId, seq)` *(or raced `Service.Paused(sId, aId, seq)`)* | **`sId == session.id && aId == activeAttemptId && seq == activeAttemptSeq`** | `STOPPED` | Accumulate `activeDurationMs` if started; clear `activeAttemptId`, `activeAttemptSeq` & `pendingStopReason`; persist `STOPPED` + `endedAt`. |
| T10 | `STOPPING` (`pending = PAUSE`) | `RequestStop` OR `Service.StopRequested(sId, aId, seq)` | Teardown in flight + matching `(sId, aId, seq)` for event | `STOPPING` (`pending = STOP`) | Upgrade `pendingStopReason` to `STOP` so final ack lands cleanly in `STOPPED` (never `PAUSED`). |
| T11 | `PAUSED` / `ERROR` | `RequestStop` | FGS already stopped | `STOPPED` | Idempotent finalization: persist `STOPPED` + `endedAt`. |
| T12 | `STARTING` / `LISTENING` / `STOPPING` | `Service.FatalError(sId, aId, seq, err)` | **`sId == session.id && aId == activeAttemptId && seq == activeAttemptSeq`** | `ERROR` | Clear `activeAttemptId`, `activeAttemptSeq` & `pendingStopReason`; cancel/detach `lookupScope`; persist `ERROR` + `endedAt`. |
| T13 | `STOPPED` / `ERROR` | `ResetToIdle` | Terminal state | `IDLE` | Clear in-memory snapshot pointer & `lastError` (DB history preserved). |
| T14 | `STARTING` | `Service.AttemptSuperseded(oldSId, oldAId, oldSeq, newAId, newSeq)` | **ALL 4 required:** (1) `state == STARTING`; (2) `oldSId == session.id` *(same-session invariant!)*; (3) `newAId == activeAttemptId && newSeq == activeAttemptSeq`; (4) **`oldAId == expectedSupersededAttemptId && oldSeq == expectedSupersededAttemptSeq`** *(both non-null)* | `STARTING` *(unchanged)* | Records `lastCompletedTeardownSeq = oldSeq`; clears `expectedSupersededAttemptId` & `expectedSupersededAttemptSeq`. Does **not** move `new` out of `STARTING` (only `T2` `Started` enters `LISTENING`). Never weakens `Stopped`/`Paused` identity rules! |
| **T15** | **`STARTING` / `LISTENING` only** *(strictly NOT `STOPPING`!)* | `RequestSupersedingAttempt(perms)` *(explicit internal same-session handover operation — NOT ordinary double-tap `Start`/`Resume`!)* | `session != null && activeAttemptId != null && activeAttemptSeq != null && perms.isAppVisible && perms.hasRecordAudio` *(strictly same `session.id`; **no ordinary Pause/Stop teardown in progress**)* | `STARTING` | **Atomically under `stateMutex` (BEFORE unlocking or dispatching!):** copy `expectedSupersededAttemptId = activeAttemptId` and `expectedSupersededAttemptSeq = activeAttemptSeq`; allocate `newAttemptId` (UUID) + strictly higher `newAttemptSeq` (`AtomicLong.incrementAndGet()`); set `state = STARTING`, `pendingStopReason = null`, `activeAttemptId = newAttemptId`, `activeAttemptSeq = newAttemptSeq`; publish `SessionSnapshot`. **After unlocking `stateMutex`:** cancel/detach `lookupScope` (never await), persist `ReadingSession(STARTING)` (best-effort), and call `serviceController.startSession(session.id, newAttemptId, newAttemptSeq)`. Returns `SupersedeRequestResult.Dispatched`. |

> **Strict identity invariant (all lifecycle events):** Every transition consuming an ordinary `ServiceLifecycleEvent` (`T2`–`T12`) **must** verify **`event.sessionId == currentSession.id && event.attemptId == activeAttemptId && event.attemptSeq == activeAttemptSeq`**. For **`T14` (`AttemptSuperseded`)**, the coordinator verifies **all four conditions**: `state == STARTING`, `event.sessionId == currentSession.id`, `event.replacedByAttemptId == activeAttemptId && event.replacedByAttemptSeq == activeAttemptSeq`, **and** `event.attemptId == expectedSupersededAttemptId && event.attemptSeq == expectedSupersededAttemptSeq` (both non-null). Wrong-session, wrong-old-attempt, wrong-replacement-attempt, or stale (non-`STARTING`) handover events are ignored harmlessly with zero state mutation. The *only* coordinator path acting on a non-matching `Started` is Section 5's stale-`Started` cleanup (which dispatches `requestStop(staleSId, staleAId, staleSeq)` without mutating coordinator state).
>
> **Same-session supersession policy & `expectedSuperseded*` population:** **Supersession is strictly restricted to the same logical `session.id` and ONLY allowed from `STARTING` or `LISTENING` — never during `STOPPING`.** Cross-session supersession is prohibited in MVP. `expectedSupersededAttemptId` and `expectedSupersededAttemptSeq` are populated **exclusively** inside **`T15` (`RequestSupersedingAttempt`)** atomically under `stateMutex` *before* `activeAttempt*` swaps and *before* `serviceController.startSession(...)` is dispatched. During **`STOPPING`** (`PAUSE` or `STOP`), `requestSupersedingAttempt(...)` is **deterministically rejected** with **`SupersedeRequestResult.Rejected(TeardownInProgress)`** — zero state mutation, zero `activeAttempt*` overwrite, zero `expectedSuperseded*` write, zero `attemptSeq` increment, and zero `serviceController.startSession(...)` dispatch — guaranteeing ordinary `Paused(old)` / `Stopped(old)` finalization, `activeDurationMs` accounting, and Room persistence always complete intact! (After `PAUSED`, use normal `T6` `RequestResume`; after `STOPPED`, use `ResetToIdle` + `T1` `RequestStart`.) Ordinary fresh `Start` (`T1`) and normal `Resume` (`T6`) leave `expectedSuperseded* = null`. Both fields clear on `T14`, `T2`, `T3`, `T12`, or `ResetToIdle`. Ordinary double-tap `RequestStart`/`RequestResume` during `STARTING`/`LISTENING`/`STOPPING` remain rejected (no-op).
>
> **Idempotency note for FIFO `PauseRequested` / `StopRequested`:** If an in-app `RequestPause` / `RequestStop` already transitioned the coordinator into `STOPPING(PAUSE | STOP)`, a subsequent matching `PauseRequested` / `StopRequested` is an idempotent no-op.

### Critical Pause / Resume Policy (Approved Phase 0 — ADR-014)

- **Pause** = service validates `(sId, aId, seq)`, pushes `PauseRequested`, runs serialized `stopAndClearBuffers()`, calls `stopForeground(STOP_FOREGROUND_REMOVE)`, pushes `Service.Paused` **first**, clears owned IDs, then calls `stopSelfResult(startId)` last → coordinator publishes and persists **`PAUSED`**.
- **Resume** = **foreground-only**. User opens WordWhisper visibly, app checks `RECORD_AUDIO`, allocates a fresh `attemptId` + strictly higher `attemptSeq`, and launches a **new** valid microphone FGS (`PAUSED → STARTING → LISTENING`).
- **Prohibited assumption:** Never assume a background notification action can restart microphone capture.

---

## 4. Explicit Acknowledgement Sequence, Non-Dropping Policy & Deadlock-Free Locking

- **Non-dropping lifecycle delivery:** `ReadingSessionService` calls **`submitServiceEvent(...)`**, backed by `AppContainer`'s **`Channel<ServiceLifecycleEvent>(capacity = Channel.UNLIMITED)`** (FIFO, kept open for the process lifetime). Lifecycle events are tiny and infrequent (tens per hour, never per audio frame), so **`trySend()` never overflows or silently drops** `StartFailed`, `AttemptSuperseded`, `PauseRequested`, `Paused`, `StopRequested`, `Stopped`, or `FatalError`. Callers still check `ChannelResult.isSuccess` and log a non-content error on unexpected closure.

```text
In-app Pause                               Notification ACTION_PAUSE(sId, aId, seq)
  |                                          |
  v                                          v
Coordinator locks stateMutex:              Service enqueues PauseCmd into single-lane
  LISTENING -> STOPPING(pending=PAUSE)     serviceCommandChannel (Channel.UNLIMITED, main-thread
Coordinator UNLOCKS stateMutex:            serialized coroutine — NO interleaving with suspend ops!)
  |-> cancelChildren() on lookupScope        |
  |-> serviceController.requestPause()       v
       |                                   Dequeue validates (sId==owned && aId==owned && seq==owned && !isTearingDown):
       v                                     - Stale? Ignore completely (NO stopSelfResult!)
Enqueued into serviceCommandChannel -------> - Match? Execute strictly in order:
                                                 1. isTearingDown = true; activeTeardownReason = TeardownReason.PAUSE
                                                 2. submitServiceEvent(PauseRequested(sId, aId, seq))
                                                 3. recognitionPipeline.stopAndClearBuffers() [awaited sequentially]
                                                 4. stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false
                                                 5. submitServiceEvent(Paused(sId, aId, seq))  [BEFORE stopSelfResult!]
                                                 6. terminalAckSent = true; clear owned IDs; isTearingDown = false
                                                 7. stopSelfResult(startId)                     [LAST — protects newer queued START!]
                                                      |
                                                      v
                                               submitServiceEvent -> Channel.UNLIMITED (AppContainer)
                                                      |
                                                      v
                                               Coordinator collector (strict sId && aId && seq match):
                                                 - PauseRequested: LISTENING -> STOPPING(PAUSE)
                                                   (no-op if already STOPPING(PAUSE))
                                                 - Paused: STOPPING(PAUSE) -> PAUSED
                                                   (UI reports PAUSED ONLY now!) -> persist PAUSED
```

*(Identical FIFO ordering applies to notification `ACTION_STOP`: `StopRequested` → teardown → `Stopped` → clear IDs → `stopSelfResult(startId)`.)*

---

## 5. Monotonic `attemptSeq`, Serialized Teardown & Handover Protocol

Because Android reuses one `ReadingSessionService` instance and `stopAndClearBuffers()` is a `suspend` function, the service uses **two mechanisms together**:
1. **Monotonic `attemptSeq: Long`** (allocated by `AppContainer`'s `AtomicLong` for the process lifetime — strictly ordered so reordered/late `ACTION_START` intents are always distinguishable from newer attempts).
2. **Single-lane FIFO `serviceCommandChannel = Channel<ServiceCommand>(Channel.UNLIMITED)`** consumed by **one** coroutine on `Dispatchers.Main.immediate`. `onStartCommand()` only checks `attemptSeq` (for `ACTION_START`) and enqueues; **no two starts, teardowns, or supersessions ever execute concurrently**.

Service state (accessed strictly on main thread): `highestSeenAttemptSeq: Long = 0L`, `ownedSessionId: String?`, `ownedAttemptId: String?`, `ownedAttemptSeq: Long?`, `ownedStartId: Int?`, `pendingReplacementSessionId: String?`, `pendingReplacementAttemptId: String?`, `pendingReplacementAttemptSeq: Long?`, `isTearingDown: Boolean`, `activeTeardownReason: TeardownReason?`, `terminalAckSent: Boolean`, `isForeground: Boolean`.

| `onStartCommand` / Single-Lane Queue Rule | Exact Behavior |
|---|---|
| `intent == null` or missing `(sessionId, attemptId, attemptSeq)` | If nothing owned/active and queue empty, call `stopSelfResult(startId)`. Return `START_NOT_STICKY`. |
| `ACTION_START(sId, aId, seq)` with **`seq <= highestSeenAttemptSeq`** *(checked synchronously in `onStartCommand`!)* | **STALE / REORDERED / DUPLICATE `ACTION_START`!** Ignore completely — do **not** enqueue, do **not** disturb active attempt, do **not** call `stopForeground()` or `stopSelfResult(startId)`. Return `START_NOT_STICKY`. |
| `ACTION_START(sId, aId, seq)` with **`seq > highestSeenAttemptSeq`** | Set `highestSeenAttemptSeq = seq` synchronously and enqueue `StartCmd(sId, aId, seq, startId)`. **Even if an older attempt is mid-teardown (`isTearingDown == true`), `StartCmd` waits strictly behind it in the single-lane queue!** |
| `StartCmd` dequeued while older attempt `old` still owned — **DIFFERENT `sessionId` (`sId != oldSId`)** *(cross-session supersession — PROHIBITED)* | **Do NOT tear down `old`!** Do **not** modify `owned*`, `pendingReplacement*`, `isForeground`, or call `stopForeground()` / `stopSelfResult(startId)` (calling `stopSelfResult(startId)` would kill the active `old` session if `startId` is newest!). Submit **`StartFailed(sId, aId, seq, SessionError.SessionMismatch)`** so the rejected caller finishes cleanly while `old` stays undisturbed. |
| `StartCmd` dequeued while older attempt `old` still owned — **SAME `sessionId` (`sId == oldSId`)** *(valid same-session supersession)* | Execute full non-interleaving handover: record `pendingReplacementSessionId = sId`, `pendingReplacementAttemptId = aId`, `pendingReplacementAttemptSeq = seq`; set `isTearingDown = true; activeTeardownReason = TeardownReason.SUPERSEDE` *(distinct from ordinary `STOP`!)* → `stopAndClearBuffers()` → **`submitServiceEvent(AttemptSuperseded(oldSId, oldAId, oldSeq, replacedByAttemptId = aId, replacedByAttemptSeq = seq))`** *(guaranteed `oldSId == sId`!)* → clear `old` IDs, `activeTeardownReason = null`, `isTearingDown = false` → **then** bind `(owned* = sId, aId, seq, startId)`, clear `pendingReplacement*`, set `terminalAckSent = false`, and call `ServiceCompat.startForeground(...)` (`isForeground = true` on success; `submitServiceEvent(Started(sId, aId, seq))`). |
| `StartCmd` `ServiceCompat.startForeground()` throws *(fresh OR after superseding already-foreground `old`!)* | Run `stopAndClearBuffers()`; **if `isForeground`, call `stopForeground(STOP_FOREGROUND_REMOVE)` and set `isForeground = false`**; **`submitServiceEvent(StartFailed(sId, aId, seq, err))`** *before* stopping; set `terminalAckSent = true`; clear `owned*`, `pendingReplacement*`, `activeTeardownReason = null`, `isTearingDown = false`; call **`stopSelfResult(startId)`** last. |
| `ACTION_PAUSE`/`ACTION_STOP(sId, aId, seq)` dequeued — **stale/mismatch** (`sId != owned \|\| aId != owned \|\| seq != owned \|\| isTearingDown`) | **IGNORE COMPLETELY!** Do **not** call `stopAndClearBuffers()`, `stopForeground()`, `stopSelf()`, or **`stopSelfResult(startId)`**. |
| `ACTION_PAUSE`/`ACTION_STOP(sId, aId, seq)` dequeued — **matching active attempt** | `isTearingDown = true; activeTeardownReason = TeardownReason.PAUSE \| STOP` → `submitServiceEvent(PauseRequested / StopRequested)` → `stopAndClearBuffers()` → `stopForeground(STOP_FOREGROUND_REMOVE)` (`isForeground = false`) → **`submitServiceEvent(Paused / Stopped)`** → `terminalAckSent = true` → clear `owned*`, `activeTeardownReason = null`, `isTearingDown = false` → **`stopSelfResult(startId)`** last *(returns `false` safely if a newer `ACTION_START` already entered `onStartCommand` with a higher `startId`!)*. |

#### `Service.onDestroy()` Protocol — Guaranteed Cleanup Across **Every** Lifecycle Phase (Including Supersession)

`RecognitionPipeline.emergencyClearBuffersSync()` is **explicitly contracted** as synchronous, non-suspending, non-throwing (catches internal cleanup errors), and **100% idempotent** — guaranteed safe to run zero, one, or multiple times, **including after partial async `stopAndClearBuffers()` execution**.

| Lifecycle Phase When `onDestroy()` Runs | Actions Executed (Strictly in Order) |
|---|---|
| **Active (`ownedAttemptId != null && !isTearingDown && !terminalAckSent`)** — unexpected OS kill / Task Manager stop | 1. `recognitionPipeline.emergencyClearBuffersSync()`. 2. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 3. `submitServiceEvent(FatalError(ownedSId, ownedAId, ownedSeq, ServiceInterrupted))`. 4. `terminalAckSent = true`; clear `owned*` & `pendingReplacement*`. 5. Close `serviceCommandChannel`, drain any unexecuted queued `StartCmd`s submitting `FatalError(cmd.sId, cmd.aId, cmd.seq, ServiceInterrupted)`, and cancel `serviceScope`. |
| **Mid-supersession teardown (`ownedAttemptId != null && isTearingDown && activeTeardownReason == SUPERSEDE && !terminalAckSent`)** — destroyed while tearing down `old` to hand over to `pendingReplacement*`! | 1. `recognitionPipeline.emergencyClearBuffersSync()` *(completes remaining cleanup safely after partial async teardown!)*. 2. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 3. **Do NOT emit a misleading `Stopped(old)`!** Submit **`FatalError(pendingReplacementSessionId, pendingReplacementAttemptId, pendingReplacementAttemptSeq, ServiceInterrupted)`** so the coordinator transitions `STARTING(new) → ERROR(ServiceInterrupted)` via `T12` and cannot stay stuck in `STARTING`. 4. `terminalAckSent = true`; clear `owned*`, `pendingReplacement*`, `activeTeardownReason = null`, `isTearingDown = false`. 5. Close `serviceCommandChannel`, drain any remaining queued `StartCmd`s submitting `FatalError(..., ServiceInterrupted)`, and cancel `serviceScope`. |
| **Mid-ordinary teardown (`ownedAttemptId != null && isTearingDown && activeTeardownReason in {PAUSE, STOP} && !terminalAckSent`)** — destroyed while ordinary Pause/Stop `stopAndClearBuffers()` was suspended! | 1. `recognitionPipeline.emergencyClearBuffersSync()`. 2. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 3. Emit **exactly one** terminal event: `PAUSE` → `Paused(ownedSId, ownedAId, ownedSeq)`; `STOP` → `Stopped(ownedSId, ownedAId, ownedSeq)`. 4. `terminalAckSent = true`; clear `owned*`, `activeTeardownReason = null`, `isTearingDown = false`. 5. Close `serviceCommandChannel`, drain any remaining queued `StartCmd`s submitting `FatalError(cmd.sId, cmd.aId, cmd.seq, ServiceInterrupted)` *(covers a queued `A2` accepted while `A1` was pausing/stopping!)*, and cancel `serviceScope`. |
| **Post-ack (`ownedAttemptId == null \|\| terminalAckSent`)** — normal destroy after `stopSelfResult(startId)` | 1. Call `recognitionPipeline.emergencyClearBuffersSync()` defensively (idempotent no-op). 2. Do **not** emit a duplicate terminal event for already-acked attempt. 3. Close `serviceCommandChannel`, drain any unexecuted queued `StartCmd`s submitting `FatalError(cmd.sId, cmd.aId, cmd.seq, ServiceInterrupted)`, and cancel `serviceScope`. |
| **Idle / never started (`ownedAttemptId == null && !isForeground`)** | 1. Close `serviceCommandChannel`, drain any unexecuted queued `StartCmd`s submitting `FatalError(...)` (if any), and cancel `serviceScope`. Zero spurious events. |

| Coordinator Failure / Race Case | Where Caught | Action & Cleanup | State Transition & Persistence |
|---|---|---|---|
| **1. Caller-site failure:** `startForegroundService()` throws before `onStartCommand()` runs | `AndroidSessionServiceController.startSession(...)` | Returns `StartDispatchResult.Failed(ForegroundStartRejected)`; no service instance exists. | `STARTING → ERROR(ForegroundStartRejected)`; clears `activeAttemptId`/`activeAttemptSeq`; persists `ERROR` + `endedAt`. |
| **2. Service-site failure:** `ServiceCompat.startForeground()` throws | `ReadingSessionService` single-lane `StartCmd` | Full cleanup (including `stopForeground(REMOVE)` if previously foreground); emits `StartFailed(sId, aId, seq, err)` before `stopSelfResult(startId)`. | Strict `(sId, aId, seq)` match → `STARTING → ERROR`; clears active attempt; persists `ERROR` + `endedAt`. |
| **3. Late / stale `Service.Started(sId, oldAId, oldSeq)`** | `SessionCoordinator` collector | Sees `state != STARTING` or `(sId, aId, seq)` mismatch. Does **not** enter `LISTENING`. Dispatches `serviceController.requestStop(sId, oldAId, oldSeq)`. | State unchanged; zero orphaned FGS! |
| **4. Late `Paused`/`Stopped`/`PauseRequested`/`StopRequested`/`StartFailed`/`FatalError` for superseded attempt** | `SessionCoordinator` collector | Fails strict `(sId, aId, seq)` check → **ignored harmlessly**. | Active attempt remains intact until its own matching acknowledgement arrives! |

---

## 6. Invalid Transitions & Idempotency Rules

| Current State | Trigger | Behavior |
|---|---|---|
| `IDLE` | `Pause` / `Resume` / `Stop` | No-op (typed rejection, zero FGS call). |
| `STARTING` | `Start` / `Resume` / `Pause` | **Definitive rule:** All three are **rejected / no-op** while in `STARTING` (prevents duplicate FGS launches and ambiguous pause-before-start races). Only `Stop` cancels an in-flight startup cleanly per `T8`. |
| `LISTENING` | `Start` / `Resume` | No-op (idempotent). |
| `PAUSED` | `Pause` | No-op (FGS already stopped). |
| `PAUSED` | `Resume(isAppVisible = false)` | Rejected (`ForegroundRequired`); **zero** FGS start attempt. |
| `PAUSED` | `Resume(hasRecordAudio = false)` | Rejected (`MicPermissionDenied`); prompt rationale in visible UI. |
| `STOPPING` | `Start` / `Resume` / `Pause` / duplicate `Stop` / **`RequestSupersedingAttempt`** | `Start`/`Resume`/`Pause`/duplicate `Stop`: no-op (`Stop` is strictly idempotent). **`RequestSupersedingAttempt`:** deterministically rejected with **`SupersedeRequestResult.Rejected(TeardownInProgress)`** — zero mutation, zero `startSession` dispatch, preserving `A1`'s ordinary `Paused`/`Stopped` finalization & `activeDurationMs` accounting! |
| `STOPPED` | `Start` / `Resume` / `Pause` / duplicate `Stop` / `RequestSupersedingAttempt` | No-op (`RequestSupersedingAttempt` returns `Rejected(InvalidState)`). |
| `IDLE` / `PAUSED` / `ERROR` | `RequestSupersedingAttempt` | Rejected with `SupersedeRequestResult.Rejected(InvalidState)` (use normal `T1` Start or `T6` Resume). |
| `ERROR` | `Start` / `Resume` / `Pause` | Rejected until explicit `Stop` or `ResetToIdle`. |

---

## 7. Process-Death Recovery & DB Write Failures

- **OS kill / Task Manager stop:** `onStartCommand()` returns **`START_NOT_STICKY`**. On next cold launch, `SessionCoordinator` reconciles orphaned `STARTING`, `LISTENING`, and `STOPPING` rows in Room to **`ERROR(SERVICE_INTERRUPTED)`** (setting `endedAt` if null). `PAUSED` and `STOPPED` rows are untouched. **Never auto-resumes microphone capture.**
- **DB write failure during Pause / Stop / Error:** Catch SQLite exceptions, emit `PersistenceFailure`, and **never** skip or delay service/capture cleanup. Privacy and microphone release always take priority over database writes.
