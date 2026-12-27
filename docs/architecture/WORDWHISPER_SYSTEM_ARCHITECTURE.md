# WordWhisper — System Architecture

**Status:** Architecture baseline for implementation planning  
**Version:** 1.0  
**Owner:** ChatGPT — System Architect  
**Implementation owner:** Antigravity, after explicit plan approval  
**Source of truth:** This document and accepted ADRs in this repository

## 1. Architectural goals

1. Deliver hands-free isolated-word lookup during an explicitly started reading session.
2. Run voice activity detection and speech recognition locally, without paid services.
3. Keep first-time dictionary lookup online and saved vocabulary offline.
4. Continue microphone capture with the display off only through Android-compliant foreground-service behaviour.
5. Keep privacy, battery use, lifecycle handling, and failure recovery as first-class design concerns.
6. Keep platform-specific code isolated from domain logic.

## 2. System context

### External actors and systems

- **User:** starts/pauses/stops sessions and speaks individual words.
- **Android OS:** permissions, microphone access, foreground-service lifecycle, notifications, display state, overlay permission, process lifecycle.
- **Free dictionary provider:** provides definitions and lexical metadata over HTTPS. Initial candidate: dictionaryapi.dev.
- **Antigravity:** prepares implementation plans and later implements approved plans.
- **GitHub:** stores specifications, ADRs, implementation plans, code, tests, and review history.

There is no application backend in the initial architecture.

## 3. High-level component architecture

```text
                 Android Application
                         |
            +------------+------------+
            |                         |
      Compose UI                 Notification UI
            |                         |
            +------------+------------+
                         |
                 Session Controller
                         |
              Reading Session Service
              (microphone FGS)
                         |
                 Audio Capture
                         |
               Audio Frame Pipeline
                         |
                  Local VAD
                         |
              Utterance Segmenter
                         |
              Local ASR Engine
                         |
               Word Validator
                         |
              Dictionary Repository
                    /        \
             Room Cache     HTTP Client
                    \        /
                 Word Repository
                         |
                  Room Database
                         |
             Result Presentation State
                  /             \
          Floating Card       Notification
          (screen on)         (screen off)
```

The diagram is logical, not a mandate for exact class names. The implementation plan must propose concrete packages/classes while preserving these responsibilities and boundaries.

## 4. Layer responsibilities

### 4.1 Presentation layer
- Jetpack Compose screens: Home/Session, Word Result, Vocabulary Notebook, Word Detail, Settings/Permissions.
- Render session state from a single observable source of truth.
- Dispatch user intents to domain/session interfaces.
- Never own microphone capture or ASR lifecycle directly.
- A floating overlay UI is a separate presentation surface, not the owner of session state.

### 4.2 Domain layer
Core use cases and policies:
- StartReadingSession
- PauseReadingSession
- ResumeReadingSession
- StopReadingSession
- ProcessRecognizedUtterance
- ValidateSingleWord
- LookupWord
- SaveVocabularyEntry
- ObserveSessionState
- SearchSavedVocabulary

Domain logic must be testable without Android framework classes.

### 4.3 Audio and recognition layer
Provide replaceable interfaces:
- AudioInputSource: obtains PCM frames from Android audio input.
- VoiceActivityDetector: classifies speech/non-speech and utterance boundaries.
- SpeechRecognizer: converts a completed utterance into recognition candidates.
- RecognitionResult: text, optional confidence/quality metadata, model identifier, timestamp.
- ModelAssetManager: verifies model files, versions, licenses, and checksums.

Initial candidate: sherpa-onnx for Android because it supports local ASR and VAD, including Silero VAD integrations. Do not hard-code a final model choice until a small benchmark is completed on the target phone. Vosk may be benchmarked as an alternative, not automatically integrated as a second runtime engine.

No audio is sent to the network. No raw audio is persisted by default. Audio buffers should be short-lived and cleared/released after recognition.

### 4.4 Utterance and word processing
Pipeline:
1. VAD identifies speech onset and endpoint.
2. Segmenter applies bounded pre-roll/post-roll and maximum utterance duration.
3. ASR transcribes the segment locally.
4. Normalizer trims whitespace and harmless surrounding punctuation.
5. Validator accepts exactly one lexical token for the MVP.
6. Confidence/quality policy rejects uncertain output. If the selected engine does not expose calibrated confidence, use documented quality heuristics and manual correction; do not fabricate confidence scores.
7. Duplicate suppression prevents repeated triggers within a configurable cooldown.
8. Accepted word is passed to dictionary lookup.

Do not autocorrect a low-confidence recognition result into another word. Do not interpret arbitrary background conversation as a series of word requests. MVP intent is one isolated word spoken as a lookup.

### 4.5 Dictionary and data layer
- DictionaryDataSource: remote free dictionary endpoint.
- VocabularyDao: local Room access.
- DictionaryRepository: cache-first orchestration.
- WordRepository: persisted vocabulary and history.
- Network client: HTTPS, bounded timeouts, response validation, no credentials.
- Cache policy: successfully retrieved definitions are persisted locally. Failed lookups are not stored as successful definitions.
- Network failures must return a typed domain result, not crash the UI.
- The API is a free community service candidate; do not assume an SLA, guaranteed uptime, or unlimited rate.

Lookup flow:
1. Normalize lookup key (case-insensitive canonical word).
2. Query local saved vocabulary/cache.
3. If found, return immediately.
4. If absent and network is available, call the remote dictionary.
5. Parse and validate the response.
6. Persist the successful entry.
7. Return a typed result.
8. If unavailable, show a clear offline/not-found/retry state.

### 4.6 Persistence
Use Room/SQLite as the local source of truth.

Initial logical entities:
- VocabularyEntry: id, normalizedWord, displayWord, pronunciation, partOfSpeech, definitions, examples, synonyms, source, fetchedAt, createdAt, updatedAt.
- ReadingSession: id, startedAt, endedAt, state/status, duration, wordsAcceptedCount.
- SessionWord: id, sessionId, vocabularyEntryId, recognizedAt, recognizedText, recognitionModelId, optional quality metadata.

Implementation plan must decide whether definitions/examples/synonyms are normalized into child tables or stored as structured JSON with a clear migration strategy. Do not store raw audio or unnecessary sensitive content.

Use database migrations from the first persisted schema. Repository access must be off the main thread. Enforce appropriate uniqueness for normalized words and foreign-key consistency for session associations.

### 4.7 Session and foreground-service layer
A dedicated Android foreground service owns the active microphone capture lifecycle.

Required state machine:
- IDLE
- STARTING
- LISTENING
- PAUSED
- STOPPING
- STOPPED
- ERROR

Rules:
- Start is requested from a visible Activity after RECORD_AUDIO permission is granted.
- Service declares foregroundServiceType="microphone".
- Declare FOREGROUND_SERVICE and FOREGROUND_SERVICE_MICROPHONE permissions where required, plus RECORD_AUDIO.
- Service calls startForeground promptly with an ongoing notification.
- Do not attempt microphone FGS creation from background, boot receiver, or an arbitrary background callback.
- Pause stops/releases active capture and inference resources as appropriate while retaining session metadata.
- Resume restarts capture only after valid user action and while service state permits.
- Stop is idempotent, releases AudioRecord/model resources, persists session completion, and removes the ongoing notification.
- Handle service recreation/process death explicitly. Never silently resume microphone capture after an unexpected process restart; require a clear user action to resume.
- Handle microphone privacy toggle, permission revocation, audio-device contention, focus interruptions, and errors.
- Avoid holding a partial wake lock by default. Add one only if device testing proves it necessary and document battery impact.

### 4.8 Result presentation
- Floating card is optional and requires the user's explicit Android overlay permission.
- Floating card is shown only when the display is interactive/on. It must not turn the screen on.
- Card duration: exactly 30 seconds from presentation, with immediate manual dismissal.
- When screen is off, use a notification result. Respect lock-screen privacy settings; do not promise the full definition will always be visible.
- If overlay permission is denied, show a notification and retain the result in app history.
- Keep result notification channel separate from the ongoing microphone-service channel.
- Notification permission and lock-screen visibility vary by Android version and user settings; provide graceful fallbacks.

## 5. Android platform constraints

Microphone access is a while-in-use permission. On modern Android versions, a microphone foreground service generally must be created while the app has a visible activity and the required runtime permission is granted. Once validly started, a correctly declared microphone foreground service can continue microphone capture while the app is in the background, including while the display is off, subject to OS, device, and user controls.

The implementation plan must verify current Android documentation and exact requirements for the selected target SDK. It must not:
- Start microphone capture at boot.
- Claim unrestricted background microphone access.
- bypass the microphone privacy toggle.
- wake the display for a word result.
- rely on WorkManager for continuous microphone capture.

Foreground service requirements include the microphone service type and relevant permissions for the targeted Android versions. OEM battery management may still affect reliability and must be tested on a physical device.

## 6. Technology baseline and selection gates

| Concern | Baseline / candidate | Selection rule |
|---|---|---|
| Language | Kotlin | Required |
| UI | Jetpack Compose | Required |
| App architecture | MVVM + clean separation | Required |
| Async | Kotlin Coroutines / Flow | Required |
| DI | Hilt or a lighter alternative | Antigravity proposes; avoid unnecessary complexity |
| Local DB | Room | Required |
| ASR | sherpa-onnx candidate; Vosk benchmark alternative | Benchmark on target device before final choice |
| VAD | Silero VAD candidate, likely through sherpa-onnx | Benchmark together with ASR pipeline |
| Audio capture | Android AudioRecord | Preferred low-level PCM input path, validate device behaviour |
| Dictionary | dictionaryapi.dev candidate | Free, no key; verify response contract and usage constraints |
| Networking | OkHttp/Retrofit or Ktor | Choose one; no duplicate HTTP stacks |
| Tests | JUnit + Android instrumented tests | Required |

SDK policy:
- Use the latest stable Android SDK available at implementation time for compile/target configuration, subject to build-tool compatibility.
- Select minSdk based on device support and dependency/model ABI requirements; document the reason rather than guessing.
- Test on the user's physical Android device, not emulator alone.

## 7. Model evaluation requirements

Before finalizing ASR:
- Record the model name, version, license, download source, file size, supported ABI, and SHA-256 checksum.
- Benchmark on the actual target phone and at least one additional representative device if available.
- Build a test corpus of common words and difficult literary vocabulary from the user's reading.
- Measure exact-word accuracy, false triggers from silence/noise, end-of-utterance latency, memory use, CPU use, and battery drain.
- Test quiet room, fan noise, normal room noise, different speaking distances, and screen-off sessions.
- Prefer a single integrated runtime/model pipeline to reduce APK size and memory use.
- Do not download executable/model assets from untrusted mirrors.

## 8. Error and lifecycle model

Every boundary returns typed outcomes:
- Audio permission denied/revoked.
- Microphone unavailable or privacy toggle disabled.
- FGS start rejected by Android.
- Audio capture failure.
- VAD/model asset unavailable.
- ASR no-match/low-quality.
- Multi-word utterance ignored.
- Duplicate utterance ignored.
- Dictionary not found.
- Network unavailable/timeout/server error.
- Database failure.
- Overlay permission denied.
- Notification permission denied.

Errors should be visible and actionable without leaking raw audio or crashing the session controller. Session state must never claim LISTENING if microphone capture is not active.

## 9. Security and privacy baseline

- No user account or backend.
- No audio upload.
- No raw audio recording by default.
- No analytics or telemetry in MVP.
- No embedded secrets/API keys.
- HTTPS only for dictionary calls.
- Minimal local data collection.
- Clear microphone-active notification and in-app indicator.
- Explicit user-initiated start, pause, and stop.
- Do not request contacts, location, storage, or unrelated permissions.
- Provide a data-clear option in a later UX milestone.
- Document third-party library and model licenses.

## 10. Testing strategy

### Unit tests
- Session state transitions and idempotency.
- Word normalization and single-token validation.
- Duplicate suppression.
- Cache-first dictionary orchestration.
- API response parsing and malformed payload handling.
- Repository error mapping.
- Session-word persistence logic.

### Instrumented tests
- Permission grant/denial/revocation.
- Foreground service start/stop.
- Notification action handling.
- Audio capture lifecycle.
- Screen-off operation.
- Overlay permission fallback.
- Database migrations.

### Physical-device tests
- Screen-off recording after foreground start.
- 30-minute and 60-minute sessions.
- Battery drain and device temperature.
- Recognition accuracy and latency.
- Incoming call/audio route interruptions.
- Microphone privacy toggle.
- App process kill and service recovery.
- Network loss during lookup.

## 11. Proposed module/package boundaries

Antigravity may refine the exact package names, but preserve these logical boundaries:

- app: composition root, navigation, application configuration.
- core/model: shared domain models and typed results.
- core/database: Room entities, DAOs, migrations.
- core/network: dictionary HTTP client and DTOs.
- feature/session: session UI and use cases.
- feature/vocabulary: notebook, word detail, search.
- audio: capture abstraction and Android implementation.
- recognition: VAD, utterance segmentation, ASR adapters, model assets.
- dictionary: cache-first dictionary repository.
- service: microphone foreground service and notification actions.
- overlay: optional floating card implementation.

A single Gradle module may be preferable for the first implementation if multi-module setup adds complexity. Package boundaries are mandatory; Gradle module separation is not.

## 12. Decisions that must remain open until evidence exists

- Exact ASR model and model quantization.
- Whether VAD and ASR share sherpa-onnx runtime.
- Exact minSdk.
- Exact Compose/Gradle/AGP/Kotlin versions.
- Exact overlay implementation and Android version fallbacks.
- Whether a wake lock is required on the target device.
- Dictionary response schema and cache representation.
- Quantitative battery and latency acceptance thresholds.

Antigravity must not invent final values for these. It should present evidence, trade-offs, and a recommendation in the implementation plan.

## 13. Architecture acceptance gate

The architecture is ready for implementation planning when:
1. All core product requirements are represented in the component design.
2. Android microphone foreground-service restrictions are explicitly handled.
3. ASR/VAD evaluation is planned before committing to a model.
4. Dictionary access is free, cache-first, and failure-tolerant.
5. Screen-off and overlay/notification behaviours are distinct and realistic.
6. Privacy and battery requirements are testable.
7. Session lifecycle and error states are defined.
8. Data schema and migration strategy are proposed.
9. Antigravity has documented unresolved decisions rather than guessing.
10. ChatGPT explicitly approves the implementation-plan PR.

**No application implementation is authorized by this architecture document alone.**
