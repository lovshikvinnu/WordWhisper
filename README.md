# WordWhisper

**An offline-first, hands-free Android vocabulary companion.** Read a physical book, Kindle, or PDF—say an unfamiliar word aloud—and see its definition immediately without breaking your flow.

![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026–35)-334173?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.20-2A6F6B?style=flat-square&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-334173?style=flat-square)
![Offline First](https://img.shields.io/badge/Offline--First-100%25%20On--Device%20STT-2A6F6B?style=flat-square)
![API Cost](https://img.shields.io/badge/Paid%20APIs-%240%20%2F%20Zero%20Keys-5D6472?style=flat-square)

---

## Why WordWhisper?

Stopping mid-chapter to pick up your phone, unlock it, open a browser, and type a word ruins immersion. WordWhisper listens locally during an explicit reading session, resolves words even in **airplane mode**, and displays definitions wherever you are reading:

- **In-app** — calm, literary `VocabularyCard` with serif headwords and smooth animations
- **Over other apps** — non-focusable floating overlay card over Kindle, PDFs, or browsers (swipe-to-dismiss, Save toggle, 30 s auto-dismiss progress bar)
- **Screen off** — silent `VISIBILITY_PUBLIC` lock-screen notification with a quick **Save** action (no sound, no vibration, never wakes the screen)

---

## Screenshots

*Captured from a physical Android 16 (`arm64-v8a`) device running WordWhisper v1.0.0.*

| Reading | Saved Vocabulary | History | Settings |
| :---: | :---: | :---: | :---: |
| ![Reading Session screen showing ephemeral definition](assets/screenshots/home.png) | ![Saved Vocabulary screen with five saved words](assets/screenshots/saved-vocabulary.png) | ![Reading Session History screen with expanded session](assets/screenshots/reading-history.png) | ![Settings screen showing display, voice, and export controls](assets/screenshots/settings.png) |
| Minimal reading hub with listening control, pill search, and serif definition card. | Searchable saved words with one-tap CSV/Markdown export in the top bar. | Date-grouped reading sessions with expandable word lists and quick save toggles. | Overlay permission, display toggles, noisy-room trigger prefix, and export options. |

---

## How It Works

```mermaid
flowchart LR
    A[AudioRecord<br/>16 kHz PCM16] --> B[320 ms Pre-Roll<br/>Ring Buffer]
    B --> C[Silero VAD<br/>512-sample chunks]
    C --> D[sherpa-onnx<br/>Parakeet CTC / Whisper]
    D --> E[SpokenWordFilter<br/>Stop words · Prefix · Debounce]
    E --> F[FuzzyWordMatcher<br/>& Lemmatizer]
    F --> G[(Room Cache<br/>v2)]
    G -->|miss| H[(Offline WordNet<br/>84,706 words)]
    H -.->|optional online enrich| I[Free Dictionary API]
    H --> J{Display Router}
    G --> J
    I --> J
    J --> K[In-App Card]
    J --> L[Floating Overlay]
    J --> M[Lock-Screen Notification]
```

### Lookup Order
1. **Room `cached_definitions`** — instant local cache hit (`Cached`).
2. **Bundled Open English WordNet DB** — instant offline hit (`Offline dictionary`), works in airplane mode with zero timeout delay.
3. **Optional Free Dictionary API enrichment** — only attempted when Android reports a validated internet connection (`NET_CAPABILITY_VALIDATED`). On success, caches in Room (`Fetched online`); on 404/5xx/offline, falls back silently to the offline entry.
4. **`Lemmatizer` + `FuzzyWordMatcher`** — resolves inflections (`ephemerally` → `ephemeral`) and close phonetic approximations (`plegmatic` → `phlegmatic`, `rrend vose` → `rendezvous`) with `"Heard:"` notes and clickable `"Did you mean?"` chips.

---

## Key Features

- **Hands-free offline listening** — NeMo Parakeet `tdt_ctc_110m-en` (int8) default with Whisper `base.en` / `tiny.en` fallbacks and real 320 ms pre-roll so soft leading consonants aren't clipped.
- **Noisy-room trigger mode** — optional live toggle requiring a `"meaning "` prefix (`"meaning ephemeral"`).
- **Dedicated Settings screen** — overlay permission status & one-tap grant, floating card / lock-screen toggles, noisy-room trigger switch, offline resource status, and export actions.
- **Saved Vocabulary & Export** — searchable list with one-tap **Export CSV (Anki)** (RFC 4180 escaping) and **Export Markdown** via Storage Access Framework (no broad storage permissions).
- **Reading Session History** — Room schema v2 (`reading_sessions` + `session_words`, non-destructive `MIGRATION_1_2`) grouping sessions by date with expandable word lists and quick Save toggles.
- **Custom adaptive icon** — minimalist open-book & whisper-wave icon with Android 13+ themed monochrome layer.

---

## Privacy & Offline Guarantees

| Guarantee | Implementation |
| --- | --- |
| **No audio saved or uploaded** | All PCM audio stays strictly in memory; zero disk writes or audio uploads. |
| **No cloud STT** | Never uses Android's `SpeechRecognizer`. |
| **Immediate mic release** | `AudioRecord` is stopped & released immediately on Pause, Stop, Error, and teardown. |
| **Zero telemetry or analytics** | No SDKs, tracking, ads, or crash reporters. |
| **Zero transcript logs in release** | Every word/transcript `Log.d` is gated behind `BuildConfig.DEBUG`. |
| **Silent lock-screen alerts** | `IMPORTANCE_LOW` channel; no sound, vibration, or wake-locks. |

See [PRIVACY.md](PRIVACY.md) for the full privacy statement.

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| **Language & UI** | Kotlin 2.1.20, Jetpack Compose (Material 3), Navigation Compose |
| **Architecture** | MVVM + Clean Architecture (`data/`, `domain/`, `ui/`, `service/`), manual `AppContainer` DI |
| **Speech & VAD** | `sherpa-onnx` v2.0.4 Android AAR (Apache 2.0), Silero VAD, NeMo Parakeet CTC/TDT int8 |
| **Offline Dictionary** | Open English WordNet 2025+ (CC BY 4.0 + WordNet 3.1), 84,706 single-word entries |
| **Fuzzy Matching** | Pure-Kotlin Soundex + phonetic-key + Levenshtein over 172,704 words (MIT `FrequencyWords` + PD `enable1`) |
| **Online Enrichment** | Keyless Free Dictionary API (`OkHttp` + `kotlinx.serialization`) — **$0, no API keys** |
| **Persistence** | Room 2.7.0 (SQLite v2 with `MIGRATION_1_2`) + `SharedPreferences` |
| **Android Target** | `compileSdk 35`, `targetSdk 35`, `minSdk 26`, default `arm64-v8a` ABI split, R8 minified release |

---

## Download & Install

> **Source-only release:** There is currently **no prebuilt APK** attached to the [WordWhisper v1.0.0 release](https://github.com/lovshikvinnu/WordWhisper/releases/tag/v1.0.0). A signed, publicly distributable APK will be considered separately after third-party binary redistribution verification and release signing are completed.

To install WordWhisper on an Android phone (**Android 8.0+ / API 26+**, `arm64-v8a`) right now, build it locally from source:

1. **Get the source code** — download the source archive from the [v1.0.0 release page](https://github.com/lovshikvinnu/WordWhisper/releases/tag/v1.0.0) or clone the repository:
   ```powershell
   git clone https://github.com/lovshikvinnu/WordWhisper.git
   cd WordWhisper
   ```
2. **Download the offline models and build the dictionary** (see prerequisites in [Setup & Build](#setup--build)):
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\download_models.ps1
   python scripts\build_offline_dict.py
   ```
3. **Build the debug APK:**
   ```powershell
   .\gradlew.bat assembleDebug --no-daemon
   ```
   The APK is created at `app\build\outputs\apk\debug\app-arm64-v8a-debug.apk`.
4. **Install on your phone:**
   - **Via USB (`adb`):** enable USB debugging on your phone, connect it, and run:
     ```powershell
     adb install -r app\build\outputs\apk\debug\app-arm64-v8a-debug.apk
     ```
   - **Via file transfer:** copy `app-arm64-v8a-debug.apk` to your phone, open it, and allow installing apps from your file manager when prompted.
   - **Via Android Studio:** open the folder after Step 2, select your device or emulator, and click **Run**.

After launching, tap the microphone button to grant microphone access (and optional notifications). To enable floating cards over Kindle/PDF apps, open **Settings → Display** and tap **Grant Overlay Permission**.

---

## Setup & Build

**Prerequisites:**
- JDK 17 and Android SDK (API 35)
- **Windows PowerShell** (or `pwsh`) with `tar` available on `PATH` (built into Windows 10/11) for `scripts/download_models.ps1` *(no `.sh` equivalent is provided yet for macOS/Linux)*
- **Python 3** (standard library only; no `pip install` required) for `scripts/build_offline_dict.py`
- Internet access to download the model and dictionary assets from GitHub Releases

Large binary assets are intentionally gitignored. Run both setup scripts once before building:

```powershell
# 1. Download Silero VAD + NeMo Parakeet CTC/TDT int8 (~99 MB)
#    Optional fallback models: -Model base.en | -Model tiny.en
powershell -ExecutionPolicy Bypass -File scripts\download_models.ps1

# 2. Build the bundled offline Open English WordNet SQLite DB (~8 MB)
python scripts\build_offline_dict.py
```

Build and verify:

```powershell
# Run JVM unit tests (55 tests)
.\gradlew.bat testDebugUnitTest --no-daemon

# Build arm64-v8a debug APK
.\gradlew.bat assembleDebug --no-daemon

# Build R8-minified, resource-shrunk arm64-v8a release APK (unsigned)
.\gradlew.bat assembleRelease --no-daemon

# Optional: include additional ABIs (e.g., for x86_64 emulators)
.\gradlew.bat assembleDebug -PtargetAbis=arm64-v8a,x86_64 --no-daemon
```

> **Note:** `assembleRelease` produces an **unsigned** APK (`app-arm64-v8a-release-unsigned.apk`). No release keystore is configured in this repository.

---

## Project Structure

```text
app/src/main/java/com/wordwhisper/
├── data/
│   ├── local/        # Room v2 DB (MIGRATION_1_2), DisplayPreferences, SqliteOfflineDictionary
│   ├── remote/       # Keyless Free Dictionary API client (OkHttp + 5xx retry)
│   └── repository/   # Cache-first / offline-first Dictionary & SessionHistory repos
├── di/               # Manual AppContainer constructor injection
├── domain/
│   ├── model/        # WordDefinition, SavedWord, SessionState, ReadingSessionHistory
│   ├── repository/   # Repository contracts
│   ├── usecase/      # Lookup, Save, Remove, Observe use cases
│   └── util/         # FuzzyWordMatcher, Lemmatizer, VocabExporter
├── service/
│   ├── audio/        # AudioEngineContracts, AudioPipelineProcessor, SherpaAudioEngines, SpokenWordFilter
│   ├── display/      # DefinitionDisplayRouter
│   ├── notification/ # DefinitionNotificationHelper, SaveWordActionReceiver
│   ├── overlay/      # FloatingCardOverlayManager, OverlayViewTreeOwner
│   ├── ReadingSessionController.kt
│   └── ReadingSessionService.kt
└── ui/
    ├── history/      # Reading History tab (date-grouped, expandable)
    ├── navigation/   # Bottom navigation + Settings push route
    ├── saved/        # Saved Vocabulary tab + Export menu
    ├── session/      # Minimal Reading screen + pulsing hero mic + VocabularyCard
    ├── settings/     # Dedicated Settings screen
    └── theme/        # Calm literary color palette & serif headword typography
```

---

## License

WordWhisper's original source code is **source-available under the [PolyForm Noncommercial License 1.0.0](LICENSE)** (not OSI-approved open-source software). You may view, modify, improve, and contribute to the project for non-commercial purposes under those terms; commercial use requires separate permission from the project owner.

Third-party models, datasets, and libraries retain their own separate licenses and are **not** governed by WordWhisper's license. See:
- [LICENSE](LICENSE) — PolyForm Noncommercial License 1.0.0
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) — third-party attributions and license notices
- [CONTRIBUTING.md](CONTRIBUTING.md) — contribution guidelines and privacy/offline requirements
- [PRIVACY.md](PRIVACY.md) — privacy statement

## Third-Party Credits

WordWhisper relies on third-party software, models, and datasets with zero paid APIs:
- [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0) & Silero VAD (MIT upstream)
- NVIDIA `parakeet-tdt_ctc-110m` (CC BY 4.0) & OpenAI Whisper fallbacks (MIT)
- Open English WordNet 2025+ (CC BY 4.0) & Princeton WordNet 3.1
- [hermitdave/FrequencyWords](https://github.com/hermitdave/FrequencyWords) (MIT) & `enable1` (public domain — see manual verification note in `THIRD_PARTY_NOTICES.md`)
- [Free Dictionary API](https://dictionaryapi.dev/) (keyless external enrichment service)

Full licenses and verification notes are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
