# Contributing to WordWhisper

Thank you for your interest in WordWhisper! WordWhisper is an offline-first, hands-free Android vocabulary companion built with Kotlin, Jetpack Compose, Room, and on-device speech recognition (`sherpa-onnx` + Silero VAD).

This repository is **source-available under the [PolyForm Noncommercial License 1.0.0](LICENSE)** (not OSI-approved open source). All third-party models, datasets, and libraries retain their own separate licenses—see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

---

## Reporting Bugs & Suggesting Features

Before opening a new issue, please search existing issues to avoid duplicates.

- **Bug reports:** Include your Android version, device model/ABI (e.g., `arm64-v8a`), active ASR model (`parakeet`, `base.en`, or `tiny.en`), steps to reproduce, expected vs. actual behavior, and relevant Logcat output (only if comfortable sharing—debug logs may contain recognized words).
- **Feature suggestions:** Explain the reading workflow problem you're solving and keep offline-first and privacy-first constraints in mind.

---

## Submitting Pull Requests

1. Fork the repository and create a descriptive feature branch off the active integration branch (never push directly to `main`).
2. Keep changes focused and minimal—avoid unrelated refactors or formatting churn.
3. Follow the existing Clean Architecture layers (`data/`, `domain/`, `ui/`, `service/`) and manual `AppContainer` constructor DI.
4. Do **not** commit large binary assets (`*.onnx`, `*.aar`, `*.apk`, `offline_dict.db`), keystores, secrets, or `local.properties`.
5. Run checks before opening your PR:
   ```powershell
   .\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
   ```
   For changes affecting JNI, serialization, Room, or release configs, also verify:
   ```powershell
   .\gradlew.bat assembleRelease --no-daemon
   ```
6. Open a pull request describing what changed, why, and how you tested it (including device/emulator results if applicable).

---

## Code Quality & Testing Expectations

- Add or update JVM unit tests under `app/src/test/` for domain logic, audio filtering/pipeline behavior, repositories, and ViewModels.
- Aim for zero Kotlin compiler warnings and zero R8 missing-class issues.
- If modifying Room entities, bump the database schema version, provide an explicit non-destructive `Migration`, and commit the updated schema JSON under `app/schemas/` (do not use `fallbackToDestructiveMigration`).
- Keep `ACTION_RESUME` in `ReadingSessionService` safe for Android 14/15/16 (update the existing foreground notification via `NotificationManager.notify()` instead of re-invoking `startForeground(..., MICROPHONE)` from the background).

---

## Privacy & Offline-First Requirements

All contributions **must** preserve WordWhisper's core design rules (see [PRIVACY.md](PRIVACY.md)):

- **No cloud speech recognition or mandatory backend:** Never introduce Android's cloud `SpeechRecognizer`, paid APIs, API keys, or required servers.
- **No raw audio storage or uploads:** PCM audio must remain strictly in memory on-device. Never write audio/WAV files to disk or transmit audio over the network.
- **No hidden microphone usage or unauthorized data access:** Audio capture is permitted only during an explicit user-started reading session, and `AudioRecord` must be stopped and released immediately on Pause, Stop, Error, and teardown.
- **No telemetry or analytics:** Do not add tracking SDKs, crash reporters, or advertising identifiers. Keep any transcript/word logs gated behind `BuildConfig.DEBUG`.

---

## Licensing of Contributions

By submitting a pull request or other contribution to WordWhisper, you agree to submit it under the project's applicable license terms ([PolyForm Noncommercial License 1.0.0](LICENSE)). Please do not submit third-party code, models, or datasets unless their licenses are compatible and properly attributed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
