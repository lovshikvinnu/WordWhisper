# WordWhisper — Product Requirements

**Status:** Baseline requirements for architecture planning  
**Product:** WordWhisper  
**Platform:** Android phone  
**Primary user:** A person reading a physical book or another app and wanting to dictate unfamiliar English words without interrupting reading.

## 1. Product goal

Allow the user to start a reading session, place the phone nearby (including with the screen off), speak an unfamiliar English word naturally, and receive a silent visual meaning card. The user should not need to open the app for each lookup.

## 2. Core user journey

1. User opens WordWhisper.
2. User grants microphone permission and any optional overlay/notification permissions when prompted in context.
3. User taps **Start Reading** while the app is visible.
4. WordWhisper starts a user-visible microphone foreground service and shows an ongoing notification.
5. User places the phone nearby and turns the screen off or switches to a reading app.
6. User speaks one isolated English word.
7. On-device voice activity detection segments the utterance.
8. On-device speech recognition produces a transcript and confidence/quality signals where supported.
9. Word processor validates that the utterance is a single plausible English word and suppresses duplicates.
10. Dictionary repository checks local storage/cache first. If no usable entry exists and internet is available, it queries the free dictionary endpoint.
11. WordWhisper saves the word and dictionary result locally.
12. If the screen is on and overlay permission has been granted, show the floating card for 30 seconds. If the screen is off, do not force the display on; post/update a lock-screen-capable notification according to Android notification settings.
13. Listening continues until the user pauses or stops the session.

## 3. Functional requirements

### FR-01 — Reading session controls
- Provide Start, Pause, Resume, and Stop controls.
- Session start must be initiated from a visible app activity.
- Session state must be represented explicitly (IDLE, STARTING, LISTENING, PAUSED, STOPPING, STOPPED, ERROR).
- Pause must stop microphone capture, not merely ignore transcripts.
- Stop must release audio/model resources and remove the active-session notification.
- State transitions must be idempotent and tested.

### FR-02 — Microphone and background operation
- Capture microphone audio only during an active, user-started session.
- Use the correct Android microphone foreground-service type and permissions for supported Android versions.
- Show a persistent notification while capturing.
- Support screen-off capture after the service has been validly started while the app is visible and permission is granted.
- Never attempt to start microphone capture automatically on boot.
- Handle microphone privacy toggle, permission revocation, audio focus/contention, service death, and device shutdown gracefully.

### FR-03 — Speech detection and recognition
- Voice activity detection and speech recognition must run locally.
- Evaluate sherpa-onnx as the leading integrated candidate because it supports Android ASR and VAD; benchmark a Vosk alternative only if it offers a meaningful practical advantage.
- The intended input is an isolated, single-word utterance spoken by the user, not continuous conversation transcription.
- Multi-word phrases, unclear speech, low-confidence results, and non-speech sounds must not trigger dictionary lookups.
- Support English only in the initial release.
- Recognition must work without internet after model assets are installed.
- Model assets must have documented licenses, version, size, source, and checksum.

### FR-04 — Word validation and duplicate suppression
- Normalize case and surrounding punctuation without changing the recognized lexical content.
- Accept one lexical token per utterance.
- Do not silently autocorrect uncertain or unknown recognition results into a different word.
- Suppress repeated detections of the same word within a configurable cooldown window.
- Keep a recognition result distinguishable from a dictionary-confirmed word.
- Provide a manual correction/search path in the UI.

### FR-05 — Dictionary lookup
- Use a free, unauthenticated dictionary source for the initial implementation, with dictionaryapi.dev as the first candidate.
- No paid API, subscription, API key, or mandatory backend.
- Lookup order: local vocabulary record/cache → network dictionary lookup → clear unavailable/offline state.
- Persist definitions and available pronunciation, part of speech, examples, and synonyms.
- Handle missing words, HTTP errors, rate limits, malformed responses, no connectivity, and timeouts.
- Do not claim the API provides an SLA or guaranteed availability.
- A first-time lookup requires internet; previously saved words must be available offline.
- No paid LLM is used to rewrite definitions. Initial meanings should use concise dictionary definitions and available examples/synonyms. A deterministic plain-language explanation can be considered separately only if it can be implemented honestly and tested.

### FR-06 — Result presentation
- The app must never speak the definition aloud.
- The preferred presentation is a floating vocabulary card while the screen is on, subject to explicit user-granted overlay permission.
- Card visibility duration is 30 seconds from display.
- The card must be dismissible immediately.
- When the screen is off, do not wake the screen. Use a notification that can show the recognized word and a concise meaning where Android lock-screen privacy settings permit.
- If overlay permission is unavailable, use an in-app result and notification fallback.
- The ongoing listening notification must remain separate from word-result notifications.

### FR-07 — Vocabulary notebook and history
- Save successfully recognized words and dictionary results locally.
- Store lookup timestamp and optional session association.
- Support listing, searching, and opening saved words.
- Saved word details must work offline.
- Raw audio is not stored by default.

### FR-08 — Permissions and user control
- Explain microphone use before requesting permission.
- Request permissions only when needed.
- Overlay permission is optional and must have a fallback.
- Notification permission must be handled according to Android version.
- Provide obvious Pause and Stop actions in-app and in the ongoing notification.
- Show a clear active-microphone indicator.

## 4. Non-functional requirements

- **Cost:** no paid API or recurring service cost. Internet data usage for dictionary lookups is expected.
- **Privacy:** local audio processing; no audio upload or raw-audio persistence in the baseline product.
- **Reliability:** no crash or permanent stuck state on permission denial, network failure, ASR failure, or service interruption.
- **Battery:** measure continuous-session drain on a real device; optimize VAD/model inference and avoid unnecessary wake locks.
- **Latency:** measure end-of-utterance-to-result latency on target hardware; establish acceptance thresholds after the first on-device prototype.
- **Maintainability:** isolate audio capture, VAD, ASR, word validation, dictionary, persistence, and presentation behind interfaces.
- **Testability:** deterministic unit tests for domain logic and instrumented tests for Android service/permission/lifecycle behaviour.
- **Accessibility:** readable typography, sufficient contrast, scalable text, and touch targets.

## 5. Explicitly out of scope for initial release

- Continuous transcription of sentences or conversations.
- Wake-word detection.
- Text-to-speech.
- Paid cloud speech recognition or paid LLM explanation.
- User accounts, synchronization, analytics, ads, or a mandatory backend.
- Automatic screen wake-up.
- Automatic startup listening after reboot.
- iOS or desktop clients.

## 6. Acceptance criteria for MVP

1. User can start a session from the visible app after granting microphone permission.
2. The ongoing notification clearly indicates active listening and provides Pause/Stop actions.
3. After the screen is turned off, a single spoken English word can be captured and recognized locally on a supported test device.
4. No network is required for VAD or ASR.
5. Multi-word speech and low-confidence results do not cause noisy dictionary lookups.
6. A word already saved can be retrieved with no internet.
7. A new word can be looked up through the free dictionary source when online.
8. No raw audio is retained or uploaded.
9. A result remains visible for 30 seconds when shown as a floating card; the screen is not forced on when off.
10. Pause stops audio capture; Stop releases resources and ends the session.
11. Permission denial, network loss, model failure, and service interruption are handled without crashing.
12. Battery and recognition performance are measured and documented on a physical Android device.

## 7. Open product risks to validate

- Recognition accuracy for rare literary vocabulary and proper nouns.
- Continuous microphone battery consumption on the user's specific phone.
- Android/OEM background process management and screen-off behaviour.
- Availability and response quality of the free dictionary source.
- Lock-screen notification visibility under user privacy settings.
- Overlay permission UX and Android version differences.
