# WordWhisper — M1 Acceptance Criteria & Definition of Done

**Status:** Proposed (awaiting ChatGPT G1 approval; **implementation NOT started**)  
**Traceability:** Phase 0 `FR-*`, `AC-*`, `PAC-*`, `ADR-*`, `RISK-*`, plus [`M1_TEST_STRATEGY.md`](M1_TEST_STRATEGY.md).

---

## 1. Work-Package Acceptance Criteria

### M1.1 — Toolchain & Dependency Decisions

| ID | Requirement | Phase 0 Refs | Verification Procedure | Expected Result | Required Evidence |
|---|---|---|---|---|---|
| **M1-AC-01** | Project uses approved mutually compatible all-stable versions (`compileSdk 36`, `targetSdk 36`, pinned `minSdk`, AGP `8.13.0`, Gradle `8.13`, Kotlin `2.3.0`, KSP `2.3.6`, Compose BOM `2026.01.00`, Core `1.17.0`, Activity `1.12.2`, Lifecycle `2.10.0`, Navigation `2.9.7`, Room `2.8.5`, Coroutines `1.11.0`, `kotlinx-serialization-json 1.10.0`) with zero unapproved dependencies. | `ADR-001`, `ADR-009`, `ADR-011`, `ADR-012` | Inspect `libs.versions.toml` / Gradle files + run `./gradlew :app:dependencies` | Clean sync & build; zero analytics/ad/paid/cloud-STT SDKs; no unused `OkHttp`/native STT libs in M1 | Gradle build output + dependency audit |
| **M1-AC-02** | `android:allowBackup="false"` (or approved `M1-OD-06` alternative) and `android:usesCleartextTraffic="false"` configured. | `PAC-09`, `ADR-008` | Inspect merged `AndroidManifest.xml` | Both attributes explicitly set and verified | Merged manifest excerpt |
| **M1-AC-03** | Zero prohibited permissions (`RECEIVE_BOOT_COMPLETED`, `USE_FULL_SCREEN_INTENT`, `WAKE_LOCK`, location, contacts, camera, storage, `AD_ID`) exist in merged manifest. | `PAC-01`, `FR-08.6` | Inspect merged `AndroidManifest.xml` (including transitive merges) | Exact permission list matches M1.5 design | Merged manifest diff/list |

### M1.2 — Project Structure & Component Boundaries

| ID | Requirement | Phase 0 Refs | Verification Procedure | Expected Result | Required Evidence |
|---|---|---|---|---|---|
| **M1-AC-04** | Single-module (`:app`) package layout preserves strict boundaries from [`M1_PROJECT_STRUCTURE.md`](M1_PROJECT_STRUCTURE.md) (`core/model`, `domain`, `data`, `service`, `recognition`, `audio`, `presentation`, `feature`). | `ADR-001`, `ADR-012` | PR code review + import check | Zero `android.*` imports inside `core/model/*` and `domain/*` | Review checklist / grep check |
| **M1-AC-05** | `ReadingSessionService` exclusively owns its own `startForeground()`/`stopForeground()`/`stopSelfResult(startId)`/capture cleanup (generic `stopSelf()` prohibited for attempt teardown) via a single-lane command queue and **7 ownership/cleanup invariants**, backed by **generation-scoped non-blocking `AtomicReference` CAS `CaptureResourceReleaser` instances (one per `AttemptIdentity`, never a global releaser reset to `IDLE`)**; independent capture callbacks **must** enqueue `CaptureFailureCmd` onto `serviceCommandChannel` rather than emitting `FatalError` directly. Service contains zero dictionary networking, zero Room writes, and zero UI presentation logic. | `RISK-10`, `FR-01.7` | PR code review + import inspection + `UT-31`, `UT-38`, `UT-39`, `UT-43` | Zero concurrent or cross-generation hardware cleanup; `onDestroy()` returns `IN_FLIGHT_UNCONFIRMED` without blocking on monitors; capture failures serialized with supersession | Code review + JUnit concurrency output |
| **M1-AC-06** | `RecognitionPipeline` is a stub interface/no-op only with zero HTTP calls, zero DB writes, and zero real STT binaries; no TTS API exists anywhere. | `AC-13`, `ADR-002`, `ADR-003` | Code review + dependency scan | Stub only; zero `TextToSpeech` references | Search/dependency audit |

### M1.3 — Domain Models & Session State Machine

| ID | Requirement | Phase 0 Refs | Verification Procedure | Expected Result | Required Evidence |
|---|---|---|---|---|---|
| **M1-AC-07** | Canonical 7-state machine (`IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR`) implements **Hardened Option A** for `T15` (`STARTING` with **`activeAttemptDispatchState == DISPATCHED`** or `LISTENING`, same-session, non-closed, complete `activeAttempt`, **`expectedSupersededAttempt == null`**), handles **`T15` caller-side dispatch failures** (`DispatchFailed` → finalize `A2`, `requestStop(A1)`, `STOPPING(STOP, pendingTerminalError)` → `ERROR`), handles old-attempt failure race & `CaptureFailureCmd` serialization without failing `A2`, reconciles `T2`/`T14` ordering (zero stranded `expectedSupersededAttempt`), handles late `Started(A1)` after `T15`, preserves strict `AttemptIdentity` matching & at-most-once finalization, rejects reordered `ACTION_START`, rejects `Pause` during `STARTING`, and never holds `stateMutex` across callbacks. | `FR-01.3`, `FR-01.8`, `AC-12` | Run `UT-01`, `UT-02`, `UT-08`, `UT-09`, `UT-14`, `UT-15`, `UT-16`, `UT-18`, `UT-19`, `UT-21`, `UT-22`, `UT-26`, `UT-27`, `UT-28`, `UT-29`, `UT-32`, `UT-33`, `UT-34`, `UT-36`, `UT-40`, `UT-41`, `UT-42`, `UT-43`, `UT-45` | 100% pass; `T15` rejected in `STOPPING`, before initial dispatch (`InitialDispatchPending`), and when `expectedSupersededAttempt != null`; `DispatchFailed` leaves zero untracked mic capture; `T2`/`T14` consistent; `STOPPED` permanently closes session | JUnit test output |
| **M1-AC-08** | Pause (in-app and notification via FIFO `PauseRequested → Paused` via `submitServiceEvent(...)` on `Channel.UNLIMITED`) transitions `LISTENING → STOPPING(PAUSE)` and publishes/persists `PAUSED` **only** after `ReadingSessionService` completes that generation's `CaptureResourceReleaser.release()`, calls `stopForeground(REMOVE)`, submits `Paused` **strictly before** `stopSelfResult(startId)`, sets `terminalAckSent = true`, and clears owned IDs. `onDestroy()` distinguishes `TeardownReason.SUPERSEDE`/`PAUSE`/`STOP`/`FAILURE`, uses non-blocking CAS release, never claims cleanup proof on `FAILED`/`IN_FLIGHT_UNCONFIRMED`, exits `STARTING(A2)` cleanly on destroy, and preserves user `Stop` intent (**`STOPPED`**, `isClosed = true`, `lastError = ServiceInterrupted`) when `Stop` races with supersession + `onDestroy()`. Resume requires `isAppVisible && hasRecordAudio && !session.isClosed`. | `FR-01.4`, `FR-01.5`, `AC-12`, `PAC-05`, `ADR-014`, `RISK-01` | Run `UT-03`, `UT-04`, `UT-05`, `UT-17`, `UT-20`, `UT-23`, `UT-24`, `UT-25`, `UT-30`, `UT-31`, `UT-35`, `UT-36`, `UT-37`, `UT-38`, `UT-39`, `UT-44` + `FG-06`, `FG-10`, `FG-11`, `FG-12`, `FG-13` | Zero dropped, duplicate, blocked, or cross-generation cleanup events; `FAILED`/`IN_FLIGHT_UNCONFIRMED` sets `cleanupIndeterminate = true` & `durationStatus = INDETERMINATE`; user Stop + destroy finishes in `STOPPED` (`isClosed = true`) | Unit + emulator/device test output |
| **M1-AC-09** | Pending/hanging fake dictionary lookup never blocks Pause, Stop, or capture teardown; lookup job is cancelled while suspended (`isCompleted == false`), and network exceptions never alter session state. | `FR-01.7`, `PAC-05`, `RISK-10` | Run `UT-06`, `UT-07` | Deterministic pass without wall-clock timing assumptions | JUnit test output |
| **M1-AC-10** | Cold-launch reconciliation marks orphaned `STARTING`/`LISTENING`/`STOPPING` rows `ERROR(SERVICE_INTERRUPTED)` with `duration_status = INDETERMINATE`, `cleanup_indeterminate = 1`, and `ended_at_epoch_ms = NULL` (no invented timestamps) without touching `PAUSED`/`STOPPED` and never auto-resumes capture. | `FR-01.9`, `RISK-01`, `RISK-10` | Run `UT-10` + `DB-10` + `FG-08` | Zero silent restart; honest indeterminate state persisted | Unit + Room + emulator/device output |
| **M1-AC-11** | `RecognitionEvent.confidence` and `session_words.confidence` preserve `null` (never fabricated to `0.0`); DB write failures never prevent mic/FGS teardown. | `FR-04.3`, `RISK-07`, `RISK-10` | Run `UT-12`, `UT-13`, `DB-08` | `null` round-trips cleanly; teardown completes despite simulated DB failure | JUnit + Room test output |

### M1.4 — Room Database & Storage Design

| ID | Requirement | Phase 0 Refs | Verification Procedure | Expected Result | Required Evidence |
|---|---|---|---|---|---|
| **M1-AC-12** | Room database separates `dictionary_cache_entries`, `saved_vocabulary_items`, `reading_sessions` (including `is_closed`, `duration_status`, `cleanup_indeterminate`), and `session_words` with zero raw audio BLOB/path columns and `exportSchema = true`. | `FR-07`, `AC-09`, `ADR-008`, `ADR-013` | Inspect entities + committed `schemas/.../1.json` + run `DB-01`, `DB-06`, `DB-09`, `DB-10` | Validated v1 schema JSON committed; `PRAGMA foreign_keys` active; `MigrationTestHelper` & closure/indeterminate tests pass | Schema JSON + instrumented test output |
| **M1-AC-13** | All three independent deletion invariants pass: (a) clear cache preserves saved words & session history; (b) delete saved word preserves cache & session history; (c) delete session/all history preserves cache & saved words. | `FR-07.2`, `AC-07`, `ADR-013` | Run `DB-02`, `DB-03`, `DB-04`, `DB-05` | Zero unintended cross-table deletions; saved snapshot still readable offline after `clearCache()` | Instrumented test output |
| **M1-AC-14** | `recordAcceptedWord()` executes atomically (inserts `session_words` + increments `words_accepted_count`); simulated error rolls back both. | `FR-07` | Run `DB-07` | Exact count consistency on success and full rollback on failure | Instrumented test output |

### M1.5 — Permissions & Stub Foreground Service

| ID | Requirement | Phase 0 Refs | Verification Procedure | Expected Result | Required Evidence |
|---|---|---|---|---|---|
| **M1-AC-15** | `RECORD_AUDIO` rationale clearly explains local processing, zero upload/saving, explicit session-only use, and ambient-speech caveat before system dialog; denial does not crash and shows recovery path. | `FR-08.1`, `AC-01`, `FR-03.4` | Run `FG-01` (Compose UI + device/emulator) | Rationale shown before prompt; clean `IDLE` on denial | UI test output + screenshot/notes |
| **M1-AC-16** | `ReadingSessionService` uses `android:exported="false"`, `foregroundServiceType="microphone"`, `START_NOT_STICKY`, and calls `ServiceCompat.startForeground()` with `reading_session_ongoing` channel (Pause & Stop actions only — no Resume action). | `FR-02.2`, `FR-02.3`, `AC-02`, `ADR-005`, `ADR-014` | Manifest + code review + `FG-03`, `FG-05`, `FG-06`, `FG-07` | Service starts/pauses/stops cleanly; rejects/handles FGS start exceptions without crash | Instrumented/device output |
| **M1-AC-17** | Separate `word_lookup_results` channel exists (unused in M1, silent, `VISIBILITY_PRIVATE` default); zero `FULL_SCREEN_INTENT` or wake flags. | `FR-06.6`, `ADR-006` | Channel inspection (`FG-03`) + code review | Two distinct channels verified in Android system settings | Emulator/device check output |
| **M1-AC-18** | On Android 13+ (API 33+) with `POST_NOTIFICATIONS` denied: app discloses reduced UX pre-session, calls `startForeground()` cleanly, does **not** promise drawer or screen-off result notifications, keeps local-save fallback, and remains stoppable in system **FGS Task Manager**. | `FR-02.3`, `FR-06.4`, `FR-08.3`, `AC-02`, `AC-11`, `PAC-10` | Run `FG-04` on API 33+ device/emulator | Zero crashes; disclosure shown pre-session; Task Manager stop kills session and reconciles cleanly on next launch | API 33+ emulator/device verification notes |

### Governance & Honesty Criteria

| ID | Requirement | Verification | Expected Result |
|---|---|---|---|
| **M1-AC-19** | Physical-device checks executed vs. deferred are reported honestly (screen-off capture explicitly stays **unverified** until M2/M5). | Review M1 implementation PR description | Clear separation of T1/T2/T3 results; zero fabricated claims |
| **M1-AC-20** | M1 implementation PR matches the G1-approved plan without unapproved architecture deviations or early M2/M3/M4 code. | ChatGPT code review | Zero silent dependency/scope creep |

---

## 2. M1 Definition of Done

M1 is complete **only** when:
1. ChatGPT has explicitly granted **G1** approval on this exact planning PR and commit SHA *before* coding started.
2. `M1-AC-01` through `M1-AC-20` are met with recorded evidence (command output, schema JSON, merged manifest check, and API 33+ verification notes).
3. `./gradlew testDebugUnitTest` and `./gradlew connectedDebugAndroidTest` pass (any untestable T3 physical-device check explicitly documented and accepted).
4. Zero unresolved critical/high-severity defects remain.
5. `M1_OPEN_DECISIONS.md` entries targeting M1 are resolved and reflected in updated ADRs/docs.
6. ChatGPT explicitly approves the M1 implementation PR (unlocking M2 planning — **not** automatic M2 coding).
