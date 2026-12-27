# Privacy Policy — WordWhisper

WordWhisper is designed to be **offline-first and private by default**.

## Audio & Microphone Data
- Microphone access (`RECORD_AUDIO`) is used **only** during an active reading session started explicitly by you.
- All PCM audio is processed **strictly in memory on your device** using Silero VAD and `sherpa-onnx` offline speech recognition.
- **No raw audio, WAV files, or voice recordings are ever written to disk, logged, or uploaded anywhere.**
- WordWhisper **never** uses Android's cloud `SpeechRecognizer` or any paid/third-party speech-to-text API.
- `AudioRecord` is stopped and released immediately when you pause, stop, or exit a session, or when an error occurs.

## Network Usage
- Dictionary lookups check your local Room cache and bundled Open English WordNet database first and work completely offline (including in airplane mode).
- Only when Android reports a validated internet connection does WordWhisper optionally query the keyless [Free Dictionary API](https://dictionaryapi.dev/) with the **text of a single English word** (no user identifiers, no API keys, no audio, no sentences) to fetch richer phonetics and examples.

## Local Storage
- Cached definitions, saved words, reading session history, and display preferences are stored **exclusively on your device** in Room SQLite and `SharedPreferences` (Android cloud backup is disabled via `android:allowBackup="false"` and `data_extraction_rules.xml`).
- WordWhisper does not collect analytics, telemetry, advertising identifiers, or crash reports.

## Debug Logging
- Transcript and word-resolution logs (`raw=`, `accepted=`, `rejected=`, `route word=`, overlay word) are gated behind `BuildConfig.DEBUG` and are disabled in release builds.

## Permissions Used
- `RECORD_AUDIO` — on-device listening during an active reading session.
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MICROPHONE` — keeps the reading session active while you switch to Kindle, PDF readers, or lock the screen, with a persistent Pause/Stop notification.
- `POST_NOTIFICATIONS` — displays the reading session indicator and optional silent lock-screen definition notifications.
- `SYSTEM_ALERT_WINDOW` — optional; displays the non-focusable floating Vocabulary Card over other apps.
- `INTERNET` / `ACCESS_NETWORK_STATE` — optional text-only word enrichment from the keyless Free Dictionary API when online.
