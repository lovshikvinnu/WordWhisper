# WordWhisper — M1 Domain Models and Session State Machine

**Status:** Proposed (M1.3 planning specification — Hardened Option A; **no source files created**)  
**Traceability:** `FR-01`, `FR-02`, `FR-03.4`, `FR-04`, `AC-01`, `AC-02`, `AC-12`, `PAC-05`, `ADR-005`, `ADR-007`, `ADR-008`, `ADR-014`, `RISK-01`, `RISK-02`, `RISK-07`, `RISK-10`.

> **State naming alignment:** Preserves the **7 canonical Phase 0 states** (`IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR` — [`PRODUCT_REQUIREMENTS.md`](../PRODUCT_REQUIREMENTS.md) `FR-01.3`). **`LISTENING`** corresponds to *"Active"*; **`STOPPED`** is the explicit permanently closed terminal state before resetting to `IDLE`. **No 8th public `SessionState` is introduced:** transient teardown intent (`PAUSE` vs `STOP`) is carried via `pendingStopReason: PendingStopReason?` while `state == STOPPING`.

---

## 1. Proposed Domain Models (`core/model`)

Pure-Kotlin immutable models (zero `android.*` imports):

| Model | Fields / Variants | Responsibility |
|---|---|---|
| **`SessionState`** (enum) | `IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR` | Canonical lifecycle state — never reports `PAUSED` or `STOPPED` while FGS teardown is still pending, and never reports `LISTENING` until `Started` is acknowledged for the active attempt. |
| **`PendingStopReason`** (enum) | `PAUSE`, `STOP` | Distinguishes whether an in-flight `STOPPING` teardown finishes into `PAUSED` or permanently closed `STOPPED` (UI may show *"Pausing…"* / *"Stopping…"* honestly). |
| **`AttemptIdentity`** (value) | `sessionId: String`, `attemptId: String`, `attemptSeq: Long` | Complete correlation key used for every lifecycle event, handover slot, and at-most-once attempt finalization record. Never correlate by `sessionId` alone. |
| **`ExpectedSupersededAttempt`** (value) | `identity: AttemptIdentity`, `segmentStartedAtMs: Long?`, `segmentStartedMonotonicMs: Long?` | Single unresolved handover slot populated exclusively by `T15`. Stores `A1`'s full identity plus captured start timestamps (if `A1` entered `LISTENING`) so `A1` duration is preserved accurately across supersession. |
| **`DurationStatus`** (enum) | `KNOWN`, `INDETERMINATE` | Reports whether a session's cumulative `activeDurationMs` is fully accounted for (`KNOWN`) or missing/unconfirmed for at least one segment (`INDETERMINATE`). **Never fabricate duration when timestamps or cleanup outcome are unavailable.** |
| **`CleanupOutcome`** (enum) | `RELEASED`, `ALREADY_RELEASED`, `NOT_STARTED`, `FAILED`, `IN_FLIGHT_UNCONFIRMED` | Honest result returned by the serialized single-flight resource releaser. `ServiceDestroyed` / `FatalError(ServiceInterrupted)` **only** prove hardware release when `cleanupOutcome` ∈ `{RELEASED, ALREADY_RELEASED, NOT_STARTED}`. |
| **`SupersedeRequestResult`** (sealed) | `Dispatched` \| `Rejected(reason: SupersedeRejectionReason)` | Typed outcome returned by `SessionCoordinator.requestSupersedingAttempt(...)`. |
| **`SupersedeRejectionReason`** (enum) | `TeardownInProgress`, `InvalidState`, `SessionMismatch`, `IncompleteAttemptIdentity`, `SupersessionAlreadyPending`, `PermissionOrVisibilityMissing` | Explicit non-mutating rejection reasons for `T15`. |
| **`TeardownReason`** (enum, service-internal) | `PAUSE`, `STOP`, `SUPERSEDE` | Distinguishes ordinary user Pause/Stop teardowns from supersession handover inside `ReadingSessionService` so `onDestroy()` never emits a misleading `Stopped(old)` during handover. |
| **`ReadingSession`** | `id: String` (UUID), `startedAtEpochMs: Long`, `endedAtEpochMs: Long?`, `state: SessionState`, `isClosed: Boolean`, `activeDurationMs: Long`, `durationStatus: DurationStatus`, `cleanupIndeterminate: Boolean`, `wordsAcceptedCount: Int`, `lastSegmentStartedAtMs: Long?`, `lastSegmentStartedMonotonicMs: Long?` | Tracks one user-started reading session. Once `isClosed == true` (`STOPPED`), no further `Start`, `Resume`, or `Supersede` may target `id`. Never owns dictionary definitions. |
| **`PermissionSnapshot`** | `hasRecordAudio: Boolean`, `hasPostNotifications: Boolean`, `hasOverlayPermission: Boolean`, `isAppVisible: Boolean` | Evaluated synchronously before `Start`, `Resume`, and `T15`. |
| **`RecognitionEvent`** | `rawText: String`, `normalizedWord: String`, `confidence: Float?` (**nullable — never fabricated**), `modelId: String`, `utteranceDurationMs: Long`, `detectedAtEpochMs: Long` | Local validated event emitted by `RecognitionPipeline` (M2/M3). Test-only fakes in M1. |
| **`LookupStatus`** (enum) | `CACHED`, `FETCHED`, `NOT_FOUND`, `OFFLINE`, `RATE_LIMITED`, `ERROR`, `PENDING_M3` | Honest status stored per `SessionWord`; distinguishes recognition from dictionary confirmation. |
| **`SessionError`** (sealed) | `MicPermissionDenied`, `MicPermissionRevoked`, `ForegroundStartRejected(reason)`, `SessionMismatch`, `SessionClosed`, `AudioUnavailable`, `CaptureSilenced`, `ServiceInterrupted`, `CleanupFailed`, `PersistenceFailure(detail)`, `Unknown(detail)` | Typed actionable errors without raw audio or ambient transcripts. |
| **`SessionSnapshot`** | `session: ReadingSession?`, `activeAttempt: AttemptIdentity?`, `expectedSupersededAttempt: ExpectedSupersededAttempt?`, `lastCompletedTeardownSeq: Long?`, `state: SessionState`, `pendingStopReason: PendingStopReason?`, `notificationsReducedMode: Boolean`, `lastError: SessionError?`, `lastAcceptedWord: String?` | Single UI-observable state emitted via `StateFlow`. |
| **`ServiceLifecycleEvent`** (sealed) | `Started`, `StartFailed`, `AttemptSuperseded`, `PauseRequested`, `StopRequested`, `Paused`, `Stopped`, `FatalError`, `ServiceDestroyed` | Carries complete `(sessionId, attemptId, attemptSeq)`, `eventTimestampEpochMs: Long?`, `eventMonotonicMs: Long?`, and (on terminal/destruction paths) `cleanupOutcome: CleanupOutcome`. Delivered non-blockingly via **`submitServiceEvent(...)`** (`Channel.UNLIMITED`, FIFO). |

> **Known recognition limitation:** `RecognitionEvent` contains **no speaker identity field** because MVP does not verify speaker identity. Single-token output does not prove user intent — ambient TV, nearby conversations, other speakers, or sentence fragments may trigger false lookups in M2/M3. Dictionary membership must **never** be used to silently autocorrect or validate `normalizedWord`.

---

## 2. Canonical Session State Machine

```text
                             Start (visible + RECORD_AUDIO, new attemptId + attemptSeq)
       +-----------------------------------------------------------------------+
       |                                                                       v
    [IDLE] <---- ResetToIdle ----- [STOPPED] <---- ServiceStopped -------- [STOPPING]
       ^                          (isClosed=true)   (pending=STOP)           ^  |  ^
       |                              ^                                      |  |  |
       |              Stop from       |                       ServicePaused  |  |  | Pause / Stop
       |              PAUSED / ERROR  |                       (pending=PAUSE)|  |  | (sets pendingStopReason)
       |                              |                                      |  v  |
       |                          [PAUSED] <---------------------------------+  |  |
       |                           |                                            |  |
       |  Resume (visible +        | (new attemptId + higher attemptSeq)        |  |
       |  RECORD_AUDIO -> new FGS) +--------------> [STARTING]                  |  |
       |                                              |   |                     |  |
       |                                              |   +-- Started --------->[LISTENING]
       |                                              |      (matching tuple)      |
       |                                              |                            |
       |                                StartFailed --+                            |
       |                                (caller OR svc)   FatalError /             |
       |                                              |   ServiceDestroyed --------+
       |                                              v
       +---- ResetToIdle <------------------------ [ERROR]
                                 (Stop -> STOPPED, isClosed=true)
```

> **`STOPPING` is an uninterruptible teardown barrier (Hardened Option A):** For MVP, `requestSupersedingAttempt(...)` is **never** accepted during `STOPPING(PAUSE)` or `STOPPING(STOP)`. There is **no** pending replacement request, **no** hidden queue, **no** 8th public state, and **no** suspended caller-side retry mechanism. After `PAUSED`, resume uses normal `T6` `RequestResume`. After `STOPPED` (`isClosed = true`), a new reading session requires `ResetToIdle` + `T1` `RequestStart`.

---

## 3. Valid Transition Table (`T1`–`T15`)

| # | Current State | Trigger / Event | Preconditions | Next State | Postconditions / Side Effects |
|---|---|---|---|---|---|
| T1 | `IDLE` | `RequestStart(perms)` | `isAppVisible && hasRecordAudio` | `STARTING` | Generate new `sessionId`, `attemptId` (UUID), and monotonic **`attemptSeq: Long`** (`AppContainer` `AtomicLong.incrementAndGet()`); initialize `ReadingSession(STARTING, isClosed = false, durationStatus = KNOWN)`; clear `expectedSupersededAttempt = null`; release `stateMutex`; persist `ReadingSession(STARTING)`; call `serviceController.startSession(sessionId, attemptId, attemptSeq)`. |
| T2 | `STARTING` | `Service.Started(sId, aId, seq, ts)` | Matches `activeAttempt` *(stale mismatch handled by §8!)* | `LISTENING` | Record `lastSegmentStartedAtMs = ts.epochMs`, `lastSegmentStartedMonotonicMs = ts.monotonicMs`; clear `expectedSupersededAttempt` only if already finalized or leave for `A1`'s terminal event (**see §4!**); persist `LISTENING`. |
| T3 | `STARTING` | `StartFailed(sId, aId, seq, err, cleanup, ts)` *(caller-site OR service-site)* | Matches `activeAttempt` *(if matches `expectedSupersededAttempt`, see §4!)* | `ERROR` | Finalize `activeAttempt` once (`0 ms` listening duration); if `cleanup` ∈ `{FAILED, IN_FLIGHT_UNCONFIRMED}`, set `cleanupIndeterminate = true` & `durationStatus = INDETERMINATE`; clear `activeAttempt`; set `lastError = err`; persist `ERROR` + `endedAt` (zero dangling `STARTING` row). |
| T4 | `LISTENING` | `RequestPause` *(in-app)* OR `Service.PauseRequested(sId, aId, seq)` *(notification `ACTION_PAUSE`)* | Active non-closed session + matching `activeAttempt` for event | `STOPPING` (`pending = PAUSE`) | **Do NOT publish `PAUSED` yet!** Release `stateMutex`; cancel/detach `lookupScope` (never await). For in-app path, call `serviceController.requestPause(sId, aId, seq)`. For notification path, service has already queued teardown & emitted `PauseRequested` first into FIFO `Channel.UNLIMITED`. |
| T5 | `STOPPING` (`pending = PAUSE`) | `Service.Paused(sId, aId, seq, cleanup, ts)` | Matches `activeAttempt` | `PAUSED` | Finalize `activeAttempt` once using §7 accounting rules (accumulate segment duration or mark `INDETERMINATE`); clear `activeAttempt` & `pendingStopReason`; persist `PAUSED`. **UI now honestly reports `PAUSED`.** |
| T6 | `PAUSED` | `RequestResume(perms)` | **`session != null && !session.isClosed && isAppVisible && hasRecordAudio`** | `STARTING` | Generate **new `attemptId`** and strictly higher **`attemptSeq`** for existing `session.id`; ensure `expectedSupersededAttempt == null`; release `stateMutex`; persist `STARTING`; call `serviceController.startSession(session.id, newAttemptId, newAttemptSeq)`. |
| T7 | `LISTENING` | `RequestStop` *(in-app)* OR `Service.StopRequested(sId, aId, seq)` *(notification `ACTION_STOP`)* | Active session + matching `activeAttempt` for event | `STOPPING` (`pending = STOP`) | Release `stateMutex`; cancel/detach `lookupScope` (never await). For in-app path, call `serviceController.requestStop(sId, aId, seq)`. For notification path, service emits `StopRequested` first in FIFO order before teardown. |
| T8 | `STARTING` | `RequestStop` OR `Service.StopRequested(sId, aId, seq)` | Startup in flight + matching `activeAttempt` for event | `STOPPING` (`pending = STOP`) | Cancel/detach `lookupScope`; for in-app path, call `serviceController.requestStop(sId, aId, seq)`. Late `Started(sId, aId, seq)` is rejected & told to stop (§8). |
| T9 | `STOPPING` (`pending = STOP`) | `Service.Stopped(sId, aId, seq, cleanup, ts)` *(or raced `Service.Paused`)* | Matches `activeAttempt` | `STOPPED` (`isClosed = true`) | Finalize `activeAttempt` once per §7 (accumulate duration if started, or `0 ms` if never started, or `INDETERMINATE` if cleanup/timestamp missing); mark **`isClosed = true`**; clear `activeAttempt` & `pendingStopReason`; persist `STOPPED` + `endedAt` *(if known)*. |
| T10 | `STOPPING` (`pending = PAUSE`) | `RequestStop` OR `Service.StopRequested(sId, aId, seq)` | Teardown in flight + matching `activeAttempt` for event | `STOPPING` (`pending = STOP`) | Upgrade `pendingStopReason` to `STOP` so final ack lands cleanly in permanently closed `STOPPED` (never `PAUSED`). |
| T11 | `PAUSED` / `ERROR` | `RequestStop` | FGS already stopped | `STOPPED` (`isClosed = true`) | Idempotent finalization: mark `isClosed = true`; persist `STOPPED` + `endedAt` (preserving `durationStatus`). |
| T12 | `STARTING` / `LISTENING` / `STOPPING` | `FatalError` OR `ServiceDestroyed` matching `activeAttempt` | Matches `activeAttempt` *(if matches `expectedSupersededAttempt`, see §4!)* | `ERROR` | Finalize `activeAttempt` once per §7 (setting `cleanupIndeterminate = true` & `durationStatus = INDETERMINATE` unless `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}` and timestamps are known); clear `activeAttempt` & `pendingStopReason`; cancel/detach `lookupScope`; persist `ERROR` + `endedAt` *(if known)*. |
| T13 | `STOPPED` / `ERROR` | `ResetToIdle` | Terminal state | `IDLE` | Clear in-memory snapshot pointer & `lastError` (DB history preserved; `isClosed` remains `true` in Room for `STOPPED` rows). |
| T14 | `STARTING` | `Service.AttemptSuperseded(oldSId, oldAId, oldSeq, newAId, newSeq, cleanup, ts)` | **ALL 4 required:** (1) `state == STARTING`; (2) `oldSId == session.id` *(same-session invariant)*; (3) `newAId == activeAttempt.attemptId && newSeq == activeAttempt.attemptSeq`; (4) **`(oldSId, oldAId, oldSeq) == expectedSupersededAttempt.identity`** *(non-null)* | `STARTING` *(unchanged)* | Finalize `A1` once per §7 (using `expectedSupersededAttempt.segmentStarted*` and `ts`, marking `INDETERMINATE` if `cleanup` failed/unconfirmed); record `lastCompletedTeardownSeq = oldSeq`; clear `expectedSupersededAttempt = null`. Does **not** move `A2` out of `STARTING` (only `T2` `Started(A2)` enters `LISTENING`). Never weakens `Stopped`/`Paused` identity rules! |
| **T15** | **`STARTING` / `LISTENING` only** *(strictly NOT `STOPPING`!)* | `RequestSupersedingAttempt(targetSessionId, perms)` *(explicit internal same-session handover)* | **ALL required under `stateMutex`:** (1) `state in {STARTING, LISTENING}`; (2) `session != null && !session.isClosed`; (3) `targetSessionId == session.id`; (4) `activeAttempt != null` *(complete ID + seq)*; (5) **`expectedSupersededAttempt == null`** *(no unresolved supersession!)*; (6) `perms.isAppVisible && perms.hasRecordAudio` | `STARTING` | **Atomically under `stateMutex` (BEFORE unlocking or dispatching!):** (1) snapshot complete `A1` identity + `segmentStartedAtMs`/`segmentStartedMonotonicMs` into `expectedSupersededAttempt`; (2) allocate `A2` UUID + strictly higher `newAttemptSeq` (`AtomicLong.incrementAndGet()`); (3) set `state = STARTING`, `pendingStopReason = null`, `activeAttempt = A2`, clear `session.lastSegmentStarted* = null`; (4) store `expectedSupersededAttempt = A1`; (5) publish `SessionSnapshot`. **Release `stateMutex`**, then cancel/detach `lookupScope` (never await), persist `ReadingSession(STARTING)` (best-effort), and dispatch `serviceController.startSession(session.id, A2.attemptId, A2.attemptSeq)`. Returns `SupersedeRequestResult.Dispatched`. |

### `T15` Hardened Option A Rejection Contract (Single Unresolved Supersession)

If **any** `T15` precondition fails under `stateMutex`, `requestSupersedingAttempt(...)` returns a typed rejection **without** mutating coordinator state, `activeAttempt`, `expectedSupersededAttempt`, or `attemptSeq`, and **without** dispatching any `StartCmd`:

| Failed Condition | Returned Rejection |
|---|---|
| `state == STOPPING` (`PAUSE` or `STOP`) | `SupersedeRequestResult.Rejected(TeardownInProgress)` |
| `state in {IDLE, PAUSED, STOPPED, ERROR}` or `session.isClosed` | `SupersedeRequestResult.Rejected(InvalidState)` |
| `session == null \|\| targetSessionId != session.id` | `SupersedeRequestResult.Rejected(SessionMismatch)` |
| `activeAttempt == null` | `SupersedeRequestResult.Rejected(IncompleteAttemptIdentity)` |
| **`expectedSupersededAttempt != null`** *(second `T15` while `A1` unresolved)* | **`SupersedeRequestResult.Rejected(SupersessionAlreadyPending)`** |
| `!perms.isAppVisible \|\| !perms.hasRecordAudio` | `SupersedeRequestResult.Rejected(PermissionOrVisibilityMissing)` |

- **No overwrite, no rollback:** `expectedSupersededAttempt` is **never** overwritten while non-null. Once a `T15` commits under `stateMutex`, its allocated `attemptSeq` is **never** rolled back or reused even if dispatch subsequently fails.
- **Same-session invariant:** Cross-session supersession is prohibited in MVP.

### Critical Pause / Resume Policy (Approved Phase 0 — ADR-014)

- **Pause** = service validates `(sId, aId, seq)`, pushes `PauseRequested`, runs serialized single-flight `stopAndClearBuffers()`, calls `stopForeground(STOP_FOREGROUND_REMOVE)`, pushes `Service.Paused` (with honest `cleanupOutcome` & timestamp) **first**, clears owned IDs, then calls `stopSelfResult(startId)` last → coordinator publishes and persists **`PAUSED`**.
- **Resume** = **foreground-only**. User opens WordWhisper visibly, app checks `!session.isClosed && hasRecordAudio`, allocates a fresh `attemptId` + strictly higher `attemptSeq`, and launches a **new** valid microphone FGS (`PAUSED → STARTING → LISTENING`).
- **Prohibited assumption:** Never assume a background notification action can restart microphone capture.

---

## 4. Old-Attempt Failure Race & `Started(A1)`-After-`T15` Protocol

When `T15` promotes `A2` to `activeAttempt` while storing `A1` in `expectedSupersededAttempt`, `A1` may still emit events **before `A2`'s `StartCmd` is dequeued** by the service:

1. **`StartFailed(A1)`, `FatalError(A1)`, `Paused(A1)`, `Stopped(A1)`, or `ServiceDestroyed(A1)` matching `expectedSupersededAttempt.identity`:**
   - Correlated strictly using the full `(sessionId, attemptId, attemptSeq)` tuple — **never** by `sessionId` alone.
   - Finalizes `A1` **at most once** using §7 rules (recording `A1`'s duration or `INDETERMINATE` outcome and updating `lastCompletedTeardownSeq = A1.attemptSeq`).
   - Clears `expectedSupersededAttempt = null`.
   - **Does NOT transition `A2` into `ERROR`!** `A2` remains in `STARTING` and proceeds normally when its `StartCmd(A2)` is dequeued (seeing `ownedAttempt == null`, so `A2` starts as a fresh attempt with **no** misleading `AttemptSuperseded`).
   - If `A2` itself later emits `StartFailed(A2)` or `FatalError(A2)`, that matches `activeAttempt` and is handled strictly as `A2`'s failure (`T3` / `T12`).
2. **`Started(A1)` arriving after `T15` made `A2` active:**
   - Does **NOT** promote `A1` to `LISTENING`, does **NOT** change `state` (stays `STARTING(A2)`), and does **NOT** touch `session.lastSegmentStarted*` (reserved for `A2`).
   - If `A1` matches `expectedSupersededAttempt.identity` **and** `expectedSupersededAttempt.segmentStartedAtMs == null` and `A1` is not yet finalized, records `expectedSupersededAttempt.segmentStartedAtMs = event.eventTimestampEpochMs` and `segmentStartedMonotonicMs = event.eventMonotonicMs` so `A1`'s brief listening interval before teardown is accurately accounted when `A1` finalizes (without fabricating timestamps if null).
   - Dispatches `serviceController.requestStop(A1.sessionId, A1.attemptId, A1.attemptSeq)` as a defensive cleanup safety call (ignored harmlessly by the service if `A1` is already terminated or superseded).
3. **Duplicate or late `A1` events after `A1` is finalized:**
   - Rejected by the bounded `finalizedAttempts` set keyed by `AttemptIdentity` — **never** alters `A2` and **never** double-finalizes or double-counts `A1`'s duration.
4. **Why `T2` (`Started(A2)`) does NOT blindly wipe an unfinalized `expectedSupersededAttempt`:**
   - Under single-lane command processing, `A1`'s `AttemptSuperseded` / terminal event precedes `Started(A2)`. If an independent callback or test harness delivers `Started(A2)` while `expectedSupersededAttempt` is still non-null, `expectedSupersededAttempt` is **preserved** until `A1`'s terminal event arrives (so `A1` finalization and accounting are not lost!).

---

## 5. Service Ownership, Cleanup Invariants & Event Producer Origins

### Seven Mandatory Service Ownership & Cleanup Invariants

1. **Single capture owner:** At most one attempt owns microphone resources (`ownedAttempt`) at any instant.
2. **Release before clearing & claiming completion:** Every terminal path releases capture resources *before* clearing `ownedAttempt` and *before* emitting a terminal acknowledgement claiming `cleanupOutcome = RELEASED` (or `ALREADY_RELEASED`).
3. **Single-lane command processor:** `serviceCommandChannel` (`Channel.UNLIMITED`) is drained sequentially by **one** coroutine on `Dispatchers.Main.immediate`. No two starts, teardowns, or supersessions execute concurrently.
4. **No mid-cleanup conversion:** Ordinary `PAUSE` and `STOP` teardowns (`activeTeardownReason in {PAUSE, STOP}`) can **never** be converted into `SUPERSEDE` midway through cleanup.
5. **Fresh start after completed termination:** A `StartCmd` received after the previous attempt has already terminated may start as a fresh attempt (`ownedAttempt == null`), provided the previous attempt's cleanup and terminal-event contract completed.
6. **Clean failure release:** Any failed start or capture error releases microphone resources and clears stale ownership before stopping.
7. **Idempotent cleanup:** All cleanup paths (`stopAndClearBuffers()` and `emergencyClearBuffersSync()`) delegate to a **single serialized, idempotent resource releaser** safe against duplicate termination requests and concurrent `onDestroy()`.

### Event Producers & Ordering Guarantees

| Event | Allowed Producer(s) | Ordering Guarantee |
|---|---|---|
| `AttemptSuperseded(A1 → A2)` | **Single-lane command processor only** | Strictly FIFO with other command-processor events (`AttemptSuperseded(A1→A2)` strictly precedes `Started(A2)`). |
| `Started(A2)` | **Single-lane command processor only** | Strictly FIFO with command-processor events; emitted only after `startForeground()` succeeds. |
| `StartFailed(A1)` | **Single-lane command processor** (or `SessionServiceController` on caller-site `startForegroundService()` throw) | Service-site `StartFailed` is FIFO in command processor and precedes `stopSelfResult(startId)`. Caller-site `StartFailed` has no service instance. |
| `PauseRequested` / `StopRequested` | **Single-lane command processor only** | Strictly FIFO before corresponding `Paused` / `Stopped`. |
| `Paused(A1)` / `Stopped(A1)` | **Single-lane command processor** (or **`onDestroy()`** during ordinary `PAUSE`/`STOP` teardown) | Command-processor emission precedes `stopSelfResult(startId)`. `onDestroy()` emits only if `!terminalAckSent`. |
| `FatalError(A1)` | **Single-lane command processor**, **independent capture callbacks** (M2+, e.g., `AudioRecordingCallback` / silencing / hardware read error), **or `onDestroy()`** | **NO global FIFO guarantee across independent producers!** FIFO holds only *within* the command processor. Independent callbacks must either enqueue a command onto `serviceCommandChannel` OR carry full `AttemptIdentity` + timestamps and rely on coordinator idempotency (§8). |
| `ServiceDestroyed` | **`onDestroy()` only** | Reports exact `CleanupOutcome`; **NOT** proof of successful cleanup unless `cleanupOutcome` ∈ `{RELEASED, ALREADY_RELEASED, NOT_STARTED}`. |

> **Honesty rule on ordering:** We explicitly do **not** claim that FIFO command processing automatically orders events from independent capture callbacks or `onDestroy()`. Global safety relies on complete `AttemptIdentity` matching plus at-most-once finalization keyed by `AttemptIdentity`.

### `onStartCommand` & Single-Lane Queue Rules

Service state (accessed strictly on main thread): `highestSeenAttemptSeq: Long = 0L`, `ownedAttempt: AttemptIdentity?`, `ownedStartId: Int?`, `pendingReplacement: AttemptIdentity?`, `isTearingDown: Boolean`, `activeTeardownReason: TeardownReason?`, `terminalAckSent: Boolean`, `isForeground: Boolean`, `isDestroyed: Boolean`.

| `onStartCommand` / Queue Rule | Exact Behavior |
|---|---|
| `intent == null` or missing `(sessionId, attemptId, attemptSeq)` | If nothing owned and queue empty, call `stopSelfResult(startId)`. Return `START_NOT_STICKY`. |
| `ACTION_START(sId, aId, seq)` with **`seq <= highestSeenAttemptSeq`** | **STALE / REORDERED / DUPLICATE `ACTION_START`!** Ignore synchronously — do not enqueue, disturb active attempt, or call `stopForeground()` / `stopSelfResult(startId)`. Return `START_NOT_STICKY`. |
| `ACTION_START(sId, aId, seq)` with **`seq > highestSeenAttemptSeq`** | Update `highestSeenAttemptSeq = seq` synchronously and enqueue `StartCmd(sId, aId, seq, startId)`. Waits strictly behind any in-flight teardown in the single-lane queue. |
| `StartCmd` dequeued while `old` still owned — **DIFFERENT `sessionId`** | **PROHIBITED cross-session supersession.** Do not tear down `old`, modify `ownedAttempt`/`pendingReplacement`/`isForeground`, or call `stopSelfResult(startId)`. Submit `StartFailed(sId, aId, seq, SessionError.SessionMismatch, NOT_STARTED)`. |
| `StartCmd` dequeued while `old` still owned — **SAME `sessionId`** | Set `pendingReplacement = (sId, aId, seq)`, `isTearingDown = true`, `activeTeardownReason = TeardownReason.SUPERSEDE` → await serialized `stopAndClearBuffers()` (returns `cleanupOutcome`) → submit `AttemptSuperseded(old, replacedBy = (aId, seq), cleanupOutcome, ts)` → clear `old` IDs, `activeTeardownReason = null`, `isTearingDown = false` → bind `ownedAttempt = (sId, aId, seq)`, `ownedStartId = startId`, clear `pendingReplacement`, set `terminalAckSent = false` → call `ServiceCompat.startForeground(...)` (`isForeground = true` → submit `Started`). |
| `StartCmd` `ServiceCompat.startForeground()` throws *(fresh or post-supersede)* | Await serialized `stopAndClearBuffers()` (`cleanupOutcome`); if `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE)` (`isForeground = false`); submit `StartFailed(sId, aId, seq, err, cleanupOutcome, ts)` **before** stopping; `terminalAckSent = true`; clear `ownedAttempt`, `pendingReplacement`, `activeTeardownReason = null`, `isTearingDown = false`; call `stopSelfResult(startId)` **last**. |
| `ACTION_PAUSE`/`ACTION_STOP(sId, aId, seq)` dequeued — **stale/mismatch or `isTearingDown`** | **IGNORE COMPLETELY.** Never call `stopAndClearBuffers()`, `stopForeground()`, or `stopSelfResult(startId)`. |
| `ACTION_PAUSE`/`ACTION_STOP(sId, aId, seq)` dequeued — **matching active attempt** | `isTearingDown = true; activeTeardownReason = PAUSE \| STOP` → submit `PauseRequested`/`StopRequested` → await serialized `stopAndClearBuffers()` (`cleanupOutcome`) → `stopForeground(STOP_FOREGROUND_REMOVE)` (`isForeground = false`) → submit `Paused`/`Stopped` (with `cleanupOutcome`, `ts`) → `terminalAckSent = true` → clear `ownedAttempt`, `activeTeardownReason = null`, `isTearingDown = false` → `stopSelfResult(startId)` **last**. |

---

## 6. Serialized, Idempotent `Service.onDestroy()` Contract

### Single-Flight Hardware Release Guard (Zero Concurrent Cleanup)

`RecognitionPipeline` exposes a single serialized resource releaser (`AudioResourceReleaser` — non-suspending `@Synchronized` / `AtomicReference<ReleaseState>` state machine: `IDLE → RELEASING → RELEASED | FAILED`) shared by **both** `stopAndClearBuffers()` and `emergencyClearBuffersSync()`:

- **Guarantee:** Two callers (e.g., suspended `stopAndClearBuffers()` and synchronous `onDestroy()`) **can never** concurrently invoke native release on the same `AudioRecord` / pipeline handle.
- If `state == IDLE`: transitions atomically to `RELEASING`, performs bounded non-suspending hardware release & buffer zeroing, transitions to `RELEASED` (or `FAILED` on exception), returns `RELEASED` / `FAILED`.
- If `state == RELEASED`: immediate idempotent no-op returning `ALREADY_RELEASED`.
- If `state == FAILED`: immediate idempotent no-op returning `FAILED` (does not retry destructively).
- If `state == RELEASING` (another thread is currently inside the native release call): `onDestroy()` does **not** issue a competing native release and does **not** spin indefinitely; it records `destroyRequested = true` and returns **`CleanupOutcome.IN_FLIGHT_UNCONFIRMED`**.

### Synchronous vs. Non-Guaranteed Work Inside `onDestroy()`

| Category | Exact Guarantees |
|---|---|
| **Can execute synchronously in `onDestroy()`** | Set `isDestroyed = true`; call bounded single-flight `emergencyClearBuffersSync()` (obtaining exact `CleanupOutcome`); call `stopForeground(STOP_FOREGROUND_REMOVE)` if `isForeground`; submit typed destruction/terminal event via non-blocking `submitServiceEvent(...)`; close `serviceCommandChannel`; drain unexecuted queued `StartCmd`s; call `serviceScope.cancel()`. |
| **Cannot be assumed to complete** | Any `suspend` continuation (e.g., remaining lines of an in-flight `stopAndClearBuffers()` coroutine after `serviceScope.cancel()`) or asynchronous Room write triggered after Android destroys the service. **Never** rely on a suspending coroutine completing after `onDestroy()`. |
| **Cleanup-proof rule** | `ServiceDestroyed` / `FatalError(ServiceInterrupted)` **only** proves cleanup succeeded if `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}`. If `cleanupOutcome ∈ {FAILED, IN_FLIGHT_UNCONFIRMED}`, coordinator marks `cleanupIndeterminate = true` and `durationStatus = INDETERMINATE`. |
| **Buffered unprocessed events** | Because `AppContainer`'s `Channel.UNLIMITED` outlives the destroyed `Service`, events already submitted before `onDestroy()` remain intact in FIFO order. Coordinator finalizes each `AttemptIdentity` at most once, so late `ServiceDestroyed` after an already-buffered `Paused`/`Stopped` cannot double-finalize. |
| **Privacy if acknowledgement fails** | Hardware release, buffer zeroing, and `stopForeground(REMOVE)` execute **regardless** of `submitServiceEvent(...)` outcome. `START_NOT_STICKY` prevents restart, zero raw audio is retained or persisted, and cold-launch `reconcileOrphanedSessions()` cleans orphaned DB rows. |

### `onDestroy()` Behavior Across Every Lifecycle Phase

| Phase When `onDestroy()` Runs | Actions Executed (Strictly in Order) |
|---|---|
| **1. Active (`ownedAttempt != null && !isTearingDown && !terminalAckSent`)** | 1. `isDestroyed = true`. 2. `val outcome = recognitionPipeline.emergencyClearBuffersSync()`. 3. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 4. Submit **`ServiceDestroyed(ownedAttempt, ServiceInterrupted, outcome, ts)`** (transitions `activeAttempt → ERROR`, never hangs). 5. `terminalAckSent = true`; clear `ownedAttempt` & `pendingReplacement`. 6. Close `serviceCommandChannel`, drain any queued `StartCmd`s submitting `ServiceDestroyed(cmdAttempt, ServiceInterrupted, NOT_STARTED, ts)`, cancel `serviceScope`. |
| **2. Mid-supersession (`ownedAttempt != null && isTearingDown && activeTeardownReason == SUPERSEDE && !terminalAckSent`)** | 1. `isDestroyed = true`. 2. `val outcome = recognitionPipeline.emergencyClearBuffersSync()` *(single-flight — never overlaps suspended release!)*. 3. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 4. **Do NOT emit misleading `Stopped(old)`!** Submit `ServiceDestroyed(oldAttempt, ServiceInterrupted, outcome, ts)` *(so coordinator clears `expectedSupersededAttempt` honestly)* **and** `ServiceDestroyed(pendingReplacement, ServiceInterrupted, if (outcome == RELEASED \|\| outcome == ALREADY_RELEASED) NOT_STARTED else outcome, ts)` *(so coordinator exits `STARTING(A2) → ERROR(ServiceInterrupted)` cleanly)*. 5. `terminalAckSent = true`; clear `ownedAttempt`, `pendingReplacement`, `activeTeardownReason = null`, `isTearingDown = false`. 6. Close `serviceCommandChannel`, drain remaining queued `StartCmd`s, cancel `serviceScope`. |
| **3. Mid-ordinary teardown (`ownedAttempt != null && isTearingDown && activeTeardownReason in {PAUSE, STOP} && !terminalAckSent`)** | 1. `isDestroyed = true`. 2. `val outcome = recognitionPipeline.emergencyClearBuffersSync()` *(single-flight!)*. 3. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 4. Emit **exactly one** terminal event: `PAUSE` → `Paused(ownedAttempt, outcome, ts)`; `STOP` → `Stopped(ownedAttempt, outcome, ts)`. 5. `terminalAckSent = true`; clear `ownedAttempt`, `activeTeardownReason = null`, `isTearingDown = false`. 6. Close `serviceCommandChannel`, drain any queued `StartCmd`s (e.g., an unexecuted `A2`) submitting `ServiceDestroyed(cmdAttempt, ServiceInterrupted, NOT_STARTED, ts)`, cancel `serviceScope`. |
| **4. Post-ack (`ownedAttempt == null \|\| terminalAckSent`)** | 1. `isDestroyed = true`. 2. Defensive `emergencyClearBuffersSync()` (idempotent no-op returning `ALREADY_RELEASED`). 3. Emit **zero** duplicate terminal events for the already-acked attempt. 4. Close `serviceCommandChannel`, drain any unexecuted queued `StartCmd`s submitting `ServiceDestroyed(..., NOT_STARTED, ts)`, cancel `serviceScope`. |
| **5. Idle / never started (`ownedAttempt == null && !isForeground`)** | 1. `isDestroyed = true`. 2. Close `serviceCommandChannel`, drain any queued `StartCmd`s (if any), cancel `serviceScope`. Zero spurious events. |

---

## 7. Terminal-Event & Duration-Accounting Contract

Every attempt is finalized **at most once**, keyed by complete **`AttemptIdentity(sessionId, attemptId, attemptSeq)`** (tracked in `SessionCoordinator`'s bounded `finalizedAttempts` set).

| Terminal Case | Listening Start Timestamp | Listening End Timestamp | Added Duration | `durationStatus` | Session DB Update & Closure |
|---|---|---|---|---|---|
| **1. Normal Pause (`Paused`)** | `Started` timestamp (`lastSegmentStarted*`) | `Paused` event timestamp | `max(0, end - start)` *(prefer monotonic clock)* | `KNOWN` *(if timestamps known & cleanup ∈ `{RELEASED, ALREADY_RELEASED}`)*; else `INDETERMINATE` | Accumulate `active_duration_ms`; persist `state = PAUSED`, `is_closed = 0`. |
| **2. Normal Stop (`Stopped`)** | `Started` timestamp (if entered `LISTENING`) | `Stopped` event timestamp | `0 ms` if never started; else `max(0, end - start)` | `KNOWN` *(if timestamps known & cleanup confirmed)*; else `INDETERMINATE` | Accumulate `active_duration_ms`; set `ended_at_epoch_ms` *(if known)*; set **`is_closed = 1`**, `state = STOPPED`. **Permanently closed!** |
| **3. Successful Supersession (`AttemptSuperseded(A1→A2)`)** | `expectedSupersededAttempt.segmentStarted*` (captured by `T15` or late `Started(A1)`) | `AttemptSuperseded` event timestamp | `0 ms` if `A1` never started; else `max(0, end - start)` | `KNOWN` if confirmed; else `INDETERMINATE` | Add `A1`'s segment to `active_duration_ms`; `A2` starts with `lastSegmentStarted* = null` until `Started(A2)`. Session stays open (`is_closed = 0`). |
| **4. Start Failure Before Capture (`StartFailed`)** | None (`never entered LISTENING`) | Event timestamp (optional) | **`0 ms`** | `KNOWN` *(unless `cleanup ∈ {FAILED, IN_FLIGHT_UNCONFIRMED}` → `INDETERMINATE`)* | Persist `state = ERROR`, `last_error_code`, `ended_at_epoch_ms` *(if known)*. |
| **5. Capture Failure After Start (`FatalError`)** | `lastSegmentStarted*` (if started) | `FatalError` event timestamp *(if available)* | `max(0, end - start)` if both known & cleanup confirmed; else **`0 ms` added + mark `INDETERMINATE`** | `INDETERMINATE` if timestamp missing or cleanup failed/unconfirmed | Persist `state = ERROR`, `last_error_code`, `cleanup_indeterminate`, `ended_at_epoch_ms` *(if known)*. |
| **6. Service Destruction (`ServiceDestroyed`)** | `lastSegmentStarted*` (or `expectedSupersededAttempt.segmentStarted*`) | Destruction timestamp *(if known)* | `0 ms` if never started; else `max(0, end - start)` **only** if timestamps known & `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}` | **`INDETERMINATE`** whenever `cleanupOutcome ∈ {FAILED, IN_FLIGHT_UNCONFIRMED}` or timestamp unavailable | Persist `state = ERROR`, `last_error_code = SERVICE_INTERRUPTED`, `cleanup_indeterminate`, `duration_status`, `ended_at_epoch_ms` *(null if unknown)*. |
| **7. Duplicate / Delayed Terminal Event** | Ignored | Ignored | **`0 ms` (never double-counted!)** | Unchanged | Zero DB mutation; zero state mutation. |

**Duration & closure invariants:**
- **No fabricated durations:** Missing start/end timestamps or unconfirmed cleanup never invent a synthetic duration value; the session is marked `DurationStatus.INDETERMINATE` while preserving previously finalized segments only.
- **No negative durations:** Elapsed runtime uses monotonic time (`eventMonotonicMs`, injected clock in tests) whenever available, clamped at `>= 0`.
- **Permanent closure after `STOP`:** Once `reading_sessions.is_closed == true` (`state == STOPPED`), any future `RequestResume`, `RequestSupersedingAttempt`, or `StartCmd` targeting that `session.id` is rejected (`SessionClosed` / `InvalidState`).
- **Idempotency:** Each `AttemptIdentity` enters `finalizedAttempts` atomically under `stateMutex` on its first terminal event. Subsequent terminal events for the same `AttemptIdentity` are no-ops.

---

## 8. Centralized Event-Handling & Stale-Event Matrix

Strict identity correlation uses **`AttemptIdentity(sessionId, attemptId, attemptSeq)`**:

| Incoming Event Classification | Coordinator Behavior |
|---|---|
| **1. Matches `activeAttempt`** (not yet finalized) | Apply matching transition (`T2`, `T3`, `T4`, `T5`, `T7`, `T8`, `T9`, `T10`, `T12`). Finalize once on terminal events. |
| **2. Matches `expectedSupersededAttempt`** (not yet finalized) | If `AttemptSuperseded` → validate all 4 `T14` checks & finalize `A1`. If `StartFailed`/`FatalError`/`Paused`/`Stopped`/`ServiceDestroyed` → finalize `A1` & clear `expectedSupersededAttempt` **without failing `A2`!** If `Started(A1)` → capture `A1` start timestamp if missing, do **not** promote `A1`, dispatch `requestStop(A1)`. |
| **3. Matches neither `activeAttempt` nor `expectedSupersededAttempt`** | Ignore harmlessly (zero state or DB mutation). *Exception:* stale `Started(sId, aId, seq)` dispatches defensive `requestStop(sId, aId, seq)`. |
| **4. Duplicate event** (`AttemptIdentity` already in `finalizedAttempts`) | Ignore harmlessly — **zero** state mutation, **zero** double-finalization, **zero** double-counted duration. |
| **5. Late `Started` event** (`state != STARTING`, or matches `expectedSupersededAttempt`, or matches neither) | Never promotes to `LISTENING` and never overwrites `A2`'s `lastSegmentStarted*`. Records `A1` start timing only if matching unfinalized `expectedSupersededAttempt` with missing start time. Dispatches defensive `requestStop(event.sessionId, event.attemptId, event.attemptSeq)`. |
| **6. Late `Paused` / `Stopped` event** (for superseded or already-finalized attempt) | Ignored harmlessly; active attempt stays intact until its own matching acknowledgement arrives. |
| **7. `ServiceDestroyed` event** | Processed identically via rules 1–4 above using exact `AttemptIdentity`. Sets `cleanupIndeterminate = true` & `durationStatus = INDETERMINATE` unless `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}`. |

---

## 9. Invalid Transitions & Idempotency Rules

| Current State | Trigger | Behavior |
|---|---|---|
| `IDLE` | `Pause` / `Resume` / `Stop` / `RequestSupersedingAttempt` | No-op / typed rejection (`InvalidState` for `T15`), zero FGS call. |
| `STARTING` | `Start` / `Resume` / `Pause` | **Rejected / no-op** while in `STARTING` (prevents duplicate FGS launches and ambiguous pause-before-start races). Only `Stop` cancels in-flight startup per `T8`, or eligible `T15` if `expectedSupersededAttempt == null`. |
| `LISTENING` | `Start` / `Resume` | No-op (idempotent). |
| `PAUSED` | `Pause` / `RequestSupersedingAttempt` | `Pause`: no-op. `T15`: `Rejected(InvalidState)` (use normal `T6` `RequestResume`). |
| `PAUSED` | `Resume(isAppVisible = false)` | Rejected (`ForegroundRequired`); zero FGS start attempt. |
| `PAUSED` | `Resume(hasRecordAudio = false)` | Rejected (`MicPermissionDenied`); prompt rationale in visible UI. |
| `STOPPING` | `Start` / `Resume` / `Pause` / duplicate `Stop` / **`RequestSupersedingAttempt`** | `Start`/`Resume`/`Pause`/duplicate `Stop`: no-op (`Stop` is strictly idempotent). **`T15`:** deterministically rejected with **`Rejected(TeardownInProgress)`** — zero state/seq mutation, zero `StartCmd` dispatch! |
| `STOPPED` (`isClosed = true`) | `Start` / `Resume` / `Pause` / duplicate `Stop` / `RequestSupersedingAttempt` | No-op / rejected (`SessionClosed` or `Rejected(InvalidState)`). |
| `ERROR` | `Start` / `Resume` / `Pause` / `RequestSupersedingAttempt` | Rejected until explicit `Stop` or `ResetToIdle`. |

---

## 10. Process-Death Recovery & DB Write Failures

- **OS kill / Task Manager stop:** `onStartCommand()` returns **`START_NOT_STICKY`**. On next cold launch, `SessionCoordinator` reconciles orphaned `STARTING`, `LISTENING`, and `STOPPING` rows in Room to **`ERROR(SERVICE_INTERRUPTED)`** with **`duration_status = INDETERMINATE`** and **`cleanup_indeterminate = 1`** (leaving `ended_at_epoch_ms = null` if stop time is unavailable — never inventing duration!). `PAUSED` and `STOPPED` rows are untouched. **Never auto-resumes microphone capture.**
- **DB write failure during Pause / Stop / Error:** Catch SQLite exceptions, emit `PersistenceFailure`, and **never** skip or delay service/capture cleanup. Privacy and microphone release always take priority over database writes.
