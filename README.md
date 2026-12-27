# WordWhisper

**Speak a word. Understand the world.**

WordWhisper is an Android vocabulary companion for reading. During an explicitly started reading session, it listens for isolated English words spoken by the user, recognizes them locally, looks up their meanings using a free dictionary source when needed, and presents a silent visual result.

## Product principles

- No paid APIs or subscriptions.
- Speech recognition and voice activity detection run on-device.
- Internet is used only for first-time dictionary lookups; cached vocabulary remains available offline.
- Microphone use is explicit, visible, and limited to an active reading session.
- The app does not save raw audio by default.
- The app does not speak definitions aloud.

## Project status

Currently in **Phase 0 — Product and Architecture Foundation**. Implementation must not begin until the relevant implementation-plan PR has been reviewed and explicitly approved.

## Documentation

- [Product Requirements](docs/PRODUCT_REQUIREMENTS.md)
- [System Architecture](docs/architecture/WORDWHISPER_SYSTEM_ARCHITECTURE.md)
- [Architecture Decisions](docs/architecture/ARCHITECTURE_DECISIONS.md)
- [Implementation Governance](docs/IMPLEMENTATION_GOVERNANCE.md)

## Development workflow

ChatGPT owns architecture and technical approval. Antigravity prepares implementation plans and, only after approval, implements them. GitHub is the source of truth for specifications, plans, code, tests, and review history.
