# WordWhisper — Implementation Roadmap (Phase 0 – M6)

**Status:** Phase 0 — Architecture & Planning (documentation only; **M1 and all coding milestones have NOT started and are NOT approved**)

> **Governance reminder:** **G0 approval authorizes M1 planning only — not application scaffolding, Gradle setup, manifest creation, or coding.** Every coding milestone (M1–M6) requires its own separate documentation-only planning PR and explicit ChatGPT approval of that exact PR and commit before implementation begins. No milestone receives blanket approval.

---

## Milestone Dependency Graph

```text
Phase 0 (Docs & Architecture)
   |
   v [G0: Architect + Product Owner Approval — authorizes M1 PLANNING ONLY]
M1 Plan PR (docs-only) -> [G1: Explicit ChatGPT Approval of M1 Plan PR/commit]
   |
   v
M1 (Android Foundation, Session State Machine & Storage Skeleton)
   |
   v [G2: Engine, Model & Threshold Selection Approval] (after M2 benchmark)
M2 (On-Device Audio, VAD & STT Engine Benchmark: sherpa-onnx vs. Vosk)  <-- HIGHEST TECHNICAL RISK
   |
   v
M3 (Word Processing Pipeline & Replaceable Dictionary + Cache Layer)
   |
   v [G3: Dictionary Contract & Privacy Audit Approval]
M4 (Silent Presentation: Floating 30s Card + Screen-Off Notification)
   |
   v [G4: Overlay & Lock-Screen Verification Approval]
M5 (Lifecycle Hardening, Battery Optimization & Physical-Device QA)     <-- HIGH PLATFORM RISK
   |
   v [G5: Device QA & Battery Sign-Off]
M6 (Vocabulary Notebook UX Polish, Data Controls & MVP Release Prep)
   |
   v [G6: Final MVP Acceptance]
```

---

## Phase 0 — Architecture & Planning *(Current Phase)*

- **Goal:** Establish approved product, architecture, privacy, technology evaluation, risk, governance, and roadmap documentation.
- **Deliverables:**
  - `docs/PRODUCT_REQUIREMENTS.md`
  - `docs/SYSTEM_ARCHITECTURE.md`
  - `docs/TECHNOLOGY_STACK.md`
  - `docs/ARCHITECTURE_DECISIONS.md`
  - `docs/SECURITY_AND_PRIVACY.md`
  - `docs/IMPLEMENTATION_GOVERNANCE.md`
  - `docs/IMPLEMENTATION_ROADMAP.md`
  - `docs/TECHNICAL_RISKS.md`
  - Documentation-only PR against `main`.
- **Dependencies:** Existing baseline documents on `main`.
- **Exit Criteria:**
  - All 8 canonical `docs/*.md` documents internally consistent and cross-referenced; `docs/architecture/` v1.0 baseline files preserved untouched and labeled historical/non-authoritative.
  - Zero application source code, Gradle scripts, or manifests added.
  - All open questions, unverified assumptions, and platform constraints flagged.
  - ChatGPT and Product Owner explicitly approve Phase 0 PR (Gate **G0**), authorizing **M1 planning only**.

---

## M1 — Project Foundation, Session State Machine & Room Skeleton

- **Goal:** Stand up the clean native Android skeleton, package boundaries, CI/build baseline, Room schema v1 (honoring the three logical data concepts), and deterministic session state machine — **without** live STT or remote dictionary calls yet.
- **Prerequisite:** Separate **M1 documentation-only planning PR** explicitly approved by ChatGPT (Gate **G1**). G0 alone does **not** authorize M1 scaffolding or coding.
- **Implementation Stages:**
  - **M1.1 — Planning & Version Pinning (docs-only PR):** Resolve `minSdk`, `targetSdk`, `compileSdk`, AGP/Kotlin/Gradle/Compose/Room versions, ADR-011 (HTTP stack), ADR-012 (DI), ADR-013 (physical Room schema for cache/saved/history), and `allowBackup` policy.
  - **M1.2 — Project Scaffold & Package Boundaries:** Single-module Kotlin + Compose project matching logical packages from [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md) (keeping mic FGS isolated from networking/presentation); cleartext HTTP disabled; zero prohibited permissions.
  - **M1.3 — Core Domain Models & Session State Machine:** Implement `IDLE / STARTING / LISTENING / PAUSED / STOPPING / STOPPED / ERROR` state machine with Stop-FGS-on-Pause / foreground-only Resume semantics (ADR-014) and idempotent transitions + unit tests.
  - **M1.4 — Room Database v1 & Migrations:** Implement logical separation of dictionary cache, saved vocabulary, and session history (`ReadingSession` + `SessionWord`), independent deletion semantics, DAOs, and explicit migration tests.
  - **M1.5 — Stub FGS Shell & Permission Onboarding UI:** Explicit mic-usage rationale UI, `RECORD_AUDIO` + `POST_NOTIFICATIONS` handling (with pre-session disclosure when notifications are denied), ongoing notification channel (separate from result channel) with Pause/Stop actions (no real STT yet).
- **Dependencies:** G0 approval → M1 planning PR → **G1** explicit approval of M1 planning PR & commit.
- **High-Risk Areas:** Android 14/15/16 `microphone` FGS declaration, Pause stops FGS & foreground-only Resume (ADR-014), and `POST_NOTIFICATIONS`-denied UX.
- **Exit Criteria:** App builds cleanly; unit tests for state machine, independent deletion semantics & Room migrations pass; Pause stops stub FGS and Resume requires visible app; `POST_NOTIFICATIONS` denial discloses reduced behavior and shows FGS in Task Manager (stub check for PAC-10); merged manifest passes PAC-01 & PAC-09.

---

## M2 — Audio Capture, Local VAD & STT Benchmark (`sherpa-onnx` vs. `Vosk`)

- **Goal:** Validate real-device screen-off microphone capture and benchmark `sherpa-onnx` vs. `Vosk` (including ambient/negative controls) before committing to the production speech engine, model weights, or thresholds.
- **Implementation Stages:**
  - **M2.1 — Benchmark Plan & Test Corpus:** Define 50–100+ word English corpus (common, rare literary, confusable pairs) **plus negative controls**: isolated words from another speaker, ordinary sentences/fragments, TV/audio playback, nearby conversation, silence/environmental noise, and accidental speech.
  - **M2.2 — `AudioInputSource` + `AudioRecordingCallback`:** PCM mono capture, silencing detection (`isClientSilenced()`), strict in-memory buffer disposal, synchronous stop/release on Pause/Stop.
  - **M2.3 — Screen-Off Capture Spike:** Verify continuous capture after starting FGS visibly and turning the screen off on the user's physical phone (with **no** wake lock first — tests ADR-016). *(Explicitly unverified until executed on target hardware.)*
  - **M2.4 — Engine Evaluation Prototypes (isolated branch/harness):** Run `sherpa-onnx` (+ Silero VAD) and `Vosk` (+ endpointing/VAD) against the word corpus, negative controls, and live noise/screen-off sessions.
  - **M2.5 — Benchmark Report & ADR-003 Finalization:** Record accuracy, negative-control false-trigger rates (with no claim of perfect intent detection), latency (p50/p95), RAM, APK/model size, battery drain (30/60 min), confidence score behavior, licenses, and SHA-256 checksums.
- **Dependencies:** M1 completion + physical Android target device (and M2 plan approval).
- **High-Risk Areas:** **Highest technical risk in the project** — rare-word accuracy, accents, ambient/TV/other-speaker false triggers (no speaker ID verification), battery drain, RAM/APK size, and OEM screen-off killing.
- **Exit Criteria:** Complete physical-device benchmark report committed (including negative controls); ChatGPT + Product Owner explicitly lock STT engine, VAD, model asset packaging, conservative acceptance thresholds, and wake-lock decision (Gate **G2**).

---

## M3 — Speech Filtering Pipeline & Replaceable Dictionary / Cache Layer

- **Goal:** Connect the approved on-device speech pipeline to word validation, configurable confidence filtering, duplicate cooldown, replaceable `DictionaryProvider`, and cache-first Room persistence.
- **Implementation Stages:**
  - **M3.1 — Provider Contract Verification:** Live-verify `dictionaryapi.dev` schema edge cases, 404/429 handling, and attribution requirements (TE-07).
  - **M3.2 — Word Normalizer, Validator, Confidence & Duplicate Filters:** Pure Kotlin components with configurable thresholds and comprehensive unit tests (including null-confidence path and multi-word rejection).
  - **M3.3 — `DictionaryProvider` & `dictionaryapi.dev` Adapter:** Single HTTP client (per ADR-011), strict TLS, size cap, defensive JSON parsing, typed errors, no fabricated definitions, no audio URL fetching.
  - **M3.4 — `DictionaryRepository` Cache-First Orchestration:** Room-first lookup → HTTPS fallback → atomic persist on valid response only; negative/error responses never poison cache.
  - **M3.5 — Pipeline Integration & Offline Verification:** End-to-end test from spoken word (or fixture) → validated lookup → Room persistence; airplane-mode cached vs. uncached verification.
- **Dependencies:** G2 approval.
- **High-Risk Areas:** Free API reliability/rate limits/schema quirks, rare literary words returning 404, false-positive single words leaking outbound queries.
- **Exit Criteria:** AC-04 through AC-09 and PAC-02 through PAC-06 verified by unit tests (`MockWebServer`), corpus replay, and physical-device offline tests.

---

## M4 — Silent Result Presentation (Floating 30s Card & Screen-Off Notification)

- **Goal:** Deliver silent visual meanings appropriate to screen state and permissions, with exact 30-second card lifetime decoupled from session duration.
- **Implementation Stages:**
  - **M4.1 — Presentation Router:** Observe `PowerManager.isInteractive` / display state, overlay permission status, and foreground visibility to route each result honestly.
  - **M4.2 — Floating Vocabulary Card (`TYPE_APPLICATION_OVERLAY`):** Implementation per ADR-015; 30-second auto-dismiss timer independent of mic session; instant manual dismiss; non-blocking outside card bounds; handles replace/reset and screen-off teardown (PQ-01, PQ-03).
  - **M4.3 — Screen-Off & Fallback Notifications:** Separate `word_lookup_results` channel; silent (no sound/vibration spike); `VISIBILITY_PRIVATE` default; zero `FULL_SCREEN_INTENT` / wake flags.
  - **M4.4 — In-App Result Display & Permission Fallback UX:** Graceful UX when overlay or notification permission is denied, and under Android 12+ `HIDE_OVERLAY_WINDOWS`.
  - **M4.5 — Zero-TTS Audit:** Confirm no `TextToSpeech` APIs exist anywhere in the project.
- **Dependencies:** G3 approval.
- **High-Risk Areas:** Overlay lifecycle crashes inside a Service, Android 12+ `HIDE_OVERLAY_WINDOWS`, stale overlays on unlock, accidental display wakeups.
- **Exit Criteria:** AC-10, AC-11, AC-13, and PAC-10 verified on physical hardware across screen-on (in-app & over other apps), screen-off (`POST_NOTIFICATIONS` granted **and** denied — verifying local-save-only fallback when denied), and overlay-denied states.

---

## M5 — Lifecycle Hardening, Battery Profiling & Physical-Device QA

- **Goal:** Stress-test and harden WordWhisper against real-world Android interruptions, OEM battery managers, long sessions, and fault conditions.
- **Implementation Stages:**
  - **M5.1 — Interruption & Fault Matrix:** Test and fix incoming phone call, media playback, voice assistant trigger, Bluetooth connect/disconnect, mic privacy toggle, runtime permission revocation, and Task Manager kill (`START_NOT_STICKY` recovery).
  - **M5.2 — Long-Session Stability & Battery Profiling:** 30-min and 60-min continuous screen-off reading sessions; measure battery drain %, RAM stability (leak check), CPU load, and device temperature.
  - **M5.3 — Tuning & Optimization:** Tune VAD parameters, confidence thresholds, and duplicate cooldown based on real reading sessions; decide whether any OEM battery-optimization guidance UI is warranted (without dark patterns).
  - **M5.4 — Accessibility & Edge-Case Audit:** Font scaling, contrast, touch targets, talkback labels, dark/light themes, airplane mode transitions.
- **Dependencies:** G4 approval.
- **High-Risk Areas:** **High platform risk** — OEM killing background FGS, thermal throttling, battery drain exceeding user tolerance, silent `AudioRecord` stalling.
- **Exit Criteria:** AC-01 through AC-15 and all `PAC-*` criteria (`PAC-01`–`PAC-10`) pass with recorded physical-device test report; Pause/Stop verified non-blocking under slow/hanging network requests; no unresolved critical/high defects.

---

## M6 — Vocabulary Notebook UX, Data Controls & MVP Release Prep

- **Goal:** Complete offline vocabulary management, user data controls, attribution screens, and MVP release readiness.
- **Implementation Stages:**
  - **M6.1 — Vocabulary Notebook & Search:** Browse, search, filter, and open saved word details offline (showing definitions, phonetics text, examples, synonyms, source attribution, lookup status).
  - **M6.2 — Manual Search & Correction Flow:** Type unfamiliar or misrecognized words directly (works offline for cached words, online for new words).
  - **M6.3 — Privacy & Data Controls:** Delete individual word, clear session history, wipe cache/data, view clear in-app privacy explanation + open-source & dictionary attribution licenses (Apache 2.0, MIT, model license, Wiktionary CC BY-SA).
  - **M6.4 — Settings Surface:** Configurable confidence/sensitivity presets (only exposing meaningful knobs), duplicate cooldown, lock-screen notification visibility preference.
  - **M6.5 — Final Release Audit:** Re-verify merged manifest, dependency/license inventory, checksums, release build logcat hygiene, and final MVP acceptance walkthrough with Product Owner.
- **Dependencies:** G5 approval.
- **High-Risk Areas:** Missing license attributions (Wiktionary CC BY-SA, model weights), release-build ProGuard/R8 stripping native JNI or serialization classes.
- **Exit Criteria:** Product Owner confirms real-world reading acceptance; ChatGPT signs off Gate **G6**; MVP release candidate tagged.

---

## Post-MVP Backlog (Explicitly Deferred — Not Committed)

- Short-phrase / 2-word idiom evaluation (without flooding cards).
- Optional offline bundled dictionary pack (zero network even for first lookup).
- Non-English language support.
- Export saved vocabulary (CSV/Anki/Markdown).
- Optional reading-session statistics (local only).
