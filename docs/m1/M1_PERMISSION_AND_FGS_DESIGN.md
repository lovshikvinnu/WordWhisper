# WordWhisper — M1 Permissions and Stub Foreground Service Design

**Status:** Proposed (M1.5 planning specification; **no manifest entries or service code created yet**)  
**Traceability:** `FR-01`, `FR-02`, `FR-06`, `FR-08`, `AC-01`, `AC-02`, `AC-11`, `AC-12`, `PAC-01`, `PAC-05`, `PAC-09`, `PAC-10`, `ADR-005`, `ADR-006`, `ADR-014`, `RISK-01`, `RISK-10`.

> **M1 stub boundary:** `ReadingSessionService` in M1 is a **lifecycle & notification stub foundation only**. It verifies permissions, calls `startForeground()` with the `microphone` service type, exposes **Pause** and **Stop** actions, and enforces foreground-only Resume — with **zero** `AudioRecord` PCM reading, **zero** VAD/STT, and **zero** network calls. **Screen-off microphone capture remains unverified until physical-device testing in M2/M5.**

---

## 1. Planned Manifest Declarations (Future M1 Implementation Only)

### Permissions to Declare
- `android.permission.RECORD_AUDIO` — runtime dangerous (while-in-use). Required prerequisite for `foregroundServiceType="microphone"` on Android 14+.
- `android.permission.FOREGROUND_SERVICE` — normal manifest permission.
- `android.permission.FOREGROUND_SERVICE_MICROPHONE` — normal manifest permission (required API 34+ for `microphone` FGS type).
- `android.permission.POST_NOTIFICATIONS` — runtime permission on Android 13 (API 33+).

*(Deferred to M3: `INTERNET` and `ACCESS_NETWORK_STATE` — minimizing M1 permissions per **`M1-OD-12`**. Deferred to M4: `SYSTEM_ALERT_WINDOW`.)*

### Service Declaration Spec (Logical Design — No XML File Added)
- Component: `ReadingSessionService`
- `android:exported="false"` (prevents external apps from starting/stopping WordWhisper's service)
- `android:foregroundServiceType="microphone"`
- `startForeground()` called immediately with `ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE` (API 29+/34+ compatible `ServiceCompat.startForeground(...)`).
- `onStartCommand(...)` returns **`START_NOT_STICKY`** (never auto-restarts microphone capture after OS kill!).

### Explicitly Prohibited in M1 Manifest
- `RECEIVE_BOOT_COMPLETED` (no boot-time auto-start)
- `USE_FULL_SCREEN_INTENT` (never wake display)
- `WAKE_LOCK` (ADR-016: default none unless device testing proves needed)
- `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `CAMERA`, `READ_CONTACTS`, storage/media permissions, `READ_PHONE_STATE`, `AD_ID`
- `android:usesCleartextTraffic="true"` (must explicitly set **`false`**)

---

## 2. Android Platform Restrictions (Official Documentation Basis)

Verified against `developer.android.com` documentation for Android 13–16:

1. **While-in-use `RECORD_AUDIO` start rule (API 34+):** A `microphone` FGS **cannot** be launched from the background. Calling `startForegroundService()` or `startForeground()` from background throws `SecurityException` / `ForegroundServiceStartNotAllowedException`. Generic background exemptions (including `SYSTEM_ALERT_WINDOW` alone, further restricted in Android 15 to require an actively visible overlay window) **do not** override while-in-use microphone rules.
2. **No `BOOT_COMPLETED` start (API 34+):** Launching a `microphone` FGS from `BOOT_COMPLETED` throws `ForegroundServiceStartNotAllowedException`.
3. **Runtime prerequisite check:** Calling `startForeground()` with `microphone` type without granted `RECORD_AUDIO` throws `SecurityException`. WordWhisper checks `RECORD_AUDIO` **before** calling `startForegroundService()` AND catches `SecurityException` / `ForegroundServiceStartNotAllowedException` defensively inside the launch/service boundary.
4. **Android 13+ `POST_NOTIFICATIONS` & Task Manager:** Denying `POST_NOTIFICATIONS` does **not** prevent `startForeground()` from succeeding, **but** the ongoing notification is hidden from the notification drawer while the running FGS remains visible and stoppable inside Android's system **FGS Task Manager**. Stopping from Task Manager terminates the app process.
5. **Android 16 (API 36) concurrent job quota:** Jobs (`WorkManager`/`JobScheduler`) running concurrently with an FGS remain subject to standby-bucket quotas — WordWhisper does not rely on `WorkManager` for continuous session capture.

---

## 3. Notification Channels & Ongoing Notification Design

Two **strictly separate** channels registered at app startup (API 26+ native; `minSdk = 26`):

| Channel ID | User-Visible Name | Importance | Sound / Vibration | Lock-Screen Default | Purpose |
|---|---|---|---|---|---|
| `reading_session_ongoing` | Reading session status | `IMPORTANCE_LOW` | Silent, no vibration | `VISIBILITY_PUBLIC` (only non-sensitive session status: *"WordWhisper reading session active"*) | Required ongoing FGS notification during `LISTENING` with **Pause** and **Stop** actions. |
| `word_lookup_results` | Word definitions | `IMPORTANCE_DEFAULT` (or `LOW` — finalize in M4) | Silent, no vibration burst | `VISIBILITY_PRIVATE` (respects OS lock-screen privacy) | **Created in M1, unused until M4** (never wakes display, never uses `FULL_SCREEN_INTENT`). |

### Ongoing Notification Actions (M1 Stub — FIFO Two-Event Protocol)
- **Pause action** → internal `PendingIntent` (`FLAG_IMMUTABLE`) to `ReadingSessionService` (`ACTION_PAUSE`, carrying `sessionId`, `attemptId`, and `attemptSeq`). Enqueued into the single-lane FIFO `serviceCommandChannel` (`Channel.UNLIMITED`). When dequeued, service validates `ownedAttempt == AttemptIdentity(sId, aId, seq) && !isTearingDown` (stale ignored without calling `stopSelfResult(startId)`!), sets `isTearingDown = true; activeTeardownReason = TeardownReason.PAUSE`, calls **`submitServiceEvent(PauseRequested(ownedAttempt, ts, mono))`** (`Channel.UNLIMITED`), awaits `activeReleaser.release()` (generation-scoped non-blocking CAS), calls `stopForeground(STOP_FOREGROUND_REMOVE)`, calls **`submitServiceEvent(Paused(ownedAttempt, outcome, ts, mono))`** *before* clearing owned IDs (`terminalAckSent = true`), then calls **`stopSelfResult(startId)`** last. `SessionCoordinator` observes `LISTENING → STOPPING(PAUSE) → PAUSED` in order and persists `PAUSED`.
- **Stop action** → internal `PendingIntent` (`FLAG_IMMUTABLE`) to `ReadingSessionService` (`ACTION_STOP`, carrying `sessionId`, `attemptId`, and `attemptSeq`). Same validation, single-lane serialization, and FIFO two-event protocol: **`StopRequested`** → teardown → **`Stopped`** → `terminalAckSent = true` → clear owned IDs → **`stopSelfResult(startId)`**. `SessionCoordinator` observes `LISTENING → STOPPING(STOP) → STOPPED` and persists `STOPPED` + `endedAt`.
- **Content tap** → opens main `Activity` (`FLAG_IMMUTABLE`).
- **NO background Resume action:** Because **Pause stops the microphone FGS**, no ongoing notification remains during `PAUSED`, and no notification action ever attempts to restart microphone capture from the background.
- **No Room/DB or HTTP inside `ReadingSessionService`:** Persistence is performed exclusively by `SessionCoordinator` / repositories after receiving non-dropping events via `submitServiceEvent(...)`.

---

## 4. `POST_NOTIFICATIONS` Granted vs. Denied Matrix (Android 13+ / API 33+)

| Behavior Aspect | `POST_NOTIFICATIONS` Granted (or API 26–32) | `POST_NOTIFICATIONS` Denied (API 33+) |
|---|---|---|
| **`startForeground()` call** | Called with valid `reading_session_ongoing` notification | **Still called** with valid `reading_session_ongoing` notification (required by Android) |
| **Notification drawer visibility** | Ongoing session notice visible with Pause/Stop | **Hidden** from notification drawer (do **not** promise drawer visibility) |
| **System Task Manager visibility** | Visible & stoppable in Task Manager | **Still visible & stoppable** in Android system FGS Task Manager |
| **In-app Pause / Stop controls** | Visible & active | Visible & active (primary controls) |
| **Screen-off word-result notifications *(M4)*** | Delivered silently per lock-screen settings | **UNAVAILABLE — do NOT promise or claim delivery** |
| **Fallback for recognized words** | N/A (normal notification/overlay) | **Saved locally** (session history + cache) for viewing when the user next opens the app |
| **Pre-session user disclosure** | Not required (normal mode) | **Mandatory before session start** — clearly explains hidden drawer notice, Task Manager stop option, unavailable screen-off result notifications, and local-save fallback |

---

## 5. Permission Onboarding Flow (M1 UI)

1. **Before `RECORD_AUDIO` prompt:** Plain-language rationale dialog/card stating:
   - *Why:* hear an isolated English word during a reading session you start.
   - *Where audio goes:* processed on-device only; never uploaded; never saved as recordings.
   - *When it listens:* only while a reading session is active (`LISTENING`).
   - *Known limitation:* WordWhisper does not verify speaker identity; ambient speech/TV may occasionally trigger false lookups once speech recognition is added in M2+.
2. **Request `RECORD_AUDIO`:** System runtime dialog on explicit user tap. If permanently denied (*Don't ask again*), show actionable **Open App Settings** button without looping dialogs.
3. **Request `POST_NOTIFICATIONS` (API 33+):** Separate in-context rationale explaining ongoing controls + screen-off silent result notifications. Never gate starting a session solely on `POST_NOTIFICATIONS`.
4. **Pre-session reduced-mode disclosure (`M1-OD-13`):** Whenever `hasRecordAudio == true` and `hasPostNotifications == false` (API 33+), display a concise non-deceptive persistent inline banner right above **Start Reading** (recommended to avoid adding DataStore solely for an acknowledge-once flag in M1).
5. **No `SYSTEM_ALERT_WINDOW` prompt in M1:** Overlay permission belongs to **M4**.

---

## 6. Start, Pause, Resume, Stop & Process-Death Sequences

### Start / Resume (Visible Activity Required — Both Call Sites Guarded)
```text
User taps Start/Resume in visible Activity
  -> Evaluate PermissionSnapshot(hasRecordAudio, hasPostNotifications, isAppVisible = true)
  -> If !hasRecordAudio: stay IDLE/PAUSED, show rationale
  -> If API 33+ && !hasPostNotifications: show inline reduced-mode disclosure banner
  -> Coordinator (locks stateMutex briefly -> allocates sessionId, attemptId, monotonic attemptSeq -> STARTING -> UNLOCKS)
  -> Persist ReadingSession(STARTING)
  -> serviceController.startSession(sessionId, attemptId, attemptSeq):
       try {
           ContextCompat.startForegroundService(context, startIntent(sessionId, attemptId, attemptSeq))
           return Dispatched
       } catch (SecurityException / ForegroundServiceStartNotAllowedException) {
           return Failed(ForegroundStartRejected)  // CALLER-SITE failure!
       }
  -> If Failed: coordinator -> ERROR(ForegroundStartRejected), clear active attempt, persist ERROR + endedAt
  -> If Dispatched -> Service.onStartCommand(intent, flags, startId):
       if (attemptSeq <= highestSeenAttemptSeq) -> IGNORE & return START_NOT_STICKY (never touch active attempt!)
       highestSeenAttemptSeq = attemptSeq
       enqueue StartCmd(sessionId, attemptId, attemptSeq, startId) into single-lane serviceCommandChannel
  -> Single-lane queue executes StartCmd (strictly after any in-flight teardown completes!):
       // Note: Ordinary Pause/Stop teardowns finish FIRST with Paused(old)/Stopped(old) and clear owned IDs;
       // a StartCmd that later runs with ownedAttempt == null starts fresh (NO misleading AttemptSuperseded!).
       // Hardened Option A: Coordinator T15 strictly forbids superseding during STOPPING(PAUSE|STOP)
       // AND forbids a second T15 while expectedSupersededAttempt != null.
       if (olderAttemptStillOwned && oldSId != sessionId) {
           // Cross-session supersession is PROHIBITED: leave old undisturbed, never call stopSelfResult!
           submitServiceEvent(StartFailed(AttemptIdentity(sessionId, attemptId, attemptSeq), SessionError.SessionMismatch, CleanupOutcome.NOT_STARTED, ts, mono))
           return
       }
       if (olderAttemptStillOwned && oldSId == sessionId) {
           pendingReplacement = AttemptIdentity(sessionId, attemptId, attemptSeq)
           isTearingDown = true; activeTeardownReason = TeardownReason.SUPERSEDE
           val outcome = activeReleaser?.release() ?: CleanupOutcome.NOT_STARTED // A1's generation-scoped CAS releaser!
           submitServiceEvent(
               AttemptSuperseded(
                   identity = AttemptIdentity(oldSId, oldAId, oldSeq),
                   replacedByAttemptId = attemptId,
                   replacedByAttemptSeq = attemptSeq,
                   cleanupOutcome = outcome,
                   eventTimestampEpochMs = ts,
                   eventMonotonicMs = mono
               )
           )
           clear old IDs; activeReleaser = null; activeTeardownReason = null; isTearingDown = false
       }
       // Fresh CaptureResourceReleaser created per capture generation — NEVER resets A1's releaser to IDLE!
       val newIdentity = AttemptIdentity(sessionId, attemptId, attemptSeq)
       val newReleaser = CaptureResourceReleaser(newIdentity) { /* release A2's handle */ }
       bind ownedAttempt = newIdentity, ownedStartId = startId, activeReleaser = newReleaser
       clear pendingReplacement; terminalAckSent = false
       try {
           ServiceCompat.startForeground(this, ID, ongoingNotification, MICROPHONE)
           isForeground = true
           recognitionPipeline.start(newIdentity, newReleaser)
           submitServiceEvent(Started(ownedAttempt, ts, mono))
       } catch (SecurityException / ForegroundServiceStartNotAllowedException / MissingForegroundServiceTypeException) {
           val outcome = newReleaser.release() // Generation-scoped non-blocking CAS!
           if (isForeground) { stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false }
           submitServiceEvent(StartFailed(ownedAttempt, err, outcome, ts, mono)) // BEFORE stopping!
           terminalAckSent = true; clear ownedAttempt, activeReleaser, pendingReplacement; activeTeardownReason = null; isTearingDown = false
           stopSelfResult(startId)                                                 // LAST!
       }
  -> Coordinator collector validates using complete AttemptIdentity (NEVER sessionId alone!):
       - AttemptSuperseded: ALL 4 checks (state == STARTING && sessionId == currentSession.id
         && replacedByAttemptId/Seq == active && old == expectedSupersededAttempt.identity)
         -> finalize A1 once (preserve duration or INDETERMINATE), record lastCompletedTeardownSeq,
            clear expectedSupersededAttempt (stays STARTING)
       - A1 StartFailed/FatalError/Paused/Stopped/ServiceDestroyed matching expectedSupersededAttempt:
         -> finalize A1 once & clear expectedSupersededAttempt WITHOUT failing A2!
       - Started(A1) arriving after T15:
         -> capture A1 start timestamp if missing, do NOT promote A1, dispatch requestStop(A1)
       - Started(A2): matches activeAttempt && STARTING -> LISTENING (if expectedSupersededAttempt
         still non-null due to OS intent reordering, finalize A1 right in T2 — 0 ms or INDETERMINATE!)
       - Stale Started: ignore transition & call serviceController.requestStop(staleIdentity)
```

### Pause (In-App or Ongoing Notification Action — Explicit Ack Sequence)
```text
In-app Pause:
  Coordinator locks stateMutex: LISTENING -> STOPPING(pendingStopReason = PAUSE)
  Coordinator UNLOCKS stateMutex: cancelChildren() on lookupScope (NEVER await!)
  -> serviceController.requestPause(sessionId, attemptId, attemptSeq)

Service single-lane queue (in-app command OR notification ACTION_PAUSE):
  Validate (ownedAttempt == AttemptIdentity(sId, aId, seq) && !isTearingDown):
    - If stale/mismatch -> IGNORE completely (never call stopSelfResult!)
    - If matching active attempt:
        1. isTearingDown = true; activeTeardownReason = TeardownReason.PAUSE
        2. submitServiceEvent(PauseRequested(ownedAttempt, ts, mono)) // Channel.UNLIMITED (non-dropping)
        3. val outcome = activeReleaser?.release() ?: NOT_STARTED   // generation-scoped CAS releaser
        4. stopForeground(STOP_FOREGROUND_REMOVE); isForeground = false
        5. submitServiceEvent(Paused(ownedAttempt, outcome, ts, mono))// STRICTLY BEFORE stopSelfResult!
        6. terminalAckSent = true; clear ownedAttempt, activeReleaser; activeTeardownReason = null; isTearingDown = false
        7. stopSelfResult(startId)                                    // LAST — protects queued newer ACTION_START!

Coordinator collector consumes Channel.UNLIMITED (strict AttemptIdentity match):
  -> PauseRequested: LISTENING -> STOPPING(pending=PAUSE) (no-op if already STOPPING(PAUSE))
  -> Paused: STOPPING(pending=PAUSE) -> PAUSED (finalize A1 once, accumulate duration or mark INDETERMINATE!)
  -> UNLOCKS stateMutex -> persists PAUSED in Room
  -> Resume requires opening WordWhisper visibly again!
```

### Stop (In-App or Ongoing Notification Action — Idempotent, Permanently Closes Session)
```text
Stop triggered from STARTING, LISTENING, STOPPING(PAUSE), PAUSED, or ERROR:
  -> In-app: if FGS running/starting, state -> STOPPING(pendingStopReason = STOP),
     cancelChildren() on lookupScope (NEVER await!), serviceController.requestStop(sId, aId, seq)
  -> Service single-lane queue validates (ownedAttempt == AttemptIdentity(sId, aId, seq) && !isTearingDown):
       stale -> IGNORE (never kill newer A2!)
       match -> isTearingDown = true; activeTeardownReason = TeardownReason.STOP;
                submitServiceEvent(StopRequested(ownedAttempt, ts, mono));
                val outcome = activeReleaser?.release() ?: NOT_STARTED; // generation-scoped CAS releaser
                stopForeground(REMOVE); isForeground = false;
                submitServiceEvent(Stopped(ownedAttempt, outcome, ts, mono)) [BEFORE stopSelfResult!];
                terminalAckSent = true; clear ownedAttempt, activeReleaser; activeTeardownReason = null; isTearingDown = false;
                stopSelfResult(startId) [LAST!]
  -> Coordinator collector consumes Channel.UNLIMITED (strict AttemptIdentity match):
       StopRequested -> STOPPING(STOP) (no-op if already STOPPING(STOP))
       Stopped       -> STOPPED (isClosed = true), finalize A1 once, persists STOPPED + endedAt (if known)
  -> If already PAUSED/ERROR (no FGS running): finalize STOPPED (isClosed = true) + endedAt directly
```

### Revocation, Task Manager Kill & Process Death
- **Mid-session `RECORD_AUDIO` revocation:** On Android, OS may terminate the process immediately or throw `SecurityException` on audio access. If process stays alive, service stops, cleans up, submits `FatalError(sId, aId, seq, MicPermissionRevoked)` → `ERROR`.
- **Android Task Manager stop / OS LMK kill:** Because `onStartCommand()` returns **`START_NOT_STICKY`**, Android does **not** silently restart the microphone FGS. On next app launch, `SessionCoordinator` runs `reconcileOrphanedSessions()` and marks stuck `STARTING`/`LISTENING`/`STOPPING` rows as `ERROR(SERVICE_INTERRUPTED)` with `duration_status = INDETERMINATE` and `cleanup_indeterminate = 1`.
- **Service-destroy safety net (ALL 5 cases + generation-scoped non-blocking CAS releaser — see [`M1_DOMAIN_AND_SESSION_DESIGN.md`](M1_DOMAIN_AND_SESSION_DESIGN.md) §6):** `ReadingSessionService.onDestroy()` **always** sets `isDestroyed = true` and invokes the generation-scoped non-blocking `AtomicReference` CAS `activeReleaser?.release()` (never blocks on a monitor, never overlaps native release, never touches a newer generation!).
  - **`ServiceDestroyed` ≠ proof of cleanup:** `ServiceDestroyed` proves hardware release **only** when `cleanupOutcome ∈ {RELEASED, ALREADY_RELEASED, NOT_STARTED}`. If `cleanupOutcome ∈ {FAILED, IN_FLIGHT_UNCONFIRMED}`, the coordinator records `cleanup_indeterminate = true` and `duration_status = INDETERMINATE`.
  - **Mid-supersession (`TeardownReason.SUPERSEDE`):** Emits **no** misleading `Stopped(old)`; submits `ServiceDestroyed(oldAttempt, ServiceInterrupted, outcome, ts, mono)` and `ServiceDestroyed(pendingReplacement, ServiceInterrupted, ...)`. If the user had already requested `Stop` while `A2` was `STARTING` (`STOPPING(STOP)` with `pendingTerminalError == null`), `T12` preserves Stop intent → **`STOPPED` (`isClosed = true`)** with `lastError = ServiceInterrupted`; otherwise `ERROR(ServiceInterrupted)`.
  - **Mid-ordinary teardown (`PAUSE`/`STOP`) or `FAILURE`:** Submits exactly one `Paused`/`Stopped`/`FatalError` carrying the exact `cleanupOutcome` & timestamp.
  - **Queued `StartCmd`s & non-guaranteed async work:** Closes `serviceCommandChannel`, drains unexecuted queued `StartCmd`s submitting `ServiceDestroyed(cmdIdentity, ServiceInterrupted, NOT_STARTED, ts, mono)`, and cancels `serviceScope` without relying on any suspending coroutine finishing after `onDestroy()`.
  - **Already-buffered events & privacy:** `AppContainer`'s `Channel.UNLIMITED` outlives the service; coordinator's at-most-once `finalizedAttempts` set prevents double-finalization. Hardware release and `stopForeground(REMOVE)` execute regardless of event-delivery success.
  - **Serialized capture failures (M2+ invariant):** Independent capture callbacks **MUST NEVER** submit `FatalError` directly to the coordinator — they **must** enqueue `CaptureFailureCmd(identity, err, ts, mono)` onto `serviceCommandChannel` so the single-lane command processor releases resources and clears `ownedAttempt` *before* emitting `FatalError`!

---

## 7. Explicit Unverified Platform Assumptions (Require M1/M2 Device Testing)

- Exact Android 14/15/16 Task Manager label/stop UX across OEM skins (Pixel, Samsung OneUI, Xiaomi HyperOS, etc.).
- Screen-off continuous capture reliability after visible start (**not tested in M1 stub — explicitly deferred to M2/M5 physical-device tests**).
- Behavior when a user pauses and rapidly taps Resume before the prior `stopSelfResult(startId)` finishes `onDestroy()` (covered by `UT-19` & `FG-11`).
