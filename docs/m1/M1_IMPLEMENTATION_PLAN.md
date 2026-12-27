# WordWhisper — M1 Implementation Plan

**Milestone:** M1 — Project Foundation, Session State Machine & Storage Skeleton  
**Status:** Documentation-only planning PR (awaiting ChatGPT G1 review; **implementation NOT authorized**)  
**Branch:** `docs/m1-implementation-plan`  
**Verified Base Commit (`main`):** `7d66b081f2b148599deadcb03be7f7496623e8a9748ce722b16b9c7e3aec0716`  
**G0-Approved Phase 0 Head Commit:** `cf3355c58d9396564525aa7a0071186e571110b265a2213cb30e134d1e3b7ae9` (verified ancestor of `main`)  
**Planning Date:** 2026-12-27

> **Governance notice:** G0 approval authorized **M1 planning only**. This document set does **not** authorize Kotlin/Java source files, Gradle build scripts, `AndroidManifest.xml`, Android Studio project initialization, dependency installation, or coding of any kind. Implementation may start **only** after explicit ChatGPT **G1** approval referencing this exact PR and commit SHA.

---

## 1. M1 Goal and Scope

M1 establishes a clean, testable, Android-compliant single-module foundation for WordWhisper **without** integrating real speech recognition, live dictionary networking, or floating overlay cards:

1. **M1.1 — Toolchain & Dependency Decisions** ([`M1_TOOLCHAIN_AND_DEPENDENCIES.md`](M1_TOOLCHAIN_AND_DEPENDENCIES.md))
2. **M1.2 — Project Structure & Component Boundaries** ([`M1_PROJECT_STRUCTURE.md`](M1_PROJECT_STRUCTURE.md))
3. **M1.3 — Domain Models & Session State Machine** ([`M1_DOMAIN_AND_SESSION_DESIGN.md`](M1_DOMAIN_AND_SESSION_DESIGN.md))
4. **M1.4 — Room Database & Storage Design** ([`M1_DATABASE_DESIGN.md`](M1_DATABASE_DESIGN.md))
5. **M1.5 — Permissions & Stub Foreground Service Design** ([`M1_PERMISSION_AND_FGS_DESIGN.md`](M1_PERMISSION_AND_FGS_DESIGN.md))

Supporting governance and verification specs:
- [`M1_TEST_STRATEGY.md`](M1_TEST_STRATEGY.md)
- [`M1_ACCEPTANCE_CRITERIA.md`](M1_ACCEPTANCE_CRITERIA.md)
- [`M1_OPEN_DECISIONS.md`](M1_OPEN_DECISIONS.md)

### Explicitly Out of Scope for M1

- Real `AudioRecord` PCM capture, VAD, or STT (`sherpa-onnx` / `Vosk` — **M2**).
- Live `dictionaryapi.dev` HTTPS requests or response parsing (**M3**).
- Word normalization, confidence filtering, and production duplicate-filter tuning (**M3**; stub interface & event contract only in M1).
- Floating vocabulary overlay (`TYPE_APPLICATION_OVERLAY`, 30-second card) and screen-off word-result notification delivery (**M4**).
- Long-session battery profiling, thermal tests, and OEM hardening (**M5**).
- Full vocabulary notebook UX, manual lookup screen polish, and release audit (**M6**).
- Any paid API, cloud STT, backend, account system, TTS, raw audio persistence, or telemetry.

---

## 2. Work-Package Dependencies & Suggested Implementation Order

*(To be executed strictly **after** explicit G1 approval of this plan PR and commit.)*

```text
M1.1 Toolchain, SDK & Version Pinning (M1-OD-01..06, M1-OD-08)
  |
  v
M1.2 Single-Module Scaffold, Package Boundaries & AppContainer
  |
  +------------------------------+------------------------------+
  |                              |                              |
  v                              v                              v
M1.3 Domain Models,          M1.4 Room Database v1,        M1.5 Permission UI,
SessionStateMachine &        3 Independent Stores &        Channels & Stub
SessionCoordinator           Deletion-Invariant Tests      ReadingSessionService
  |                              |                              |
  +------------------------------+------------------------------+
                                 |
                                 v
                  Integration & Physical-Device Smoke Checks
                  (M1_TEST_STRATEGY.md + M1_ACCEPTANCE_CRITERIA.md)
```

| Order | Work Package | Prerequisite | Key Outputs (Future M1 Implementation PR) |
|---|---|---|---|
| 1 | **M1.1** | G1 approval + resolved toolchain ODs | Version catalog, Gradle wrapper, `compileSdk`/`targetSdk`/`minSdk`, `allowBackup="false"`, cleartext disabled |
| 2 | **M1.2** | M1.1 | Single-module package layout, `AppContainer`, core interfaces, no prohibited permissions |
| 3 | **M1.3** | M1.2 | Immutable domain models (`AttemptIdentity`, `DispatchState`, `CleanupOutcome`, `DurationStatus`), pure-Kotlin `SessionStateMachine` (`T1`–`T15`, Hardened Option A, `InitialDispatchPending` guard, `T15` dispatch-failure recovery, reconciled `T2`/`T14`), serialized `CaptureFailureCmd` invariant, `SessionCoordinator`, unit tests (`UT-01`–`UT-45`) |
| 4 | **M1.4** | M1.2 | Room v1 schema (`dictionary_cache_entries`, `saved_vocabulary_items`, `reading_sessions` incl. `is_closed`/`duration_status`/`cleanup_indeterminate`, `session_words`), DAOs, 3 repositories, `STARTING`/`LISTENING`/`STOPPING` reconciliation, migration & deletion tests (`DB-01`–`DB-10`) |
| 5 | **M1.5** | M1.2, M1.3 | `RECORD_AUDIO` + `POST_NOTIFICATIONS` onboarding UI, pre-session notification-denied disclosure, notification channels, stub `ReadingSessionService` (single-lane queue, 7 cleanup invariants, generation-scoped non-blocking `AtomicReference` CAS `CaptureResourceReleaser`, honest `ServiceDestroyed` `CleanupOutcome`), Pause/Stop actions |
| 6 | **M1 Verification** | M1.3, M1.4, M1.5 | Full automated test run, emulator/device smoke tests, merged-manifest audit, M1 implementation PR |

---

## 3. Traceability Matrix (Phase 0 → M1)

| Phase 0 ID | M1 Work Package | M1 Coverage Summary |
|---|---|---|
| `FR-01` | M1.3, M1.5 | Explicit canonical 7-state machine (`T1`–`T15`, Hardened Option A: `STOPPING` uninterruptible barrier, single unresolved supersession, old-attempt failure isolation, at-most-once finalization & duration accounting, permanent closure on `STOPPED`), idempotent Stop, Stop-FGS-on-Pause, foreground-only Resume, non-blocking network decoupling |
| `FR-02` | M1.5 | Manifest declarations (`foregroundServiceType="microphone"`, `FOREGROUND_SERVICE_MICROPHONE`, `RECORD_AUDIO`), `startForeground()` contract, no `BOOT_COMPLETED`, API 33+ drawer vs. Task Manager distinction |
| `FR-03` | M1.2, M1.3 | Replaceable recognition interfaces only (no engine/model yet); ambient/false-positive caveat preserved in domain contract & test strategy |
| `FR-04` | M1.2, M1.3 | Recognition event contract carries nullable `confidence: Float?`; no dictionary-based autocorrection |
| `FR-05` | M1.2, M1.4 | Replaceable `DictionaryProvider` interface defined (no live HTTP in M1); reusable cache store isolated from sessions |
| `FR-06` | M1.5 | Separate `reading_session_ongoing` and `word_lookup_results` notification channels created; no TTS; no wake flags |
| `FR-07` | M1.4 | Three logically separated stores (dictionary cache, saved vocabulary, session history) with enforced independent deletion invariants |
| `FR-08` | M1.5 | In-context mic rationale, pre-session `POST_NOTIFICATIONS`-denied disclosure, zero unrelated permissions |
| `AC-01`, `AC-02`, `AC-12` | M1.3, M1.5 | Covered by M1 stub FGS, permission flow, Pause/Resume/Stop tests (full audio capture verified in M2) |
| `AC-07` | M1.4 | Offline local retrieval & independent deletion invariants verified by Room tests (live online fetch in M3) |
| `AC-09`, `AC-13` | M1.1, M1.2, M1.5 | No audio storage/upload paths, no TTS APIs, no analytics SDKs |
| `PAC-01`, `PAC-09`, `PAC-10` | M1.1, M1.5 | Merged manifest audit (zero prohibited perms, `usesCleartextTraffic="false"`), API 33+ notification-denial disclosure & Task Manager check |
| `PAC-05` | M1.3, M1.5 | Stub Pause/Stop immediately releases lifecycle owner & stops FGS regardless of simulated slow lookup |
| `ADR-001` | M1.1 | Native Android, Kotlin, Jetpack Compose |
| `ADR-002`, `ADR-003` | M1.2 | Interfaces isolate local VAD/STT; no cloud STT; engine deferred to M2 |
| `ADR-004` | M1.2, M1.4 | Replaceable `DictionaryProvider` contract + independent Room cache |
| `ADR-005` | M1.5 | Explicit visible-Activity-started `microphone` FGS; no boot auto-start |
| `ADR-006` | M1.5 | No wake flags; separate silent channels; `POST_NOTIFICATIONS`-denied fallback |
| `ADR-007` | M1.3 | Recognition event contract oriented to isolated single-word MVP; no speaker ID claim |
| `ADR-008`, `ADR-009` | M1.1, M1.2, M1.4 | Zero raw audio columns/files, zero backend/auth/analytics/paid SDKs |
| `ADR-010` | All | Docs-only M1 plan PR awaiting explicit G1 approval |
| `ADR-011`–`ADR-017` | M1.1–M1.5 | Proposed Phase 0 decisions operationalized as explicit M1 proposals in [`M1_OPEN_DECISIONS.md`](M1_OPEN_DECISIONS.md) |
| `RISK-01` | M1.3, M1.5 | Android 14–16 WIU start rules, Stop-FGS-on-Pause, foreground-only Resume, Task Manager handling |
| `RISK-02`, `RISK-07` | M1.3, Test Strategy | Nullable `confidence`, non-verification of speaker ID, negative-control test design |
| `RISK-10` | M1.2, M1.3, M1.5 | Non-blocking teardown, `START_NOT_STICKY`, release-safe logging rules |

---

## 4. Flagged Phase 0 Editorial Inconsistency (Do Not Silently Modify Phase 0)

Per Section 7 of the M1 planning assignment, approved Phase 0 files were **not** modified in this PR. The following editorial inconsistency was identified and is formally logged for a future documentation amendment:

- **Location:** [`docs/PRODUCT_REQUIREMENTS.md`](../PRODUCT_REQUIREMENTS.md) line 23 (Section 1 — *Core Product Principles*).
- **Current wording:**
  > `- **Explicit user control:** Listening happens only inside a user-started reading session and is always visible via an ongoing system notification and in-app indicator.`
- **Issue:** On Android 13 (API 33) and higher, if the user denies `POST_NOTIFICATIONS`, Android still allows `startForeground()` but **hides the ongoing foreground-service notification from the notification drawer**; the active service remains discoverable and stoppable in Android's system **FGS Task Manager** instead. Saying "always visible via an ongoing system notification" conflicts with `FR-02.3`, `AC-02`, `PAC-10`, and actual Android 13+ platform behavior.
- **Proposed corrective wording:**
  > `- **Explicit user control:** Listening happens only inside a user-started reading session. The service always supplies an ongoing foreground-service notification to Android, which appears in the notification drawer when permitted (Android 12 and below, or Android 13+ with POST_NOTIFICATIONS granted) and remains discoverable and stoppable in Android's system Task Manager when notification permission is denied; the app also shows an in-app indicator.`
- **Amendment status:** **Requires a later small docs-only PR** (or approved commit during Phase 0 maintenance) — tracked as **`M1-OD-09`** in [`M1_OPEN_DECISIONS.md`](M1_OPEN_DECISIONS.md). Phase 0 baseline files on `main` remain untouched.

---

## 5. Known Constraints & Honest Caveats

- **No physical-device validation has occurred yet.** Screen-off continuous microphone capture, OEM background killers, and battery drain remain **unverified** until M2/M5 testing on target hardware.
- **No Gradle sync has occurred yet.** Tool/library compatibility in [`M1_TOOLCHAIN_AND_DEPENDENCIES.md`](M1_TOOLCHAIN_AND_DEPENDENCIES.md) is based on official release-note research as of `2026-12-27` and must be confirmed by the first Gradle sync inside the approved M1 implementation PR.
- **No application code exists in this PR.** All interfaces, state tables, and SQLite schemas are planning specifications only.

---

## 6. Cross-References

- Phase 0 canonical docs: [`PRODUCT_REQUIREMENTS.md`](../PRODUCT_REQUIREMENTS.md) · [`SYSTEM_ARCHITECTURE.md`](../SYSTEM_ARCHITECTURE.md) · [`ARCHITECTURE_DECISIONS.md`](../ARCHITECTURE_DECISIONS.md) · [`SECURITY_AND_PRIVACY.md`](../SECURITY_AND_PRIVACY.md) · [`IMPLEMENTATION_GOVERNANCE.md`](../IMPLEMENTATION_GOVERNANCE.md) · [`IMPLEMENTATION_ROADMAP.md`](../IMPLEMENTATION_ROADMAP.md) · [`TECHNICAL_RISKS.md`](../TECHNICAL_RISKS.md)
- M1 planning suite: [`M1_TOOLCHAIN_AND_DEPENDENCIES.md`](M1_TOOLCHAIN_AND_DEPENDENCIES.md) · [`M1_PROJECT_STRUCTURE.md`](M1_PROJECT_STRUCTURE.md) · [`M1_DOMAIN_AND_SESSION_DESIGN.md`](M1_DOMAIN_AND_SESSION_DESIGN.md) · [`M1_DATABASE_DESIGN.md`](M1_DATABASE_DESIGN.md) · [`M1_PERMISSION_AND_FGS_DESIGN.md`](M1_PERMISSION_AND_FGS_DESIGN.md) · [`M1_TEST_STRATEGY.md`](M1_TEST_STRATEGY.md) · [`M1_ACCEPTANCE_CRITERIA.md`](M1_ACCEPTANCE_CRITERIA.md) · [`M1_OPEN_DECISIONS.md`](M1_OPEN_DECISIONS.md)
