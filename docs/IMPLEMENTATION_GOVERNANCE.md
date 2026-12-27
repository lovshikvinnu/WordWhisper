# WordWhisper — Implementation Governance

**Status:** Phase 0 — Architecture & Planning (documentation only; preserving and expanding baseline governance on `main`)

---

## 1. Roles and Responsibilities

### ChatGPT — System Architect and Architecture Reviewer
- Owns product architecture, technical direction, and ADR authority.
- Maintains/approves requirements, architecture specifications, and ADRs.
- Issues bounded planning assignments to Antigravity.
- Reviews planning PRs and implementation PRs against requirements, architecture, Android platform constraints, privacy, security, and test evidence.
- Explicitly approves, requests revisions, or rejects work.
- Never claims code or behavior was tested without objective test/device evidence.

### Antigravity — Planning and Implementation Engineer
- Inspects the repository and current approved specs before any planning or coding.
- Produces documentation-only planning PRs (including Phase 0 and per-milestone plans) when assigned.
- Never makes undocumented architecture changes, silent dependency swaps, or unauthorized coding.
- Begins application implementation **only** after explicit approval referencing the exact planning PR and commit/revision.
- Reports exact files changed, commands executed, full build/test output (including failures), device verification status, and known limitations.

### Product Owner (User)
- Owns product vision, priorities, and final product acceptance.
- Approves material scope changes and trade-offs (e.g., battery vs. accuracy, model storage size).
- Performs physical-device reading validation and provides feedback.

### GitHub — Source of Truth
- Holds specifications, ADRs, milestone plans, source code, tests, benchmark reports, and formal PR review decisions.
- Pull Requests are the mandatory governance checkpoints.

---

## 2. Planning-Before-Coding Workflow

1. **Specification:** ChatGPT defines/confirms milestone scope and architecture constraints.
2. **Planning assignment:** ChatGPT assigns a bounded planning task to Antigravity.
3. **Repository inspection:** Antigravity inspects the live repo, branch state, and existing docs before making changes.
4. **Documentation-only planning PR:** Antigravity opens a PR containing plan/architecture docs only on a dedicated branch (e.g., `docs/phase-0-architecture`, `docs/m1-plan`).
   - **Strict prohibition:** No application source code, Gradle build configuration, Android manifest, or executable behavior may be added in a planning PR unless explicitly pre-approved in writing.
5. **Architecture review:** ChatGPT reviews the PR against requirements, Android restrictions, security/privacy, testing plans, and internal consistency.
6. **Revision loop (if needed):** Antigravity addresses review findings and re-requests review.
7. **Explicit approval gate:** Only explicit written approval from ChatGPT authorizes moving to implementation for that specific milestone.
8. **Implementation PR:** Antigravity implements strictly the approved plan on a separate feature branch and opens an implementation PR.
9. **Code & evidence review:** ChatGPT reviews code diff, architecture conformance, test results, and device evidence.
10. **Product acceptance:** Product Owner validates on a physical Android device and confirms milestone acceptance before merging/advancing.

---

## 3. Approval Gates & Semantics

- Informal remarks (*"looks good"*, *"continue"*, *"nice"*, or general discussion) do **not** constitute implementation approval.
- A valid approval must explicitly identify:
  - The milestone authorized (e.g., `M1`)
  - The exact PR number/URL
  - The exact commit/revision reviewed
  - Any conditions or deferred items
- Approval applies **strictly** to the scoped milestone/PR. It never grants blanket approval for subsequent milestones.
- Silence is **never** implied approval.

### Phase / Milestone Gates

| Gate | Required Before | Approver |
|---|---|---|
| **G0 — Phase 0 Architecture Gate** | **M1 documentation-only planning PR only** — G0 does **not** authorize application scaffolding, Gradle setup, manifest creation, or any coding | ChatGPT + Product Owner |
| **G1 — M1 Plan Approval Gate** | Starting M1 application scaffolding/coding (requires separate M1 documentation-only planning PR & explicit approval of that exact PR/commit) | ChatGPT |
| **G2 — M2 Speech Benchmark Gate** | Locking `sherpa-onnx` vs. `Vosk`, model weights, and thresholds | ChatGPT + Product Owner |
| **G3 — M3 Dictionary Gate** | Integrating live dictionary provider and cache schema | ChatGPT |
| **G4 — M4 Presentation Gate** | Implementing overlay card + screen-off notification surface | ChatGPT |
| **G5 — M5 Hardening & Device Gate** | Accepting continuous screen-off operation & battery behavior | ChatGPT + Product Owner |
| **G6 — M6 MVP Release Gate** | Declaring MVP complete / release candidate | ChatGPT + Product Owner |

> **Explicit gate rule:** No milestone receives blanket approval. G0 unlocks **M1 planning only**; M1 implementation requires explicit ChatGPT approval of the separate M1 planning PR and exact reviewed commit.

---

## 4. PR Review Requirements

### Planning PR Checklist
- Summary, scope, and explicit statement of what is **out of scope**.
- Requirements (`FR-*`, `AC-*`, `PAC-*`) mapped to planned tasks.
- Proposed package/file structure respecting [`SYSTEM_ARCHITECTURE.md`](SYSTEM_ARCHITECTURE.md).
- Component interfaces, state transitions, and error handling.
- Data model and Room migration plan (where applicable).
- Dependencies with versions and licenses (or marked TBD with selection rule).
- Android permissions and foreground-service lifecycle impact.
- Unit, instrumented, and physical-device test plan with verification commands.
- Risks, open questions, assumptions, and alternatives considered.
- Cross-document consistency check completed.
- **Explicit confirmation that no application code was implemented.**

### Implementation PR Checklist
- Reference to the exact approved planning PR and commit/revision.
- Files changed and responsibility of each.
- Architecture deviations (expected: **None**, unless pre-approved via ADR/change control).
- Exact build and test commands executed.
- Complete build/test output (including any skipped or failing tests — never omit failures).
- Physical-device / emulator verification evidence and known limitations.
- Dependency/model licenses and SHA-256 checksum updates.
- Privacy & merged-manifest permission diff (verifying [`SECURITY_AND_PRIVACY.md`](SECURITY_AND_PRIVACY.md)).
- Known issues and follow-up items.

---

## 5. Testing and Acceptance Requirements

Every milestone must include the applicable subset of:
1. **JVM unit tests:** Deterministic tests for state transitions, validation, filtering, dedup, caching, JSON parsing, error mapping, and idempotency.
2. **Android instrumented tests:** Permissions, FGS lifecycle, notification channels/actions, overlay fallback, and Room migrations.
3. **Physical-device validation:** Required for microphone capture, screen-off operation, Android 13–16 FGS behavior, OEM battery management, audio interruptions, microphone privacy toggle, Task Manager termination, latency, RAM, and battery drain.
4. **Evidence rule:** No test, benchmark, or compatibility claim may be stated as "passed" or "verified" without attaching or citing the actual command/device run output.

---

## 6. Deviation and Change-Control Process

A formal change request (ADR update or PR note approved by ChatGPT) is **required** before:
- Substituting or adding any dependency, HTTP stack, DI framework, or speech runtime.
- Introducing any new network service, endpoint, API, permission, account, analytics, or telemetry.
- Introducing any paid dependency, API key, or subscription.
- Changing raw-audio handling, logging, or data-retention rules.
- Adding `BOOT_COMPLETED`, `WAKE_LOCK`, `USE_FULL_SCREEN_INTENT`, or TTS.
- Modifying an **Accepted (Prior v1.0 Baseline)** ADR (`ADR-001`, `ADR-002`, `ADR-004`–`ADR-010`).
- Changing approved product requirements (requires Product Owner approval).

If an engineer discovers during implementation that an approved plan is blocked or contradicts an Android OS constraint:
1. **Stop** the affected change immediately.
2. Document the factual finding, platform constraint, and options.
3. Escalate via PR comment / issue to ChatGPT before applying a workaround.

---

## 7. Definition of Done

A milestone is complete **only** when:
- All milestone exit criteria and mapped `AC-*` / `PAC-*` criteria are met.
- Required automated tests pass with recorded command output.
- Applicable physical-device verification is recorded.
- No unresolved critical/high-severity defect remains without explicit Product Owner & Architect sign-off.
- Relevant documentation and ADRs reflect the implemented reality.
- The implementation PR has been reviewed and explicitly approved by ChatGPT.
- The Product Owner confirms acceptance where applicable.
