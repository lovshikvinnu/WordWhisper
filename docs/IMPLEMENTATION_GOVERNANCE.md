# WordWhisper — Implementation Governance

## 1. Roles

### ChatGPT — System Architect and Reviewer
- Owns product architecture and technical direction.
- Writes and maintains requirements, architecture specifications, and ADRs.
- Sends bounded planning assignments to Antigravity.
- Reviews implementation-plan PRs and implementation PRs.
- Approves, requests revisions, or rejects work against documented criteria.
- Does not claim code was tested unless test evidence is available.

### Antigravity — Planning and Implementation Engineer
- Reads the current approved specifications before planning or coding.
- Produces implementation plans and document-only PRs when requested.
- Does not make undocumented architecture changes.
- Begins code implementation only after explicit approval of the relevant plan PR.
- Reports changed files, design decisions, commands, test output, build output, and known limitations.

### User — Product Owner
- Owns product priorities and final product acceptance.
- Provides target-device testing and feedback.
- Approves material product-scope changes.

### GitHub — Source of truth
- Stores requirements, architecture, ADRs, plans, source code, tests, and review decisions.
- PRs are the formal checkpoints.

## 2. Mandatory milestone workflow

1. ChatGPT authors architecture/specification for the milestone.
2. ChatGPT sends Antigravity a planning-only assignment.
3. Antigravity reads the current repository documents and opens a PR containing implementation-plan documents only.
4. Antigravity must not modify application source code, build configuration, or runtime behaviour in this planning PR, except where a document-only change is explicitly impossible and approved in advance.
5. ChatGPT reviews the PR against requirements, architecture, security, privacy, Android constraints, tests, and acceptance criteria.
6. If changes are required, Antigravity revises the plan and requests review again.
7. Only an explicit approval from ChatGPT authorizes implementation of that milestone.
8. Antigravity implements the approved plan in a separate implementation PR.
9. ChatGPT reviews code, tests, architecture compliance, and evidence.
10. User confirms milestone acceptance.

## 3. Approval semantics

- “Looks good”, “continue”, or general discussion is not approval.
- Approval must identify the exact PR and plan revision/commit reviewed.
- Approval applies only to the scope of that PR.
- A change to an approved architecture decision requires a new review.
- Antigravity must not infer approval from silence.

## 4. Planning PR contents

Each planning PR must include:
- Summary and scope.
- Requirements mapped to proposed implementation tasks.
- Proposed package/file structure.
- Component interfaces and responsibilities.
- Data model and migration plan.
- Dependency list with versions and licenses.
- Android permissions and service lifecycle plan where applicable.
- Error handling and state transitions.
- Unit, instrumented, and device test plan.
- Acceptance criteria and verification commands.
- Risks, unresolved questions, and alternatives considered.
- Explicit confirmation that no application code was implemented.

## 5. Implementation PR contents

Each implementation PR must include:
- Approved plan reference and revision.
- Files changed and responsibility of each.
- Architecture deviations (none unless pre-approved).
- Tests added/changed and exact commands run.
- Full test/build results, including failures.
- Device/emulator verification and limitations.
- Dependency/model license and checksum changes.
- Privacy and permission impact.
- Known issues and follow-up work.

## 6. Change control

- No silent dependency substitution.
- No new network service, API, permission, telemetry, analytics, or account requirement without approval.
- No paid dependency or service.
- No raw audio persistence/upload.
- No auto-start microphone capture after reboot.
- No screen wake for dictionary results.
- Any change to a locked ADR requires an ADR update and review.

## 7. Definition of done

A milestone is complete only when:
- Its acceptance criteria are met.
- Required automated tests pass.
- Relevant physical-device checks are recorded.
- No unresolved critical/high-severity defect remains without explicit acceptance.
- Documentation is updated.
- The implementation PR has been reviewed and accepted.
- The user confirms product acceptance where applicable.
