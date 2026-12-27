# WordWhisper

An offline-first, hands-free Android vocabulary companion built with Kotlin, Jetpack Compose, Room, and on-device speech recognition. Start a reading session, speak an unfamiliar English word aloud, and see its definition immediately—in the app, as a non-focusable floating card over your reader, or as a silent lock-screen notification.

## Key Features

- **Hands-free offline speech pipeline:** `AudioRecord` (16 kHz mono PCM16) → 320 ms real pre-roll ring buffer → Silero VAD → `sherpa-onnx` offline ASR (NeMo Parakeet `tdt_ctc_110m-en` int8 default, with Whisper `base.en` / `tiny.en` fallbacks) → `SpokenWordFilter` (stop words, possessive guard, optional `"meaning "` trigger prefix for noisy rooms, 5 s debounce).
- **100% offline dictionary + smart fallbacks:**
  1. Room `cached_definitions` hit (**Cached**)
  2. Bundled Open English WordNet SQLite DB (**Offline dictionary** — 84,706 words, works in airplane mode with zero timeout delay)
  3. Optional keyless Free Dictionary API enrichment when validated internet is available (**Fetched online** — `https://api.dictionaryapi.dev/api/v2/entries/en/{word}`, retry on 5xx, silent offline fallback on error)
  4. Pure-Kotlin `Lemmatizer` + offline phonetic/Levenshtein `FuzzyWordMatcher` (172,704-word wordlist) with `"Heard:"` notes and `"Did you mean?"` chips
- **Flexible display routing:**
  - **In-app** `VocabularyCard` when WordWhisper is open
  - **Floating overlay card** (`TYPE_APPLICATION_OVERLAY`, non-focusable, swipe-to-dismiss, Save/Close, 30 s auto-dismiss progress bar) when another app is open
  - **Silent lock-screen notification** (`IMPORTANCE_LOW`, `VISIBILITY_PUBLIC`, quick **Save** action) when the screen is off or overlay permission is unavailable
- **Saved Vocabulary, History & Export:**
  - Searchable saved words list with one-tap **Export CSV** (RFC 4180 / Anki-compatible) and **Export MD** via Storage Access Framework (no storage permissions required)
  - Automatic reading session history grouped by date (`reading_sessions` + `session_words`, Room schema v2 with non-destructive `MIGRATION_1_2`)

## Architecture & $0 Stack

- **Language / UI:** Kotlin 2.1.20, Jetpack Compose (Material 3), Navigation Compose, manual `AppContainer` constructor DI
- **Target:** `compileSdk 35`, `targetSdk 35`, `minSdk 26`, default `arm64-v8a` ABI split (overridable via `-PtargetAbis=arm64-v8a,x86_64`)
- **Offline ASR / VAD:** `sherpa-onnx` v2.0.4 Android AAR (Apache 2.0) + Silero VAD + NeMo Parakeet CTC/TDT int8
- **Offline Dictionary:** Open English WordNet 2025+ (CC BY 4.0 + WordNet 3.1 notice — see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md))
- **Online Enrichment:** Keyless Free Dictionary API (`OkHttp` + `kotlinx.serialization`) — zero paid APIs, zero API keys
- **Persistence:** Room 2.7.0 (`cached_definitions`, `saved_words`, `reading_sessions`, `session_words`) + `SharedPreferences` for display/trigger toggles

## Privacy Guarantees

- **Zero audio persistence or upload:** All PCM audio stays strictly in memory on-device; nothing is written to disk or sent over the network.
- **No cloud STT:** Never uses Android's built-in `SpeechRecognizer`.
- **Microphone released immediately:** `AudioRecord` is stopped and released on Pause, Stop, Error, and service teardown.
- **Zero telemetry or analytics:** Transcript/word logs are strictly gated behind `BuildConfig.DEBUG`.
- **No silent screen wake:** Lock-screen definition notifications use `IMPORTANCE_LOW` with no sound, vibration, or wake-lock.

## Setup (Local Model & Dictionary Assets)

Large binary assets are intentionally gitignored. Run these scripts once before building an APK:

```powershell
# 1. Download Silero VAD + NeMo Parakeet CTC/TDT int8 (~99 MB)
#    Optional variants: -Model base.en | -Model tiny.en
powershell -ExecutionPolicy Bypass -File scripts\download_models.ps1

# 2. Build the bundled offline Open English WordNet SQLite DB (~8 MB)
python scripts\build_offline_dict.py
```

## Build & Test Commands

```powershell
# Run all JVM unit tests
.\gradlew.bat testDebugUnitTest --no-daemon

# Build arm64-v8a debug APK
.\gradlew.bat assembleDebug --no-daemon

# Build minified, resource-shrunk arm64-v8a release APK (unsigned)
.\gradlew.bat assembleRelease --no-daemon

# Optional: include additional ABIs (e.g. for x86_64 emulators)
.\gradlew.bat assembleDebug -PtargetAbis=arm64-v8a,x86_64 --no-daemon
```
