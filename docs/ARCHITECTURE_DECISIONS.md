# WordWhisper — Architecture Decision Records (ADR Index)

**Status:** Phase 0 — Architecture & Planning (documentation only; awaiting G0 review and approval)  
**Canonical path:** Flat `docs/*.md` is the authoritative current documentation set.  
**Historical baseline (non-authoritative, untouched):** [`docs/architecture/ARCHITECTURE_DECISIONS.md`](architecture/ARCHITECTURE_DECISIONS.md) (v1.0)

This document consolidates the baseline decisions (**ADR-001** through **ADR-010**) and registers new **Proposed** decisions (**ADR-011** through **ADR-017**) requiring System Architect (ChatGPT) review before implementation begins.

### Provenance & Approval Status Rule

> **Important:** **ADR-001 through ADR-010** were marked *Accepted* (or *Provisional* for ADR-003) in the **prior v1.0 repository baseline**. That historical status preserves the core baseline decision statement **only** — it does **not** automatically approve newly expanded technical details, options, or elaborations added during Phase 0. Every ADR-001–ADR-010 entry below explicitly separates the **Baseline Decision (unchanged)** from **Phase 0 Elaboration (review/verification items)**. **ADR-011 through ADR-017** remain **Proposed** until explicitly approved.

### Status Legend
- **Accepted (Prior v1.0 Baseline):** Core decision accepted before Phase 0 expansion. Changes require a formal ADR update and review. Newly added Phase 0 elaborations remain subject to G0 review.
- **Provisional:** Direction approved for investigation; final choice awaits benchmark/evidence.
- **Proposed:** Introduced in Phase 0; **not yet approved**. Must not be treated as locked until explicitly approved by ChatGPT.

---

## ADR Index

| ID | Title | Status | Gate |
|---|---|---|---|
| ADR-001 | Native Android application (Kotlin + Jetpack Compose) | Accepted (Prior v1.0 Baseline) | Locked (baseline); elaborations subject to G0 |
| ADR-002 | On-device speech processing (no cloud STT) | Accepted (Prior v1.0 Baseline) | Locked (baseline); elaborations subject to G0 |
| ADR-003 | Offline ASR runtime and model selection (`sherpa-onnx` vs. `Vosk`) | Provisional (Prior v1.0 Baseline) | M2 Benchmark |
| ADR-004 | Free dictionary lookup with local Room cache | Accepted (Prior v1.0 Baseline); provider verification pending | M3 Planning |
| ADR-005 | Explicit user-started microphone foreground service | Accepted (Prior v1.0 Baseline) | Locked (baseline); elaborations subject to G0 |
| ADR-006 | Screen-off notification instead of waking display | Accepted (Prior v1.0 Baseline) | Locked (baseline); elaborations subject to G0 |
| ADR-007 | Isolated single-word utterances for MVP | Accepted (Prior v1.0 Baseline) | Locked (MVP baseline); elaborations subject to G0 |
| ADR-008 | No raw audio persistence or upload by default | Accepted (Prior v1.0 Baseline) | Locked (baseline); elaborations subject to G0 |
| ADR-009 | No mandatory backend, accounts, or paid AI | Accepted (Prior v1.0 Baseline) | Locked (baseline); elaborations subject to G0 |
| ADR-010 | Plan-before-code architecture approval gate | Accepted (Prior v1.0 Baseline) | Locked (baseline); elaborations subject to G0 |
| ADR-011 | Single HTTP and JSON serialization stack | Proposed | M1 Planning |
| ADR-012 | Dependency injection strategy | Proposed | M1 Planning |
| ADR-013 | Separation of dictionary cache, saved vocabulary & session history (physical Room schema deferred) | Proposed | M1/M3 Planning |
| ADR-014 | Stop microphone FGS on Pause; foreground-only Resume | Proposed | G0 / M1 Planning |
| ADR-015 | Floating overlay UI implementation & 30-second timer semantics | Proposed | M4 Planning |
| ADR-016 | No partial wake lock by default during screen-off sessions | Proposed | M2/M5 Device Test |
| ADR-017 | Canonical documentation tree (`docs/*.md` authoritative; `docs/architecture/` historical) | Proposed | G0 Review |

---

## Baseline Decisions (ADR-001 – ADR-010)

*For each baseline ADR below, only the **Baseline Decision** carries historical v1.0 acceptance. All **Phase 0 Elaboration** notes and unverified platform/benchmark items require G0 or milestone review.*

### ADR-001 — Native Android Application
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** Kotlin + Jetpack Compose for the native Android application.
- **Phase 0 Elaboration (subject to review):** Cross-platform comparison notes (Flutter / React Native / KMP) and Compose overlay lifecycle caveat.
- **Context:** WordWhisper requires reliable access to Android runtime microphone permissions, `microphone` foreground services, notification channels, `TYPE_APPLICATION_OVERLAY` windows, `AudioRecord`, and local SQLite persistence.
- **Options Considered:** (1) Native Android (Kotlin + Compose); (2) Cross-platform frameworks; (3) KMP shared core.
- **Rationale:** Avoids plugin lag on Android 14–16 FGS rules and minimizes bridge overhead for PCM audio streams.
- **Consequences:** Android only; platform-specific lifecycle and OEM behaviors require physical-device testing.

### ADR-002 — On-Device Speech Processing
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** VAD and speech recognition run locally; no cloud speech API.
- **Phase 0 Elaboration (subject to review):** Detailed comparison noting why OS built-in `SpeechRecognizer` is avoided.
- **Context:** Cloud speech APIs impose recurring cost, privacy exposure (uploading room audio), and require constant internet connectivity.
- **Options Considered:** (1) Paid cloud STT APIs; (2) OS `SpeechRecognizer`; (3) Fully local VAD + STT runtime.
- **Rationale:** Aligns with \$0 recurring cost, privacy-by-design, and offline recognition requirements.
- **Consequences:** Model size, APK/storage impact, RAM usage, battery drain, and rare-word accuracy must be measured on physical hardware.

### ADR-003 — Offline ASR Runtime and Model Selection
- **Status:** Provisional (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** Evaluate `sherpa-onnx` first; benchmark `Vosk` as an alternative if useful. Do not lock a model until measured on target hardware.
- **Phase 0 Elaboration (subject to review):** Side-by-side comparison table and negative-control benchmark corpus in [`TECHNOLOGY_STACK.md`](TECHNOLOGY_STACK.md).
- **Context:** Need an open-source, permissively licensed, Android-compatible local STT engine capable of recognizing isolated English words (including rare literary vocabulary) with acceptable latency and battery use.
- **Options Considered:** (1) `sherpa-onnx` + Silero VAD; (2) `Vosk` (Kaldi wrapper); (3) `whisper.cpp` (deferred due to latency/RAM/battery risk).
- **Rationale:** `sherpa-onnx` consolidates VAD and modern ASR architectures in one runtime; `Vosk` offers lattice word confidence and regional small models.
- **Consequences:** Final engine, model variant, quantization, packaging, and confidence thresholds **must not be locked** until M2 physical-device benchmarks complete.

### ADR-004 — Free Dictionary Lookup with Local Cache
- **Status:** Accepted (Prior v1.0 Baseline); provider subject to verification
- **Baseline Decision (unchanged):** Use a free unauthenticated dictionary endpoint, initially `dictionaryapi.dev`, with Room cache-first lookup.
- **Phase 0 Elaboration (subject to review):** Replaceable `DictionaryProvider` contract, `freedictionaryapi.com` noted as alternative, third-party-reported rate limit flagged as unverified until M3.1, and Wiktionary CC BY-SA attribution requirement.
- **Context:** Definitions must be fetched at zero recurring cost without API keys or subscriptions, while previously looked-up words remain available offline.
- **Options Considered:** (1) Commercial APIs (rejected — keys/paid); (2) Free unauthenticated HTTPS API behind `DictionaryProvider` + Room cache; (3) Bundled offline lexicon only (deferred post-MVP).
- **Rationale:** Keeps MVP lightweight, free, and extensible; cache-first persistence supports offline reuse and minimizes outbound requests.
- **Consequences:** First-time lookup requires internet; no SLA or uptime guarantee; never fabricate definitions on failure or use dictionary membership to autocorrect speech.

### ADR-005 — Explicit User-Started Microphone Foreground Service
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** User starts a `microphone` foreground service from a visible activity after permission is granted; no boot auto-start.
- **Phase 0 Elaboration (subject to review):** Android 13–16 `POST_NOTIFICATIONS` / Task Manager visibility distinction and non-blocking decoupling from dictionary networking (paired with proposed ADR-014).
- **Context:** Modern Android treats `RECORD_AUDIO` as while-in-use and forbids background or `BOOT_COMPLETED` launch of `microphone` foreground services.
- **Options Considered:** (1) Visible-activity-started `microphone` FGS; (2) `WorkManager` / polling (non-compliant); (3) Hidden/boot-started service (prohibited).
- **Rationale:** Satisfies both Android OS rules and explicit user-consent principles.
- **Consequences:** Ongoing FGS notification required (drawer visibility depends on `POST_NOTIFICATIONS` on API 33+); OEM battery management requires physical-device testing.

### ADR-006 — Screen-Off Notification Instead of Waking Display
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** Do not wake the display for a word result. Use a notification while screen is off; optional overlay when screen is on and permission is granted.
- **Phase 0 Elaboration (subject to review):** Explicit `POST_NOTIFICATIONS`-denied fallback — no screen-off notification is promised; results are saved locally for next app open, with pre-session disclosure.
- **Context:** Waking the display for every spoken word disrupts reading and drains battery.
- **Options Considered:** (1) `FULL_SCREEN_INTENT` / wake display (rejected); (2) Discreet notification when screen off and permitted, local save when denied, optional overlay when screen on.
- **Rationale:** Silent, non-disruptive reading experience and better battery life.
- **Consequences:** Lock-screen detail depends on OS notification privacy settings (`VISIBILITY_PRIVATE` default) and `POST_NOTIFICATIONS` grant status.

### ADR-007 — Isolated Single-Word Utterances for MVP
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** Process only utterances that resolve to one lexical word; ignore multi-word phrases in MVP.
- **Phase 0 Elaboration (subject to review):** Explicit non-verification of speaker identity, conservative multi-gate acceptance policy, ambient/TV false-trigger limits, and prohibition on dictionary-based autocorrection.
- **Context:** Users speak one unfamiliar word while reading, not full sentences or conversations.
- **Options Considered:** (1) Continuous conversation transcription (high noise/flooding risk); (2) Conservative single-token acceptance policy; drop multi-word speech.
- **Rationale:** Reduces false triggers, rate-limit consumption, and visual distraction.
- **Consequences:** Single-token STT output still cannot guarantee user intent against ambient speech/TV; negative-control benchmarking and manual search/correction are required.

### ADR-008 — No Raw Audio Persistence or Upload by Default
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** Raw audio is held only in short-lived processing buffers and is not saved or uploaded by default.
- **Phase 0 Elaboration (subject to review):** Buffer lifecycle table, release-build `logcat` prohibition on transcript logging, and `PAC-*` verification criteria in [`SECURITY_AND_PRIVACY.md`](SECURITY_AND_PRIVACY.md).
- **Context:** Continuous room audio contains highly sensitive ambient speech unrelated to vocabulary lookups.
- **Options Considered:** (1) Save raw clips locally; (2) Upload audio; (3) Short-lived RAM buffers only, discarded immediately after recognition.
- **Rationale:** Strongest privacy posture and zero storage bloat.
- **Consequences:** Diagnostics rely on synthetic/offline test fixtures or non-content operational metrics.

### ADR-009 — No Mandatory Backend, Accounts, or Paid AI
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** No application backend, account system, paid LLM, or paid speech API in MVP.
- **Phase 0 Elaboration (subject to review):** Explicit zero-telemetry/zero-ad-SDK rules and `allowBackup` policy question deferred to M1 planning.
- **Context:** Backends, auth, and paid LLMs add complexity, privacy liability, and recurring cost.
- **Options Considered:** (1) Proxy backend + LLM explanations; (2) Direct client-to-free-dictionary HTTPS + local Room storage.
- **Rationale:** Keeps the app free to operate, simpler to audit, and zero-maintenance server-side.
- **Consequences:** Definitions come directly from dictionary sources; no cross-device sync or LLM-rewritten explanations in MVP.

### ADR-010 — Architecture Approval Gate
- **Status:** Accepted (Prior v1.0 Baseline)
- **Baseline Decision (unchanged):** Antigravity must submit an implementation-plan PR before coding; ChatGPT reviews and explicitly approves the plan.
- **Phase 0 Elaboration (subject to review):** Explicit gate definitions (`G0`–`G6`) clarifying that **G0 authorizes M1 planning only — not M1 coding/scaffolding**.
- **Context:** Prevent unreviewed design drift and premature code generation.
- **Options Considered:** (1) Implement directly from prompt; (2) Plan-PR → Explicit approval → Implementation-PR → Review → User acceptance.
- **Rationale:** Clear separation between architectural authority and engineering execution.
- **Consequences:** Every milestone planning PR remains documentation-only until explicitly approved for that exact PR and commit.

---

## Proposed Decisions (ADR-011 – ADR-017) — Awaiting Review

### ADR-011 — Single HTTP and JSON Serialization Stack
- **Status:** Proposed
- **Context:** WordWhisper needs one clean HTTPS client for `DictionaryProvider` calls without duplicating networking stacks.
- **Options Considered:**
  1. `OkHttp` + `kotlinx.serialization`.
  2. `OkHttp` + `Retrofit` + `kotlinx.serialization`.
  3. `Ktor Client` + `kotlinx.serialization`.
- **Rationale (Proposal):** `OkHttp` + `kotlinx.serialization` offers minimal footprint, zero reflection overhead, direct access to HTTP status codes/`Retry-After` headers, bounded timeouts, and straightforward `MockWebServer` testing for a single-endpoint use case.
- **Consequences:** Slight manual request-building code (minimal for 1 GET endpoint). Must confirm exact choice during M1 planning.

### ADR-012 — Dependency Injection Strategy
- **Status:** Proposed
- **Context:** Need testable dependency wiring across UI, service, audio, recognition, dictionary, and Room without unnecessary Gradle complexity.
- **Options Considered:**
  1. Manual constructor DI via an `AppContainer`.
  2. Hilt (compile-time DI with Android/Service integration).
  3. Koin (runtime DSL DI).
- **Rationale (Proposal):** Start with manual constructor DI in MVP to keep build times fast, avoid annotation-processing complexity, and preserve transparent object lifecycles (especially around the foreground service and native STT handles). Revisit Hilt if the graph grows significantly.
- **Consequences:** Requires disciplined factory organization in `app`.

### ADR-013 — Logical Separation of Dictionary Cache, Saved Vocabulary & Session History
- **Status:** Proposed
- **Context:** Reusable definitions, user-saved words, and per-session recognition logs have distinct lifecycles. Coupling them risks losing saved words when clearing cache, or losing reusable definitions when deleting session history.
- **Options Considered:**
  1. Single combined table where session rows own definitions (rejected — breaks independent deletion).
  2. Three logically separated data concepts (**Dictionary Cache**, **Saved Vocabulary**, **Session History**) with independent deletion invariants (exact physical Room schema — normalized child tables vs. structured JSON / snapshot vs. pinned reference — deferred to M1/M3 planning).
- **Rationale (Proposal):** Guarantees predictable user control: clearing cache never deletes saved words; deleting a saved word never deletes session history; deleting session history never deletes reusable definitions or saved words.
- **Consequences:** Requires explicit Room migrations from v1 and unit/instrumented tests verifying each deletion rule independently.

### ADR-014 — Stop Microphone Foreground Service on Pause; Foreground-Only Resume
- **Status:** Proposed
- **Context:** Keeping an idle `microphone` foreground service running while paused adds unnecessary lifecycle complexity and OS policy risk without verified need. Conversely, Android 14+ forbids starting a `microphone` FGS from the background.
- **Options Considered:**
  1. **MVP direction — Stop `AudioRecord` and stop microphone FGS on Pause:** Immediately stops/releases `AudioRecord`, clears audio buffers, stops the microphone FGS (removing its ongoing notification), and persists the session as `PAUSED`. Resuming requires bringing WordWhisper visibly into the foreground, verifying `RECORD_AUDIO`, and starting a new valid microphone FGS. Never assumes a notification action can restart mic capture from background.
  2. **Idle `microphone` FGS while `PAUSED` (experiment only):** Not approved for MVP; would require dedicated Android 14–16 platform evidence, battery validation, and a separate future ADR approval.
- **Rationale (Proposal):** Option 1 provides the clearest privacy guarantee (no running microphone FGS while paused), lowest background OS risk, and simplest lifecycle model. On `isClientSilenced()`, transition cleanly out of `LISTENING` rather than silently showing active capture.
- **Consequences:** Resuming from Pause requires opening WordWhisper into the foreground (one extra tap compared to a hypothetical background resume). Never silently resumes microphone capture.

### ADR-015 — Floating Overlay UI Implementation & 30-Second Timer Semantics
- **Status:** Proposed
- **Context:** Floating vocabulary cards require `TYPE_APPLICATION_OVERLAY` and must display for 30 seconds independently of the microphone session.
- **Options Considered:**
  1. Traditional Android XML/`View` layout attached via `WindowManager` (lightweight, zero Compose lifecycle shims inside `Service`).
  2. Jetpack Compose hosted inside `WindowManager` with manual `LifecycleOwner` / `SavedStateRegistryOwner`.
- **Rationale (Proposal):** Prefer a lightweight Android View card for M4 unless Compose reuse clearly outweighs lifecycle complexity. Also propose: (a) a new accepted word replaces the visible card and resets the 30s timer (prior word remains in history), and (b) turning the screen off removes any visible overlay immediately without waking the display.
- **Consequences:** Minor styling duplication if XML View is chosen; predictable memory and lifecycle safety. Requires approval in M4 planning (and PQ-01/PQ-03 confirmation).

### ADR-016 — No Partial Wake Lock by Default
- **Status:** Proposed
- **Context:** Holding `PARTIAL_WAKE_LOCK` continuously drains battery, whereas Doze/CPU sleep on some OEM devices might interrupt screen-off VAD/STT.
- **Options Considered:**
  1. No wake lock by default; test screen-off sessions on physical hardware first.
  2. Always acquire `PARTIAL_WAKE_LOCK` during `LISTENING`.
- **Rationale (Proposal):** Option 1 follows battery-minimization principles. Add a wake lock *only* if physical-device testing proves screen-off capture fails or stalls without one, with measured battery impact documented.
- **Consequences:** Requires real-device testing on target hardware (including OEM standby modes) during M2/M5.

### ADR-017 — Canonical Documentation Tree (`docs/*.md`)
- **Status:** Proposed
- **Context:** Repository baseline on `main` placed v1.0 files under `docs/architecture/`, while Phase 0 established the full 8-document suite flat under `docs/`. Leaving two parallel sets looking equally authoritative risks review drift.
- **Options Considered:**
  1. **Flat `docs/*.md` canonical; preserve `docs/architecture/` untouched as historical v1.0 baseline** (clearly labeled non-authoritative/superseded in `README.md` and current doc headers).
  2. Delete or relocate `docs/architecture/` files (rejected — avoids silently mutating historical baseline commits).
- **Rationale (Proposal):** Gives engineers and reviewers one unambiguous authoritative source (`docs/*.md`) while preserving repository history verbatim.
- **Consequences:** All ongoing updates occur strictly in `docs/*.md`; `docs/architecture/` remains frozen as historical context.
