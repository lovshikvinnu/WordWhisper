# WordWhisper — Product Requirements

**Status:** Phase 0 — Architecture & Planning (documentation only; awaiting review and approval)  
**Product:** WordWhisper  
**Platform:** Native Android (phone)  
**Language Scope (MVP):** English only  
**Primary User:** A person reading a physical book or another Android app who wants to look up unfamiliar English words hands-free without breaking reading flow.

> **Canonical document notice:** Flat `docs/*.md` files are the single canonical current documentation set for WordWhisper. The v1.0 files under `docs/architecture/` are preserved untouched as historical, non-authoritative baselines superseded by `docs/*.md`.
>
> **Review note:** Unresolved questions and platform verification items flagged for the System Architect (ChatGPT) and Product Owner are explicitly listed in Section 8. Nothing in this document authorizes application implementation.

---

## 1. Product Vision

**Speak a word. Understand the world.**

WordWhisper is a quiet, privacy-first, hands-free vocabulary companion for reading. During an explicitly started reading session, the user speaks an unfamiliar English word aloud — with no wake phrase and no need to unlock or switch back to the app — and WordWhisper silently displays its meaning. All speech detection and recognition run locally on the device, with no paid APIs, subscriptions, audio uploads, or mandatory backend.

### Core Product Principles

- **Explicit user control:** Listening happens only inside a user-started reading session and is always visible via an ongoing system notification and in-app indicator.
- **On-device speech processing:** Voice activity detection (VAD) and speech-to-text (STT) run locally without paid cloud speech APIs.
- **Silent presentation:** Definitions are never spoken aloud.
- **Offline resilience:** Speech recognition always works offline; previously cached and saved words remain available offline.
- **Zero recurring cost:** No paid APIs, API keys, mandatory backend, or subscriptions.
- **Data minimization:** No raw audio saved by default, no audio uploaded, no ads, analytics, or telemetry.

---

## 2. User Flows

### Flow 1 — First-Run Setup & Permission Onboarding

1. User installs and opens WordWhisper.
2. App displays a clear plain-language explanation of why microphone access is needed, confirming audio is processed locally and never uploaded or saved.
3. User taps to grant runtime `RECORD_AUDIO` permission (only when initiating a session or clicking "Grant Permission" in context).
4. On Android 13 (API 33) and higher, app explains and requests `POST_NOTIFICATIONS`. If denied, the app **clearly discloses before session start** that:
   - the active-session notice will not appear in the notification drawer (the running service remains discoverable and stoppable in Android's system Task Manager);
   - screen-off word-result notifications will **not** be delivered; and
   - recognized words and fetched definitions will still be saved locally for viewing when the user next opens the app.
5. App explains optional **Display over other apps** (`SYSTEM_ALERT_WINDOW`) permission for floating meaning cards while the screen is on. If declined, the app continues to function using notifications and in-app display.
6. If speech model assets require first-time verification or download (TBD per model packaging decision), the app presents progress, size, source, and checksum verification status before allowing a session to start.

### Flow 2 — Standard Reading Session (Screen On, Overlay Enabled)

1. User opens WordWhisper and taps **Start Reading** from the visible app.
2. Session transitions `IDLE → STARTING → LISTENING`.
3. WordWhisper starts its microphone foreground service and displays an ongoing notification with **Pause** and **Stop** actions.
4. User switches to an e-reader app or sets the phone down with the screen on.
5. User speaks a single unfamiliar English word (no wake phrase).
6. Local VAD detects speech onset and endpoint; local STT transcribes the utterance.
7. Pipeline validates single lexical token, checks configurable confidence/quality policy, and checks duplicate suppression cooldown.
8. Dictionary repository checks Room cache first; if absent and online, queries the configured dictionary provider over HTTPS.
9. Accepted word and valid definition (if retrieved) are persisted locally.
10. Because the screen is on and overlay permission is granted, WordWhisper shows a floating vocabulary card for **30 seconds** (dismissible immediately). The microphone session continues listening independently of the 30-second card timer.
11. User finishes reading and taps **Stop** (in-app or from the notification). Session transitions `LISTENING → STOPPING → STOPPED`, releases audio/model resources, and removes the ongoing notification.

### Flow 3 — Hands-Free Physical Book Reading (Screen Off)

1. User starts a reading session while WordWhisper is visible (`IDLE → STARTING → LISTENING`).
2. User turns the screen off and places the phone nearby.
3. Microphone foreground service remains active in compliance with Android lifecycle and permission rules (no unauthorized background start).
4. User speaks one isolated English word.
5. Local VAD/STT/validation/lookup execute identically to Flow 2.
6. Because the screen is off, WordWhisper **does not wake the display**:
   - If `POST_NOTIFICATIONS` is granted (Android 13+) or not required (Android 12 and below), it posts/updates a discreet word-result notification whose visible detail respects the user's Android lock-screen privacy settings.
   - If `POST_NOTIFICATIONS` is denied, **no word-result notification is promised or delivered**; the result is saved locally in session history (and reusable cache if fetched) for viewing when the user next opens the app.
7. Session continues listening until the user pauses or stops it.

### Flow 4 — Pause and Resume

1. From an active `LISTENING` session, user taps **Pause** (in-app or in the ongoing notification).
2. Session transitions `LISTENING → PAUSED`.
3. **Audio capture stops and releases immediately** (`AudioRecord` stopped and released, in-flight audio buffers discarded/cleared), and the **microphone foreground service stops** (removing the ongoing microphone notification). The session record is persisted as `PAUSED`.
4. Pending dictionary network requests must **never** delay or block Pause/Stop or audio resource release.
5. **Resume requires opening WordWhisper visibly in the foreground.** Tapping Resume checks `RECORD_AUDIO` permission and initiates a new valid microphone foreground service start (`PAUSED → STARTING → LISTENING`). WordWhisper never assumes a notification action can restart microphone capture from the background and never silently resumes capture.

### Flow 5 — Offline Lookup (Cached vs. Uncached Word)

1. **Cached word:** User speaks a word already stored in Room. Dictionary repository returns the cached entry immediately with no network call; result displays normally.
2. **Uncached word while offline:** User speaks a new word with no internet connectivity. WordWhisper records the recognized word honestly as `lookup_pending` / `unavailable_offline` (never fabricating a definition) and surfaces a clear offline/retry state in the card/notification and notebook.

### Flow 6 — Error, Interruption & Manual Correction

1. **Missing word / API error / rate limit / malformed JSON:** WordWhisper shows the recognized word with an honest status message (e.g., "Definition not found", "Dictionary temporarily unavailable", "Offline — tap to retry") and never fabricates a meaning.
2. **Misrecognized or rejected word:** User can open WordWhisper, view recent session entries or use manual search/correction input to type the intended word.
3. **Microphone contention / privacy toggle / revoked permission:** If Android silences capture (`isClientSilenced()`), user toggles system microphone privacy off, or permission is revoked, the app never pretends to be `LISTENING`; it transitions to `PAUSED` or `ERROR` with a clear actionable message.
4. **No overlay permission:** Results display in-app when WordWhisper is visible and via result notification otherwise.

---

## 3. Functional Requirements

### FR-01 — Reading Session Controls
- **FR-01.1:** Provide **Start**, **Pause**, **Resume**, and **Stop** controls.
- **FR-01.2:** Session start must be initiated from a visible app activity.
- **FR-01.3:** Session state must be explicitly represented using the canonical state machine: `IDLE`, `STARTING`, `LISTENING`, `PAUSED`, `STOPPING`, `STOPPED`, `ERROR`.
- **FR-01.4:** **Pause** must immediately stop and release `AudioRecord`, discard in-flight audio buffers, stop the microphone foreground service, remove the ongoing microphone notification, and persist the session as `PAUSED` — not merely discard transcripts or keep an idle microphone FGS running.
- **FR-01.5:** **Resume** from `PAUSED` requires bringing WordWhisper visibly into the foreground, verifying `RECORD_AUDIO` permission, and starting a new valid microphone foreground service (`PAUSED → STARTING → LISTENING`). Do **not** assume a background notification action can restart microphone capture.
- **FR-01.6:** **Stop** must be idempotent, stop and release audio/model resources, persist session completion metadata, and stop the foreground service / remove the ongoing notification.
- **FR-01.7:** Pending dictionary network requests must **never** block Pause, Stop, or microphone resource release.
- **FR-01.8:** State transitions must be deterministic, serialized, and unit-testable.
- **FR-01.9:** After an unexpected process kill or service termination, the app must **never** silently resume microphone capture; explicit user action from the visible app is required.

### FR-02 — Microphone & Background Operation
- **FR-02.1:** Capture microphone audio only during an active (`LISTENING`) user-started session.
- **FR-02.2:** Declare and use `foregroundServiceType="microphone"` and required permissions (`RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`) for targeted Android versions.
- **FR-02.3:** Always supply an ongoing notification when calling `startForeground()` (distinct from word-result notifications). Clearly distinguish OS behavior on Android 13+ (API 33+):
  - **Drawer visibility:** If `POST_NOTIFICATIONS` is denied, the ongoing notification is hidden from the notification drawer.
  - **Task Manager visibility:** The active foreground service remains discoverable and stoppable in Android's system FGS Task Manager even when `POST_NOTIFICATIONS` is denied.
  - **Pre-session disclosure:** If `POST_NOTIFICATIONS` is denied, explain the reduced visibility and lack of screen-off result notifications **before** starting the session.
- **FR-02.4:** Support screen-off microphone capture after valid foreground start, subject to OS, hardware, and OEM battery controls (requires physical-device verification on target hardware).
- **FR-02.5:** Never start microphone capture automatically on device boot (`BOOT_COMPLETED`).
- **FR-02.6:** Gracefully handle microphone privacy toggle, runtime permission revocation, concurrent audio capture silencing (e.g., phone call / voice assistant), audio route changes (Bluetooth/headset), service termination via Task Manager, and device shutdown.

### FR-03 — Speech Detection & Recognition
- **FR-03.1:** VAD and STT must execute locally on-device with no cloud speech API.
- **FR-03.2:** Compare `sherpa-onnx` and `Vosk` before locking the final engine (see [`TECHNOLOGY_STACK.md`](TECHNOLOGY_STACK.md) and ADR-003). `sherpa-onnx` is the leading candidate because it supports integrated Android ASR and Silero VAD.
- **FR-03.3:** Initial version supports **English only**.
- **FR-03.4:** Prioritize isolated single-word utterances spoken without a wake phrase. **Explicit product limitation:** MVP does **not** verify speaker identity and cannot guarantee perfect intent detection. Ambient speech, television/audio playback, nearby speakers, and sentence fragments may still produce a single-token transcription and cause false triggers.
- **FR-03.5:** Multi-word speech, unclear speech, low-confidence results (when model-provided confidence is meaningful), unstable/out-of-bounds utterances, and non-speech sounds must not trigger noisy dictionary lookups.
- **FR-03.6:** Recognition must function fully offline once model assets are present.
- **FR-03.7:** Every bundled or downloaded model asset must have documented name, version, license, official source, size, ABI compatibility, and SHA-256 checksum.

### FR-04 — Word Validation, Confidence & Duplicate Suppression
- **FR-04.1:** Normalize whitespace, casing, and harmless surrounding punctuation without altering the recognized lexical token.
- **FR-04.2:** Apply a conservative single-word acceptance policy: (a) VAD segmentation passes, (b) utterance duration and endpoint stability are within configured bounds, (c) normalized output contains exactly **one** lexical token, (d) model-provided confidence/quality signal passes when available and meaningful, and (e) duplicate suppression cooldown passes. Single-token output does **not** prove the speaker intended a lookup.
- **FR-04.3:** Confidence/quality thresholds must be **configurable parameters**, not arbitrary hard-coded assumptions. If an engine does not expose calibrated confidence scores, document quality heuristics and never fabricate synthetic confidence values.
- **FR-04.4:** Do not silently autocorrect uncertain or unknown speech output into a different word. **Dictionary membership must never be used to silently autocorrect or prove that an ambiguous transcription was right.**
- **FR-04.5:** Suppress duplicate detections of the same normalized word within a configurable cooldown window (exact default value TBD during M2 tuning).
- **FR-04.6:** Keep recognition results clearly distinguishable from dictionary-confirmed entries.
- **FR-04.7:** Provide a manual word search / correction path inside the app.

### FR-05 — Dictionary Lookup & Caching
- **FR-05.1:** Perform dictionary access behind a replaceable `DictionaryProvider` interface so providers can be swapped without rewriting domain or UI layers.
- **FR-05.2:** Initial candidate is a free, unauthenticated HTTPS dictionary provider (`dictionaryapi.dev`), requiring no API key, subscription, or backend.
- **FR-05.3:** Enforce cache-first lookup order: local Room cache / saved vocabulary → remote HTTPS provider (when online) → typed offline/unavailable state.
- **FR-05.4:** First-time lookup for an uncached word may require internet; previously cached and saved words must remain available offline.
- **FR-05.5:** Persist definitions along with available pronunciation/phonetic text, part of speech, usage examples, synonyms, antonyms (if returned), source name/URL, and attribution metadata.
- **FR-05.6:** Gracefully handle missing words (404), network failures, timeouts, HTTP 429 rate limits, 5xx errors, malformed responses, and unavailable services.
- **FR-05.7:** **Never fabricate a definition** when lookup fails or no entry exists.
- **FR-05.8:** Do not cache failed/malformed responses as valid definitions.
- **FR-05.9:** Do not assume or claim an SLA or guaranteed uptime for any free dictionary provider.
- **FR-05.10:** Do not use paid LLMs to rewrite or generate definitions.

### FR-06 — Silent Result Presentation
- **FR-06.1:** Never speak definitions aloud (no TTS).
- **FR-06.2:** When the screen is interactive/on and overlay permission (`SYSTEM_ALERT_WINDOW`) is granted, display the meaning in a floating vocabulary card.
- **FR-06.3:** A displayed floating card remains visible for **30 seconds** from display and supports immediate manual dismissal. This 30-second timer **does not** control or terminate the microphone reading session.
- **FR-06.4:** When the screen is off, **do not wake the display**:
  - When notification delivery is permitted (`POST_NOTIFICATIONS` granted on Android 13+, or Android 12 and below), post or update a discreet word-result notification respecting Android lock-screen privacy settings.
  - When `POST_NOTIFICATIONS` is denied on Android 13+, **do not claim or promise a screen-off word-result notification**; save the result locally for viewing when the user next opens the app.
- **FR-06.5:** If overlay permission is not granted (screen on), display results in-app when WordWhisper is visible, and via a word-result notification only when notification permission is granted (otherwise save locally for later in-app viewing).
- **FR-06.6:** Keep the word-result notification channel strictly separate from the ongoing microphone-service notification channel.

### FR-07 — Vocabulary Data Concepts (Cache, Saved Words & Session History)
- **FR-07.1:** Maintain three logically separate data concepts with independent deletion semantics (see [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md) Section 7):
  1. **Dictionary cache:** Reusable fetched definitions (not owned by a single reading session).
  2. **Saved vocabulary:** Words explicitly saved/bookmarked by the user for offline review.
  3. **Session history:** Per-session recognition and lookup events tied to a specific reading session.
- **FR-07.2:** Independent deletion rules:
  - Clearing the dictionary cache must **not** automatically delete saved vocabulary.
  - Deleting a saved word must **not** unexpectedly delete session history.
  - Deleting session history must **not** automatically delete reusable dictionary definitions or saved vocabulary.
- **FR-07.3:** Support listing, searching, and viewing saved vocabulary and session history fully offline.
- **FR-07.4:** Do not store raw audio by default.
- **FR-07.5:** Provide user-initiated data-clear controls (dictionary cache, saved word deletion, session history clear) in a UX milestone.

### FR-08 — Permissions, Transparency & Privacy Controls
- **FR-08.1:** Present an in-context explanation of microphone usage before requesting `RECORD_AUDIO`.
- **FR-08.2:** Request only permissions strictly required for active features; request optional permissions (`SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`) only in context.
- **FR-08.3:** If `POST_NOTIFICATIONS` is denied on Android 13+, clearly disclose before starting a reading session that drawer notifications and screen-off word-result notifications are unavailable (active FGS remains in Android Task Manager, and results are saved locally for later in-app viewing).
- **FR-08.4:** Provide obvious **Pause** and **Stop** actions in-app, and in the ongoing notification when drawer notifications are visible.
- **FR-08.5:** Show a clear in-app active-microphone indicator matching actual capture state.
- **FR-08.6:** Do not request unrelated permissions (location, contacts, camera, external storage, call logs, etc.) and include no analytics, tracking, or telemetry.

---

## 4. Non-Functional Requirements

| Category | Requirement | Measurement / Validation Approach |
|---|---|---|
| **Cost** | \$0 recurring cost; no paid APIs, keys, subscriptions, or mandatory backend. | Dependency, manifest, and network audit per PR. |
| **Privacy** | Local audio processing only; zero audio upload; zero raw audio persistence by default; minimal outbound lookup payloads. | Static/network inspection + privacy acceptance tests in [`SECURITY_AND_PRIVACY.md`](SECURITY_AND_PRIVACY.md). |
| **Reliability** | No crash or permanently stuck state on permission denial/revocation, network loss, malformed API JSON, ASR failure, or service termination. | Unit tests for state/error mapping + instrumented/physical-device fault-injection tests. |
| **Battery** | Measure continuous 30-min and 60-min session drain on physical hardware; avoid holding partial wake locks unless proven necessary. | Physical-device battery/temperature benchmark during M2/M5 (target threshold **TBD after first device benchmark**). |
| **Latency** | Measure end-of-utterance to visual card/notification latency (cached vs. uncached). | Instrumented timestamp logging without storing audio (target threshold **TBD after first device benchmark**). |
| **Memory & APK Size** | Keep runtime RAM and bundled/downloaded model size practical for mid-range Android phones. | Android Profiler + APK analyzer during engine benchmark (exact budget **TBD**). |
| **Offline Capability** | VAD, STT, and saved/cached vocabulary lookup operate with airplane mode enabled. | Physical-device offline test. |
| **Maintainability** | Separate UI, domain, audio, recognition, dictionary, persistence, service, and overlay behind replaceable interfaces. | Code review against [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md). |
| **Testability** | Deterministic JVM unit tests for domain/pipeline logic; Android instrumented and physical-device tests for service/permissions/lifecycle. | CI/local test reports per milestone PR. |
| **Accessibility** | Readable typography, sufficient contrast, scalable font sizes (`sp`), adequate touch targets (≥48dp), content descriptions. | Compose UI / accessibility review on device. |

---

## 5. Explicit Exclusions (Out of Scope for Initial Release)

- Non-English languages (MVP is English only).
- Continuous transcription of sentences, paragraphs, or conversations.
- Wake-word / hotword detection.
- Text-to-speech or reading definitions aloud.
- Paid cloud speech recognition APIs or paid LLM explanations.
- Mandatory backend servers, user accounts, cloud sync, or subscriptions.
- Ads, analytics, crash-reporting SDKs, or telemetry.
- Automatic screen wake-up for word results.
- Speaker identity verification, voiceprint enrollment, or speaker diarization.
- Perfect ambient-speech/intent filtering (limitations documented honestly in FR-03.4).
- Automatic startup listening after device reboot (`BOOT_COMPLETED`).
- Background restart of microphone capture from a paused notification action.
- Hidden or unannounced background recording.
- Raw audio history / voice recordings saved by default.
- iOS, web, or desktop clients.

---

## 6. Objective Acceptance Criteria (MVP)

| ID | Criterion | Verification Method |
|---|---|---|
| **AC-01** | User can start a reading session from the visible app only after `RECORD_AUDIO` is granted; denying permission does not crash and shows rationale. | Instrumented + device test |
| **AC-02** | On active session start, the service calls `startForeground()` with a dedicated ongoing notification (separate from word-result channel) exposing **Pause** and **Stop**. When `POST_NOTIFICATIONS` is granted (or API < 33), it appears in the drawer. When `POST_NOTIFICATIONS` is denied on API 33+, the app discloses reduced behavior pre-session, the service remains visible/stoppable in Android Task Manager, and no drawer notification is promised. | Device test (granted & denied) |
| **AC-03** | Turning the screen off after starting a session allows local capture and recognition of an isolated spoken English word on a supported physical test device *(unverified until M2 physical-device test)*. | Physical-device test |
| **AC-04** | VAD and STT succeed with zero network connectivity (airplane mode) once model assets are present. | Physical-device test |
| **AC-05** | Multi-word speech, silence, environmental noise, out-of-bounds/unstable utterances, and below-threshold confidence outputs do not trigger dictionary API requests or cards. Residual ambient-word false triggers are measured and reported honestly via negative controls (no claim of perfect intent detection). | Unit + negative-control corpus + device test |
| **AC-06** | Repeated detections of the same normalized word within the cooldown window trigger only one lookup/presentation. | Unit test |
| **AC-07** | A previously cached definition or saved word returns immediately in airplane mode with zero network requests. Deleting cache, saved word, or session history follows independent deletion semantics (FR-07.2). | Unit + instrumented + device test |
| **AC-08** | An uncached word spoken while online resolves via the replaceable dictionary provider and persists in cache/history; failed/404/429/malformed responses never fabricate definitions, never autocorrect via dictionary membership, and never poison the cache. | Unit (mock HTTP) + device test |
| **AC-09** | Zero microphone audio is transmitted over the network or written to persistent storage during normal operation. | Code audit + network inspection + file-system inspection |
| **AC-10** | With screen on and overlay granted, a card displays for 30 seconds (with immediate manual dismiss) without stopping the active listening session. | Device test |
| **AC-11** | With screen off, the display is **not** woken. If notification delivery is permitted, a discreet notification is posted/updated respecting lock-screen privacy settings. If `POST_NOTIFICATIONS` is denied on API 33+, no screen-off notification is claimed or sent; the result is saved locally for viewing when the user next opens the app. | Physical-device test (granted & denied) |
| **AC-12** | **Pause** immediately stops and releases `AudioRecord`, stops the microphone FGS, removes its notification, and persists `PAUSED` — even if a dictionary lookup is pending. **Resume** requires opening WordWhisper visibly in the foreground and starting a new valid FGS. **Stop** is idempotent, releases audio/model resources, ends the session, and clears the ongoing notification. | Unit + instrumented + device test |
| **AC-13** | Definitions are never spoken aloud. | Code audit (no TTS API usage) + device test |
| **AC-14** | Permission revocation, microphone privacy toggle, concurrent capture silencing, service kill, and network loss transition state honestly without crashing or silently resuming capture. | Physical-device fault test |
| **AC-15** | Benchmark data (rare words, accents, noise, latency, RAM, APK size, 30/60-min battery drain) is recorded on a physical Android device before finalizing engine/thresholds. | Benchmark report in repo |

---

## 7. Cross-References

- [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md) — Component design, speech pipeline, lifecycle, error model
- [`TECHNOLOGY_STACK.md`](TECHNOLOGY_STACK.md) — Engine comparison (`sherpa-onnx` vs. `Vosk`) and provider evaluation
- [`ARCHITECTURE_DECISIONS.md`](ARCHITECTURE_DECISIONS.md) — Approved vs. proposed ADRs
- [`SECURITY_AND_PRIVACY.md`](SECURITY_AND_PRIVACY.md) — Permissions, audio handling, network boundaries, threat model
- [`IMPLEMENTATION_ROADMAP.md`](IMPLEMENTATION_ROADMAP.md) — Phase 0 through M6 milestones and gates
- [`TECHNICAL_RISKS.md`](TECHNICAL_RISKS.md) — Risk register and validation plans
- [`IMPLEMENTATION_GOVERNANCE.md`](IMPLEMENTATION_GOVERNANCE.md) — Roles, review workflow, and approval gates

---

## 8. Open Product Questions Flagged for Architectural Review

| ID | Question / Edge Case | Why It Needs Review |
|---|---|---|
| **PQ-01** | **New word while 30s card is visible:** Should a new accepted word replace the current card and reset the 30s timer, or queue behind it? | Affects UX responsiveness and avoids missed words vs. flicker. Proposal: replace + reset timer, keeping the prior word in session history. |
| **PQ-02** | **Resolved for MVP (ADR-014 proposed):** Pause stops `AudioRecord` and stops the microphone FGS, persisting `PAUSED`; Resume requires bringing the app visibly to the foreground. | Any future idle-microphone-FGS alternative requires platform evidence on Android 14–16 and a separate ADR update. |
| **PQ-03** | **Screen turns off while a 30s card is displayed:** Should the overlay dismiss immediately and hand off to a discreet notification, or simply be removed without waking? | Must not interfere with lock screen or leave stale overlays on next unlock. |
| **PQ-04** | **Should `dictionaryapi.dev` be queried for failed/uncached words automatically upon reconnect?** | Product currently requires only on-demand lookup and manual retry; auto-retry queue adds background network complexity. |
| **PQ-05** | **Card behavior when `RECORD_AUDIO` or `POST_NOTIFICATIONS` is denied:** Should the app allow manual typed dictionary lookup even without microphone permission? | Recommended yes, so the app remains useful offline/without mic. |
| **PQ-06** | **Short phrases (2–3 words):** MVP excludes multi-word phrases, but should the UI show a subtle passive note ("Speak one word at a time") or silently drop them? | Needs UX balance between debuggability and distraction-free reading. |
| **PQ-07** | **Resolved (ADR-017 proposed):** Flat `docs/*.md` is established as the canonical current documentation tree; `docs/architecture/*.md` v1.0 files are preserved untouched as historical, non-authoritative baselines. | Pending final G0 sign-off by System Architect. |
