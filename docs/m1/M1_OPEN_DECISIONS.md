# WordWhisper — M1 Open Decisions Register

**Status:** Proposed decisions awaiting Architect (ChatGPT) / Product Owner review prior to **G1** approval.  
**Rule:** None of the items below may be silently treated as approved until explicitly confirmed in review.

---

## Summary Table

| ID | Decision Topic | Recommended Option | Owner | Resolution Milestone |
|---|---|---|---|---|
| **M1-OD-01** | Room `2.8.5` vs. Room `3.0.3` (`androidx.room3`) — *Proposed* | Room `2.8.5` | ChatGPT | G1 (M1 start) |
| **M1-OD-02** | `minSdk`: `26` vs. `24` vs. `29` — *Proposed* | `minSdk = 26` | ChatGPT + Product Owner | G1 (M1 start) |
| **M1-OD-03** | AGP `8.13.0` + Kotlin `2.3.0` + `compileSdk 36` vs. Kotlin `2.3.20` + AGP `9.0.0` (or `9.2+` / API `37`) — *Proposed* | AGP `8.13.0` + Kotlin `2.3.0` + `compileSdk 36` | ChatGPT | G1 (M1 start) |
| **M1-OD-04** | HTTP client version: `OkHttp 4.12.1` vs. `5.5.1` (or Retrofit/Ktor) — *Proposed* | `OkHttp` (defer runtime dep to M3) | ChatGPT | M3 planning |
| **M1-OD-05** | DI strategy: Manual `AppContainer` vs. Hilt (`ADR-012`) — *Proposed* | Manual `AppContainer` | ChatGPT | G1 (M1 start) |
| **M1-OD-06** | `android:allowBackup="false"` vs. `true` — *Proposed* | `allowBackup="false"` | Product Owner + ChatGPT | G1 (M1 start) |
| **M1-OD-07** | Saved vocabulary storage: Snapshot on Save + `meanings_json` vs. Shared table / normalized child tables (`ADR-013`) — *Proposed* | Snapshot on Save + versioned `meanings_json` | ChatGPT | G1 (M1 start) |
| **M1-OD-08** | Compose BOM: `2026.01.00` vs. `2026.04.01` — *Proposed* | `2026.01.00` | ChatGPT | G1 (M1 start) |
| **M1-OD-09** | Phase 0 editorial amendment (`docs/PRODUCT_REQUIREMENTS.md:23`) — *Proposed* | Amend in separate small docs-only PR | ChatGPT + Product Owner | Before M2 (non-blocking) |
| **M1-OD-10** | Saving an uncached word (`NOT_FOUND` / `OFFLINE`) into `saved_vocabulary_items` — *Proposed* | Allow empty-meanings placeholder snapshot vs. allow saving fetched words only | Product Owner | M1/M3 planning |
| **M1-OD-11** | Exact state on `isClientSilenced()` (phone call / privacy toggle): `ERROR(CaptureSilenced)` vs. `PAUSED` — *Proposed* | `ERROR(CaptureSilenced)` or explicit paused reason (decide before M2) | ChatGPT | M2 planning |
| **M1-OD-12** | Whether `M1` declares `INTERNET` / `ACCESS_NETWORK_STATE` early or waits until M3 — *Proposed* | Defer declaring to M3 (least privilege in M1) | ChatGPT | G1 (M1 start) |
| **M1-OD-13** | Pre-session `POST_NOTIFICATIONS`-denied disclosure UX: inline every time vs. acknowledge-once + persistent banner — *Proposed* | Persistent inline banner before Start (zero extra DataStore complexity in M1) | Product Owner | G1 (M1 start) |
| **M1-OD-14** | Target physical Android test device specs (model, OS version, RAM, ABI, OEM skin) — *Open* | Confirm user's real phone before M1/M2 device testing | Product Owner | M1 verification / M2 start |
| **M1-OD-15** | `reading_sessions` indeterminate/closure columns (`duration_status`, `cleanup_indeterminate`, `is_closed`) vs. minimal `ended_at_epoch_ms == null` — *Proposed* | Include explicit `duration_status`, `cleanup_indeterminate`, and `is_closed` columns from v1 | ChatGPT | G1 (M1 start) |
| **M1-OD-16** | M2+ concrete `AudioRecordingCallback` / read-loop wiring into `CaptureFailureCmd` *(safety invariant already locked: NO direct `FatalError` bypassing `serviceCommandChannel`!)* — *Proposed* | Finalize exact M2 callback-to-`CaptureFailureCmd` adapter during M2 planning | ChatGPT | M2 planning |

---

## Detailed Open Decisions

### M1-OD-01 — Room Version (`2.8.5` vs. `3.0.3`)
- **Why it matters:** Room 3.0 (`androidx.room3`) is a major KMP-first rewrite with a new package namespace, KSP-only generation, mandatory `suspend`/`Flow` DAOs, and `SQLiteDriver` APIs replacing legacy `SupportSQLiteDatabase`.
- **Options:** (A) `androidx.room:*:2.8.5` (current stable Android `2.8` patch, released `2026-09-09`); (B) `androidx.room3:*:3.0.3` (modern KMP-first line).
- **Recommended:** **Option A (`2.8.5`)** — proven Android tooling, `MigrationTestHelper` stability, closed-DB suspending query fix, zero KMP overhead for an Android-only MVP.
- **Consequences:** If WordWhisper ever goes multiplatform, migrating from 2.x to `room3` requires a package/API migration later.
- **Owner / Milestone:** ChatGPT · **G1**.

### M1-OD-02 — Minimum SDK (`minSdk`)
- **Why it matters:** Balances older-device compatibility against native API availability and native speech-engine library support (`sherpa-onnx` / `Vosk`).
- **Options:** (A) `26` (Android 8.0 — native notification channels + `java.time`); (B) `24` (Android 7.0 — wider older-device reach, needs notification-channel/time guards); (C) `29` (Android 10 — native `isClientSilenced()`, drops API 26–28).
- **Recommended:** **Option A (`26`)** — covers modern devices cleanly and avoids pre-Oreo channel boilerplate; guard `isClientSilenced()` with `API >= 29`.
- **Consequences:** Devices running Android 7.x or older cannot install WordWhisper.
- **Owner / Milestone:** ChatGPT + Product Owner · **G1**.

### M1-OD-03 — AGP, Kotlin & `compileSdk` Generation (`8.13.0` / `2.3.0` / `36` vs. `9.x` / `37`)
- **Why it matters:** Kotlin `2.3.0`'s official compatibility table covers AGP `8.2.2–8.13.0` (not `8.13.2`). AGP `9.0+` removes support for the legacy `org.jetbrains.kotlin.android` plugin in app modules, and Lifecycle `2.11.x` / Compose BOM `2026.08+` tie to AGP `9.2+` / `compileSdk 37`.
- **Options:** (A) AGP `8.13.0` + Gradle `8.13` + Kotlin `2.3.0` + `compileSdk/targetSdk 36`; (B) Kotlin `2.3.20` + AGP `9.0.0` (removes legacy Kotlin Android plugin); (C) AGP `9.2+` + `compileSdk 37`.
- **Recommended:** **Option A (`8.13.0` / `2.3.0` / `36`)** — strictly inside Kotlin's documented compatibility range with zero breaking-plugin churn.
- **Consequences:** Revisit Kotlin `2.3.20` / AGP `9.x` / API `37` in a dedicated maintenance milestone post-MVP.
- **Owner / Milestone:** ChatGPT · **G1**.

### M1-OD-04 — HTTP Client & Version (`ADR-011`)
- **Why it matters:** M1 does not execute live HTTP calls, so only the future M3 stack choice needs alignment.
- **Options:** (A) Defer adding dep until M3, target `OkHttp 4.12.1 + kotlinx-serialization-json`; (B) `OkHttp 5.5.1 + kotlinx-serialization-json`; (C) `Retrofit` or `Ktor`.
- **Recommended:** **Option A/B (plain `OkHttp + kotlinx-serialization-json`, added in M3)** — verify `4.12.1` vs `5.5.1` at M3 planning.
- **Consequences:** Keeps M1 leaner with zero unused networking code.
- **Owner / Milestone:** ChatGPT · **M3 planning**.

### M1-OD-05 — Dependency Injection (`ADR-012`)
- **Why it matters:** Affects build complexity, annotation processors, and how `ReadingSessionService` receives dependencies.
- **Options:** (A) Manual constructor DI (`AppContainer`); (B) Hilt; (C) Koin.
- **Recommended:** **Option A (Manual `AppContainer`)** — zero extra Gradle plugin, instant transparency around FGS and native STT lifetimes, trivial unit testing.
- **Consequences:** Slight manual factory boilerplate if screen count grows large later.
- **Owner / Milestone:** ChatGPT · **G1**.

### M1-OD-06 — Cloud Backup Policy (`android:allowBackup`)
- **Why it matters:** Controls whether Android Auto Backup / device-to-device transfer copies reading history and saved vocabulary off the device silently.
- **Options:** (A) `allowBackup="false"` (privacy-first default); (B) `allowBackup="true"` with explicit rules excluding caches/sessions while backing up saved vocabulary.
- **Recommended:** **Option A (`false`)** — matches WordWhisper's strict privacy posture and zero-surprise off-device sync principle.
- **Consequences:** Uninstalling or switching phones does not restore saved words until a future explicit export/import feature exists.
- **Owner / Milestone:** Product Owner + ChatGPT · **G1**.

### M1-OD-07 — Room Definition Storage & Snapshot Policy (`ADR-013`)
- **Why it matters:** Governs physical tables, migration cost, and enforcement of the three independent deletion invariants.
- **Options:** (A) **Snapshot copy** on `saved_vocabulary_items` + versioned `meanings_json` column; (B) Shared definition table with `is_pinned` flag; (C) Normalized child tables (`meanings`, `definitions`).
- **Recommended:** **Option A** — mathematically guarantees clearing cache never touches saved words, minimal SQL complexity, tiny storage overhead (~1–3 KB/word).
- **Consequences:** Updating an already-saved word's definition requires explicit refresh rather than automatic mutation.
- **Owner / Milestone:** ChatGPT · **G1**.

### M1-OD-08 — Jetpack Compose BOM (`2026.01.00` vs. `2026.04.01`)
- **Why it matters:** `2026.04.01` (Compose 1.11) changes default Compose test dispatchers to `StandardTestDispatcher`; `2026.01.00` (Compose 1.10.x / Material 3 1.4, released `2026-01-14`) pairs conservatively with AGP `8.13.0`, Kotlin `2.3.0`, Core `1.17.0`, Activity `1.12.2`, and Lifecycle `2.10.0`.
- **Options:** (A) `2026.01.00`; (B) `2026.04.01`.
- **Recommended:** **Option A (`2026.01.00`)** — stable early-2026 baseline aligned with `compileSdk 36` and AGP `8.13.0`.
- **Consequences:** Verify resolved transitive `minCompileSdk <= 36` on first Gradle sync.
- **Owner / Milestone:** ChatGPT · **G1**.

### M1-OD-09 — Phase 0 Editorial Amendment (`docs/PRODUCT_REQUIREMENTS.md:23`)
- **Why it matters:** Phase 0 line 23 says listening is *"always visible via an ongoing system notification and in-app indicator"*, which conflicts with Android 13+ behavior when `POST_NOTIFICATIONS` is denied (`FR-02.3`, `AC-02`, `PAC-10`).
- **Options:** (A) Approve small dedicated amendment PR updating line 23 using the exact wording proposed in [`M1_IMPLEMENTATION_PLAN.md`](M1_IMPLEMENTATION_PLAN.md) Section 4; (B) Bundle into next Phase 0 doc revision.
- **Recommended:** **Option A** — keeps canonical PRD completely self-consistent without silently modifying Phase 0 inside this M1 PR.
- **Owner / Milestone:** ChatGPT + Product Owner · **Before M2**.

### M1-OD-10 — Bookmarking Uncached Words (`NOT_FOUND` / `OFFLINE`)
- **Why it matters:** Determines whether `saved_vocabulary_items.meanings_json` can represent an empty placeholder (word saved for later online lookup) or requires at least one fetched definition.
- **Options:** (A) Allow empty JSON array + nullable `source_provider` so offline/unresolved words can be bookmarked; (B) Restrict Save action to fetched/cached entries only.
- **Recommended:** **Option A** — flexible for physical-book readers encountering rare words while offline or missing from `dictionaryapi.dev`.
- **Owner / Milestone:** Product Owner · **M1 / M3 planning**.

### M1-OD-11 — State Transition on Concurrent Capture Silencing (`isClientSilenced()`)
- **Why it matters:** When a phone call or voice assistant silences `AudioRecord` (wired in M2), WordWhisper must stop showing `LISTENING`.
- **Options:** (A) Transition to `ERROR(CaptureSilenced)` (matches strict explicit-restart policy); (B) Transition to `PAUSED` with a distinct `pausedReason = CAPTURE_SILENCED` (keeps session resumable once visible).
- **Recommended:** Defer final UX wording to M2 planning; both preserve safety (never claim `LISTENING` while silenced).
- **Owner / Milestone:** ChatGPT · **M2 planning**.

### M1-OD-12 — Declaring `INTERNET` / `ACCESS_NETWORK_STATE` in M1 vs. M3
- **Why it matters:** Least-privilege hygiene during M1 (when no networking exists).
- **Options:** (A) Defer declaring until M3; (B) Declare in M1 stub manifest.
- **Recommended:** **Option A** — minimal M1 permission surface makes `PAC-01` audit cleaner.
- **Owner / Milestone:** ChatGPT · **G1**.

### M1-OD-13 — Pre-Session `POST_NOTIFICATIONS`-Denied Disclosure UX
- **Why it matters:** Avoids adding DataStore solely for an acknowledge-once flag in M1.
- **Options:** (A) Show concise persistent inline banner right above **Start Reading** whenever API 33+ and notifications denied (zero extra dependency); (B) Modal acknowledge-once dialog backed by DataStore.
- **Recommended:** **Option A** — honest, always visible, zero extra state/dependency.
- **Owner / Milestone:** Product Owner · **G1**.

### M1-OD-14 — Physical Target Android Test Device
- **Why it matters:** Screen-off mic FGS, OEM background killing, battery drain, and Task Manager behavior vary significantly across manufacturers and Android versions.
- **Options:** Record Product Owner's primary phone (model, OEM skin, Android API level, RAM, CPU ABI) plus any secondary test device.
- **Recommended:** Provide specs before M1 verification / M2 planning begins.
- **Owner / Milestone:** Product Owner · **M1 verification / M2 start**.

### M1-OD-15 — Indeterminate Duration & Permanent Closure Columns in `reading_sessions`
- **Why it matters:** Phase 0 Room proposals did not explicitly model unconfirmed hardware cleanup or missing termination timestamps during abrupt `onDestroy()` / OS kills, nor permanent closure after `STOPPED`.
- **Options:** (A) Include explicit `is_closed`, `duration_status` (`KNOWN` | `INDETERMINATE`), and `cleanup_indeterminate` columns in v1 schema; (B) Infer closure from `state == 'STOPPED'` and indeterminacy from `ended_at_epoch_ms == null`.
- **Recommended:** **Option A** — prevents conflating active/paused `ended_at_epoch_ms == null` with indeterminate crash/cleanup failure and keeps SQL queries unambiguous.
- **Consequences:** Three small scalar columns added to `reading_sessions` v1 (no extra tables or joins).
- **Owner / Milestone:** ChatGPT · **G1**.

### M1-OD-16 — M2+ Concrete Capture-Callback Wiring Into `CaptureFailureCmd`
- **Locked architectural safety invariant (effective now in M1):** Independent capture callbacks **MUST NEVER** call `submitServiceEvent(FatalError(...))` directly. They **must** enqueue `CaptureFailureCmd(identity, error, ts, mono)` onto `serviceCommandChannel` so the single-lane command processor releases the generation's `CaptureResourceReleaser` and clears `ownedAttempt` *before* emitting `FatalError` (eliminating the race where the coordinator finalizes `A1` while the service still owns `A1`).
- **Remaining M2-deferred detail:** Exact adapter design for Android's `AudioRecordingCallback` and `AudioRecord.read()` error loop (non-blocking `trySend` onto `serviceCommandChannel`, timestamp source `SystemClock.elapsedRealtime()`).
- **Owner / Milestone:** ChatGPT · **M2 planning**.
