# WordWhisper — M1 Test Strategy

**Status:** Proposed (planning specification only; **no tests implemented or executed yet**)  
**Traceability:** `FR-01`–`FR-08`, `AC-01`, `AC-02`, `AC-05`, `AC-07`, `AC-09`, `AC-11`, `AC-12`, `PAC-01`, `PAC-05`, `PAC-09`, `PAC-10`, `RISK-01`, `RISK-02`, `RISK-07`, `RISK-10`.

> **Honesty notice:** Zero tests have been executed during Phase 0 or M1 planning. No physical-device validation has occurred. Every test below defines **planned** verification for the future approved M1 implementation PR (or later milestones where explicitly labeled).

---

## 1. Test Tier Legend

| Tier | Execution Environment | Suitable For |
|---|---|---|
| **T1 — Automated JVM** | Local / CI JVM (`./gradlew testDebugUnitTest`) | Pure Kotlin state machine, coordinator logic, fake repositories, non-blocking cancellation, negative-control filter contracts |
| **T2 — Android Instrumented (Emulator)** | Headless/local Android Emulator (API 26 & API 33/34/36) | Room DB/DAO/FK/migration tests, Compose UI permission flows, stub FGS lifecycle & notification channel creation |
| **T3 — Physical Device** | Real Android phone (exact model TBD — **`M1-OD-14`**) | Real permission prompts, `POST_NOTIFICATIONS`-denied Task Manager stop UX, process kill recovery, OEM behavior, and (in **M2+**) screen-off mic capture & ambient acoustics |

---

## 2. M1 Test Matrix

### A. Session State Machine & Coordinator (`T1 — Automated JVM`)

| ID | Scenario | Expected Result | Tier |
|---|---|---|---|
| **UT-01** | Every valid transition (`T1`–`T15` in [`M1_DOMAIN_AND_SESSION_DESIGN.md`](M1_DOMAIN_AND_SESSION_DESIGN.md)) | Exact target state, `pendingStopReason`, `expectedSuperseded*`, `lastCompletedTeardownSeq`, & side effects emitted | T1 |
| **UT-02** | Reject every invalid transition (`IDLE`+Pause/Resume/Stop, `STARTING`+Start/Resume/Pause, `LISTENING`+Start/Resume, `PAUSED`+Pause, `ERROR`+Start/Resume/Pause) | Deterministic no-op or typed rejection; zero duplicate FGS launches; no crash | T1 |
| **UT-03** | `PAUSED` + `RequestResume(isAppVisible = false)` | Rejected with `ForegroundRequired`; zero `serviceController.startSession` calls | T1 |
| **UT-04** | `PAUSED` + `RequestResume(hasRecordAudio = false)` | Rejected with `MicPermissionDenied`; zero `serviceController.startSession` calls | T1 |
| **UT-05** | Explicit Pause acknowledgement sequence | `RequestPause` moves state to `STOPPING(pending=PAUSE)` (**NOT** `PAUSED` yet!) and invokes `serviceController.requestPause(...)`. Only after `ServiceLifecycleEvent.Paused(sId, aId)` arrives does state publish and persist **`PAUSED`**. | T1 |
| **UT-06** | **Deterministic non-blocking Pause/Stop during suspended lookup** | Inject fake `DictionaryProvider` suspended on a never-completing `CompletableDeferred`. Trigger `RequestPause` / `RequestStop` and deliver stub `ServiceLifecycleEvent.Paused` / `Stopped`. Assert state reaches `PAUSED` / `STOPPED`, stub `stopAndClearBuffers()` was called, and the `lookupScope` job is cancelled **while `deferred.isCompleted == false`** (no wall-clock timing assumption). | T1 |
| **UT-07** | Network failure inside fake `DictionaryProvider` (`IOException`, timeout, 404, 429, malformed) | Never alters `SessionState`, never throws into `ReadingSessionService`, never blocks teardown | T1 |
| **UT-08** | Double-tap `Start` and double-tap `Stop` (idempotency) | Only one session/FGS start; second `Stop` is a clean no-op | T1 |
| **UT-09** | Racing `Pause` + `Stop` issued concurrently (and `RequestStop` during `STOPPING(PAUSE)`) | Serialized without holding `stateMutex` across callbacks; `pendingStopReason` upgrades to `STOP` and lands cleanly in `STOPPED` | T1 |
| **UT-10** | Cold-launch `reconcileOrphanedSessions()` with DB rows in `STARTING`, `LISTENING`, `STOPPING`, `PAUSED`, `STOPPED` | Only `STARTING`, `LISTENING`, and `STOPPING` move to `ERROR(ServiceInterrupted)`; `PAUSED` & `STOPPED` untouched; **zero auto-resume** | T1 |
| **UT-11** | M1 stub `RecognitionEvent` stream handling *(production duplicate filtering & cooldown policy deferred to **M3**)* | Multiple stub `RecognitionEvent`s delivered via fake `RecognitionPipeline` are consumed sequentially by `SessionCoordinator` without mutating `SessionState` or crashing. **Note:** Cooldown-based duplicate suppression policy is implemented and tested in **M3**. | T1 |
| **UT-12** | Nullable `confidence: Float?` preservation | `null` confidence stays `null` through coordinator → `SessionWord` mapping (never coerced to `0.0`) | T1 |
| **UT-13** | DB write failure during `Pause` / `Stop` | Error surfaced as `PersistenceFailure`; service/capture teardown **still completes** | T1 |
| **UT-14** | **FGS start failure at both call sites** | (a) `SessionServiceController.startSession` returns `Failed(ForegroundStartRejected)` (caller-site `startForegroundService` exception); (b) `ServiceLifecycleEvent.StartFailed(sId, aId, err)` (service-site `startForeground` exception). Both clear `activeAttemptId`, reach `ERROR`, and leave zero dangling `STARTING` rows. | T1 |
| **UT-15** | **Stale / late `Service.Started(sId, oldAttemptId)` race** | Trigger `RequestStop` while in `STARTING(aId1)` (or supersede `aId1` with `aId2`), then deliver late `Started(sId, aId1)`. Assert coordinator does **not** transition to `LISTENING` and immediately calls `serviceController.requestStop(sId, aId1)`. | T1 |
| **UT-16** | **Stale `Paused(sId, A1)` / `Stopped(sId, A1)` arriving while `A2` is `STOPPING`** | Attempt `A1` reaches `PAUSED`; Resume creates `A2` (`LISTENING` → `STOPPING(STOP)` or `STOPPING(PAUSE)`). Deliver delayed `Paused(sId, A1)` and `Stopped(sId, A1)`. Assert **both are ignored** and `A2` remains `STOPPING` until matching `Stopped(sId, A2)` / `Paused(sId, A2)` arrives! | T1 |
| **UT-17** | **Notification-originated Pause & Stop FIFO sequence** | Simulate notification `ACTION_PAUSE` emitting `[PauseRequested(sId, A1, seq1), Paused(sId, A1, seq1)]` and `ACTION_STOP` emitting `[StopRequested(sId, A1, seq1), Stopped(sId, A1, seq1)]`. Assert coordinator observable state sequence is strictly `LISTENING → STOPPING(PAUSE) → PAUSED` and `LISTENING → STOPPING(STOP) → STOPPED` (with Room writes occurring only in coordinator, never service). | T1 |
| **UT-18** | **Reordered / stale `ACTION_START(A1, seq=1)` after `ACTION_START(A2, seq=2)`** | Bind active `A2` (`seq=2`). Deliver late `ACTION_START(sId, A1, seq=1, startId=3)`. Assert `seq <= highestSeenAttemptSeq` rejects it synchronously with zero teardown, zero `stopForeground()`, zero `stopSelfResult(3)`, and `A2` remains `LISTENING` untouched. | T1 |
| **UT-19** | **Service-level `StartCmd(A2, seq=2)` queued behind ordinary `A1` teardown** | At the service level, pause `A1` (`seq=1, startId=1`, `TeardownReason.PAUSE`) with fake `stopAndClearBuffers()` suspended on a `CompletableDeferred`. While `isTearingDown == true`, deliver a raw `ACTION_START(sId, A2, seq=2, startId=2)` to `onStartCommand`. Assert `A2` waits in `serviceCommandChannel` without interleaving; complete `A1`'s deferred and assert `A1` finishes ordinary teardown emitting **`Paused(A1)`** (**NO** misleading `AttemptSuperseded`!) **before** `stopSelfResult(1)` (returns `false`), then `A2` starts as a fresh attempt (`ownedAttemptId == null` beforehand) emitting `Started(A2)`. | T1 |
| **UT-20** | **Rapid `Pause → Resume → Pause → Stop` burst & non-dropping `Channel.UNLIMITED`** | Dispatch rapid sequential lifecycle transitions (>100 events back-to-back without suspending consumer). Assert `Channel.UNLIMITED` delivers 100% of events in strict FIFO order with zero drops, and every `Paused`/`Stopped` event precedes its `stopSelfResult(startId)` call. | T1 |
| **UT-21** | **Supersession + `startForeground()` failure cleanup** | `A1` is already foreground (`isForeground == true`). Supersede with `A2` (`seq=2`) where `ServiceCompat.startForeground()` throws `SecurityException`. Assert `stopAndClearBuffers()` runs, `stopForeground(STOP_FOREGROUND_REMOVE)` clears `A1`'s foreground notice (`isForeground = false`), `StartFailed(sId, A2, 2, err)` submits via `submitServiceEvent(...)` **before** `stopSelfResult(startId)`, `terminalAckSent = true`, and owned IDs are cleared. | T1 |
| **UT-22** | **Coordinator `T15` population + `T14` (`AttemptSuperseded`) 4-check validation + same-session policy** | Exercise actual **`requestSupersedingAttempt(perms)`** (`T15`) while `A1` (`s1`, `seq=1`) is active. (a) Assert `expectedSupersededAttemptId = A1` and `expectedSupersededAttemptSeq = 1` are **published atomically in `SessionSnapshot` BEFORE `serviceController.startSession(s1, A2, 2)` is invoked** (verified via fake controller spy inspecting coordinator snapshot at dispatch time!). (b) Deliver valid `AttemptSuperseded(s1, A1, 1, replacedByAttemptId = A2, replacedByAttemptSeq = 2)` after `A1`'s `stopAndClearBuffers()` and before `A2` calls `startForeground()`; assert `lastCompletedTeardownSeq = 1`, `expectedSuperseded*` cleared, state stays `STARTING`, and only `Started(s1, A2, 2)` moves to `LISTENING`. (c) Assert **all 4 invalid handover cases** are rejected with zero state mutation: (1) wrong `sessionId` (`s2`); (2) wrong old `attemptId`/`attemptSeq` (or `expectedSuperseded* == null` on ordinary `T1`/`T6`); (3) wrong `replacedByAttemptId`/`replacedByAttemptSeq`; (4) stale non-`STARTING` state (`LISTENING`/`PAUSED`/`STOPPED`/`ERROR`). (d) Assert **cross-session `StartCmd(s2, A2, 2)`** arriving at `ReadingSessionService` while `(s1, A1, 1)` is owned is rejected with `StartFailed(s2, A2, 2, SessionMismatch)` without tearing down `A1`, calling `stopForeground()`, or calling `stopSelfResult(startId)`. | T1 |
| **UT-23** | **`Service.onDestroy()` during suspended ordinary teardown (`activeTeardownReason in {PAUSE, STOP}`)** | `A1` is mid-`stopAndClearBuffers()` (`isTearingDown == true`, `terminalAckSent == false`, `activeTeardownReason = TeardownReason.PAUSE \| STOP`). Trigger `onDestroy()`. Assert `emergencyClearBuffersSync()` runs idempotently after partial async cleanup, `stopForeground(STOP_FOREGROUND_REMOVE)` runs if `isForeground`, **exactly one** terminal event (`Paused` / `Stopped`) is submitted **before** `serviceCommandChannel.close()` and `serviceScope.cancel()`, and a post-ack `onDestroy()` emits **zero** duplicate terminal events. | T1 |
| **UT-24** | **`Service.onDestroy()` during supersession handover (`activeTeardownReason == SUPERSEDE`)** | `A1` (`seq=1`) is mid-`stopAndClearBuffers()` with `activeTeardownReason = TeardownReason.SUPERSEDE` and `pendingReplacement* = (sId, A2, 2)`; coordinator is in `STARTING(A2)`. Trigger `onDestroy()`. Assert `emergencyClearBuffersSync()` runs idempotently, `stopForeground(STOP_FOREGROUND_REMOVE)` runs if `isForeground`, **NO** misleading `Stopped(A1)` is emitted, **`FatalError(sId, A2, 2, ServiceInterrupted)`** is submitted **before** `serviceScope.cancel()`, `terminalAckSent = true`, `pendingReplacement*` & `owned*` are cleared, and coordinator transitions `STARTING(A2) → ERROR(ServiceInterrupted)` (never stuck in `STARTING`). | T1 |
| **UT-25** | **Queued `StartCmd(A2)` drained on `Service.onDestroy()`** | `A1` is mid-ordinary teardown (`PAUSE` or `STOP`) with `StartCmd(sId, A2, 2)` queued in `serviceCommandChannel` (not yet dequeued); coordinator holds `STARTING(A2)`. Trigger `onDestroy()`. Assert `serviceCommandChannel` is closed and drained, **`FatalError(sId, A2, 2, ServiceInterrupted)`** is submitted for the unexecuted `StartCmd`, coordinator reaches `ERROR(ServiceInterrupted)` (never stuck in `STARTING`), and no duplicate terminal event is emitted for `A1` or `A2`. | T1 |
| **UT-26** | **`T15` rejected during `STOPPING(PAUSE)` with suspended `A1` teardown** | Exercise actual coordinator + service command flow (no manual state seeding): start `A1` (`s1, seq=1`) → `LISTENING` → call `requestPause()` (`STOPPING(PAUSE)`) with `A1`'s `stopAndClearBuffers()` suspended. Invoke `requestSupersedingAttempt(perms)`. Assert return is **`SupersedeRequestResult.Rejected(TeardownInProgress)`**; zero `StartCmd(A2)` dispatched; `activeAttempt*` remains `(A1, 1)`; `expectedSuperseded*` remains `null`; `attemptSeq` unchanged. Release `A1`'s deferred; assert `Paused(s1, A1, 1)` matches strictly, **NO** `AttemptSuperseded` is emitted, `activeDurationMs` is accumulated and `PAUSED` is persisted in Room, final state is `PAUSED` with `activeAttempt* == null`. Calling normal `requestResume(perms)` (`T6`) afterwards starts `A2` cleanly. | T1 |
| **UT-27** | **`T15` rejected during `STOPPING(STOP)` with suspended `A1` teardown** | Exercise actual coordinator + service command flow (no manual state seeding): start `A1` (`s1, seq=1`) → `LISTENING` → call `requestStop()` (`STOPPING(STOP)`) with `A1`'s `stopAndClearBuffers()` suspended. Invoke `requestSupersedingAttempt(perms)`. Assert return is **`SupersedeRequestResult.Rejected(TeardownInProgress)`**; zero `StartCmd(A2)` dispatched; `activeAttempt*` remains `(A1, 1)`; `expectedSuperseded*` remains `null`. Release `A1`'s deferred; assert `Stopped(s1, A1, 1)` matches strictly, **NO** `AttemptSuperseded` is emitted, `activeDurationMs` and `endedAt` are accumulated and `STOPPED` is persisted in Room, final state is `STOPPED` with `activeAttempt* == null`. | T1 |

### B. Room Database, Transactions & Deletion Invariants (`T2 — Emulator`, plus fake-repo logic in `T1`)

| ID | Scenario | Expected Result | Tier |
|---|---|---|---|
| **DB-01** | Cache upsert & case-normalized lookup | Single row per `normalized_word`; instant offline read | T2 |
| **DB-02** | **Clear dictionary cache invariant** | Saved vocabulary snapshot **100% preserved & readable offline**; sessions & `session_words` **100% preserved** | T2 |
| **DB-03** | **Delete saved word invariant** | Dictionary cache row **100% preserved**; session history & `session_words` **100% preserved** | T2 |
| **DB-04** | **Delete single session invariant** | Target session + its `session_words` cascade-deleted; other sessions, dictionary cache & saved vocabulary **100% preserved** | T2 |
| **DB-05** | **Clear all session history invariant** | All sessions & `session_words` deleted; dictionary cache & saved vocabulary **100% preserved** | T2 |
| **DB-06** | Save same word twice (unique index check) | Clean upsert; 1 row in `saved_vocabulary_items`; no crash | T2 |
| **DB-07** | `recordAcceptedWord()` atomic transaction | Inserts `session_words` AND increments `words_accepted_count`; simulated failure rolls back **both** | T2 |
| **DB-08** | `session_words` with `NOT_FOUND` / `OFFLINE` and no cache row | Inserts cleanly (soft key, no hard FK failure); `confidence = NULL` stored as SQL `NULL` | T2 |
| **DB-09** | `MigrationTestHelper` v1 schema verification | Exported `1.json` matches compiled `WordWhisperDatabase` schema verbatim; `PRAGMA foreign_keys` verified active; test-only migration harness verified | T2 |

### C. Permissions, FGS Lifecycle & Notifications (`T2 — Emulator` & `T3 — Physical Device`)

| ID | Scenario | Expected Result | Tier |
|---|---|---|---|
| **FG-01** | Start denied when `RECORD_AUDIO` not granted | Rationale shown; stays `IDLE`; zero FGS start attempt; no crash | T2 + T3 |
| **FG-02** | Mid-session `RECORD_AUDIO` revocation | No crash; service tears down; state transitions to `ERROR(MicPermissionRevoked)` on return | T3 (and T2 where scriptable) |
| **FG-03** | `POST_NOTIFICATIONS` **granted** (API 33+) | `reading_session_ongoing` visible in drawer with Pause & Stop; separate from `word_lookup_results` channel | T2 + T3 |
| **FG-04** | `POST_NOTIFICATIONS` **denied** (API 33+) | Pre-session disclosure shown; `startForeground()` still succeeds without crash; no drawer notification promised; service visible & stoppable in system **FGS Task Manager**; screen-off result notifications **not** claimed | T3 (smoke in T2) |
| **FG-05** | Foreground-service startup failure (`SecurityException` / `ForegroundServiceStartNotAllowedException`) at both caller site and service site | Simulated via `UT-14` & service/instrumented test; transitions cleanly to `ERROR(ForegroundStartRejected)` with zero dangling `STARTING` rows or silent retries | T1 + T2 |
| **FG-06** | Pause & Stop from ongoing notification actions | Service validates `(sId, aId, seq)` in single-lane queue, emits FIFO `PauseRequested`/`StopRequested`, awaits `stopAndClearBuffers()`, calls `stopForeground(REMOVE)`, emits `Paused`/`Stopped` *before* clearing IDs and calling `stopSelfResult(startId)`. Coordinator visibly transitions `LISTENING → STOPPING(PAUSE\|STOP) → PAUSED\|STOPPED` and persists state; reopening app after Pause shows `PAUSED` requiring visible Resume tap. | T2 + T3 |
| **FG-10** | **Service-side stale `Stop(A1)` / `Pause(A1)` protection during active `A2`** | Service owns active attempt `A2` (`seq=2, startId=2`). Deliver delayed `ACTION_STOP(sId, A1, 1)` (`startId=3`) and `ACTION_PAUSE(sId, A1, 1)` (`startId=4`). Assert service **ignores both**, does **not** call `stopAndClearBuffers()` / `stopForeground()` / `stopSelfResult(startId)`, and keeps `A2` running untouched. | T1 + T2 |
| **FG-11** | **Rapid Pause → Resume handover on Android** | Trigger Pause and immediately trigger foreground Resume while `A1` is tearing down (`stopSelfResult(a1StartId)` vs `startId=a2`). Verify zero leaked foreground notification, zero crash, and clean `LISTENING` state for `A2`. | T2 + T3 |
| **FG-12** | **Instrumented `onDestroy()` during active & suspended ordinary teardown** | Destroy `ReadingSessionService` while active and while suspended mid-`stopAndClearBuffers()`. Verify `emergencyClearBuffersSync()` executes idempotently without throwing, foreground notification clears, `serviceScope` cancels cleanly, and exactly one terminal event reaches `SessionCoordinator` via `submitServiceEvent(...)`. | T2 |
| **FG-13** | **Instrumented `onDestroy()` during supersession handover** | Using a controllable stub `RecognitionPipeline`, suspend `A1`'s supersession teardown (`activeTeardownReason = TeardownReason.SUPERSEDE`, `pendingReplacement* = A2`) and trigger `onDestroy()`. Verify `emergencyClearBuffersSync()` executes cleanly, foreground notification clears, `serviceScope` cancels cleanly, **no** `Stopped(A1)` is emitted, and `SessionCoordinator` transitions `STARTING(A2) → ERROR(ServiceInterrupted)` via `submitServiceEvent(...)`. | T2 |
| **FG-07** | Rapid Pause → Resume race test | Clean shutdown of previous service instance before new FGS starts `LISTENING`; no leaked notification or crash | T2 + T3 |
| **FG-08** | Process kill (via `adb shell am kill` or Task Manager Stop) | Service does **not** silently restart (`START_NOT_STICKY`); next launch reconciles session to `ERROR(ServiceInterrupted)` | T2 + T3 |
| **FG-09** | Merged-manifest & dependency hygiene audit (`PAC-01`, `PAC-09`, `AC-13`) | Zero prohibited permissions (`RECEIVE_BOOT_COMPLETED`, `USE_FULL_SCREEN_INTENT`, `WAKE_LOCK`, location, contacts, camera, storage, `AD_ID`); `usesCleartextTraffic="false"`; zero TTS/analytics/cloud-STT SDKs | T1 (Gradle/manifest check) |

### D. Recognition Negative Controls *(Defined Now — Executed in **M2/M3**, NOT M1)*

Because M1 has **no real STT engine**, negative-control audio tests are **planned** for M2/M3 rather than claimed in M1:

| ID | Negative-Control Category | Purpose | Planned Milestone |
|---|---|---|---|
| **NC-01** | Isolated English word spoken by **another person** | Measure unavoidable ambient false triggers (no speaker ID verification) | M2 |
| **NC-02** | Ordinary sentences & sentence fragments | Verify duration/endpoint/multi-token gates reject conversational speech | M2 / M3 |
| **NC-03** | Television / podcast / audiobook playback | Measure false-trigger rate/hr under media audio | M2 |
| **NC-04** | Nearby background conversation | Measure false-trigger rate/hr under room chatter | M2 |
| **NC-05** | Silence & environmental noise (fan, page rustle) | Confirm VAD gates non-speech cleanly | M2 |
| **NC-06** | Accidental speech (coughs, throat clearing, filler words) | Verify `minSpeechDurationMs` & policy filtering | M2 / M3 |
| **NC-07** | Ambiguous / mispronounced rare word | Verify **no** dictionary-based silent autocorrection | M3 |

---

## 3. Verification Commands (Future M1 Implementation PR)

*(To be executed and reported verbatim in the M1 **implementation** PR — NOT run in this docs-only planning PR.)*

- `./gradlew testDebugUnitTest`
- `./gradlew connectedDebugAndroidTest` *(emulator / attached physical device)*
- `./gradlew :app:dependencies --configuration debugRuntimeClasspath` *(verify zero analytics/paid/cloud SDKs)*
- Inspect `app/build/intermediates/merged_manifests/debug/processDebugMainManifest/AndroidManifest.xml` *(verify `PAC-01` & `PAC-09`)*
- `adb shell am kill <pkg>` *(verify `START_NOT_STICKY` process-death recovery)*

---

## 4. Reporting Rule

In the future M1 implementation PR, report exact commands, full pass/fail/skip counts, device API level/model for any T3 checks, and clearly list any test that could **not** be run in the available environment. Never mark T3 physical-device checks as passed based on emulator runs alone.
