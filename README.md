# WordWhisper

**Speak a word. Understand the world.**

WordWhisper is a native Android vocabulary companion for reading. During an explicitly started reading session, it listens for isolated English words spoken by the user, recognizes them locally on-device, looks up their meanings using a free dictionary source when needed, and presents a silent visual result.

## Product principles

- No paid APIs, mandatory backend, or subscriptions.
- Speech recognition and voice activity detection run locally on-device.
- Internet is used only for first-time dictionary lookups; cached and saved vocabulary remain available offline.
- Microphone use is explicit, visible, and limited to an active reading session.
- Raw audio is not saved by default and is never uploaded.
- Definitions are never spoken aloud.

## Project status

Currently in **Phase 0 — Architecture & Planning**. Documentation only — **no application code has been implemented**. Implementation of M1 must not begin until the Phase 0 PR and M1 plan PR have been reviewed and explicitly approved.

## Documentation

### Phase 0 Core Documentation
- [Product Requirements](docs/PRODUCT_REQUIREMENTS.md)
- [System Architecture](docs/SYSTEM_ARCHITECTURE.md)
- [Technology Stack](docs/TECHNOLOGY_STACK.md)
- [Architecture Decisions (ADR Index)](docs/ARCHITECTURE_DECISIONS.md)
- [Security and Privacy](docs/SECURITY_AND_PRIVACY.md)
- [Implementation Governance](docs/IMPLEMENTATION_GOVERNANCE.md)
- [Implementation Roadmap](docs/IMPLEMENTATION_ROADMAP.md)
- [Technical Risks](docs/TECHNICAL_RISKS.md)

### Preserved v1.0 Baseline Documents
*(Kept untouched pending ADR-017 path-layout reconciliation.)*
- [Baseline System Architecture v1.0](docs/architecture/WORDWHISPER_SYSTEM_ARCHITECTURE.md)
- [Baseline Architecture Decisions v1.0](docs/architecture/ARCHITECTURE_DECISIONS.md)

## Development workflow

ChatGPT owns architecture and technical approval. Antigravity prepares implementation plans and, only after explicit approval, implements them. The Product Owner gives final product acceptance. GitHub is the source of truth for specifications, plans, code, tests, and review history.
