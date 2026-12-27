# WordWhisper — Technology Stack Evaluation

**Status:** Phase 0 — Architecture & Planning (documentation only; awaiting review and approval)  
**Cost Constraint:** \$0 recurring cost; no paid APIs, keys, subscriptions, or mandatory backend.

> **Version policy:** Exact Gradle, AGP, Kotlin, Compose, Room, and library versions — as well as `minSdk` — are **deliberately unpinned** in Phase 0. They must be selected and verified against latest stable releases and target-device ABI requirements during M1 planning. No unverified version numbers or fabricated benchmark metrics appear in this document.

---

## 1. Proposed Stack Overview

| Concern | Proposed Choice | Alternatives Considered | Status |
|---|---|---|---|
| **Language** | Kotlin | Java | Approved (ADR-001) |
| **Platform** | Native Android | Flutter, React Native, KMP | Approved (ADR-001) |
| **UI Toolkit** | Jetpack Compose (Material 3) | XML Views | Approved (ADR-001) |
| **Architecture** | MVVM + clean layered separation | MVI, MVC | Approved |
| **Async / Streams** | Kotlin Coroutines & Flow | RxJava | Baseline |
| **Local Database** | Room / SQLite | Raw SQLite, SQLDelight, DataStore (prefs only) | Baseline |
| **Audio Capture** | Android `AudioRecord` (PCM mono) | `MediaRecorder`, `SpeechRecognizer` (OS built-in) | Proposed (verify on device) |
| **Voice Activity Detection** | Silero VAD (bundled via `sherpa-onnx` or standalone ONNX) | Energy/RMS threshold, WebRTC VAD | Proposed (benchmark in M2) |
| **Offline STT Engine** | Evaluate `sherpa-onnx` and `Vosk` | Android `SpeechRecognizer` (on-device), whisper.cpp | **Unresolved — benchmark required (ADR-003)** |
| **Dictionary Provider** | `dictionaryapi.dev` behind `DictionaryProvider` interface | `freedictionaryapi.com`, bundled Wiktionary/WordNet, Merriam-Webster/Oxford (API key/paid limits) | Proposed — verify live contract (ADR-004) |
| **HTTP Client** | `OkHttp` (+ Retrofit or lightweight JSON) **or** `Ktor` | `HttpURLConnection` | **Unresolved — choose one (ADR-011)** |
| **Dependency Injection** | Manual DI container **or** Hilt | Koin, Dagger | **Unresolved — choose one (ADR-012)** |
| **Preferences** | Jetpack DataStore (Preferences) | SharedPreferences | Proposed (for settings/thresholds) |
| **Testing** | JUnit + Coroutines Test + AndroidX Instrumented + physical device | Robolectric | Baseline |

---

## 2. Core Platform & UI Trade-offs

### Native Android (Kotlin + Jetpack Compose)
- **Advantages:** Direct, reliable access to Android microphone foreground services, `AudioRecord`, `AudioRecordingCallback`, notification channels, `SYSTEM_ALERT_WINDOW` overlays, and Room; no cross-platform plugin lag on Android 14–16 foreground-service changes; modern declarative UI with Compose.
- **Disadvantages:** Android-only codebase; overlay rendering outside an `Activity` requires careful `ComposeView` / `LifecycleOwner` / `SavedStateRegistryOwner` wiring (or a lightweight traditional `View` layout for the overlay — see Section 6).

### Room / SQLite
- **Advantages:** Compile-time SQL verification, first-class Kotlin Coroutines/Flow support, explicit versioned schema migrations, mature offline indexing and search (including FTS4/FTS5 evaluation if notebook grows).
- **Disadvantages:** Boilerplate for entities/DAOs/migrations; schema changes require migration discipline from v1.
- **Why not DataStore for words:** DataStore is suited only for small key-value settings (thresholds, cooldowns, preferences), not relational vocabulary records and session history.

### Android `AudioRecord`
- **Advantages:** Low-level PCM frame access required by local VAD and offline STT engines; zero raw-audio files written to disk; exposes `AudioRecordingCallback` for silencing detection (`isClientSilenced()`).
- **Disadvantages:** Requires manual threading, buffer sizing, lifecycle cleanup, and testing across OEM audio HALs and Bluetooth routes.
- **Why not Android's built-in `SpeechRecognizer`:** Often routes to Google/cloud services depending on device settings, varies heavily across OEMs/devices, can fail without Google Play Services or downloaded packs, emits system beep sounds on some devices, and does not provide reliable continuous screen-off VAD-gated offline capture.

---

## 3. Offline Speech Recognition Comparison: `sherpa-onnx` vs. `Vosk`

Per ADR-003, **neither engine is locked yet**. Both must be evaluated against the same criteria on the user's physical Android device before finalizing the engine.

| Criterion | `sherpa-onnx` (k2-fsa) | `Vosk` (Alpha Cephei / Kaldi) |
|---|---|---|
| **Underlying runtime** | ONNX Runtime (C++ with JNI/Kotlin APIs) | Kaldi (C++ with Java/Android AAR bindings) |
| **Framework license** | Apache 2.0 | Apache 2.0 |
| **VAD integration** | **Built-in Silero VAD support** (MIT license) in the same C++/ONNX runtime | No built-in neural VAD; typically relies on Kaldi endpointing or a separate VAD library |
| **Model architectures** | Supports streaming Zipformer/Transducer, CTC, and offline models (e.g., Zipformer, SenseVoice, Whisper exports) | Kaldi acoustic/graph models (`vosk-model-small-en-*` and large server models) |
| **Model license caveat** | **Check each chosen model's weights license separately** | **Check each chosen model's license separately** (some language models differ) |
| **Typical mobile model size** | Varies widely by architecture & quantization (TBD exact chosen model) | Small mobile English models commonly ~30–50 MB; large models 1–2 GB+ (impractical for typical phones) |
| **Runtime RAM footprint** | Depends on model & quantization (TBD on device) | Small models reported roughly ~200–300 MB RAM; verify on target device |
| **Confidence scores** | Model/decoder dependent (e.g., token/decoder details vary; verify whether chosen model gives calibrated utterance confidence — do **not** assume) | Word-level lattice confidence (`conf`, 0.0–1.0) available when enabled in JSON output; known in practice to sometimes be overconfident and require empirical tuning |
| **Isolated rare-word accuracy** | Often strong on modern neural transducer/offline models; **must benchmark** rare literary words | Small 40 MB vocabulary/LM models can miss rare literary words outside/uncommon in LM; **must benchmark** |
| **Accents (e.g., Indian / UK / US English)** | Depends on training corpus of selected model | Dedicated regional small models exist (e.g., `en-in`, `en-us`); separate download/selection if needed |
| **Maintenance & ecosystem** | Active cross-platform project with official Android examples and Silero VAD integration | Mature Kaldi-based wrapper; slower architectural updates relative to ONNX/Zipformer ecosystem |
| **APK / ABI complexity** | Prebuilt JNI libs for `arm64-v8a` / `armeabi-v7a`; watch APK size | AAR includes native Kaldi libs; watch APK size |
| **Single-runtime advantage** | **High** — one runtime handles both Silero VAD and ASR | **Lower** — neural VAD requires bundling a second runtime (e.g., ONNX/TFLite) |

### Evaluation Protocol (Required in M2 Before Final Selection)

1. Build a repeatable **evaluation corpus** of ~50–100+ English words plus **negative controls**:
   - Common reading words
   - Rare/literary multi-syllable words (e.g., *sesquipedalian, perspicacious, ephemeral, ubiquitous, obfuscate, dichotomy*)
   - Visually/phonetically confusable pairs (*affect/effect, eminent/imminent, elicit/illicit*)
   - **Negative controls (ambient/false-trigger testing — no claim of perfect intent detection):**
     - Isolated words spoken by **another person** (MVP has no speaker identity verification)
     - Ordinary **sentences and sentence fragments**
     - **Television / audio playback** (movies, podcasts, audiobooks)
     - **Nearby conversation**
     - **Silence and environmental noise** (fan, page turns, ambient hum)
     - **Accidental speech** (coughs, throat clearing, filler words, self-talk fragments)
2. Test on the **user's physical Android phone** (and an additional device if available).
3. Record for each candidate model:
   - Exact model name, version, official URL, license, SHA-256 checksum, file size, supported ABIs
   - Exact-word match rate (quiet vs. noisy)
   - False-trigger rate (triggers per 15/30 min noise/silence)
   - End-of-utterance latency (p50, p95)
   - Peak RAM (PSS) and CPU usage
   - Battery drain over 30-min and 60-min screen-off sessions
   - Raw confidence signal behavior (distribution for correct vs. incorrect recognitions)
4. **Decision bias:** Prefer `sherpa-onnx` **only if** benchmark results meet accuracy, RAM, latency, and battery goals, since it consolidates VAD + ASR into one runtime. Select `Vosk` only if it demonstrates a clear, measured practical advantage (e.g., markedly better accuracy/battery/RAM on target hardware or easier rare-word/accent fit).

### Other Engines Considered (Not Selected for Primary Evaluation)
- **Cloud STT (Google Cloud Speech, Azure, Deepgram, OpenAI Whisper API):** Rejected — violates no-paid-API, privacy, and offline requirements (ADR-002).
- **Large `whisper.cpp` models on-device:** Deferred/unlikely for MVP — typically higher latency, RAM, and battery drain for continuous hands-free isolated-word sessions compared to lightweight streaming/small transducer models; could be revisited only if both `sherpa-onnx` and `Vosk` fail rare-word accuracy gates.

---

## 4. Dictionary Provider Evaluation

| Provider | Auth / Cost | Data Source & License | Strengths | Limitations / Risks | Status |
|---|---|---|---|---|---|
| **`dictionaryapi.dev`** (`meetDeveloper/freeDictionaryAPI`) | Free, no key | Wiktionary (upstream repo notes CC BY-SA 3.0) | Simple unauthenticated JSON endpoint (`.../api/v2/entries/en/<word>`); phonetics, definitions, examples, synonyms, source URLs | Community-run; **no SLA**; rate limit reported ~450 req/5 min per IP in third-party docs (verify); missing rare/inflected words return 404 | **Primary candidate (verify contract)** |
| **`freedictionaryapi.com`** | Free, no key | Wiktionary via `wiktextract` (CC BY-SA 4.0) | Documented 1,000 req/hr/IP limit; requires attribution + Wiktionary link | Separate community service; **no SLA**; different schema & attribution terms; verify uptime/TOS | Alternative candidate |
| **Offline bundled lexicon (e.g., pruned Wiktionary / WordNet)** | Free, local | WordNet (Princeton license) / Wiktionary (CC BY-SA) | 100% offline even on first lookup; zero rate limits or outages | Significant APK/storage size, definition quality/conciseness curation work, build pipeline maintenance | Future post-MVP / fallback evaluation |
| **Commercial APIs (Oxford, Merriam-Webster, WordsAPI)** | Key required / paid tiers | Proprietary | High editorial quality, SLAs | Violates ADR-004 / ADR-009 (no paid APIs, keys, or subscriptions) | Rejected |

**Key requirement:** Whichever provider is active sits strictly behind `DictionaryProvider`. WordWhisper must **never** bundle API keys or claim SLA availability for a free community endpoint.

---

## 5. Networking & Serialization Candidates (ADR-011 — Unresolved)

Choose **exactly one** stack in M1 planning (do not mix duplicate HTTP stacks):

| Option | Pros | Cons |
|---|---|---|
| **OkHttp + `kotlinx.serialization`** | Minimal footprint, explicit HTTPS/timeout control, zero reflection overhead with Kotlin serialization, very easy mock testing (`MockWebServer`) | Slightly more boilerplate for one REST endpoint than Retrofit (negligible for a single GET endpoint!) |
| **OkHttp + Retrofit + `kotlinx.serialization`** | Declarative API interface, familiar Android convention | Extra abstraction layer arguably overkill for 1–2 endpoints |
| **Ktor Client (Android/CIO/OkHttp engine)** | Idiomatic Kotlin multiplatform-friendly | Adds larger dependency surface than plain OkHttp for Android-only MVP |

*Preliminary recommendation for M1 planning:* **OkHttp + `kotlinx.serialization`** — smallest surface area, single dependency family, full control over timeouts, `Retry-After` headers, and malformed JSON validation.

---

## 6. Dependency Injection & Overlay UI Candidates

### Dependency Injection (ADR-012 — Unresolved)

| Option | Pros | Cons |
|---|---|---|
| **Manual Constructor DI (`AppContainer`)** | Zero codegen/annotation processing overhead, fast builds, completely explicit wiring, ideal for small single-module app | More manual factory wiring if app grows to dozens of screens |
| **Hilt** | Standard Android DI with Service/ViewModel integration | Extra Gradle plugin, KSP/annotation processing overhead, higher build complexity for small MVP |
| **Koin** | Lightweight Kotlin DSL, no codegen | Runtime-resolved errors rather than compile-time safety |

*Preliminary recommendation for M1 planning:* Evaluate **Manual DI** first to minimize complexity and build tooling, unless service/ViewModel graph size justifies **Hilt**.

### Floating Overlay Implementation (ADR-015 — Unresolved)

| Option | Pros | Cons |
|---|---|---|
| **Android Views (`WindowManager` + `TYPE_APPLICATION_OVERLAY`)** | Zero Compose lifecycle hacks inside a `Service`, tiny memory overhead, straightforward 30s animation/dismiss | Separate styling system from main Compose UI |
| **Jetpack Compose inside `WindowManager` overlay** | Unified design system/typography with Compose app | Requires manually hosting `LifecycleOwner`, `ViewModelStoreOwner`, `SavedStateRegistryOwner`, and Compose recomposer inside the service context |

*Decision deferred to M4 planning* — both satisfy all product requirements; validate stability across screen on/off and Android 12+ `HIDE_OVERLAY_WINDOWS`.

---

## 7. Unresolved Technology Evaluations Summary

| ID | Open Question | Resolution Gate |
|---|---|---|
| **TE-01** | `sherpa-onnx` vs. `Vosk` final selection | M2 physical-device benchmark |
| **TE-02** | Exact ASR model variant, quantization, packaging (bundled APK vs. first-run verified download) | M2 benchmark + M1 storage/APK review |
| **TE-03** | Exact VAD integration (Silero via `sherpa-onnx` vs. standalone) & threshold defaults | M2 benchmark |
| **TE-04** | Exact `minSdk`, `targetSdk`, `compileSdk`, Gradle, AGP, Kotlin, Compose, Room versions | M1 planning PR |
| **TE-05** | `OkHttp + kotlinx.serialization` vs. `Retrofit` vs. `Ktor` | M1 planning PR (ADR-011) |
| **TE-06** | Manual DI vs. Hilt | M1 planning PR (ADR-012) |
| **TE-07** | Live verification of `dictionaryapi.dev` rate limits, schema edge cases, and CC BY-SA attribution wording | M3 planning PR |
| **TE-08** | Overlay implementation (Views vs. Compose in `WindowManager`) | M4 planning PR (ADR-015) |
| **TE-09** | Whether a `PARTIAL_WAKE_LOCK` is actually required for screen-off capture on target device | M2/M5 device test (ADR-016) |
| **TE-10** | Optional future offline lexicon feasibility (size vs. coverage) | Post-MVP |
