# WordWhisper — Security and Privacy

**Status:** Phase 0 — Architecture & Planning (documentation only; awaiting review and approval)  
**Baseline Alignment:** Enforces ADR-002 (on-device STT), ADR-005 (explicit mic FGS), ADR-008 (no raw audio persistence), ADR-009 (no backend/analytics/paid APIs).

---

## 1. Privacy Design Principles

1. **On-device speech processing:** All voice activity detection and speech-to-text inference occur locally. Microphone audio never leaves the device.
2. **Zero raw audio retention by default:** PCM audio exists strictly inside short-lived in-memory buffers and is discarded/cleared as soon as an utterance completes, times out, or the session pauses/stops.
3. **Explicit & visible capture:** No hidden recording, no boot-time auto-start, no background-initiated microphone capture. Users always see an active-microphone indicator (OS green dot + ongoing notification + in-app indicator).
4. **Minimal network exposure:** Outbound HTTPS requests occur only for uncached single English words requiring dictionary lookup — never for audio, transcripts of background chatter, user identifiers, or telemetry.
5. **Least privilege:** Request only permissions strictly required for approved features.
6. **Zero tracking:** No analytics SDKs, crash-reporting trackers, advertising IDs, cookies, accounts, or device fingerprinting.

---

## 2. Permissions Inventory

### Required / Core Permissions (future implementation only — not yet declared)

| Permission | Type | Why Needed | When Requested | Fallback if Denied |
|---|---|---|---|---|
| `RECORD_AUDIO` | Runtime (dangerous, while-in-use) | Capture PCM audio during a user-started reading session. | In-context after plain-language privacy explanation when starting a session. | Session cannot start; no crash; manual typed lookup remains possible (pending PQ-05). |
| `FOREGROUND_SERVICE` | Normal (manifest) | Run the visible reading-session foreground service. | Install time (manifest). | N/A |
| `FOREGROUND_SERVICE_MICROPHONE` | Normal (manifest, API 34+) | Declare `microphone` foreground service type per Android 14+ rules. | Install time (manifest). | N/A |
| `INTERNET` | Normal (manifest) | Query the free dictionary HTTPS API for uncached words (and optional verified model download if chosen in M2). | Install time (manifest). | App operates offline with cached/saved vocabulary. |
| `ACCESS_NETWORK_STATE` | Normal (manifest) | Detect offline state before making dictionary requests so users see immediate offline status. | Install time (manifest). | Attempt bounded-timeout lookup and report failure cleanly. |

### Conditional / Optional Permissions

| Permission | Type | Why Needed | When Requested | Fallback if Denied |
|---|---|---|---|---|
| `POST_NOTIFICATIONS` | Runtime (API 33+) | Controls notification-drawer visibility for the ongoing session notice and availability of word-result notifications (including screen-off results). Does **not** prevent calling `startForeground()`, and active FGS remains discoverable/stoppable in Android's system Task Manager. | In-context during setup / before first session on Android 13+. | Pre-session disclosure explains reduced experience. Ongoing FGS notice is hidden from drawer (still visible in Task Manager); **word-result notifications (including screen-off) are unavailable**; results are saved locally for viewing when user next opens app. Screen-on overlay works independently if separately granted. |
| `SYSTEM_ALERT_WINDOW` | Special access (Settings toggle) | Display floating vocabulary card over other apps while the screen is on. | Optional, in-context with Settings redirect (`ACTION_MANAGE_OVERLAY_PERMISSION`). | Use in-app card (when visible) and silent word-result notification otherwise. |

### Explicitly Prohibited Permissions

WordWhisper **must not** declare or request:
- `RECEIVE_BOOT_COMPLETED` (no auto-start after reboot)
- `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`
- `READ_CONTACTS` / `WRITE_CONTACTS`
- `CAMERA`
- `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE` / media permissions
- `READ_CALL_LOG` / `READ_PHONE_STATE` / `READ_SMS`
- `USE_FULL_SCREEN_INTENT` (must not wake the screen for definitions)
- `WAKE_LOCK` — prohibited **unless** device testing proves necessary and ADR-016 is formally revised and approved
- Advertising ID (`com.google.android.gms.permission.AD_ID`)

---

## 3. Audio Handling & Buffer Lifecycle

| Stage | Storage Location | Retention | Clearing / Disposal |
|---|---|---|---|
| Raw PCM frames from `AudioRecord` | Volatile RAM ring/frame buffer | Fractions of a second (pre-roll + current frame) | Overwritten continuously; zeroed/released on Pause, Stop, error, or service destroy. |
| Segmented utterance buffer | Volatile RAM array | Duration of single isolated word + STT decode window (seconds) | Discarded immediately after STT finishes or segment exceeds `maxUtteranceDurationMs` / is rejected. |
| Recognized transcript | RAM (`RecognitionResult`) | Until validation/lookup completes | Only **accepted** single words proceed to dictionary lookup and `SessionWord` history; rejected multi-word/low-confidence transcripts are **not** persisted or logged in release builds. |
| Raw audio on disk | **None** | **0 seconds** | Never written to app files, cache, external storage, or SQLite blobs. |
| Raw audio over network | **None** | **Never transmitted** | No audio upload path exists in the network layer. |

> **Logging invariant:** Release builds must never log recognized transcripts, ambient text, or audio buffer contents to `logcat`. Diagnostic logs may record only non-content operational states (e.g., state transitions, error enums, latency numbers).

---

## 4. Data Storage & Backup Considerations

- **Local Room/SQLite database:** Stored in app-private internal storage (`context.getDatabasePath(...)`). Logically separated into three independent concepts (see [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md) Section 7 and ADR-013):
  - **Dictionary cache** (reusable fetched definitions, phonetics text, examples, synonyms, source attribution, timestamps).
  - **Saved vocabulary** (words explicitly bookmarked by the user for offline review).
  - **Session history** (`ReadingSession` metadata + `SessionWord` recognition/lookup events; never owns reusable definitions).
- **No encryption overkill claims:** Standard Android app-private sandbox + OS full-disk/file-based encryption applies. Do not claim custom cryptographic hardening unless implemented and verified.
- **Android Auto Backup (`allowBackup`):** Review in M1 planning — decide whether to disable automatic cloud backup of reading history (`android:allowBackup="false"` or explicit `dataExtractionRules`) so vocabulary history is not unexpectedly synced off-device without user consent. *(Flagged for M1 planning decision.)*
- **User data control:** Provide an explicit in-app option (planned in UX milestone) to delete individual words, clear session history, or wipe cached dictionary entries.
- **No raw audio cache or temp files:** Verify via file-system inspection that `filesDir` and `cacheDir` contain zero `.pcm`, `.wav`, or audio dump files (only verified read-only model assets, if downloaded).
- **Model asset integrity:** Every local speech model must record its official source URL, version, license, size, and **SHA-256 checksum**. Verify checksum before loading any downloaded/extracted model; never fetch executable code or model binaries from untrusted mirrors.

---

## 5. Network Boundaries

- **Permitted outbound endpoint (MVP):**
  - `GET https://api.dictionaryapi.dev/api/v2/entries/en/<normalizedWord>` (or an approved replacement implementing `DictionaryProvider`).
- **Transport security:** HTTPS / TLS only. Disable cleartext HTTP (`android:usesCleartextTraffic="false"`).
- **Request hygiene:**
  - URL-encode `<normalizedWord>` safely; validate it matches single-word lexical constraints before constructing the request URL (prevents path traversal / malformed URL injection).
  - Send no Authorization header, cookies, device ID, advertising ID, session ID, or custom tracking headers.
  - Bounded connect/read timeouts; bounded maximum response payload size (protects against oversized/malicious responses causing OOM).
  - Do **not** auto-fetch linked phonetic `audio` URLs returned inside dictionary JSON (silent app; avoids unnecessary third-party requests and IP exposure).
- **Response handling:** Parse strictly with defensive JSON deserialization. Treat API text strictly as **plain text** (never render raw HTML / `WebView` from dictionary responses).
- **No secrets in repo or APK:** No API keys, OAuth tokens, or signing secrets stored in code or assets.

---

## 6. Threat Considerations

| ID | Threat / Risk | Vector / Trigger | Impact | Mitigation | Residual Risk |
|---|---|---|---|---|---|
| **TH-01** | Unintended / covert microphone capture | Bug leaves `AudioRecord` open on Pause, Stop, error, or background kill | Severe privacy breach | Single FGS lifecycle owner; synchronous `AudioRecord.stop()` on Pause/Stop; `START_NOT_STICKY`; OS green mic dot + ongoing notification; automated lifecycle tests | Low (verified on device) |
| **TH-02** | Ambient conversation / speaker leakage via network | Multi-word speech, TV, or another speaker's single word sent to dictionary API | High privacy breach | Local VAD + duration/endpoint stability + strict single-token validator + meaningful confidence gate + duplicate suppression before any network call; zero audio upload. **Known limit:** MVP has no speaker ID verification; an isolated ambient word may still trigger a lookup if online. | Low–Medium (honestly disclosed; measured via M2 negative controls) |
| **TH-03** | Malicious / corrupted dictionary JSON | Compromised API, MITM, or upstream schema breakage | App crash, DoS, XSS-like injection | HTTPS-only, cleartext disabled, response size cap, strict JSON parser, plain-text rendering only (no `WebView`), no definition fabrication | Low |
| **TH-04** | Supply-chain risk in speech model / SDK | Compromised download mirror or unverified binary | Code/data compromise or license violation | Official sources only, pinned versions, SHA-256 checksum verification, documented licenses (Apache 2.0 / MIT / model weights) | Low |
| **TH-05** | Sensitive info visible on lock screen | User looks up private/embarrassing word while screen is locked | Medium privacy | Default word-result notification uses `VISIBILITY_PRIVATE` on secure lock screens (configurable if user opts in to public lock-screen meanings) | Low (controlled by user OS settings) |
| **TH-06** | Overlay abuse / tapjacking perception | Poorly bounded `TYPE_APPLICATION_OVERLAY` blocks system UI or banking apps | Trust/security issue | Compact non-blocking layout outside card bounds; auto-dismiss in 30s; respect Android 12+ `HIDE_OVERLAY_WINDOWS` without workarounds | Low |
| **TH-07** | IP metadata exposure to free dictionary API | Lookup timestamps & words reveal reading vocabulary to API host / ISP | Low–Medium privacy | Cache-first lookup minimizes outbound requests; duplicate cooldown; no user identifiers attached; disclosed clearly in app privacy explanation | Inherent to online lookup (documented honestly) |
| **TH-08** | Accidental sensitive logging | Debug `logcat` prints transcripts or dictionary queries in production | Medium privacy | Strip/guard transcript logging in release builds; code review check on PRs | Low |

---

## 7. User Transparency & Disclosures

Before requesting `RECORD_AUDIO`, the onboarding/permission prompt must clearly state:
1. **Why:** To hear an isolated English word you speak during a reading session you start.
2. **Where audio goes:** Processed entirely on your phone; never uploaded and never saved as recordings.
3. **When it listens:** Only while a session is active (`LISTENING`), visibly indicated by the ongoing notification and Android's microphone indicator.
4. **How to stop:** Tap **Pause** or **Stop** anytime inside the app or from the notification.
5. **What uses internet:** Only first-time lookups for unfamiliar words sent as text to the configured free dictionary service (e.g., `dictionaryapi.dev`); previously saved words work offline.
6. **Attribution:** Dictionary content attribution (e.g., Wiktionary / `dictionaryapi.dev` CC BY-SA source link) displayed in Word Detail / About screen.

---

## 8. Privacy Acceptance Criteria (Objectively Testable)

| ID | Criterion | Verification Method |
|---|---|---|
| **PAC-01** | No prohibited permissions exist in merged `AndroidManifest.xml` (no `RECEIVE_BOOT_COMPLETED`, location, contacts, camera, storage, `USE_FULL_SCREEN_INTENT`, or Ad ID). | Manifest diff/audit + Gradle merged manifest check |
| **PAC-02** | Zero bytes of audio leave the device during active screen-on and screen-off sessions. | Packet capture / proxy inspection on test device + code audit |
| **PAC-03** | Zero raw audio files (`.pcm`, `.wav`, `.mp3`, `.ogg`) are created in app storage or cache during a 30-minute session. | `adb shell` file inspection after session |
| **PAC-04** | Outbound HTTP requests contain only HTTPS `GET` requests for validated single-word lookups (no cookies, auth headers, audio URLs, or telemetry). | `MockWebServer` unit test + test-device proxy inspection |
| **PAC-05** | **Pause** immediately stops and releases `AudioRecord`, stops the microphone FGS, clears buffers, and removes the ongoing notification (even if a dictionary lookup is pending). **Stop** releases `AudioRecord` and removes the ongoing notification; Android's microphone privacy indicator clears. | Physical-device test + instrumented lifecycle test |
| **PAC-06** | Rejected multi-word speech and noise produce zero outbound network requests and zero `SessionWord` database rows. | Unit + corpus test |
| **PAC-07** | Release builds contain no analytics/crash/ad SDKs and emit no transcript text in `logcat`. | Dependency tree audit + `logcat` check |
| **PAC-08** | Model asset manifests include verified license, version, official source URL, and SHA-256 checksum; corrupted assets fail verification cleanly without loading. | Unit test on `ModelAssetManager` + PR audit |
| **PAC-09** | Cleartext HTTP traffic is disabled (`usesCleartextTraffic="false"`). | Merged manifest + network security config check |
| **PAC-10** | With `POST_NOTIFICATIONS` denied on Android 13+, the app discloses reduced behavior pre-session, never claims screen-off result notifications are delivered, saves recognized results locally for next app open, and leaves the active FGS visible/stoppable in system Task Manager. | Physical-device test (API 33+) |
