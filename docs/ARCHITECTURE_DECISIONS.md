# WordWhisper — Architecture Decision Records (ADR Index)

**Status:** Phase 0 — Architecture & Planning (documentation only; awaiting review and approval)  
**Baseline preserved:** [`docs/architecture/ARCHITECTURE_DECISIONS.md`](architecture/ARCHITECTURE_DECISIONS.md) (v1.0, untouched)

This document consolidates the baseline accepted/provisional decisions (**ADR-001** through **ADR-010**) with expanded Context, Options, Rationale, and Consequences, and registers new **Proposed** decisions (**ADR-011** through **ADR-017**) requiring System Architect (ChatGPT) review before implementation begins.

### Status Legend
- **Accepted (Baseline):** Approved in repository baseline `main` prior to Phase 0 expansion. Changes require a formal ADR update and review.
- **Provisional:** Direction approved for investigation, but final choice awaits benchmark/evidence.
- **Proposed:** Surfaced during Phase 0 planning; **not yet approved**. Must not be treated as locked until explicitly approved by ChatGPT.

---

## ADR Index

| ID | Title | Status | Gate |
|---|---|---|---|
| ADR-001 | Native Android application (Kotlin + Jetpack Compose) | Accepted (Baseline) | Locked |
| ADR-002 | On-device speech processing (no cloud STT) | Accepted (Baseline) | Locked |
| ADR-003 | Offline ASR runtime and model selection (`sherpa-onnx` vs. `Vosk`) | Provisional | M2 Benchmark |
| ADR-004 | Free dictionary lookup with local Room cache | Accepted (Baseline); provider verification pending | M3 Planning |
| ADR-005 | Explicit user-started microphone foreground service | Accepted (Baseline) | Locked |
| ADR-006 | Screen-off notification instead of waking display | Accepted (Baseline) | Locked |
| ADR-007 | Isolated single-word utterances for MVP | Accepted (Baseline) | Locked (MVP) |
| ADR-008 | No raw audio persistence or upload by default | Accepted (Baseline) | Locked |
| ADR-009 | No mandatory backend, accounts, or paid AI | Accepted (Baseline) | Locked |
| ADR-010 | Plan-before-code architecture approval gate | Accepted (Baseline) | Locked |
| ADR-011 | Single HTTP and JSON serialization stack | Proposed | M1 Planning |
| ADR-012 | Dependency injection strategy | Proposed | M1 Planning |
| ADR-013 | Room dictionary schema (normalized tables vs. structured JSON) | Proposed | M1/M3 Planning |
| ADR-014 | Pause-state foreground service & concurrent-capture policy | Proposed | M1/M2 Planning |
| ADR-015 | Floating overlay UI implementation & 30-second timer semantics | Proposed | M4 Planning |
| ADR-016 | No partial wake lock by default during screen-off sessions | Proposed | M2/M5 Device Test |
| ADR-017 | Documentation directory structure reconciliation (`docs/` vs. `docs/architecture/`) | Proposed | Phase 0 Review |

---

## Baseline Decisions (ADR-001 – ADR-010)

### ADR-001 — Native Android Application
- **Status:** Accepted (Baseline)
- **Context:** WordWhisper requires reliable access to Android runtime microphone permissions, `microphone` foreground services, notification channels, `TYPE_APPLICATION_OVERLAY` windows, `AudioRecord`, and local SQLite persistence.
- **Options Considered:**
  1. Native Android with Kotlin + Jetpack Compose.
  2. Cross-platform framework (Flutter / React Native) with platform plugins.
  3. Kotlin Multiplatform shared core (premature for Android-only MVP).
- **Rationale:** Native Android avoids plugin lag on Android 14–16 foreground-service restrictions and minimizes bridge overhead for continuous PCM audio streams.
- **Consequences:** Single-platform (Android only); platform-specific lifecycle and OEM behaviors require physical-device testing.

### ADR-002 — On-Device Speech Processing
- **Status:** Accepted (Baseline)
- **Context:** Cloud speech APIs impose recurring cost, privacy exposure (uploading room audio), and require constant internet connectivity.
- **Options Considered:**
  1. Paid cloud STT APIs.
  2. Built-in OS `SpeechRecognizer` (variable OEM routing, possible cloud dependency).
  3. Fully local, on-device VAD + STT runtime.
- **Rationale:** Aligns with \$0 recurring cost, privacy-by-design, and offline recognition requirements.
- **Consequences:** Model size, APK/storage impact, RAM usage, battery drain, and rare-word accuracy must be measured on physical hardware.

### ADR-003 — Offline ASR Runtime and Model Selection
- **Status:** Provisional
- **Context:** Need an open-source, permissively licensed, Android-compatible local speech recognition engine capable of recognizing isolated English words (including rare literary vocabulary) with low latency and acceptable battery use.
- **Options Considered:**
  1. `sherpa-onnx` (ONNX Runtime, Apache 2.0) with integrated Silero VAD (MIT).
  2. `Vosk` (Kaldi wrapper, Apache 2.0) using small mobile English models (~30–50 MB).
  3. `whisper.cpp` on-device (higher latency/RAM/battery risk for continuous listening).
- **Rationale:** `sherpa-onnx` is the leading candidate because it supports both VAD and modern ASR architectures inside a single runtime, reducing APK/memory complexity. `Vosk` remains an explicit benchmark alternative with built-in lattice word confidence and regional small models.
- **Consequences:** Final engine, model variant, quantization, packaging method, and confidence thresholds **must not be locked** until M2 physical-device benchmarks complete. See [`TECHNOLOGY_STACK.md`](TECHNOLOGY_STACK.md).

### ADR-004 — Free Dictionary Lookup with Local Cache
- **Status:** Accepted (Baseline); initial provider subject to verification
- **Context:** Definitions must be fetched at zero recurring cost without API keys or subscriptions, while previously looked-up words remain available offline.
- **Options Considered:**
  1. Commercial dictionary APIs (Oxford, Merriam-Webster, WordsAPI) — require keys/paid tiers.
  2. Free unauthenticated HTTPS API (`dictionaryapi.dev` candidate; `freedictionaryapi.com` alternative) behind a replaceable `DictionaryProvider` interface + Room cache-first repository.
  3. Bundled offline Wiktionary/WordNet archive only (large asset/curation cost for MVP).
- **Rationale:** Keeps MVP lightweight, free, and extensible; cache-first persistence ensures offline availability for saved words and reduces outbound requests.
- **Consequences:** First-time lookup requires internet. No SLA or uptime guarantee. Must honor attribution/licensing (CC BY-SA for Wiktionary-derived data) and never fabricate definitions on failure.

### ADR-005 — Explicit User-Started Microphone Foreground Service
- **Status:** Accepted (Baseline)
- **Context:** Modern Android (13/14/15/16) treats `RECORD_AUDIO` as a while-in-use permission and forbids background or `BOOT_COMPLETED` launch of `microphone` foreground services.
- **Options Considered:**
  1. User-started `foregroundServiceType="microphone"` service launched from a visible Activity with ongoing notification.
  2. `WorkManager` / background polling — non-compliant and unsuitable for continuous mic capture.
  3. Hidden/boot-started service — prohibited by Android OS and product privacy principles.
- **Rationale:** Only a visible-activity-initiated `microphone` FGS satisfies both Android platform rules and explicit user-consent requirements.
- **Consequences:** No auto-start on boot; persistent ongoing notification required; OEM battery optimizations must be validated on physical devices.

### ADR-006 — Screen-Off Notification Instead of Waking Display
- **Status:** Accepted (Baseline)
- **Context:** While reading a physical book with the phone screen off, waking the display for every word disrupts reading and drains battery.
- **Options Considered:**
  1. Wake display with `FULL_SCREEN_INTENT` / wake flags on every result.
  2. Post/update a discreet word-result notification when screen is off; show optional floating card when screen is on and overlay permission is granted.
- **Rationale:** Silent, non-disruptive reading experience and better battery life; respects Android lock-screen privacy settings.
- **Consequences:** Full definition text on the lock screen depends on the user's Android notification privacy configuration (`VISIBILITY_PRIVATE` vs. `VISIBILITY_PUBLIC`).

### ADR-007 — Isolated Single-Word Utterances for MVP
- **Status:** Accepted (Baseline)
- **Context:** Users speak one unfamiliar word while reading, not full sentences or conversations.
- **Options Considered:**
  1. Continuous conversation transcription + word extraction (high noise and flooding risk).
  2. Single lexical token acceptance per utterance in MVP; drop multi-word speech.
- **Rationale:** Dramatically reduces false triggers, dictionary rate-limit consumption, and visual distraction.
- **Consequences:** Short multi-word phrases and idioms are out of scope for MVP (flagged for future investigation in [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md)); manual search/correction handles missed or ambiguous words.

### ADR-008 — No Raw Audio Persistence or Upload by Default
- **Status:** Accepted (Baseline)
- **Context:** Continuous room audio contains highly sensitive ambient speech unrelated to vocabulary lookups.
- **Options Considered:**
  1. Save raw clips locally for replay/debugging.
  2. Upload audio for improved accuracy.
  3. Hold audio only in short-lived RAM buffers; discard/clear immediately after recognition; zero audio upload.
- **Rationale:** Strongest privacy posture and zero storage bloat.
- **Consequences:** Diagnostics must rely on synthetic/offline test fixtures or anonymized metrics/logs without audio content. Any future opt-in diagnostic recording would require separate approval and an ADR update.

### ADR-009 — No Mandatory Backend, Accounts, or Paid AI
- **Status:** Accepted (Baseline)
- **Context:** Operating a backend, user auth, or paid LLM increases complexity, privacy liability, and recurring cost.
- **Options Considered:**
  1. Custom proxy backend + LLM simplification of definitions.
  2. Direct client-to-free-dictionary HTTPS calls + local Room storage + no accounts/analytics.
- **Rationale:** Keeps the app free to operate, simpler to audit, and zero-maintenance server-side.
- **Consequences:** Definitions come directly from dictionary sources; no cross-device sync or LLM-rewritten explanations in MVP.

### ADR-010 — Architecture Approval Gate
- **Status:** Accepted (Baseline)
- **Context:** Prevent unreviewed design drift and premature code generation.
- **Options Considered:**
  1. Implement directly from prompt.
  2. Plan-PR → Architect (ChatGPT) explicit approval → Implementation-PR → Review → User acceptance.
- **Rationale:** Clear separation between architectural authority and engineering execution.
- **Consequences:** Phase 0 and every milestone planning PR remain documentation-only until explicitly approved.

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

### ADR-013 — Room Dictionary Schema Representation
- **Status:** Proposed
- **Context:** Dictionary API responses contain nested `meanings[]` (part of speech) → `definitions[]` (definition, example, synonyms, antonyms).
- **Options Considered:**
  1. Normalized relational tables (`VocabularyEntry` → `MeaningEntity` → `DefinitionEntity`).
  2. `VocabularyEntry` with a versioned, typed JSON payload column (plus indexed `normalizedWord`, `displayWord`, `partOfSpeechSummary`, `sourceProvider`, `fetchedAt`).
- **Rationale (Proposal):** Structured versioned JSON simplifies atomic cache writes/updates and avoids multi-table join overhead for single-word card display, while keeping `normalizedWord` uniquely indexed and searchable. Normalized tables offer richer SQL filtering (e.g., search inside examples/synonyms) at higher migration complexity.
- **Consequences:** Requires explicit Room `TypeConverter` + versioned schema migration strategy from v1. Decide in M1/M3 planning.

### ADR-014 — Pause-State Foreground Service & Concurrent-Capture Policy
- **Status:** Proposed
- **Context:** On Android 14+, stopping the foreground service on `PAUSED` may prevent resuming microphone capture from a background notification action due to while-in-use restrictions. Additionally, Android silences lower-priority capture streams during phone calls/voice assistants.
- **Options Considered:**
  1. **Keep FGS alive while `PAUSED`, but fully stop/release `AudioRecord`:** Guarantees zero audio capture while paused, updates ongoing notification to "Paused — tap Resume", and allows immediate resume without restarting FGS from background. (Verify on Android 14–16 hardware whether keeping an idle `microphone` FGS has battery/timeout caveats.)
  2. **Stop FGS on `PAUSED`:** Requires user to bring app to foreground to resume.
  3. **On `isClientSilenced()`:** Transition to `PAUSED` (or distinct silenced indicator) rather than silently showing `LISTENING`.
- **Rationale (Proposal):** Option 1 provides the cleanest hands-free Pause/Resume UX while strictly stopping audio capture; requires physical-device verification on Android 14+ (see [`TECHNICAL_RISKS.md`](TECHNICAL_RISKS.md) RISK-01).
- **Consequences:** Must verify OS does not penalize or terminate a `microphone` FGS that releases `AudioRecord` while remaining paused for extended durations.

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

### ADR-017 — Documentation Directory Structure Reconciliation
- **Status:** Proposed
- **Context:** Repository baseline on `main` placed `WORDWHISPER_SYSTEM_ARCHITECTURE.md` and `ARCHITECTURE_DECISIONS.md` under `docs/architecture/`, while the Phase 0 assignment requests all 8 core documents directly under `docs/` (`docs/SYSTEM_ARCHITECTURE.md`, `docs/ARCHITECTURE_DECISIONS.md`, etc.).
- **Options Considered:**
  1. Keep both sets intact for Phase 0 review (zero silent deletions/moves) and let the System Architect select the canonical path before M1.
  2. Move baseline files out of `docs/architecture/` and update references (deferred — avoids silently relocating architect-owned baseline files).
- **Rationale (Proposal):** Preserve existing files untouched during Phase 0 and explicitly request architect confirmation on consolidating to flat `docs/*.md` or `docs/architecture/` in a follow-up cleanup PR.
- **Consequences:** Temporary overlap noted in `README.md` and document headers; eliminated immediately after architect decision.
