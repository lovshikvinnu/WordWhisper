# WordWhisper — M1 Domain Models and Session State Machine

**Status:** Proposed (M1.3 planning specification; **no source files created**)  
**Traceability:** `FR-01`, `FR-02`, `FR-03.4`, `FR-04`, `AC-01`, `AC-02`, `AC-12`, `PAC-05`, `ADR-005`, `ADR-007`, `ADR-008`, `ADR-014`, `RISK-01`, `RISK-02`, `RISK-07`, `RISK-10`.

> **State naming alignment note:** The approved Phase 0 docs ([`PRODUCT_REQUIREMENTS.md`](../PRODUCT_REQUIREMENTS.md) `FR-01.3`, [`SYSTEM_ARCHITECTURE.md`](../SYSTEM_ARCHITECTURE.md) Section 8) define **7 canonical states**: `IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR`. In this M1 design, **`LISTENING`** is the exact canonical equivalent of the planning brief's *"Active"* state, and **`STOPPED`** is retained as the explicit terminal state of a completed session before resetting to `IDLE` for a new session.

---

## 1. Proposed Domain Models (`core/model`)

All models are immutable pure-Kotlin types with zero Android framework imports:

| Model | Fields / Variants | Responsibility |
|---|---|---|
| **`SessionState`** (enum) | `IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR` | Canonical lifecycle state — never claims `LISTENING` unless FGS & capture owner confirmed active. |
| **`ReadingSession`** | `id: String` (UUID), `startedAtEpochMs: Long`, `endedAtEpochMs: Long?`, `state: SessionState`, `activeDurationMs: Long`, `wordsAcceptedCount: Int`, `lastSegmentStartedAtMs: Long?` | Tracks one user-started reading session. Never owns dictionary definitions. |
| **`PermissionSnapshot`** | `hasRecordAudio: Boolean`, `hasPostNotifications: Boolean`, `hasOverlayPermission: Boolean`, `isAppVisible: Boolean` | Evaluated synchronously before `Start` and `Resume` (never cached blindly across pauses/foreground returns). |
| **`RecognitionEvent`** | `rawText: String`, `normalizedWord: String`, `confidence: Float?` (**nullable — never fabricated**), `modelId: String`, `utteranceDurationMs: Long`, `detectedAtEpochMs: Long` | Emitted locally by `RecognitionPipeline` only after validation gates (M2/M3). In M1, produced only by unit-test fakes. |
| **`LookupStatus`** (enum) | `CACHED`, `FETCHED`, `NOT_FOUND`, `OFFLINE`, `RATE_LIMITED`, `ERROR`, `PENDING_M3` | Honest status recorded per `SessionWord`; distinguishes recognized word from dictionary-confirmed entry. |
| **`SessionError`** (sealed) | `MicPermissionDenied`, `MicPermissionRevoked`, `ForegroundStartRejected(reason)`, `AudioUnavailable`, `CaptureSilenced`, `ServiceInterrupted`, `PersistenceFailure(detail)`, `Unknown(detail)` | Typed, actionable error states without leaking raw audio or ambient text. |
| **`SessionSnapshot`** | `session: ReadingSession?`, `state: SessionState`, `notificationsReducedMode: Boolean`, `lastError: SessionError?`, `lastAcceptedWord: String?` | Single UI-observable state emitted via `StateFlow`. |
| **`SessionTransitionCommand`** (sealed) | `Start(permissions)`, `ServiceStarted(sessionId)`, `ServiceStartFailed(error)`, `Pause`, `Resume(permissions)`, `Stop`, `ServiceStopped`, `FatalError(error)`, `ResetToIdle` | Serialized input fed into `SessionStateMachine.reduce(...)`. |

> **Known recognition caveat carried into M1:** `RecognitionEvent` contains **no speaker identity field** because MVP does not verify speaker identity. Single-token output does not prove user intent — ambient TV, nearby conversations, other speakers, or sentence fragments may trigger false lookups in M2/M3. Dictionary membership must **never** be used to silently autocorrect or validate `normalizedWord`.

---

## 2. Canonical Session State Machine

```text
                                 Start (visible + RECORD_AUDIO)
         +------------------------------------------------------------------+
         |                                                                  v
      [IDLE] <----- ResetToIdle ------ [STOPPED] <--- ServiceStopped --- [STOPPING]
         ^                                ^                                 ^  ^
         |                                | (Stop from PAUSED / ERROR)      |  |
         |                                |                                 |  |
         |                            [PAUSED] <--- Pause (stop/release     |  |
         |                             |    ^        AudioRecord, clear     |  |
         |   Resume (visible +         |    |        buffers, STOP FGS,     |  |
         |   RECORD_AUDIO -> new FGS)  |    |        persist PAUSED)        |  |
         |                             v    |                               |  |
         |                          [STARTING] --- ServiceStarted ----> [LISTENING]
         |                             |                                    |
         |                             +--- ServiceStartFailed -----------> |
         |                                                                  v
         +--- ResetToIdle <--------------- [ERROR] <---- FatalError --------+
                                           (Stop allowed from ERROR -> STOPPED)
```

---

## 3. Valid Transition Table

| # | Current State | Trigger / Command | Preconditions | Next State | Postconditions / Side Effects |
|---|---|---|---|---|---|
| T1 | `IDLE` | `Start(perms)` | `perms.isAppVisible == true` AND `perms.hasRecordAudio == true` | `STARTING` | Create new `ReadingSession` row (`STARTING`); request `ReadingSessionService` start; set `notificationsReducedMode = !perms.hasPostNotifications`. |
| T2 | `STARTING` | `ServiceStarted(sessionId)` | Matching active `sessionId` | `LISTENING` | Record `lastSegmentStartedAtMs`; persist `LISTENING`; enable `RecognitionPipeline` (stub in M1). |
| T3 | `STARTING` | `ServiceStartFailed(err)` | Matching attempt | `ERROR` | Set `lastError = err`; ensure service stopped/cleaned; persist terminal error metadata. |
| T4 | `LISTENING` | `Pause` | Active session | `PAUSED` | **Immediately:** stop & release `AudioRecord` (stub in M1), clear transient buffers, accumulate `activeDurationMs`, **stop microphone FGS** (`stopForeground(REMOVE)` + `stopSelf()`), cancel/detach pending `lookupScope` jobs (never await!), persist `PAUSED`. |
| T5 | `PAUSED` | `Resume(perms)` | **`perms.isAppVisible == true` AND `perms.hasRecordAudio == true`** | `STARTING` | Start a **fresh** valid `microphone` FGS for the existing `session.id`; update `notificationsReducedMode = !perms.hasPostNotifications`. |
| T6 | `LISTENING` | `Stop` | Active session | `STOPPING` | Immediately stop & release `AudioRecord` (stub in M1), clear buffers, accumulate `activeDurationMs`, cancel/detach `lookupScope` jobs (never await!), instruct FGS to stop. |
| T7 | `STOPPING` | `ServiceStopped` | Teardown completed | `STOPPED` | Persist `endedAtEpochMs` + `STOPPED`; confirm ongoing notification removed. |
| T8 | `PAUSED` | `Stop` | FGS already stopped | `STOPPED` | Idempotent finalization: persist `endedAtEpochMs` + `STOPPED` (no FGS call needed). |
| T9 | `ERROR` | `Stop` | Error state | `STOPPED` | Ensure service stopped & resources released; finalize `endedAtEpochMs`. |
| T10 | `STARTING` | `Stop` | Startup in flight | `STOPPING` | Cancel pending start; request FGS teardown; transition cleanly on confirmation. |
| T11 | `STARTING` / `LISTENING` | `FatalError(err)` | Revoked perm, FGS rejected, capture silenced, OS kill detected | `ERROR` | Immediately release capture/buffers, stop FGS, record `lastError = err`, persist `ERROR` + `endedAtEpochMs`. |
| T12 | `STOPPED` / `ERROR` | `ResetToIdle` | User starts fresh or dismisses summary | `IDLE` | Clear in-memory `lastError` & active session pointer (DB history untouched). |

### Critical Pause / Resume Policy (Approved Phase 0 — ADR-014)

- **Pause** = stop & release `AudioRecord` + clear in-memory audio buffers + **stop the microphone foreground service** + remove its ongoing notification + persist `PAUSED`.
- **Resume** = **foreground-only**. User must open WordWhisper visibly, app re-checks `RECORD_AUDIO`, and launches a **new** valid microphone FGS (`PAUSED → STARTING → LISTENING`).
- **Prohibited assumption:** Do **not** wire a Pause-state notification action claiming to restart microphone capture from the background. Any idle-microphone-FGS design remains strictly an unapproved future experiment.

---

## 4. Invalid Transitions & Idempotency Rules

| Current State | Trigger | Behavior |
|---|---|---|
| `IDLE` | `Pause` / `Resume` / `Stop` | **No-op** (typed `TransitionRejected`, no crash, no FGS call). |
| `STARTING` | `Start` / `Resume` | **No-op** (prevents duplicate FGS launches on double-tap). |
| `LISTENING` | `Start` / `Resume` | **No-op** (idempotent ignore). |
| `PAUSED` | `Pause` | **No-op** (idempotent — FGS already stopped). |
| `PAUSED` | `Resume(isAppVisible = false)` | **Rejected** (`ForegroundRequired` error/notice; **never** attempts background FGS launch!). |
| `PAUSED` | `Resume(hasRecordAudio = false)` | **Rejected** (`MicPermissionDenied`; prompt rationale in visible UI). |
| `STOPPING` / `STOPPED` | `Pause` / `Resume` / `Stop` | **No-op** (`Stop` is strictly idempotent). |
| `ERROR` | `Start` / `Resume` / `Pause` | **Rejected** until explicit `Stop` or `ResetToIdle` (prevents blind retry loops after permission/FGS denial). |

All transitions execute inside a serialized `Mutex` (or single-threaded actor/dispatcher) so racing intents — e.g., user taps **Pause** and notification dispatches **Stop** simultaneously — produce deterministic, race-free transitions.

---

## 5. Failure, Interruption & Process-Death Handling

| Scenario | Trigger / Detection | Resulting State | Behavior & Recovery |
|---|---|---|---|
| `RECORD_AUDIO` denied before Start/Resume | `PermissionSnapshot.hasRecordAudio == false` | Stay `IDLE` / `PAUSED` | Show rationale; offer Settings link if permanently denied; zero FGS start attempt. |
| `RECORD_AUDIO` revoked mid-session | OS revokes while running / `SecurityException` / callback | `ERROR` (`MicPermissionRevoked`) | Immediately stop/release capture, clear buffers, stop FGS, persist `ERROR`; require explicit re-grant + new visible Start. |
| FGS start rejected by Android 14–16 | `SecurityException` / `ForegroundServiceStartNotAllowedException` | `ERROR` (`ForegroundStartRejected`) | Never retry silently in background; display message requiring visible app tap. |
| Concurrent capture silencing (phone call / assistant / mic privacy toggle) | `AudioRecordingConfiguration.isClientSilenced()` (API 29+, wired in M2) or hardware failure | `ERROR` (`CaptureSilenced`) or `PAUSED` (see **`M1-OD-11`**) | Never keep showing `LISTENING` while silenced; release mic & notify honestly via UI (or notification if permitted). |
| Process death (OS LMK / FGS Task Manager kill) | App restarted later; Room shows prior session stuck in `STARTING` or `LISTENING` | Reconciled to **`ERROR` (`ServiceInterrupted`)** or **`PAUSED`** on next launch (**never auto-resume!**) | `START_NOT_STICKY` prevents OS from restarting service silently. On next launch, `SessionCoordinator` reconciles orphaned active DB rows to `ERROR(ServiceInterrupted)` (with `endedAt = lastKnownTimestamp` or null marked interrupted) and prompts explicit user Start. |
| Slow / hung dictionary network call during Pause or Stop | `lookupScope` job still suspended | Immediate `PAUSED` / `STOPPED` | `lifecycleScope` does **not** await `lookupScope`; microphone/FGS teardown finishes immediately; `lookupScope` job cancelled. |
| DB write failure during session state persist | SQLite exception caught in repository | Log non-content error; surface `PersistenceFailure` warning | **Never** prevents stopping/releasing microphone resources! Privacy/cleanup always takes priority over persistence. |

---

## 6. Resource Lifecycle Ownership Summary

| Resource | Owner | Acquired On | Released On |
|---|---|---|---|
| `ReadingSessionService` (FGS) | Android Service lifecycle, triggered by `SessionCoordinator` | `STARTING` (from visible Activity) | `PAUSED`, `STOPPING`/`STOPPED`, `ERROR`, `onDestroy()` |
| `AudioRecord` & PCM RAM buffers *(M2+)* | `ReadingSessionService` via `AudioInputSource` | `LISTENING` | `PAUSED`, `STOPPING`/`STOPPED`, `ERROR`, `onDestroy()` |
| `lookupScope` coroutine jobs *(M3+)* | `SessionCoordinator` | On `RecognitionEvent` | Cancelled on `Pause`/`Stop`/`ERROR` (non-blocking) |
| Room `WordWhisperDatabase` singleton | `AppContainer` | Lazy on first DB access | Process lifetime (no manual close mid-session) |
| `SessionStateMachine` (pure state) | `SessionCoordinator` | App start | In-memory; reconciled from Room on cold launch |
