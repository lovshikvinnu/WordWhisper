# WordWhisper — Technical Risks Register

**Status:** Phase 0 — Architecture & Planning (documentation only; awaiting review and approval)

### Severity Scale
- **Critical:** Can block core product viability or violate privacy/Android compliance.
- **High:** Major UX, reliability, or cost/scope impact requiring early validation.
- **Medium:** Manageable impact with straightforward mitigation/fallback.
- **Low:** Minor polish or operational concern.

---

## Risk Summary Table

| ID | Risk Title | Prob. | Impact | Severity | Early Gate |
|---|---|---|---|---|---|
| **RISK-01** | Android 14/15/16 background microphone & FGS restrictions | High | Critical | **Critical** | M1 / M2 |
| **RISK-02** | Offline STT accuracy & ambient/false-trigger limits (no speaker ID, rare words, TV, nearby speakers) | High | High | **Critical** | M2 |
| **RISK-03** | Continuous-session battery drain & thermal load | Medium–High | High | **High** | M2 / M5 |
| **RISK-04** | OEM aggressive background process killing / Doze stalling | High | High | **High** | M2 / M5 |
| **RISK-05** | `dictionaryapi.dev` downtime, rate limits, 404 gaps & schema drift | Medium–High | Medium–High | **High** | M3 |
| **RISK-06** | Overlay permission friction, Android 12+ `HIDE_OVERLAY_WINDOWS` & lifecycle bugs | Medium | Medium | **Medium** | M4 |
| **RISK-07** | Uncalibrated / missing STT confidence scores causing false triggers | High | Medium–High | **High** | M2 / M3 |
| **RISK-08** | Device/audio compatibility (HALs, Bluetooth SCO, concurrent capture silencing) | Medium | High | **High** | M2 / M5 |
| **RISK-09** | Model size, RAM pressure & APK bloat on mid-range phones | Medium | Medium–High | **Medium** | M2 |
| **RISK-10** | Unintended audio retention, leak, or microphone left active on error | Low | Critical | **High** | M1 / M5 |
| **RISK-11** | Lock-screen privacy hiding definitions when screen is off | High | Low–Medium | **Medium** | M4 |
| **RISK-12** | Licensing & attribution gaps (model weights, Wiktionary CC BY-SA) | Low–Medium | High | **Medium** | M2 / M6 |
| **RISK-13** | ProGuard/R8 stripping JNI/ONNX/Kaldi or `kotlinx.serialization` classes | Medium | Medium | **Medium** | M6 |

---

## Detailed Risk Analysis & Mitigation Plans

### RISK-01 — Android Background Microphone & FGS Restrictions
- **Description:** Android 13–16 enforce strict while-in-use rules for `RECORD_AUDIO` and `foregroundServiceType="microphone"`: cannot start from background or `BOOT_COMPLETED`; Android 15 tightens `SYSTEM_ALERT_WINDOW` exemptions (does not bypass while-in-use mic rules anyway); `POST_NOTIFICATIONS` denial hides the drawer notification and disables screen-off result notifications (service remains discoverable in FGS Task Manager); stopping FGS on `PAUSED` prevents background notification-action resume.
- **Validation Plan:** Verify manifest, `startForeground()`, Stop-FGS-on-Pause / foreground-only Resume (ADR-014), `POST_NOTIFICATIONS` granted vs. denied behavior, Task Manager termination, and permission revocation on a physical Android 14/15/16 device during M1 and M2. *(Screen-off continuous capture remains unverified until executed on target hardware.)*
- **Mitigation:** Always start/resume sessions from a visible Activity; declare `FOREGROUND_SERVICE_MICROPHONE`; never register `BOOT_COMPLETED`; on Pause stop/release `AudioRecord`, stop the microphone FGS, and persist `PAUSED` (ADR-014); disclose `POST_NOTIFICATIONS`-denied reduced behavior pre-session; use `START_NOT_STICKY` so killed sessions never silently restart capture.
- **Fallback:** Keep any idle-microphone-FGS alternative strictly as an unapproved experiment requiring separate platform evidence and ADR approval.

### RISK-02 — Offline STT Accuracy, Ambient Speech & False-Trigger Limits
- **Description:** The core use case is speaking **unfamiliar** words — often rare, multi-syllable, or hesitantly pronounced — across diverse English accents in real rooms. Critically, **MVP does not verify speaker identity**: television/audio playback, nearby conversation, sentence fragments, or another person speaking an isolated word can produce a single-token transcription and trigger false lookups. Compact offline models cannot guarantee perfect intent detection.
- **Validation Plan:** M2 benchmark harness testing both `sherpa-onnx` and `Vosk` on common + rare literary words + accents **plus negative controls**: isolated words spoken by another person, ordinary sentences and fragments, TV/audio playback, nearby conversation, silence/environmental noise, and accidental speech.
- **Mitigation:** Conservative multi-gate acceptance policy (VAD segmentation, duration & endpoint stability, single lexical token, meaningful model-provided confidence where available, duplicate suppression); never use dictionary membership to silently autocorrect or validate recognition; fast manual search/correction UX.
- **Fallback:** If small models miss too many rare words, evaluate larger quantized ONNX models or checksum-verified optional local model tiers; disclose residual ambient-trigger limitations honestly to users.

### RISK-03 — Continuous-Session Battery Drain & Thermal Load
- **Description:** Keeping the microphone HAL, audio thread, and neural VAD/STT active for 30–60+ minutes with the screen off can cause significant battery drain and device warmth.
- **Validation Plan:** Measure real-device battery %, CPU %, and temperature delta over 30-min and 60-min screen-off sessions in M2 (engine comparison) and M5 (hardening). Compare VAD-gated vs. un-gated inference.
- **Mitigation:** Gatekeep STT strictly behind lightweight VAD (near-zero STT work during silence); release/stop `AudioRecord` completely on `PAUSED`; avoid `PARTIAL_WAKE_LOCK` by default (ADR-016); tune audio buffer sizes to prevent busy-wait spinning.
- **Fallback:** If drain exceeds acceptable levels, offer explicit session auto-pause after extended silence (opt-in, clearly disclosed) or switch to a lighter VAD/model variant.

### RISK-04 — OEM Aggressive Background Process Killing / Doze Stalling
- **Description:** Manufacturers (Xiaomi/HyperOS, Samsung/OneUI, OnePlus/ColorOS, Oppo, Vivo, Realme) apply aggressive task killers and adaptive battery rules beyond stock AOSP that may kill foreground services or silence audio threads during screen-off Doze.
- **Validation Plan:** Test 30–60 min screen-off sessions on the user's physical phone (and additional OEM devices if available) with screen locked, battery saver off and on.
- **Mitigation:** Strict foreground-service compliance; clear user guidance in Help/Settings if the OS restricts background activity (without dark patterns or demanding invasive permissions); graceful recovery & honest `ERROR`/interrupted state if killed.
- **Fallback:** Document verified device compatibility matrix honestly; surface an in-app notice directing users to Android's standard "Unrestricted" battery setting for WordWhisper if their OEM terminates sessions.

### RISK-05 — Free Dictionary API Reliability, Rate Limits, 404 Gaps & Schema Drift
- **Description:** `dictionaryapi.dev` is a free, community-run service with **no SLA**, potential outages, reported rate limits (~450 req/5 min/IP in third-party docs), missing rare/inflected words (`404`), and occasional incomplete/malformed fields.
- **Validation Plan:** Live-check endpoint behavior, edge cases (inflections, hyphenated words, missing words, non-English artifacts, missing `phonetic`/`example`), and HTTP headers in M3.1 before finalizing the adapter.
- **Mitigation:** Replaceable `DictionaryProvider` interface; cache-first Room persistence reduces repeat calls to zero; duplicate cooldown + strict single-word filter protect against bursts; respect `Retry-After`; bounded timeouts + size limits; **never fabricate definitions**; never cache failures.
- **Fallback:** Swap to an alternative free provider (e.g., `freedictionaryapi.com`) via a new adapter, or evaluate a bundled offline Wiktionary/WordNet lexicon post-MVP.

### RISK-06 — Overlay Limitations & Lifecycle Bugs
- **Description:** `SYSTEM_ALERT_WINDOW` requires manual redirection to System Settings (high drop-off). Android 12+ `HIDE_OVERLAY_WINDOWS` automatically hides overlays over banking/password apps. Hosting Compose inside a `Service` `WindowManager` risks lifecycle crashes and memory leaks; stale overlays can appear over lock screens.
- **Validation Plan:** Test overlay grant/deny/revoke, display rotation, screen turning off mid-30s-timer, rapid back-to-back words, and app-over-sensitive-screen behavior in M4.
- **Mitigation:** Make overlay completely optional with clean notification + in-app fallback; consider lightweight Android `View` card inside `WindowManager` (ADR-015); tear down overlay immediately on `ACTION_SCREEN_OFF`, `Stop`, and `onDestroy()`; never touch outside card bounds; never bypass `HIDE_OVERLAY_WINDOWS`.
- **Fallback:** Notification-first presentation remains 100% functional if user declines or OS blocks overlays.

### RISK-07 — Uncalibrated or Missing Confidence Scores
- **Description:** Some neural ASR models do not emit calibrated utterance confidence probabilities, and Kaldi/Vosk lattice confidences can be overconfident on wrong words or noise. Fixed arbitrary thresholds cause either missed words or noisy false-positive cards.
- **Validation Plan:** Plot/inspect score distributions on true positives vs. false positives (wrong words, ambient speech, noise) during M2 benchmarking.
- **Mitigation:** Make all thresholds **configurable parameters**, never hard-coded assumptions; model `confidence` as nullable (`Float?`); combine VAD probability, min/max speech duration, single-token validation, optional filler filter, and duplicate cooldown; never invent fake confidence scores.
- **Fallback:** When engine confidence is absent or unreliable, rely on conservative utterance-length/VAD gating plus manual correction UX.

### RISK-08 — Device & Audio Compatibility (Concurrent Capture, Bluetooth, HALs)
- **Description:** Phone calls, voice assistants, and meeting apps preempt or silence `AudioRecord`. Bluetooth headsets switch between A2DP and SCO with differing sample rates (8/16 kHz). Some devices restrict preferred `AudioSource` values or exhibit microphone gain variation.
- **Validation Plan:** Physical-device tests with incoming call, assistant trigger, media playback, wired/Bluetooth headset connect/disconnect, and differing speaking distances in M2/M5.
- **Mitigation:** Register `AudioRecordingCallback` before capture to detect `isClientSilenced()` and device changes; transition cleanly out of `LISTENING` when silenced; query supported sample rates / handle resampling if non-16 kHz hardware is encountered; handle `AudioRecord` init/read errors gracefully without crashing.
- **Fallback:** Pause capture cleanly on audio disruption and notify the user honestly rather than feeding silent zeros to STT.

### RISK-09 — Model Size, RAM Pressure & APK Bloat
- **Description:** Bundling native C++ runtimes (ONNX Runtime or Kaldi) plus English ASR & VAD models across multiple ABIs (`arm64-v8a`, `armeabi-v7a`) can push APK size and runtime RAM high, risking OOM kills on budget devices while in background.
- **Validation Plan:** Inspect APK analyzer output (per-ABI splits / App Bundle), model disk size, and peak PSS RAM during M2 benchmark.
- **Mitigation:** Prioritize `arm64-v8a` (verify `minSdk`/device target); prefer single integrated runtime (`sherpa-onnx` for both VAD and ASR) over dual runtimes; use quantized int8/fp16 models where accuracy passes M2; evaluate first-run verified download vs. bundled asset.
- **Fallback:** Offer Android App Bundle ABI splits and/or on-demand checksum-verified model download (free static official host, no custom backend).

### RISK-10 — Privacy / Audio Lifecycle Regression
- **Description:** A subtle coroutine cancellation bug, exception path, or `START_STICKY` default could leave `AudioRecord` active after Pause/Stop, crash with unclosed resources, or log sensitive transcripts.
- **Validation Plan:** Unit tests for state transitions/cancellation, non-blocking Pause/Stop under simulated hanging HTTP request, instrumented tests checking resource release, `logcat` audit on release builds, packet capture, and `adb shell` storage check (`PAC-01`–`PAC-10`).
- **Mitigation:** Centralize capture strictly in `ReadingSessionService` with `try/finally` resource cleanup; decouple dictionary networking into the Session Coordinator scope so pending HTTP calls cannot block Pause/Stop; enforce `START_NOT_STICKY`; disable transcript logging in release builds; require PR diff checklist verification.
- **Fallback:** Immediate release blocker — no milestone passes Gate G5/G6 with an open `PAC-*` failure.

### RISK-11 — Lock-Screen Privacy Hiding Meanings
- **Description:** Users who configure Android to hide sensitive notification content on the lock screen will not see the definition under `VISIBILITY_PRIVATE` until unlocking.
- **Validation Plan:** Verify notification appearance on a PIN-locked device under default, "Hide sensitive content", and "Show all content" OS settings in M4.
- **Mitigation:** Provide clear in-app setting explanation allowing user to choose between private default (word shown or hidden per OS) and opt-in public lock-screen visibility; never bypass OS lock-screen security.
- **Fallback:** Unlocking phone immediately shows the full meaning in notification or notebook.

### RISK-12 — Licensing & Attribution Gaps
- **Description:** While `sherpa-onnx`, `Vosk`, and `Silero VAD` use permissive licenses (Apache 2.0 / MIT), **individual ASR model weights** may carry distinct terms, and Wiktionary-derived dictionary data (`dictionaryapi.dev`) requires **CC BY-SA** attribution.
- **Validation Plan:** Audit exact license text of every selected dependency, model weight archive, and dictionary provider during M2, M3, and M6.
- **Mitigation:** Maintain a license & checksum manifest; include open-source licenses + Wiktionary/provider attribution screen inside the app.
- **Fallback:** Reject any model or source with incompatible/ambiguous licensing prior to shipping.

### RISK-13 — Release Build Shrinking (R8 / ProGuard)
- **Description:** R8 minification in release builds can strip JNI callbacks, ONNX/Kaldi wrapper classes, Room entities, or `kotlinx.serialization` serializers, causing runtime-only crashes.
- **Validation Plan:** Test a minified release-variant build (with R8 enabled) on a physical device during M5/M6, not just debug builds.
- **Mitigation:** Add explicit keep rules verified against each library's official Android integration docs; run smoke tests on release APK.
- **Fallback:** Temporarily scope keep rules tightly (never disable shrinking blindly without documenting APK impact).
