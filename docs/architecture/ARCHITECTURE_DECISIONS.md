# WordWhisper — Architecture Decision Records

This index records the initial decisions and the evidence still required. Detailed ADRs may be split into individual files as the project grows.

## ADR-001 — Native Android application

**Status:** Accepted  
**Decision:** Kotlin + Jetpack Compose for the Android application.  
**Reason:** Native access to Android microphone permissions, foreground services, notifications, overlay lifecycle, and local persistence.  
**Consequence:** Android-specific lifecycle and permission behaviour must be tested on physical devices.

## ADR-002 — On-device speech processing

**Status:** Accepted  
**Decision:** Voice activity detection and speech recognition run locally. No cloud speech API.  
**Reason:** No API budget, privacy, offline capability, and predictable recurring cost.  
**Consequence:** Model size, device performance, and rare-word accuracy require benchmarking.

## ADR-003 — ASR runtime/model selection

**Status:** Provisional  
**Decision:** Evaluate sherpa-onnx first; benchmark Vosk only as an alternative if useful.  
**Reason:** sherpa-onnx supports Android ASR and VAD, including Silero VAD integrations.  
**Consequence:** Do not lock a specific model until target-device tests, licensing, model size, latency, and rare-word accuracy are measured.

## ADR-004 — Free dictionary lookup with local cache

**Status:** Accepted, provider subject to verification  
**Decision:** Use a free unauthenticated dictionary endpoint, initially dictionaryapi.dev, with Room cache-first lookup.  
**Reason:** No paid APIs or API keys; previously saved words must work offline.  
**Consequence:** First-time lookup requires internet. Provider uptime, rate limits, and response quality are not guaranteed.

## ADR-005 — Explicit microphone foreground service

**Status:** Accepted  
**Decision:** A user starts a microphone foreground service from a visible activity after permission is granted.  
**Reason:** Modern Android applies while-in-use restrictions to microphone access.  
**Consequence:** No boot-time auto-start; persistent notification; service lifecycle and OEM battery behaviour need device testing.

## ADR-006 — Screen-off notification instead of waking display

**Status:** Accepted  
**Decision:** Do not wake the screen for a word result. Use a notification while screen is off; use optional overlay when screen is on and permission is granted.  
**Reason:** Avoid disruptive behaviour and unnecessary battery use.  
**Consequence:** Lock-screen visibility depends on user notification/privacy settings.

## ADR-007 — Isolated single-word utterances for MVP

**Status:** Accepted  
**Decision:** Process only utterances that resolve to one lexical word. Ignore multi-word phrases in the initial release.  
**Reason:** Product intent is to dictate one unfamiliar word, not transcribe conversations.  
**Consequence:** Add manual correction/search fallback for ambiguous or misrecognized words.

## ADR-008 — No raw audio persistence

**Status:** Accepted  
**Decision:** Raw audio is held only in short-lived processing buffers and is not saved or uploaded by default.  
**Reason:** Privacy and data minimization.  
**Consequence:** Debugging uses synthetic/test fixtures or explicit opt-in diagnostic capture only if separately approved.

## ADR-009 — No mandatory backend or paid AI

**Status:** Accepted  
**Decision:** No application backend, account system, paid LLM, or paid speech API in MVP.  
**Reason:** Keep the app free to operate and simple to maintain.  
**Consequence:** Initial definitions use dictionary-provided content; any later explanation-generation feature must be local, deterministic, or separately approved.

## ADR-010 — Architecture approval gate

**Status:** Accepted  
**Decision:** Antigravity must submit an implementation-plan PR before coding. ChatGPT reviews and explicitly approves the plan.  
**Reason:** Separate architecture authority from code generation and prevent unreviewed design drift.  
**Consequence:** No implementation work begins before explicit approval.
