# WordWhisper — System Architecture

**Status:** Phase 0 — Architecture & Planning (documentation only; awaiting G0 review and approval)  
**Version:** 1.2 (Phase 0 revision addressing PR #1 review)  
**System Architect:** ChatGPT  
**Implementation Engineer:** Antigravity  
**Canonical path:** Flat `docs/*.md` is the authoritative current documentation set.  
**Historical baseline (non-authoritative, untouched):** [`docs/architecture/WORDWHISPER_SYSTEM_ARCHITECTURE.md`](architecture/WORDWHISPER_SYSTEM_ARCHITECTURE.md) (v1.0)

> **Important:** This document defines logical architecture, boundaries, lifecycles, and contracts only. It does **not** authorize application code, Gradle setup, or manifest edits. Class/interface sketches below are illustrative design contracts, not committed source code.

---

## 1. Architectural Goals

1. Enable hands-free isolated English word lookup during an explicitly started reading session.
2. Execute VAD and STT locally on-device with zero paid APIs or cloud speech services.
3. Enforce cache-first dictionary lookup: online for uncached first-time lookups, offline for cached/saved words.
4. Support screen-off microphone operation solely through Android-compliant foreground-service mechanics.
5. Maintain strict separation between Android platform code, audio/ML pipelines, dictionary I/O, persistence, and pure domain logic.
6. Treat privacy, battery efficiency, error honesty, and lifecycle safety as first-class invariants.

---

## 2. System Context

- **User:** Explicitly starts/pauses/resumes/stops reading sessions, speaks isolated English words, views cards/notifications, manages saved vocabulary.
- **Android OS:** Runtime/special permissions, `AudioRecord`, concurrent capture priority, microphone privacy toggle, foreground-service lifecycle, notifications, display power state, overlay window manager, Doze/OEM power management.
- **Free Dictionary Provider (HTTPS):** External unauthenticated dictionary API (`dictionaryapi.dev` initial candidate) behind a replaceable provider interface. No SLA assumed.
- **Local Storage:** On-device Room/SQLite database and verified local speech model assets.
- **No Application Backend:** No cloud server, authentication, sync, or telemetry endpoint exists in the architecture.

---

## 3. High-Level Component Architecture

```text
+-----------------------------------------------------------------------+
|                         Android Application                           |
|                                                                       |
|  +-----------------------+    +------------------------------------+  |
|  |   Jetpack Compose UI  |    |   Presentation Routers & Surfaces  |  |
|  | (Session, Notebook,   |    |  - Floating Card Overlay (optional)|  |
|  |  Detail, Settings)    |    |  - Word Result Notification        |  |
|  +-----------+-----------+    +------------------+-----------------+  |
|              |                                   ^                    |
|              v                                   |                    |
|  +-----------------------------------------------+-----------------+  |
|  |              Application / Session Coordinator                  |  |
|  |  - Single source of truth for session state                     |  |
|  |  - Consumes validated recognition events (decoupled from FGS)   |  |
|  |  - Orchestrates dictionary lookup (async, non-blocking)         |  |
|  |  - Coordinates persistence (cache / saved / session history)    |  |
|  |  - Dispatches results to Presentation Layer                     |  |
|  +-------+-----------------------------------------------+---------+  |
|          | (start/pause/stop commands +                  |            |
|          |  validated recognition events)                v            |
|          v                                  [Dictionary Repository]   |
|  +-------------------------------+             /              \       |
|  |  Reading Session Service      |   [Dict. Cache]  [DictionaryProvider]
|  |  (microphone Foreground Svc)  |    (Room)        (e.g., HTTPS API) |
|  |  - Owns AudioRecord lifecycle |       \                    /       |
|  |  - Handles capture interrupts |        v                  v        |
|  |  - Cleans up mic/buffers      |   [Saved Vocab]   [Session History]|
|  |  - Ongoing FGS notice ONLY    |         (Logical Room Stores)      |
|  |  - NO networking; NO UI logic |                                    |
|  +---------------+---------------+                                    |
|                  |                                                    |
|                  v                                                    |
|  [AudioInputSource] -> [VAD] -> [Utterance Segmenter] -> [Offline STT]|
|                                                               |       |
|                                                               v       |
|  [Word Normalizer & Validator] -> [Confidence Filter] -> [Dedup Gate] |
|                 (emits validated recognition event upward;            |
|                  NEVER initiates network requests directly)           |
+-----------------------------------------------------------------------+
```

### Logical Layer Dependency Rule

```text
Presentation (Compose UI, Overlay, Notification Builders)
        |
        v
   Domain / Use Cases (Pure Kotlin; no Android framework imports)
        ^
        |
Data & Platform Adapters (Audio, Recognition, Dictionary, Room, Service)
```

Dependencies point **inward** toward domain models and interfaces. Pure domain logic must run on the JVM without Robolectric or an Android device.

---

## 4. Layer Boundaries & Component Responsibilities

| Layer / Package Boundary | Responsibilities | Forbidden Dependencies / Behaviors |
|---|---|---|
| `app` | Dependency wiring (composition root), navigation graph, application startup config. | Must not contain business logic or start mic capture on launch/boot. |
| `core/model` | Immutable domain models, session state enum, typed `Result`/error sealed hierarchies. | No Android framework, Room, or HTTP DTO annotations. |
| `core/database` | Room database, entities, DAOs, type converters, explicit versioned migrations. | No UI logic, no raw audio blobs, no network calls. |
| `core/network` | Single HTTP client, timeouts, DTOs, JSON parsing, response validation. | No credentials, no analytics headers, no audio upload endpoints. |
| `feature/session` | Session Compose screens, ViewModel, Start/Pause/Resume/Stop use cases, in-app active-mic indicator. | Never hold `AudioRecord` or STT engine instances directly. |
| `feature/vocabulary` | Notebook list, search, word detail, manual lookup/correction UI. | Never bypass repository layer to call HTTP client directly. |
| `audio` | `AudioInputSource` interface + Android `AudioRecord` implementation, `AudioRecordingCallback` silencing monitor, buffer lifecycle. | Never persist raw PCM to disk or pass buffers to networking layer. |
| `recognition` | `VoiceActivityDetector`, `UtteranceSegmenter`, `SpeechRecognizer`, `ModelAssetManager`, word normalization/validation, confidence & duplicate filters. Emits validated recognition events. | **Never** initiates network requests, **never** uses dictionary membership to autocorrect/validate speech, **never** fabricates confidence scores, **never** triggers UI directly. |
| `dictionary` | `DictionaryProvider` interface, provider adapter(s), `DictionaryRepository` cache-first orchestrator, `SavedVocabularyRepository`, `SessionHistoryRepository`. | Never fabricate definitions; never cache errors as valid meanings; never couple cache lifecycle to session history deletion. |
| `service` | Dedicated microphone `ForegroundService` (`ReadingSessionService`): owns `AudioRecord` lifecycle, capture interruption handling (`AudioRecordingCallback`), microphone/buffer cleanup, and ongoing FGS notification (with Pause/Stop actions). | **Must not** perform dictionary networking, **must not** own presentation logic (floating card or word-result notifications), **must not** start from `BOOT_COMPLETED` or unauthorized background triggers. |
| `coordinator` *(Application / Session Coordinator)* | Single source of truth for session state; consumes validated recognition events from recognition pipeline; orchestrates async dictionary lookups on a decoupled coroutine scope; coordinates cache/saved/history persistence; dispatches results to presentation layer. | Must **never** block Pause/Stop or audio resource cleanup on a pending network request. |
| `overlay` | Optional `TYPE_APPLICATION_OVERLAY` floating card controller, 30s countdown coroutine, dismiss gesture, screen-off teardown. | Never own session state, never wake display, never block touch outside card bounds. |

> **Non-blocking teardown invariant:** Dictionary lookup jobs execute on an application/coordinator coroutine scope completely decoupled from the microphone foreground service's audio capture loop. A slow, hung, or retrying HTTPS request can **never** delay `AudioRecord.stop()`, buffer disposal, FGS shutdown, or the `PAUSED`/`STOPPED` state transition.

> **Module structure note:** Package boundaries above are mandatory. A **single Gradle module** is recommended initially for simplicity unless M1 planning proves multi-module builds are justified (avoids premature build complexity).

---

## 5. End-to-End Speech Recognition Pipeline

```text
Microphone (AudioRecord, 16 kHz mono PCM — exact format confirmed during engine benchmark)
   -> [1] Local VAD (speech/non-speech probability per frame)
   -> [2] Speech Segmentation (pre-roll, onset, post-roll, endpoint, max duration cap)
   -> [3] Offline STT (local engine: sherpa-onnx vs. Vosk TBD)
   -> [4] Word Validation (trim, normalize, single lexical token check, alpha/hyphen rules)
   -> [5] Confidence / Quality Filtering (configurable thresholds, no fabricated scores)
   -> [6] Duplicate Filtering (configurable cooldown per normalized word)
   -> [7] Validated Recognition Event -> Session Coordinator (decoupled from mic FGS)
   -> [8] Dictionary Lookup (cache-first -> replaceable DictionaryProvider -> cache persist)
   -> [9] Silent Result Dispatch (overlay if screen on + permitted; notification if permitted; else local save only)
```

### Explicit Recognition & Intent Limitations

- **No speaker identity verification:** MVP does not perform voiceprint matching or speaker diarization. It cannot distinguish the user's voice from another nearby speaker.
- **No guarantee of perfect intent detection:** Ambient television/audio playback, nearby conversation, ordinary sentences, or sentence fragments may produce a single-token transcription and trigger a false lookup.
- **Single-token output ≠ user intent:** Transcribing exactly one lexical token is a conservative heuristic, not proof that the user intentionally spoke an isolated unfamiliar word.
- **No dictionary-based autocorrection or validation:** Dictionary membership must **never** be used to silently rewrite an ambiguous transcript or prove that a recognition result matched what was actually spoken.

### Conservative Acceptance Policy

An utterance produces a validated recognition event **only** when **all** applicable gates pass:
1. **VAD segmentation:** Speech probability crosses configurable `vadSpeechThreshold`.
2. **Utterance duration & endpoint stability:** Segment length falls within `[minSpeechDurationMs, maxUtteranceDurationMs]` and concludes with stable trailing silence (`minSilenceDurationMs`) — abrupt cut-offs or runaway continuous speech are dropped.
3. **Exactly one lexical token:** Normalized output (trimmed whitespace, harmless outer punctuation stripped) contains strictly `1` lexical token.
4. **Model-provided quality signal (when available and meaningful):** Passes configurable `minWordConfidence` **only** when the chosen engine/model exposes meaningful confidence metadata. Otherwise `confidence` is `null` and never fabricated.
5. **Duplicate suppression:** Same `normalizedWord` has not been accepted within configurable `duplicateCooldownMs`.

### Detailed Stage Specifications

1. **Microphone Capture (`AudioInputSource`)**
   - Uses `AudioRecord` with PCM mono audio (16 kHz standard target for Silero VAD, `sherpa-onnx`, and Vosk; verify supported hardware sample rate).
   - Configured with `AudioManager.AudioRecordingCallback` registered prior to capture start to detect `isClientSilenced()` (e.g., phone call, voice assistant, privacy toggle) and input device switches (e.g., Bluetooth headset).
   - Short-lived ring/frame buffers allocated strictly in memory; cleared/discarded once a segment completes, times out, or the session pauses/stops.

2. **Local Voice Activity Detection (`VoiceActivityDetector`)**
   - Evaluates small audio frames (e.g., ~32 ms windows for Silero VAD) to gatekeep STT inference, saving CPU and battery during silence.
   - Configurable parameters (defaults TBD via benchmark):
     - `vadSpeechThreshold` (probability threshold)
     - `minSpeechDurationMs` (reject coughs, clicks, short pops)
     - `minSilenceDurationMs` (endpointing pause after word)

3. **Speech Segmentation (`UtteranceSegmenter`)**
   - Maintains a bounded circular **pre-roll buffer** (so initial consonants are not clipped) and appends post-roll silence.
   - Enforces a strict **`maxUtteranceDurationMs`** cap (e.g., tuned for isolated words; long continuous speech such as reading aloud or conversation is aborted/discarded rather than fed indefinitely into STT).
   - Drops segments shorter than `minSpeechDurationMs`.

4. **Offline Speech-to-Text (`SpeechRecognizer`)**
   - Runs entirely on-device via replaceable interface returning:
     - `rawTranscript: String`
     - `confidence: Float?` (nullable — **must be `null` if engine/model does not expose calibrated confidence**)
     - `tokenMetadata: List<TokenInfo>` (optional word/token timing and score if provided)
     - `modelId: String`
     - `utteranceDurationMs: Long`
     - `timestampEpochMs: Long`
   - Engine choice (`sherpa-onnx` vs. `Vosk`) and streaming vs. offline-segmented mode remain open pending M2 benchmark (see [`TECHNOLOGY_STACK.md`](TECHNOLOGY_STACK.md)).

5. **Word Validation (`WordValidator`)**
   - Trim whitespace and strip harmless outer punctuation (e.g., `"ephemeral."` → `"ephemeral"`).
   - Preserve internal valid word characters where appropriate (decide policy for hyphenated words and apostrophes in M2).
   - Lowercase canonical `normalizedWord` for lookup and deduplication; keep clean display casing.
   - **MVP single-word rule:** Reject empty strings, pure numbers/symbols, and multi-word utterances (`tokenCount != 1`).
   - **No silent autocorrection:** Do not rewrite uncertain/unknown transcripts into a guessed dictionary word.

6. **Confidence / Quality Filtering (`ConfidenceFilter`)**
   - **Configurable parameters** stored in a typed policy config (never hard-coded magic numbers):
     - `minWordConfidence: Float?` (applied only when engine reports meaningful scores; initial threshold calibrated empirically on the test corpus)
     - `minTranscriptLength: Int` (e.g., filter stray 1-letter artifacts unless explicitly allow-listed)
     - `maxTranscriptLength: Int`
     - `rejectStopwordOrFillerList: Set<String>` (optional configurable filter for common fillers like `"um"`, `"uh"`, `"the"`, `"a"` to avoid noisy lookups — product decision TBD)
   - If the selected engine lacks calibrated confidence scores, the policy explicitly documents relying on VAD quality, duration bounds, single-token validation, and manual correction — never inventing a fake confidence score.

7. **Duplicate Filtering (`DuplicateFilter`)**
   - Tracks recent `normalizedWord -> lastAcceptedTimestamp` in memory (bounded map/LRU).
   - Suppresses identical words detected within a configurable **`duplicateCooldownMs`** window so echoes, retries, or lingering reverberation do not flood lookups or cards.
   - Does **not** suppress manual user search in the app.

8. **Short-Phrase Investigation (Post-MVP Consideration — Not Active in MVP)**
   - Users occasionally speak a 2-word idiom or accidentally capture trailing speech ("uh ephemeral", "the word laconic", "cognitive dissonance").
   - *Investigated options for future consideration (not approved for MVP):*
     1. Strict single-word drop (current MVP baseline, ADR-007) — lowest noise risk.
     2. Leading filler stripping (strip configured filler prefixes only, if unambiguous) — requires careful false-positive testing.
     3. Multi-word idiom lookup — only if dictionary provider supports phrases; must cap rate and show at most one result per utterance (never flood cards for each token in a sentence).
   - **Current rule:** MVP drops multi-word utterances and never fans out a phrase into multiple lookups.

### Pipeline Evaluation Criteria (M2 Benchmark)

Before locking the STT engine, model, and thresholds, evaluate on physical target hardware across:
1. **Difficult vocabulary:** rare literary words, Latin/Greek roots, multi-syllable words, proper nouns (if expected).
2. **Accents & pronunciation variation:** non-native accents, regional English variants (e.g., Indian, US, UK), hesitant or first-attempt pronunciation of unfamiliar words.
3. **Negative controls (false-trigger evaluation):**
   - Isolated English words spoken by **another person** (no speaker ID verification)
   - Ordinary **sentences and sentence fragments**
   - **Television / audio playback** (podcasts, videos, audiobooks)
   - **Nearby conversation**
   - **Silence and environmental noise** (ceiling/desk fan, page-turning rustle, room hum)
   - **Accidental speech** (coughs, throat clearing, filler words, soft self-talk)
4. **Latency:** end-of-utterance → final transcript → cached result displayed / online result displayed.
5. **Memory & storage:** model file size, APK impact, peak RAM / PSS during active session.
6. **Battery & thermals:** % battery drain over 30-min and 60-min screen-off sessions, CPU utilization, temperature delta.
7. **False-trigger rate:** spurious lookups per hour across the negative-control scenarios above.

---

## 6. Replaceable Dictionary Architecture

### Provider Interface Contract (Logical Design — Not Executable Code)

```text
interface DictionaryProvider {
    val providerId: String
    val attributionText: String

    suspend fun lookup(normalizedWord: String): ProviderResult
}

sealed interface ProviderResult {
    data class Found(val entry: DictionaryEntryData) : ProviderResult
    data class NotFound(val word: String) : ProviderResult
    data class RateLimited(val retryAfterSeconds: Long?) : ProviderResult
    data class NetworkError(val cause: NetworkFailureKind) : ProviderResult
    data class MalformedResponse(val detail: String) : ProviderResult
    data class ServiceUnavailable(val httpCode: Int?) : ProviderResult
}
```

### Orchestration Policy (`DictionaryRepository`)

1. Normalize lookup key (lowercase, trimmed canonical English token).
2. Query Room local cache/saved vocabulary **first**.
3. If a valid cached entry exists → return `LookupResult.Success(entry, fromCache = true)` immediately (zero network calls).
4. If absent and no internet connectivity → return `LookupResult.UnavailableOffline(word)` (zero fabricated meaning).
5. If absent and online → invoke `DictionaryProvider.lookup(normalizedWord)` with bounded connect/read timeouts.
6. Map provider response strictly:
   - `Found` → validate required fields (non-empty word + ≥1 non-blank definition), persist to Room atomically, return `LookupResult.Success(entry, fromCache = false)`.
   - `NotFound` → return `LookupResult.NotFound(word)`. Do **not** cache as a valid definition. (Optionally record in session history as unresolved recognition.)
   - `RateLimited` → honor `Retry-After` if present; do **not** spin-retry; return `LookupResult.RateLimited`.
   - `MalformedResponse` / `ServiceUnavailable` / `NetworkError` → return typed failure; never crash; never fabricate a definition.

### Initial Provider Candidate & Limitations

- **Candidate:** `dictionaryapi.dev` (`https://api.dictionaryapi.dev/api/v2/entries/en/<word>`), backed by `meetDeveloper/freeDictionaryAPI` (Wiktionary-derived data).
- **Advantages:** Free, no API key, simple JSON array schema, includes phonetics, part of speech, definitions, examples, synonyms/antonyms, and source URLs.
- **Limitations & risks:**
  - Community-run with **no SLA** or guaranteed uptime.
  - Rate limits reported in third-party documentation (~450 requests / 5 min per IP; verify live behavior — do not rely on unlimited throughput).
  - HTTP `404` returned for missing words, inflected forms, rare literary words, or compound terms.
  - Schema may vary (missing `phonetic`, empty `examples`, multiple entries per word, differing `audio` URLs — WordWhisper must ignore audio URLs since playback/TTS is excluded).
  - Wiktionary-derived licensing (CC BY-SA 3.0 per upstream repository; preserve source URL attribution).
- **Swappability:** Adding or switching to another provider (e.g., `freedictionaryapi.com` or a future offline packaged lexicon) requires only a new `DictionaryProvider` adapter and wiring in the composition root — zero changes to UI, service, recognition, or domain logic.

---

## 7. Logical Data Model & Persistence (Room / SQLite)

WordWhisper separates vocabulary persistence into **three logically distinct data concepts** so user actions never cause surprising cross-deletion. A `ReadingSession` record **never owns** reusable dictionary payloads.

### Three Logical Data Concepts

| Concept | Purpose / Ownership | Primary Fields (Logical) |
|---|---|---|
| **1. Dictionary Cache** (`DictionaryCacheEntry`) | Reusable definitions fetched from a dictionary provider, shared across lookups and sessions. | `normalizedWord` (unique key), `displayWord`, `phoneticText`, structured `meanings`, `sourceProvider`, `sourceUrl`, `fetchedAt`, `updatedAt`. |
| **2. Saved Vocabulary** (`SavedVocabularyItem`) | Words explicitly saved/bookmarked by the user for offline review. Retains access to its definition even if the reusable cache is cleared. | `id`, `normalizedWord` (unique key), `displayWord`, definition reference/snapshot (physical representation deferred per ADR-013), `savedAt`, optional user note. |
| **3. Session History** (`ReadingSession` + `SessionWord`) | Per-session recognition and lookup log tied to a specific reading session. Never owns reusable dictionary definitions. | `ReadingSession`: `id`, `startedAt`, `endedAt`, `finalState`, `activeDurationMs`, `wordsAcceptedCount`. `SessionWord`: `id`, `sessionId`, `recognizedText`, `normalizedWord`, `lookupStatus` (`CACHED`, `FETCHED`, `NOT_FOUND`, `OFFLINE`, `ERROR`), `recognitionModelId`, `confidence` (nullable), `recognizedAt`. |

### Independent Deletion Semantics (Required Invariants)

| User Action | Dictionary Cache | Saved Vocabulary | Session History |
|---|---|---|---|
| **Clear dictionary cache** | Cleared (cached-only entries removed; definitions backing saved vocabulary preserved or snapshotted) | **Unchanged** — saved words remain viewable offline | **Unchanged** (future opens of a past `SessionWord` may show cached/saved meaning if still present, or prompt lookup/retry if evicted) |
| **Delete a saved word** | **Unchanged** (remains reusable if still cached, or eligible for later cache cleanup) | Targeted word removed | **Unchanged** — past session logs remain intact |
| **Delete session history** (single session or all) | **Unchanged** — reusable definitions remain cached offline | **Unchanged** | Targeted session(s) and `SessionWord` rows removed |

### Open Physical Schema Decision (See ADR-013 — Proposed)
- Exact Room table design remains deferred to M1/M3 planning: normalized child tables (`MeaningEntity`, `DefinitionEntity`) vs. versioned structured JSON payload, and whether `SavedVocabularyItem` snapshots its definition or uses a protected `isPinned`/`isSaved` flag on shared definition rows. Regardless of physical representation, **the three deletion invariants above are mandatory**, explicit Room migrations start at v1, and no raw audio is stored.

---

## 8. Reading Session Lifecycle & Android Foreground-Service Compliance

### State Machine

```text
          Start (visible Activity + RECORD_AUDIO granted)
  IDLE ---------------------------------------------------> STARTING
   ^                                                           |
   | (reset)                        startForeground() +        |
   |                                AudioRecord started        v
STOPPED <----- STOPPING <--------------------------------- LISTENING
   ^             ^  ^                                        |
   |             |  |      Pause: stop/release AudioRecord,  v
   |             |  |      STOP mic FGS, persist PAUSED    PAUSED
   |             |  +----------------------------------------+
   |             |                                           |
   |             |  Resume (visible Activity +               |
   |             |   RECORD_AUDIO -> new mic FGS)            v
   |             |                                        STARTING
   |             |
   +--- Error/Stop ---- ERROR <----- (permission revoked, FGS rejected,
                                      mic silenced/unavailable, fatal ASR err)
```

- **MVP Pause/Resume rule (ADR-014 proposed):** **Pause** immediately stops and releases `AudioRecord`, clears audio buffers, **stops the microphone foreground service** (removing its ongoing notification), and persists the session state as `PAUSED`. **Resume** requires opening WordWhisper visibly in the foreground and starting a fresh valid microphone FGS (`PAUSED → STARTING → LISTENING`). Do **not** assume a notification action can restart microphone capture from the background. Any idle-microphone-FGS alternative is strictly an unapproved future experiment requiring platform evidence and a separate ADR revision.
- **Non-blocking Pause/Stop:** Pending dictionary network lookups run on the Session Coordinator scope and can **never** block stopping `AudioRecord`, disposing buffers, or stopping the foreground service.

### Android Foreground-Service Rules (Android 13 / 14 / 15 / 16)

1. **Manifest declarations (implemented only in future approved milestone, NOT Phase 0):**
   - `<service ... android:foregroundServiceType="microphone" />`
   - `android.permission.RECORD_AUDIO`
   - `android.permission.FOREGROUND_SERVICE`
   - `android.permission.FOREGROUND_SERVICE_MICROPHONE`
   - `android.permission.POST_NOTIFICATIONS` (runtime permission on Android 13+ / API 33+)
   - `android.permission.SYSTEM_ALERT_WINDOW` (optional special-access permission for overlay)
   - `android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` (for first-time dictionary lookups and offline detection)
2. **While-in-use start constraint:** `RECORD_AUDIO` is a while-in-use permission. On Android 14+ (API 34+), launching a `microphone` FGS from the background throws `SecurityException` / `ForegroundServiceStartNotAllowedException` — even generic background-start exemptions (like holding `SYSTEM_ALERT_WINDOW` alone; note Android 15 further tightens `SYSTEM_ALERT_WINDOW` exemptions to require an active visible overlay window) **do not** override while-in-use microphone rules.
3. **No boot-time start:** Android 14+ strictly forbids launching a `microphone` FGS from `BOOT_COMPLETED`. WordWhisper never registers a boot auto-start receiver.
4. **Prompt `startForeground()`:** Called immediately upon service start with a clear ongoing notification on a dedicated low-importance (silent) channel exposing **Pause** and **Stop** actions.
5. **Android 13+ `POST_NOTIFICATIONS` & Task Manager distinction:**
   - **FGS notification requirement:** Android still requires the service to call `startForeground()` with a valid ongoing notification object even if `POST_NOTIFICATIONS` is denied.
   - **Drawer visibility:** When `POST_NOTIFICATIONS` is denied on Android 13+, the ongoing notification is **not shown** in the notification drawer.
   - **Task Manager visibility:** The active foreground service remains visible and stoppable inside Android's system FGS Task Manager.
   - **Word-result notification availability:** Word-result notifications are **not delivered** when `POST_NOTIFICATIONS` is denied; do **not** claim screen-off result notifications work under denial.
   - **Fallback & pre-session disclosure:** Explain this reduced experience before session start. Save results locally (session history / dictionary cache) so the user can view them when next opening the app (screen-on overlay remains independent if separately granted).
6. **Screen-off continuation:** Once validly started from a visible activity with granted `RECORD_AUDIO`, Android permits the `microphone` FGS to keep capturing when the user turns the display off or switches apps, subject to OS privacy toggles, concurrent capture priority, and OEM battery managers. *(Unverified on target hardware until M2 physical-device tests.)*
7. **Concurrent capture & microphone privacy toggle:** Register `AudioRecordingCallback` to detect `isClientSilenced()`. Stop presenting `LISTENING` if Android mutes the stream or revokes permission.
8. **Pause & Stop guarantees:**
   - **Pause** synchronously stops and releases `AudioRecord` (zero audio frames read), clears in-flight VAD/segmenter buffers, calls `stopForeground(STOP_FOREGROUND_REMOVE)`, stops the microphone FGS, and persists the session as `PAUSED`. It is never blocked by pending network calls.
   - **Stop** is idempotent, stops and releases `AudioRecord` and native VAD/STT handles, updates session completion metadata, calls `stopForeground(STOP_FOREGROUND_REMOVE)`, and stops the service. Pending coordinator lookup jobs are cancelled or safely detached without delaying mic teardown.
9. **Process death:** Use `START_NOT_STICKY` (or explicit recovery state — never `START_STICKY` auto-restarting the microphone). After process kill, surface the interrupted session on next app launch and require explicit user tap to start a new session.
10. **Wake lock policy:** Do **not** hold a `PARTIAL_WAKE_LOCK` by default. Add only if physical-device testing proves screen-off CPU sleep breaks continuous capture, with documented battery measurements and architect approval (ADR-016).

---

## 9. Result Presentation Architecture

| Screen State | Overlay Permission | Notification Permission (`POST_NOTIFICATIONS`, API 33+) | Presentation Surface | Duration / Behavior |
|---|---|---|---|---|
| Screen ON (app visible) | Either | Either | In-app result card | 30s auto-dismiss; immediate manual dismiss; session unaffected |
| Screen ON (another app visible) | Granted | Either | Floating card (`TYPE_APPLICATION_OVERLAY`) | 30s auto-dismiss; immediate manual dismiss; non-blocking touches outside card; session unaffected |
| Screen ON (another app visible) | Denied | Granted (or API < 33) | Word-result notification (separate channel) + saved locally | Silent notification; tap opens Word Detail |
| Screen ON (another app visible) | Denied | Denied (API 33+) | **No notification / no overlay** — saved locally only | Visible when user next opens app |
| Screen OFF | Either | Granted (or API < 33) | Discreet word-result notification **without waking display** | `NotificationCompat.VISIBILITY_PRIVATE` default (or user-selected lock-screen setting); never uses `FULL_SCREEN_INTENT` or wake flags |
| Screen OFF | Either | Denied (API 33+) | **No screen-off notification** — saved locally only | Displayed when user next opens app; pre-session notice discloses this limitation |

- **Channel separation:**
  1. `reading_session_ongoing`: Ongoing microphone FGS indicator with Pause/Stop actions (silent, low importance).
  2. `word_lookup_results`: Word meaning notifications (silent, no sound/vibration burst, separate from ongoing indicator).
- **Android 12+ `HIDE_OVERLAY_WINDOWS`:** Banking/password apps can automatically hide WordWhisper's overlay. This is expected OS security behavior; WordWhisper must never attempt to work around it.
- **No TTS:** No `TextToSpeech` engine is referenced anywhere in the architecture.

---

## 10. Error Handling Matrix

| Condition | Layer Detected | State Transition | User-Facing Behavior | Recovery |
|---|---|---|---|---|
| `RECORD_AUDIO` denied | UI / SessionCoordinator | Stay `IDLE` | Rationale message + Settings shortcut if permanently denied | User grants permission |
| `RECORD_AUDIO` revoked mid-session | Service / `AudioRecord` | `LISTENING → ERROR` | Stop mic, clear ongoing FGS, notify user | User re-grants & restarts |
| FGS start rejected (`SecurityException` / `ForegroundServiceStartNotAllowedException`) | Service launcher | `STARTING → ERROR` | Clear message explaining session must start from visible app | User retries from app |
| Mic silenced (`isClientSilenced()`) or privacy toggle off | `AudioRecordingCallback` | `LISTENING → PAUSED` (or `ERROR`) | Honest status: "Microphone unavailable / paused" | Auto-inform when unsilenced or require manual resume (TBD) |
| `AudioRecord` init/read error | `audio` | `LISTENING → ERROR` | Release resources, display actionable error | User retries session |
| Model asset missing / checksum mismatch | `ModelAssetManager` | `STARTING → ERROR` | Prompt model verification/setup; never start mic without valid engine | Re-verify / re-download asset |
| Multi-word utterance / noise / low confidence | `recognition` | Remain `LISTENING` | Dropped silently (no card/lookup flood) | Continue listening |
| Duplicate word within cooldown | `DuplicateFilter` | Remain `LISTENING` | Suppressed silently | Continue listening |
| Word not found (HTTP 404) | `dictionary` | Remain `LISTENING` | Card/notification shows word + "Definition not found" + manual search hint | User corrects word manually |
| No internet / timeout | `dictionary` | Remain `LISTENING` | Card/notification shows word + "Offline — saved for later" | Retry manually when online |
| HTTP 429 rate limit | `dictionary` | Remain `LISTENING` | Respect `Retry-After`; show "Dictionary busy — try shortly" | Back off cooldown |
| Malformed JSON / HTTP 5xx | `dictionary` | Remain `LISTENING` | Honest error; never fabricate or cache invalid data | Manual retry |
| Room write failure | `core/database` | Remain `LISTENING` (warn) or `ERROR` if fatal | Log locally (no PII/audio), show non-crashing warning | Retry / clear storage check |
| Overlay permission revoked/denied | `overlay` | Remain `LISTENING` | Fallback cleanly to word-result notification | User may re-enable in Settings |
| `POST_NOTIFICATIONS` denied (API 33+) | `service` / permission check | Remain `LISTENING` (if mic granted) | Pre-session disclosure + in-app banner: drawer notice and screen-off word-result notifications are unavailable; active FGS remains in Task Manager; results saved locally for next app open | User may enable in Settings |

---

## 11. Verification Strategy Overview

- **JVM Unit Tests:** State machine transitions & idempotency, word normalizer/validator, confidence filter (both numeric & null-confidence modes), duplicate cooldown, cache-first dictionary orchestrator, DTO parsing & malformed JSON rejection, error mapping.
- **Android Instrumented Tests:** Permission flow, FGS start/stop lifecycle, notification channel separation & action intents, `AudioRecord` start/pause/stop release, overlay fallback, Room migrations.
- **Physical-Device Tests:** Screen-off capture across 30-min/60-min sessions, rare-word & accent corpus benchmarks, ambient noise false-trigger rates, battery/thermal measurement, incoming call/Bluetooth interruption, mic privacy toggle, Task Manager termination, airplane-mode offline verification.

---

## 12. Cross-References

- Historical v1.0 baseline (non-authoritative, untouched): [`docs/architecture/WORDWHISPER_SYSTEM_ARCHITECTURE.md`](architecture/WORDWHISPER_SYSTEM_ARCHITECTURE.md)
- Requirements: [`PRODUCT_REQUIREMENTS.md`](PRODUCT_REQUIREMENTS.md)
- Technology comparison & `sherpa-onnx` vs. `Vosk`: [`TECHNOLOGY_STACK.md`](TECHNOLOGY_STACK.md)
- ADRs: [`ARCHITECTURE_DECISIONS.md`](ARCHITECTURE_DECISIONS.md)
- Privacy & threat model: [`SECURITY_AND_PRIVACY.md`](SECURITY_AND_PRIVACY.md)
- Roadmap: [`IMPLEMENTATION_ROADMAP.md`](IMPLEMENTATION_ROADMAP.md)
- Risks: [`TECHNICAL_RISKS.md`](TECHNICAL_RISKS.md)
