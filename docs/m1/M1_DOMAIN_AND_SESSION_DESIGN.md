# WordWhisper — M1 Domain Models and Session State Machine

**Status:** Proposed (M1.3 planning specification — Hardened Option A + Final P1/P2 Corrections; **no source files created**)  
**Traceability:** `FR-01`, `FR-02`, `FR-03.4`, `FR-04`, `AC-01`, `AC-02`, `AC-12`, `PAC-05`, `ADR-005`, `ADR-007`, `ADR-008`, `ADR-014`, `RISK-01`, `RISK-02`, `RISK-07`, `RISK-10`.

> **State naming alignment:** Preserves the **7 canonical Phase 0 states** (`IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR` — [`PRODUCT_REQUIREMENTS.md`](../PRODUCT_REQUIREMENTS.md) `FR-01.3`). **`LISTENING`** corresponds to *"Active"*; **`STOPPED`** is the explicit permanently closed terminal state before resetting to `IDLE`. **No 8th public `SessionState` is introduced:** transient teardown intent (`PAUSE` vs `STOP`) is carried via `pendingStopReason: PendingStopReason?` while `state == STOPPING`, and initial dispatch readiness is tracked via internal `activeAttemptDispatchState: DispatchState?`.

---

## 1. Proposed Domain Models (`core/model`)

Pure-Kotlin immutable models (zero `android.*` imports):

| Model | Fields / Variants | Responsibility |
|---|---|---|
| **`SessionState`** (enum) | `IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR` | Canonical lifecycle state — never reports `PAUSED` or `STOPPED` while FGS teardown is still pending, and never reports `LISTENING` until `Started` is acknowledged for the active attempt. |
| **`PendingStopReason`** (enum) | `PAUSE`, `STOP` | Distinguishes whether an in-flight `STOPPING` teardown finishes into `PAUSED` or permanently closed `STOPPED` (UI may show *"Pausing…"* / *"Stopping…"* honestly). |
| **`DispatchState`** (enum, coordinator-internal) | `PENDING_DISPATCH`, `DISPATCHED` | Tracks whether the active `STARTING` attempt's `serviceController.startSession(...)` call has returned `Dispatched`. Prevents `T15` from committing `A2` before `A1`'s initial `StartCmd` dispatch has completed. **Not a public `SessionState`.** |
| **`AttemptIdentity`** (value) | `sessionId: String`, `attemptId: String`, `attemptSeq: Long` | Complete correlation key used for every lifecycle event, capture resource generation, handover slot, and at-most-once attempt finalization record. Never correlate by `sessionId` alone. |
| **`ExpectedSupersededAttempt`** (value) | `identity: AttemptIdentity`, `segmentStartedAtMs: Long?`, `segmentStartedMonotonicMs: Long?` | Single unresolved handover slot populated exclusively by `T15`. Stores `A1`'s full identity plus captured start timestamps (if `A1` entered `LISTENING`) so `A1` duration is preserved accurately across supersession and recovery. |
| **`DurationStatus`** (enum) | `KNOWN`, `INDETERMINATE` | Reports whether a session's cumulative `activeDurationMs` is fully accounted for (`KNOWN`) or missing/unconfirmed for at least one segment (`INDETERMINATE`). **Never fabricate duration when timestamps or cleanup outcome are unavailable.** |
| **`CleanupOutcome`** (enum) | `RELEASED`, `ALREADY_RELEASED`, `NOT_STARTED`, `FAILED`, `IN_FLIGHT_UNCONFIRMED` | Honest result returned by a generation-scoped non-blocking `CaptureResourceReleaser`. `ServiceDestroyed` / `FatalError(ServiceInterrupted)` **only** prove hardware release when `cleanupOutcome` ∈ `{RELEASED, ALREADY_RELEASED, NOT_STARTED}`. |
| **`SupersedeRequestResult`** (sealed) | `Dispatched` \| `Rejected(reason: SupersedeRejectionReason)` \| `DispatchFailed(error: SessionError)` | Typed outcome of `SessionCoordinator.requestSupersedingAttempt(...)`: `Rejected` means pre-commit no-op; `DispatchFailed` means post-commit caller-side FGS launch failure (`A2` finalized, `A1` teardown recovery initiated, `attemptSeq` NOT rolled back). |
| **`SupersedeRejectionReason`** (enum) | `TeardownInProgress`, `InvalidState`, `SessionMismatch`, `IncompleteAttemptIdentity`, `InitialDispatchPending`, `SupersessionAlreadyPending`, `PermissionOrVisibilityMissing` | Explicit non-mutating pre-commit rejection reasons for `T15`. |
| **`TeardownReason`** (enum, service-internal) | `PAUSE`, `STOP`, `SUPERSEDE`, `FAILURE` | Distinguishes ordinary user Pause/Stop teardowns, supersession handover, and terminal capture failures inside `ReadingSessionService`. |
| **`ReadingSession`** | `id: String` (UUID), `startedAtEpochMs: Long`, `endedAtEpochMs: Long?`, `state: SessionState`, `isClosed: Boolean`, `activeDurationMs: Long`, `durationStatus: DurationStatus`, `cleanupIndeterminate: Boolean`, `wordsAcceptedCount: Int`, `lastSegmentStartedAtMs: Long?`, `lastSegmentStartedMonotonicMs: Long?` | Tracks one user-started reading session. Once `isClosed == true` (`STOPPED`), no further `Start`, `Resume`, or `Supersede` may target `id`. Never owns dictionary definitions. |
| **`PermissionSnapshot`** | `hasRecordAudio: Boolean`, `hasPostNotifications: Boolean`, `hasOverlayPermission: Boolean`, `isAppVisible: Boolean` | Evaluated synchronously before `Start`, `Resume`, and `T15`. |
| **`RecognitionEvent`** | `rawText: String`, `normalizedWord: String`, `confidence: Float?` (**nullable — never fabricated**), `modelId: String`, `utteranceDurationMs: Long`, `detectedAtEpochMs: Long` | Local validated event emitted by `RecognitionPipeline` (M2/M3). Test-only fakes in M1. |
| **`LookupStatus`** (enum) | `CACHED`, `FETCHED`, `NOT_FOUND`, `OFFLINE`, `RATE_LIMITED`, `ERROR`, `PENDING_M3` | Honest status stored per `SessionWord`; distinguishes recognition from dictionary confirmation. |
| **`SessionError`** (sealed) | `MicPermissionDenied`, `MicPermissionRevoked`, `ForegroundStartRejected(reason)`, `SessionMismatch`, `SessionClosed`, `AudioUnavailable`, `CaptureSilenced`, `ServiceInterrupted`, `CleanupFailed`, `PersistenceFailure(detail)`, `Unknown(detail)` | Typed actionable errors without raw audio or ambient transcripts. |
| **`SessionSnapshot`** | `session: ReadingSession?`, `activeAttempt: AttemptIdentity?`, `activeAttemptDispatchState: DispatchState?`, `expectedSupersededAttempt: ExpectedSupersededAttempt?`, `lastCompletedTeardownSeq: Long?`, `state: SessionState`, `pendingStopReason: PendingStopReason?`, `notificationsReducedMode: Boolean`, `lastError: SessionError?`, `lastAcceptedWord: String?` | Single UI-observable state emitted via `StateFlow`. *(Coordinator also keeps internal `pendingTerminalError: SessionError?` during `T15` dispatch-failure teardown recovery.)* |
| **`ServiceLifecycleEvent`** (sealed) | `Started`, `StartFailed`, `AttemptSuperseded`, `PauseRequested`, `StopRequested`, `Paused`, `Stopped`, `FatalError`, `ServiceDestroyed` | Carries complete `AttemptIdentity`, `eventTimestampEpochMs: Long?`, `eventMonotonicMs: Long?`, and (on terminal/destruction paths) `cleanupOutcome: CleanupOutcome`. Delivered non-blockingly via **`submitServiceEvent(...)`** (`Channel.UNLIMITED`, FIFO). |

> **Known recognition limitation:** `RecognitionEvent` contains **no speaker identity field** because MVP does not verify speaker identity. Single-token output does not prove user intent — ambient TV, nearby conversations, other speakers, or sentence fragments may trigger false lookups in M2/M3. Dictionary membership must **never** be used to silently autocorrect or validate `normalizedWord`.

---

## 2. Canonical Session State Machine

```text
                             Start (visible + RECORD_AUDIO, new attemptId + attemptSeq)
       +-----------------------------------------------------------------------+
       |                                                                       v
    [IDLE] <---- ResetToIdle ----- [STOPPED] <---- ServiceStopped -------- [STOPPING]
       ^                          (isClosed=true)   (pending=STOP)           ^  |  ^
       |                              ^             (or destroy after        |  |  |
       |              Stop from       |              user Stop!)             |  |  | Pause / Stop /
       |              PAUSED / ERROR  |                       ServicePaused  |  |  | T15 dispatch fail
       |                              |                       (pending=PAUSE)|  |  | (sets pendingStopReason)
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
| T1 | `IDLE` | `RequestStart(perms)` | `isAppVisible && hasRecordAudio` | `STARTING` | Generate new `sessionId`, `attemptId` (UUID), and monotonic **`attemptSeq: Long`** (`AppContainer` `AtomicLong.incrementAndGet()`); initialize `ReadingSession(STARTING, isClosed = false, durationStatus = KNOWN)`; set `activeAttempt = A1`, **`activeAttemptDispatchState = PENDING_DISPATCH`**, `expectedSupersededAttempt = null`, `pendingTerminalError = null`; release `stateMutex`. **Under `commandDispatchMutex`:** call `serviceController.startSession(A1)` *(persist `ReadingSession(STARTING)` asynchronously/non-blockingly so DB I/O never stalls initial dispatch)*. On `Dispatched` (matching `activeAttempt == A1`), set `activeAttemptDispatchState = DISPATCHED` under `stateMutex`. On `Failed(err)`, run `T3`. |
| T2 | `STARTING` | `Service.Started(identity, ts)` | Matches `activeAttempt` *(stale mismatch handled by §8)* | `LISTENING` | Record `lastSegmentStartedAtMs = ts.epochMs`, `lastSegmentStartedMonotonicMs = ts.monotonicMs`, clear `activeAttemptDispatchState = null`. **If `expectedSupersededAttempt` is still non-null** *(only possible if OS Intent reordering dropped `A1` before `onStartCommand(A1)`, or out-of-order test injection — §4.4!)*: finalize `A1` once (`0 ms` added if `A1.segmentStarted == null`; if `A1.segmentStarted != null`, add `0 ms` and mark `durationStatus = INDETERMINATE` & `cleanupIndeterminate = true`), log non-content anomaly, and clear `expectedSupersededAttempt = null`. Persist `LISTENING`. |
| T3 | `STARTING` | `StartFailed(identity, err, cleanup, ts)` *(caller-site OR service-site)* | Matches `activeAttempt` *(if matches `expectedSupersededAttempt`, see §4!)* | `ERROR` | Finalize `activeAttempt` once (`0 ms` listening duration); if `cleanup` ∈ `{FAILED, IN_FLIGHT_UNCONFIRMED}`, set `cleanupIndeterminate = true` & `durationStatus = INDETERMINATE`; clear `activeAttempt`, `activeAttemptDispatchState = null`, `pendingTerminalError = null`; set `lastError = err`; persist `ERROR` + `endedAt` (zero dangling `STARTING` row). |
| T4 | `LISTENING` | `RequestPause` *(in-app)* OR `Service.PauseRequested(identity)` *(notification `ACTION_PAUSE`)* | Active non-closed session + matching `activeAttempt` | `STOPPING` (`pending = PAUSE`) | **Do NOT publish `PAUSED` yet!** Release `stateMutex`; cancel/detach `lookupScope` (never await). For in-app path, call `serviceController.requestPause(identity)`. For notification path, service has already queued teardown & emitted `PauseRequested` first into FIFO `Channel.UNLIMITED`. |
| T5 | `STOPPING` (`pending = PAUSE`) | `Service.Paused(identity, cleanup, ts)` | Matches `activeAttempt` | `PAUSED` | Finalize `activeAttempt` once per §7 (accumulate segment duration or mark `INDETERMINATE`); clear `activeAttempt`, `pendingStopReason`, `pendingTerminalError`; persist `PAUSED`. **UI now honestly reports `PAUSED`.** |
| T6 | `PAUSED` | `RequestResume(perms)` | **`session != null && !session.isClosed && isAppVisible && hasRecordAudio`** | `STARTING` | Generate **new `attemptId`** and strictly higher **`attemptSeq`** for existing `session.id`; set `activeAttempt = A2`, **`activeAttemptDispatchState = PENDING_DISPATCH`**, `expectedSupersededAttempt = null`, `pendingTerminalError = null`; release `stateMutex`. **Under `commandDispatchMutex`:** call `serviceController.startSession(A2)`; on `Dispatched` set `DISPATCHED`; on `Failed(err)` run `T3`. |
| T7 | `LISTENING` | `RequestStop` *(in-app)* OR `Service.StopRequested(identity)` *(notification `ACTION_STOP`)* | Active session + matching `activeAttempt` | `STOPPING` (`pending = STOP`) | Clear `pendingTerminalError = null` (explicit user Stop intent wins!). Release `stateMutex`; cancel/detach `lookupScope` (never await). For in-app path, call `serviceController.requestStop(identity)`. For notification path, service emits `StopRequested` first in FIFO order before teardown. |
| T8 | `STARTING` | `RequestStop` OR `Service.StopRequested(identity)` | Startup in flight + matching `activeAttempt` | `STOPPING` (`pending = STOP`) | Clear `pendingTerminalError = null` (explicit user Stop intent wins!). Cancel/detach `lookupScope`; for in-app path, call `serviceController.requestStop(identity)`. Late `Started(identity)` is rejected & told to stop (§8). |
| T9 | `STOPPING` (`pending = STOP`) | `Service.Stopped(identity, cleanup, ts)` *(or raced `Service.Paused`)* | Matches `activeAttempt` | **`STOPPED` (`isClosed = true`)** *(or **`ERROR(pendingTerminalError)`** if `pendingTerminalError != null` from `T15` dispatch failure!)* | Finalize `activeAttempt` once per §7. **If `pendingTerminalError == null`:** mark **`isClosed = true`**, transition to `STOPPED`, persist `endedAt` (if known). **If `pendingTerminalError != null`:** transition to `ERROR(pendingTerminalError)` (preserving `cleanupIndeterminate`/`durationStatus`!), clear `pendingTerminalError`, persist `ERROR`. Clear `activeAttempt` & `pendingStopReason`. |
| T10 | `STOPPING` (`pending = PAUSE`) | `RequestStop` OR `Service.StopRequested(identity)` | Teardown in flight + matching `activeAttempt` | `STOPPING` (`pending = STOP`) | Upgrade `pendingStopReason = STOP` and clear `pendingTerminalError = null` so final ack lands cleanly in permanently closed `STOPPED` (never `PAUSED`). |
| T11 | `PAUSED` / `ERROR` | `RequestStop` | FGS already stopped | `STOPPED` (`isClosed = true`) | Idempotent finalization: mark `isClosed = true`; clear `pendingTerminalError = null`; persist `STOPPED` + `endedAt` (preserving `durationStatus` & `lastError` if applicable). |
| T12 | `STARTING` / `LISTENING` / `STOPPING` | `FatalError` OR `ServiceDestroyed` matching `activeAttempt` | Matches `activeAttempt` *(if matches `expectedSupersededAttempt`, see §4!)* | **`STOPPED` (`isClosed = true`)** *iff* `state == STOPPING && pendingStopReason == STOP && pendingTerminalError == null`; **else `ERROR`** | Finalize `activeAttempt` once per §7 (setting `cleanupIndeterminate = true` & `durationStatus = INDETERMINATE` unless `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}` and timestamps are known). **If user Stop was already in flight (`STOPPING(STOP)` with `pendingTerminalError == null`):** preserve user's terminal Stop intent → `STOPPED`, `isClosed = true`, `lastError = err` (honestly recording interruption!). **Else:** `ERROR(pendingTerminalError ?: err)` (preserving `cleanupIndeterminate`/`durationStatus`). Clear `activeAttempt`, `activeAttemptDispatchState`, `pendingStopReason`, `pendingTerminalError`; cancel/detach `lookupScope`; persist. |
| T13 | `STOPPED` / `ERROR` | `ResetToIdle` | Terminal state | `IDLE` | Clear in-memory snapshot pointer & `lastError` (DB history preserved; `isClosed` remains `true` in Room for `STOPPED` rows). |
| T14 | `STARTING` | `Service.AttemptSuperseded(oldIdentity, newAId, newSeq, cleanup, ts)` | **ALL 4 required:** (1) `state == STARTING`; (2) `oldIdentity.sessionId == session.id` *(same-session invariant)*; (3) `newAId == activeAttempt.attemptId && newSeq == activeAttempt.attemptSeq`; (4) **`oldIdentity == expectedSupersededAttempt.identity`** *(non-null)* | `STARTING` *(unchanged)* | Finalize `A1` once per §7 (using `expectedSupersededAttempt.segmentStarted*` and `ts`, marking `INDETERMINATE` if `cleanup` failed/unconfirmed); record `lastCompletedTeardownSeq = oldIdentity.attemptSeq`; clear `expectedSupersededAttempt = null`. Does **not** move `A2` out of `STARTING` (only `T2` `Started(A2)` enters `LISTENING`). Never weakens `Stopped`/`Paused` identity rules! |
| **T15** | **`STARTING` / `LISTENING` only** *(strictly NOT `STOPPING`!)* | `RequestSupersedingAttempt(targetSessionId, perms)` *(same-session handover)* | **ALL required under `stateMutex`:** (1) `state in {STARTING, LISTENING}`; (2) `session != null && !session.isClosed`; (3) `targetSessionId == session.id`; (4) `activeAttempt != null`; (5) **if `state == STARTING`, `activeAttemptDispatchState == DISPATCHED`** *(prevents `T15` before initial `A1` dispatch!)*; (6) **`expectedSupersededAttempt == null`** *(single unresolved supersession!)*; (7) `perms.isAppVisible && perms.hasRecordAudio` | `STARTING` *(or recovery `STOPPING(STOP)` on caller-site dispatch failure!)* | **Atomically under `stateMutex` (BEFORE unlocking or dispatching):** (1) snapshot `A1` identity + `segmentStarted*` into `expectedSupersededAttempt`; (2) allocate `A2` UUID + strictly higher `newAttemptSeq`; (3) set `state = STARTING`, `pendingStopReason = null`, `pendingTerminalError = null`, `activeAttempt = A2`, **`activeAttemptDispatchState = PENDING_DISPATCH`**, clear `session.lastSegmentStarted* = null`; (4) publish `SessionSnapshot`. **Release `stateMutex`**, cancel/detach `lookupScope`, persist `ReadingSession(STARTING)` (best-effort), then **under `commandDispatchMutex`** call `serviceController.startSession(A2)`. On `Dispatched`: set `activeAttemptDispatchState = DISPATCHED` (if `activeAttempt == A2`) and return **`Dispatched`**. On `Failed(err)`: execute **§3.2 `T15` Caller-Side Dispatch Failure Recovery** and return **`DispatchFailed(err)`**! |

### 3.1 `T15` Hardened Option A Pre-Commit Rejection Table

If **any** `T15` precondition fails under `stateMutex`, `requestSupersedingAttempt(...)` returns `SupersedeRequestResult.Rejected(reason)` **without** mutating state, `activeAttempt`, `expectedSupersededAttempt`, or `attemptSeq`, and **without** dispatching any `StartCmd`:

| Failed Condition | Returned Rejection |
|---|---|
| `state == STOPPING` (`PAUSE` or `STOP`) | `Rejected(TeardownInProgress)` |
| `state in {IDLE, PAUSED, STOPPED, ERROR}` or `session.isClosed` | `Rejected(InvalidState)` |
| `session == null \|\| targetSessionId != session.id` | `Rejected(SessionMismatch)` |
| `activeAttempt == null` | `Rejected(IncompleteAttemptIdentity)` |
| **`state == STARTING && activeAttemptDispatchState == PENDING_DISPATCH`** | **`Rejected(InitialDispatchPending)`** |
| **`expectedSupersededAttempt != null`** | **`Rejected(SupersessionAlreadyPending)`** |
| `!perms.isAppVisible \|\| !perms.hasRecordAudio` | `Rejected(PermissionOrVisibilityMissing)` |

### 3.2 `T15` Caller-Side Dispatch Failure Recovery (`startSession(A2)` Returns `Failed(err)`)

Applies identically whether `T15` started from **`LISTENING(A1)`** or **`STARTING(A1)`**, and for both `ForegroundServiceStartNotAllowedException` and `SecurityException`:

Under `stateMutex` (guarding `activeAttempt == A2`):
1. **Finalize `A2` once** (`0 ms` listening duration; insert `A2` into `finalizedAttempts`; **`A2.attemptSeq` is NEVER rolled back or reused**).
2. Clear `activeAttemptDispatchState = null`.
3. **Inspect `expectedSupersededAttempt`:**
   - **Case A — `expectedSupersededAttempt == null`** *(a raced `StartFailed(A1)` / `FatalError(A1)` / `Paused(A1)` / `Stopped(A1)` / `ServiceDestroyed(A1)` already finalized `A1` during the dispatch attempt!)*:
     - Set `activeAttempt = null`, `pendingStopReason = null`, `pendingTerminalError = null`, `lastError = err`, `state = ERROR`.
     - Release `stateMutex`, persist `ERROR` + `endedAt` (if known), return `SupersedeRequestResult.DispatchFailed(err)`. **Zero double-finalization; zero spurious `requestStop(A1)`!**
   - **Case B — `expectedSupersededAttempt == A1`** *(`A1` is still unfinalized and may own or be starting microphone capture!)*:
     - **Do NOT claim `ERROR` or `STOPPED` yet while `A1` may still hold the microphone.**
     - Restore `A1` strictly as a **teardown target** (never resurrecting `LISTENING`!):
       - `activeAttempt = A1.identity`
       - `session.lastSegmentStartedAtMs = A1.segmentStartedAtMs` *(preserves `A1`'s listening start time for duration accounting!)*
       - `session.lastSegmentStartedMonotonicMs = A1.segmentStartedMonotonicMs`
       - `expectedSupersededAttempt = null`
       - `state = STOPPING`, `pendingStopReason = PendingStopReason.STOP`, **`pendingTerminalError = err`**
     - Release `stateMutex`, cancel/detach `lookupScope` (never await), and immediately dispatch **`serviceController.requestStop(A1.identity)`**!
     - Return `SupersedeRequestResult.DispatchFailed(err)`.
     - When `A1` later emits `Stopped(A1)` / `Paused(A1)` / `StartFailed(A1)` / `FatalError(A1)` / `ServiceDestroyed(A1)`, `T9`/`T12` finalizes `A1` once (preserving `cleanupIndeterminate` / `durationStatus`!) and lands in **`ERROR(err)`** (or `STOPPED` with `isClosed = true` if the user explicitly called `RequestStop` while `STOPPING`!).

**Guarantees:** Zero untracked active mic capture, zero dangling `expectedSupersededAttempt`, zero phantom active `A2`, zero false `Dispatched` result, zero `attemptSeq` rollback/reuse, zero double-finalization.

### Critical Pause / Resume Policy (Approved Phase 0 — ADR-014)

- **Pause** = service validates `ownedAttempt == identity`, pushes `PauseRequested`, invokes `A1`'s generation-scoped non-blocking `CaptureResourceReleaser.release()`, calls `stopForeground(STOP_FOREGROUND_REMOVE)`, pushes `Service.Paused` (with honest `cleanupOutcome` & timestamp) **first**, clears owned IDs, then calls `stopSelfResult(startId)` last → coordinator publishes and persists **`PAUSED`**.
- **Resume** = **foreground-only**. User opens WordWhisper visibly, app checks `!session.isClosed && hasRecordAudio`, allocates a fresh `attemptId` + strictly higher `attemptSeq`, and launches a **new** valid microphone FGS (`PAUSED → STARTING → LISTENING`).
- **Prohibited assumption:** Never assume a background notification action can restart microphone capture.

---

## 4. Old-Attempt Failure Race, `Started(A1)`-After-`T15` & `T2`/`T14` Consistency

1. **Terminal/failure event for `A1` arriving while `A2`'s `StartCmd` is queued** (`StartFailed(A1)`, `FatalError(A1)`, `Paused(A1)`, `Stopped(A1)`, or `ServiceDestroyed(A1)` matching `expectedSupersededAttempt.identity`):
   - Correlated strictly using complete `AttemptIdentity` — **never** by `sessionId` alone.
   - Finalizes `A1` **at most once** per §7, updates `lastCompletedTeardownSeq = A1.attemptSeq`, clears `expectedSupersededAttempt = null`.
   - **Does NOT transition `A2` into `ERROR`!** `A2` stays `STARTING` and starts fresh once `ownedAttempt == null` (no misleading `AttemptSuperseded`).
2. **`Started(A1)` arriving after `T15` made `A2` active:**
   - Never promotes `A1` to `LISTENING`, never alters `state` (`STARTING(A2)`), never overwrites `A2`'s `lastSegmentStarted*`.
   - If `A1` matches unfinalized `expectedSupersededAttempt` and `segmentStartedAtMs == null`, captures `event.eventTimestampEpochMs` / `eventMonotonicMs` so `A1`'s brief listening interval is accounted accurately (without fabricating timestamps if null).
   - Dispatches defensive `serviceController.requestStop(A1.identity)`.
3. **Duplicate or late `A1` events after `A1` is finalized:**
   - Blocked by bounded `finalizedAttempts` keyed by `AttemptIdentity` — never alters `A2`, never double-finalizes or double-counts duration.
4. **Reconciled `T2` / `T14` Ordering Guarantee (No Contradiction):**
   - Because **all** runtime service lifecycle events (including capture failures — §5!) are emitted exclusively by the single-lane command processor onto FIFO `Channel.UNLIMITED`:
     - If `A1` was owned when `StartCmd(A2)` ran, **`AttemptSuperseded(A1 → A2)` is strictly delivered before `Started(A2)`** — so `T14` always sees `state == STARTING`.
     - If `A1` was *not* owned when `StartCmd(A2)` ran (either terminated earlier OR dropped as stale due to OS-level `ACTION_START` Intent reordering *after* both dispatches returned `Dispatched`), **no `AttemptSuperseded(A1 → A2)` will ever arrive**.
   - Therefore, **`T2` (`Started(A2)`) does NOT leave `expectedSupersededAttempt` dangling waiting for an impossible `T14` in `LISTENING`!** Instead, if `expectedSupersededAttempt` is still non-null when `T2` runs, `T2` resolves `A1` immediately right there (`0 ms` if `A1.segmentStarted == null`; `0 ms` + `INDETERMINATE` + `cleanupIndeterminate = true` if `A1.segmentStarted != null`), clears `expectedSupersededAttempt = null`, logs a non-content anomaly, and moves `A2` to `LISTENING`. Any later stray `AttemptSuperseded` fails `T14`'s `state == STARTING` guard and `finalizedAttempts` check harmlessly.

---

## 5. Service Ownership, Cleanup Invariants & Serialized Event Producer Rules

### Seven Mandatory Service Ownership & Cleanup Invariants

1. **Single capture owner:** At most one attempt owns microphone resources (`ownedAttempt`) at any instant.
2. **Release before clearing & claiming completion:** Every terminal path releases that attempt's generation-scoped `CaptureResourceReleaser` *before* clearing `ownedAttempt` and *before* emitting a terminal acknowledgement claiming `RELEASED` (or `ALREADY_RELEASED`).
3. **Single-lane command processor:** `serviceCommandChannel` (`Channel.UNLIMITED`) is drained sequentially by **one** coroutine on `Dispatchers.Main.immediate`. No two starts, teardowns, capture failures, or supersessions execute concurrently.
4. **No mid-cleanup conversion:** Ordinary `PAUSE`, `STOP`, and `FAILURE` teardowns can **never** be converted into `SUPERSEDE` midway through cleanup.
5. **Fresh start after completed termination:** A `StartCmd` received after the previous attempt has already terminated may start as a fresh attempt (`ownedAttempt == null`) with a **brand-new `CaptureResourceReleaser(A2)`**, provided the previous attempt's cleanup and terminal-event contract completed.
6. **Clean failure release:** Any failed start or capture failure releases that generation's resources and clears stale ownership before stopping.
7. **Generation-scoped, non-blocking, idempotent cleanup:** Every capture attempt owns its **own** `CaptureResourceReleaser(generation: AttemptIdentity)`. Old cleanup can **never** release a newer generation's resources.

### Serialized Event Producers (NO Direct Capture-Callback `FatalError`!)

> **Mandatory Architectural Safety Invariant:** Independent capture callbacks (e.g., M2+ `AudioRecordingCallback`, silencing, hardware read errors) **MUST NEVER** call `submitServiceEvent(FatalError(...))` directly! They **must** enqueue **`CaptureFailureCmd(identity, error, ts, mono)`** onto the single-lane **`serviceCommandChannel`** (`Channel.UNLIMITED`, non-blocking `trySend()`). Only the single-lane command processor releases resources, clears `ownedAttempt`, and emits the terminal `FatalError`.

| Event | Exclusive Allowed Producer(s) | Ordering Guarantee |
|---|---|---|
| `AttemptSuperseded(A1 → A2)` | **Single-lane command processor only** | Strictly FIFO (precedes `Started(A2)` whenever `A1` was owned). |
| `Started(A2)` | **Single-lane command processor only** | Strictly FIFO; emitted only after `startForeground()` succeeds. |
| `StartFailed(A1)` | **Single-lane command processor** (or `SessionServiceController` for caller-site throw) | Service-site `StartFailed` is FIFO and precedes `stopSelfResult(startId)`. |
| `PauseRequested` / `StopRequested` | **Single-lane command processor only** | Strictly FIFO before corresponding `Paused` / `Stopped`. |
| `Paused(A1)` / `Stopped(A1)` | **Single-lane command processor** (or **`onDestroy()`** during ordinary `PAUSE`/`STOP` teardown) | Command-processor emission precedes `stopSelfResult(startId)`. `onDestroy()` emits only if `!terminalAckSent`. |
| `FatalError(A1)` | **Single-lane command processor** (handling `CaptureFailureCmd` — or **`onDestroy()`** during `TeardownReason.FAILURE`) | **Strictly serialized with `StartCmd`, `PauseCmd`, `StopCmd`, and `SUPERSEDE`!** Never finalizes `A1` while `ReadingSessionService` still owns `A1`'s resources! |
| `ServiceDestroyed` | **`onDestroy()` only** | Reports exact `CleanupOutcome`; **NOT** proof of successful cleanup unless `cleanupOutcome` ∈ `{RELEASED, ALREADY_RELEASED, NOT_STARTED}`. |

### `onStartCommand` & Single-Lane Queue Rules

Service state (accessed strictly on main thread): `highestSeenAttemptSeq: Long = 0L`, `ownedAttempt: AttemptIdentity?`, `ownedStartId: Int?`, `activeReleaser: CaptureResourceReleaser?`, `pendingReplacement: AttemptIdentity?`, `isTearingDown: Boolean`, `activeTeardownReason: TeardownReason?`, `activeFailureError: SessionError?`, `terminalAckSent: Boolean`, `isForeground: Boolean`, `isDestroyed: Boolean`.

| `onStartCommand` / Queue Rule | Exact Behavior |
|---|---|
| `intent == null` or missing `(sessionId, attemptId, attemptSeq)` | If nothing owned and queue empty, call `stopSelfResult(startId)`. Return `START_NOT_STICKY`. |
| `ACTION_START(identity)` with **`seq <= highestSeenAttemptSeq`** | **STALE / REORDERED / DUPLICATE `ACTION_START`!** Ignore synchronously — do not enqueue, disturb active attempt, or call `stopForeground()` / `stopSelfResult(startId)`. Return `START_NOT_STICKY`. |
| `ACTION_START(identity)` with **`seq > highestSeenAttemptSeq`** | Update `highestSeenAttemptSeq = seq` synchronously and enqueue `StartCmd(identity, startId)`. Waits strictly behind any in-flight teardown/failure in the single-lane queue. |
| `StartCmd` dequeued while `old` still owned — **DIFFERENT `sessionId`** | **PROHIBITED cross-session supersession.** Do not tear down `old`, modify `ownedAttempt`/`activeReleaser`/`pendingReplacement`/`isForeground`, or call `stopSelfResult(startId)`. Submit `StartFailed(identity, SessionError.SessionMismatch, NOT_STARTED, ts, mono)`. |
| `StartCmd` dequeued while `old` still owned — **SAME `sessionId`** | Set `pendingReplacement = identity`, `isTearingDown = true`, `activeTeardownReason = SUPERSEDE` → capture `oldReleaser = activeReleaser` → await `oldReleaser.release()` (returns `cleanupOutcome`) → submit `AttemptSuperseded(old, replacedBy = identity, cleanupOutcome, ts, mono)` → clear `old` IDs & `activeReleaser = null`, `activeTeardownReason = null`, `isTearingDown = false` → **create fresh `newReleaser = CaptureResourceReleaser(identity, ...)`**, bind `ownedAttempt = identity`, `ownedStartId = startId`, `activeReleaser = newReleaser`, clear `pendingReplacement`, set `terminalAckSent = false` → call `ServiceCompat.startForeground(...)` (`isForeground = true` → start pipeline with `newReleaser` → submit `Started`). |
| `StartCmd` `ServiceCompat.startForeground()` throws *(fresh or post-supersede)* | Release `newReleaser.release()` (`cleanupOutcome`); if `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE)` (`isForeground = false`); submit `StartFailed(identity, err, cleanupOutcome, ts, mono)` **before** stopping; `terminalAckSent = true`; clear `ownedAttempt`, `activeReleaser = null`, `pendingReplacement`, `activeTeardownReason = null`, `isTearingDown = false`; call `stopSelfResult(startId)` **last**. |
| `ACTION_PAUSE` / `ACTION_STOP(identity)` dequeued — **stale/mismatch or `isTearingDown`** | **IGNORE COMPLETELY.** Never touch `activeReleaser`, `stopForeground()`, or `stopSelfResult(startId)`. |
| `ACTION_PAUSE` / `ACTION_STOP(identity)` dequeued — **matching active attempt** | `isTearingDown = true; activeTeardownReason = PAUSE \| STOP` → submit `PauseRequested`/`StopRequested` → await `activeReleaser.release()` (`cleanupOutcome`) → `stopForeground(STOP_FOREGROUND_REMOVE)` (`isForeground = false`) → submit `Paused`/`Stopped` (`cleanupOutcome`, `ts`, `mono`) → `terminalAckSent = true` → clear `ownedAttempt`, `activeReleaser = null`, `activeTeardownReason = null`, `isTearingDown = false` → `stopSelfResult(startId)` **last**. |
| `CaptureFailureCmd(identity, err, ts, mono)` dequeued — **stale/mismatch or `isTearingDown`** | **IGNORE COMPLETELY** (never tears down a newer `A2` or interrupts active teardown!). |
| `CaptureFailureCmd(identity, err, ts, mono)` dequeued — **matching active attempt** | `isTearingDown = true; activeTeardownReason = FAILURE; activeFailureError = err` → await `activeReleaser.release()` (`cleanupOutcome`) → if `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE)` (`isForeground = false`) → submit `FatalError(ownedAttempt, err, cleanupOutcome, ts, mono)` → `terminalAckSent = true` → clear `ownedAttempt`, `activeReleaser = null`, `activeTeardownReason = null`, `activeFailureError = null`, `isTearingDown = false` → `stopSelfResult(startId)` **last**. |

---

## 6. Capture-Generation-Aware `CaptureResourceReleaser` & Non-Blocking `onDestroy()`

### Lock-Free Single-Flight Contract (`AtomicReference` CAS — NO `@Synchronized`!)

Each capture attempt (`AttemptIdentity`) owns an **independent** `CaptureResourceReleaser(generation: AttemptIdentity, releaseAction: () -> Unit)` — **never** a single global releaser reset back to `IDLE`:

- **State field:** `private val state = AtomicReference(ReleaseState.IDLE)` where `ReleaseState ∈ {IDLE, RELEASING, RELEASED, FAILED}`.
- **Advisory flag:** `private val destroyRequested = AtomicBoolean(false)`.
- **Non-blocking `release(): CleanupOutcome` contract:**
  1. Attempt `state.compareAndSet(IDLE, RELEASING)`:
     - **Winner** runs `releaseAction()` **outside any monitor/lock**:
       - On success: `state.set(RELEASED)` → returns `CleanupOutcome.RELEASED`.
       - On exception (caught, never rethrown on emergency paths): `state.set(FAILED)` → returns `CleanupOutcome.FAILED`.
  2. **Non-winners** inspect `state.get()` without blocking, spinning, or waiting on any monitor:
     - `RELEASED` → returns `CleanupOutcome.ALREADY_RELEASED` (idempotent within this generation).
     - `FAILED` → returns `CleanupOutcome.FAILED` (idempotent; **never** retries destructively after `FAILED`).
     - `RELEASING` → sets `destroyRequested.set(true)` and **immediately** returns **`CleanupOutcome.IN_FLIGHT_UNCONFIRMED`** (O(1) bounded return for `onDestroy()` — zero concurrent native release, zero deadlock!).
- **Generation isolation:** Stale `A1` cleanup invokes `releaserA1.release()` (which operates strictly on `A1`'s handle) or `pipeline.stopAndClearBuffers(A1)` (checks `currentGeneration == A1` before touching resources). It can **never** observe, reset, or release `A2`'s `CaptureResourceReleaser(A2)`!
- **Ownership & lifetime:** `ReadingSessionService` creates `CaptureResourceReleaser(identity)` upon binding each new `StartCmd`, retains it in `activeReleaser`, and clears `activeReleaser = null` only after terminal release for that attempt completes.

### Synchronous vs. Non-Guaranteed Work Inside `onDestroy()`

| Category | Exact Guarantees |
|---|---|
| **Guaranteed synchronous in `onDestroy()`** | Set `isDestroyed = true`; invoke bounded non-blocking `activeReleaser?.release()` (returns `CleanupOutcome` immediately — never blocks on a monitor!); call `stopForeground(STOP_FOREGROUND_REMOVE)` if `isForeground`; submit typed destruction/terminal event via non-blocking `submitServiceEvent(...)`; close `serviceCommandChannel`; drain unexecuted queued `StartCmd`s; call `serviceScope.cancel()`. |
| **Cannot be assumed to complete** | Any `suspend` continuation (e.g., remaining lines of an awaiting coroutine after `serviceScope.cancel()`) or asynchronous Room write triggered after Android calls `onDestroy()`. |
| **Cleanup-proof rule** | `ServiceDestroyed` / `FatalError(ServiceInterrupted)` **only** proves cleanup succeeded if `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}`. If `cleanupOutcome ∈ {FAILED, IN_FLIGHT_UNCONFIRMED}`, coordinator marks `cleanupIndeterminate = true` and `durationStatus = INDETERMINATE`. |
| **Buffered unprocessed events** | `AppContainer`'s `Channel.UNLIMITED` outlives the destroyed `Service`; events submitted before `onDestroy()` remain intact in FIFO order. Coordinator's at-most-once `finalizedAttempts` set prevents double-finalization. |
| **Privacy if acknowledgement fails** | Hardware release and `stopForeground(REMOVE)` execute regardless of `submitServiceEvent(...)` outcome. `START_NOT_STICKY` prevents restart, zero raw audio is retained or persisted, and cold-launch `reconcileOrphanedSessions()` cleans orphaned DB rows. |

### `onDestroy()` Behavior Across Every Lifecycle Phase

| Phase When `onDestroy()` Runs | Actions Executed (Strictly in Order) |
|---|---|
| **1. Active (`ownedAttempt != null && !isTearingDown && !terminalAckSent`)** | 1. `isDestroyed = true`. 2. `val outcome = activeReleaser?.release() ?: NOT_STARTED`. 3. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 4. Submit **`ServiceDestroyed(ownedAttempt, ServiceInterrupted, outcome, ts, mono)`**. 5. `terminalAckSent = true`; clear `ownedAttempt`, `activeReleaser = null`, `pendingReplacement = null`. 6. Close `serviceCommandChannel`, drain queued `StartCmd`s submitting `ServiceDestroyed(cmdIdentity, ServiceInterrupted, NOT_STARTED, ts, mono)`, cancel `serviceScope`. |
| **2. Mid-supersession (`ownedAttempt != null && isTearingDown && activeTeardownReason == SUPERSEDE && !terminalAckSent`)** | 1. `isDestroyed = true`. 2. `val outcome = activeReleaser?.release() ?: NOT_STARTED` *(non-blocking CAS!)*. 3. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 4. **Do NOT emit misleading `Stopped(old)`!** Submit `ServiceDestroyed(oldAttempt, ServiceInterrupted, outcome, ts, mono)` **and** `ServiceDestroyed(pendingReplacement, ServiceInterrupted, if (outcome ∈ {RELEASED, ALREADY_RELEASED}) NOT_STARTED else outcome, ts, mono)`. *(If coordinator is in `STOPPING(STOP)` from user Stop, `T12` finishes in **`STOPPED` (`isClosed = true`)** with `lastError = ServiceInterrupted`; otherwise `ERROR(ServiceInterrupted)`!)* 5. `terminalAckSent = true`; clear `ownedAttempt`, `activeReleaser = null`, `pendingReplacement = null`, `activeTeardownReason = null`, `isTearingDown = false`. 6. Close `serviceCommandChannel`, drain remaining queued `StartCmd`s, cancel `serviceScope`. |
| **3. Mid-ordinary teardown (`PAUSE` / `STOP`) or `FAILURE` (`!terminalAckSent`)** | 1. `isDestroyed = true`. 2. `val outcome = activeReleaser?.release() ?: NOT_STARTED`. 3. If `isForeground`, `stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false`. 4. Emit **exactly one** terminal event: `PAUSE` → `Paused(ownedAttempt, outcome, ts, mono)`; `STOP` → `Stopped(ownedAttempt, outcome, ts, mono)`; `FAILURE` → `FatalError(ownedAttempt, activeFailureError ?: ServiceInterrupted, outcome, ts, mono)`. 5. `terminalAckSent = true`; clear `ownedAttempt`, `activeReleaser = null`, `activeTeardownReason = null`, `activeFailureError = null`, `isTearingDown = false`. 6. Close `serviceCommandChannel`, drain queued `StartCmd`s submitting `ServiceDestroyed(cmdIdentity, ServiceInterrupted, NOT_STARTED, ts, mono)`, cancel `serviceScope`. |
| **4. Post-ack (`ownedAttempt == null \|\| terminalAckSent`)** | 1. `isDestroyed = true`. 2. Defensive `activeReleaser?.release()` (idempotent no-op returning `ALREADY_RELEASED`). 3. Emit **zero** duplicate terminal events for the already-acked attempt. 4. Close `serviceCommandChannel`, drain any unexecuted queued `StartCmd`s submitting `ServiceDestroyed(..., NOT_STARTED, ts, mono)`, cancel `serviceScope`. |
| **5. Idle / never started (`ownedAttempt == null && !isForeground`)** | 1. `isDestroyed = true`. 2. Close `serviceCommandChannel`, drain any queued `StartCmd`s (if any), cancel `serviceScope`. Zero spurious events. |

---

## 7. Terminal-Event & Duration-Accounting Contract

Every attempt is finalized **at most once**, keyed by complete **`AttemptIdentity(sessionId, attemptId, attemptSeq)`** (tracked in `SessionCoordinator`'s bounded `finalizedAttempts` set).

| Terminal Case | Listening Start Timestamp | Listening End Timestamp | Added Duration | `durationStatus` | Session DB Update & Closure |
|---|---|---|---|---|---|
| **1. Normal Pause (`Paused`)** | `Started` timestamp (`lastSegmentStarted*`) | `Paused` event timestamp | `max(0, end - start)` *(prefer monotonic clock)* | `KNOWN` *(if timestamps known & cleanup ∈ `{RELEASED, ALREADY_RELEASED}`)*; else `INDETERMINATE` | Accumulate `active_duration_ms`; persist `state = PAUSED`, `is_closed = 0`. |
| **2. Normal Stop (`Stopped`)** | `Started` timestamp (if entered `LISTENING`) | `Stopped` event timestamp | `0 ms` if never started; else `max(0, end - start)` | `KNOWN` *(if timestamps known & cleanup confirmed)*; else `INDETERMINATE` | Accumulate `active_duration_ms`; set `ended_at_epoch_ms` *(if known)*; set **`is_closed = 1`**, `state = STOPPED` *(or `ERROR(pendingTerminalError)` if internal `T15` dispatch failure recovery — §3.2!)*. |
| **3. Successful Supersession (`AttemptSuperseded(A1→A2)`)** | `expectedSupersededAttempt.segmentStarted*` (captured by `T15` or late `Started(A1)`) | `AttemptSuperseded` event timestamp | `0 ms` if `A1` never started; else `max(0, end - start)` | `KNOWN` if confirmed; else `INDETERMINATE` | Add `A1`'s segment to `active_duration_ms`; `A2` starts with `lastSegmentStarted* = null` until `Started(A2)`. Session stays open (`is_closed = 0`). |
| **4. Start Failure Before Capture (`StartFailed`)** | None | Event timestamp (optional) | **`0 ms`** | `KNOWN` *(unless `cleanup ∈ {FAILED, IN_FLIGHT_UNCONFIRMED}` → `INDETERMINATE`)* | Persist `state = ERROR`, `last_error_code`, `ended_at_epoch_ms` *(if known)*. |
| **5. Capture Failure After Start (`FatalError`)** | `lastSegmentStarted*` (if started) | `FatalError` event timestamp *(if available)* | `max(0, end - start)` if both known & cleanup confirmed; else **`0 ms` added + `INDETERMINATE`** | `INDETERMINATE` if timestamp missing or cleanup failed/unconfirmed | Persist `state = ERROR`, `last_error_code`, `cleanup_indeterminate`, `ended_at_epoch_ms` *(if known)*. |
| **6. Service Destruction (`ServiceDestroyed`)** | `lastSegmentStarted*` (or `expectedSupersededAttempt.segmentStarted*`) | Destruction timestamp *(if known)* | `0 ms` if never started; else `max(0, end - start)` **only** if timestamps known & `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}` | **`INDETERMINATE`** whenever `cleanupOutcome ∈ {FAILED, IN_FLIGHT_UNCONFIRMED}` or timestamp unavailable | If user `Stop` was in flight (`STOPPING(STOP)` & `pendingTerminalError == null`): **`state = STOPPED`, `is_closed = 1`, `last_error_code = SERVICE_INTERRUPTED`**. Else: `state = ERROR`, `last_error_code = pendingTerminalError ?: SERVICE_INTERRUPTED`. |
| **7. Duplicate / Delayed Terminal Event** | Ignored | Ignored | **`0 ms` (never double-counted!)** | Unchanged | Zero DB mutation; zero state mutation. |

**Duration & closure invariants:**
- **No fabricated durations:** Missing start/end timestamps or unconfirmed cleanup mark `DurationStatus.INDETERMINATE` while preserving previously finalized segments only.
- **No negative durations:** Elapsed runtime uses monotonic time (`eventMonotonicMs`, injected clock in tests), clamped at `>= 0`.
- **Permanent closure after `STOP`:** Once `reading_sessions.is_closed == true` (`state == STOPPED`), any future `RequestResume`, `RequestSupersedingAttempt`, or `StartCmd` targeting that `session.id` is rejected (`SessionClosed` / `InvalidState`).
- **Idempotency:** Each `AttemptIdentity` enters `finalizedAttempts` atomically under `stateMutex` on its first terminal event.

---

## 8. Centralized Event-Handling & Stale-Event Matrix

| Incoming Event Classification | Coordinator Behavior |
|---|---|
| **1. Matches `activeAttempt`** (not yet finalized) | Apply matching transition (`T2`, `T3`, `T4`, `T5`, `T7`, `T8`, `T9`, `T10`, `T12`). Finalize once on terminal events. |
| **2. Matches `expectedSupersededAttempt`** (not yet finalized) | If `AttemptSuperseded` → validate all 4 `T14` checks & finalize `A1`. If `StartFailed`/`FatalError`/`Paused`/`Stopped`/`ServiceDestroyed` → finalize `A1` & clear `expectedSupersededAttempt` **without failing `A2`!** If `Started(A1)` → capture `A1` start timestamp if missing, do **not** promote `A1`, dispatch `requestStop(A1)`. |
| **3. Matches neither `activeAttempt` nor `expectedSupersededAttempt`** | Ignore harmlessly. *Exception:* stale `Started(identity)` dispatches defensive `requestStop(identity)`. |
| **4. Duplicate event** (`AttemptIdentity` already in `finalizedAttempts`) | Ignore harmlessly — **zero** state mutation, **zero** double-finalization, **zero** double-counted duration. |
| **5. Late `Started` event** (`state != STARTING`, or matches `expectedSupersededAttempt`, or matches neither) | Never promotes to `LISTENING` and never overwrites `A2`'s `lastSegmentStarted*`. Records `A1` start timing only if matching unfinalized `expectedSupersededAttempt` with missing start time. Dispatches defensive `requestStop(identity)`. |
| **6. Late `Paused` / `Stopped` event** (superseded or finalized) | Ignored harmlessly; active attempt stays intact until its own matching acknowledgement arrives. |
| **7. `ServiceDestroyed` event** | Processed identically via rules 1–4. Sets `cleanupIndeterminate = true` & `durationStatus = INDETERMINATE` unless `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}`. If `STOPPING(STOP)` with `pendingTerminalError == null`, preserves user Stop intent → `STOPPED` (`isClosed = true`, `lastError = ServiceInterrupted`). |

---

## 9. Invalid Transitions & Idempotency Rules

| Current State | Trigger | Behavior |
|---|---|---|
| `IDLE` | `Pause` / `Resume` / `Stop` / `T15` | No-op / typed rejection (`InvalidState` for `T15`), zero FGS call. |
| `STARTING` | `Start` / `Resume` / `Pause` | **Rejected / no-op** while in `STARTING`. Only `Stop` (`T8`) or eligible `T15` (requiring `activeAttemptDispatchState == DISPATCHED && expectedSupersededAttempt == null`) accepted. |
| `STARTING` (`PENDING_DISPATCH`) | `T15` | **Rejected with `Rejected(InitialDispatchPending)`** — zero mutation, zero `attemptSeq` increment, zero `StartCmd` dispatch! |
| `LISTENING` | `Start` / `Resume` | No-op (idempotent). |
| `PAUSED` | `Pause` / `T15` | `Pause`: no-op. `T15`: `Rejected(InvalidState)` (use normal `T6` `RequestResume`). |
| `PAUSED` | `Resume(isAppVisible = false)` | Rejected (`ForegroundRequired`); zero FGS start attempt. |
| `PAUSED` | `Resume(hasRecordAudio = false)` | Rejected (`MicPermissionDenied`); prompt rationale in visible UI. |
| `STOPPING` | `Start` / `Resume` / `Pause` / duplicate `Stop` / **`T15`** | `Start`/`Resume`/`Pause`/duplicate `Stop`: no-op (`Stop` is strictly idempotent). **`T15`:** deterministically rejected with **`Rejected(TeardownInProgress)`** — zero state/seq mutation, zero `StartCmd` dispatch! |
| `STOPPED` (`isClosed = true`) | `Start` / `Resume` / `Pause` / duplicate `Stop` / `T15` | No-op / rejected (`SessionClosed` or `Rejected(InvalidState)`). |
| `ERROR` | `Start` / `Resume` / `Pause` / `T15` | Rejected until explicit `Stop` or `ResetToIdle`. |

---

## 10. Process-Death Recovery & DB Write Failures

- **OS kill / Task Manager stop:** `onStartCommand()` returns **`START_NOT_STICKY`**. On next cold launch, `SessionCoordinator` reconciles orphaned `STARTING`, `LISTENING`, and `STOPPING` rows in Room to **`ERROR(SERVICE_INTERRUPTED)`** with **`duration_status = INDETERMINATE`** and **`cleanup_indeterminate = 1`** (`ended_at_epoch_ms = null` if stop time unavailable — never inventing duration). `PAUSED` and `STOPPED` rows are untouched. **Never auto-resumes microphone capture.**
- **DB write failure during Pause / Stop / Error:** Catch SQLite exceptions, emit `PersistenceFailure`, and **never** skip or delay service/capture cleanup. Privacy and microphone release always take priority over database writes.
