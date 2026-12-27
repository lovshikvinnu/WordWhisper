# WordWhisper — M1 Toolchain and Dependency Decisions

**Status:** Proposed (M1.1 planning specification; **no dependencies installed and no Gradle files created**)  
**Research Verification Date:** `2026-12-27`  
**Cost Constraint:** \$0 recurring cost; open-source/free dependencies only; no analytics, crash, ad, or cloud STT SDKs.

> **Toolchain philosophy:** Select a **mutually compatible, conservative stable toolchain** rather than blindly chasing the absolute newest major version. Specifically, this plan recommends the mature **AGP 8.13.x + `compileSdk 36` + Kotlin 2.3.0 + Room 2.8.4** pairing over bleeding-edge AGP 9.x / `compileSdk 37` / Room 3.0.x breaking changes.

---

## 1. Android SDK & Build Toolchain Matrix

| Component | Proposed Version | Official Source & Compatibility Basis | Rationale | Alternatives Considered |
|---|---|---|---|---|
| **`compileSdk`** | **`36`** (Android 16) | AGP 8.13 release notes (`developer.android.com/build/releases/past-releases/agp-8-13-0-release-notes`) — max supported API level is 36 | Targets current Android 16 platform APIs without forcing AGP 9 / Compose 1.12+ `compileSdk 37` churn | `37` (requires AGP 9.1.2+/9.2+ & newer Compose BOMs) |
| **`targetSdk`** | **`36`** (Android 16) | Android 16 behavior changes (`developer.android.com/about/versions/16/behavior-changes-16`) | Ensures full compliance with Android 14/15/16 FGS microphone, notification, and job-quota rules from day one | `35` (defers API 36 quota/behavior compliance unnecessarily) |
| **`minSdk`** | **`26`** (Android 8.0) | Native notification channels introduced at API 26; Room 2.8 requires API 23+; Vosk/sherpa-onnx modern builds commonly recommend API 24+ | Covers modern Android devices cleanly, avoids legacy pre-channel notification shims, supports `java.time` without desugaring; `AudioRecordingConfiguration.isClientSilenced()` guarded by `API >= 29` check | `24` (broader older-device reach, needs notification-channel & `java.time` checks); `29` (drops API 26–28 unnecessarily). See **`M1-OD-02`**. |
| **JDK** | **`17`** | AGP 8.13 release notes (required JDK = 17) | Required baseline for AGP 8.13.x & Gradle 8.13 | JDK 21 (optional future check; verify AGP/KSP support first) |
| **Gradle** | **`8.13`** | AGP 8.13 release notes (min/default Gradle = 8.13) | Exact default match for AGP 8.13.2 | Gradle 9.1+ (required only for AGP 9.0+) |
| **Android Gradle Plugin (AGP)** | **`8.13.2`** | AGP 8.13 release notes (`developer.android.com`) — adds R8 support for Kotlin 2.3 | Final mature 8.x patch supporting `compileSdk 36`, Kotlin 2.3, and standard `org.jetbrains.kotlin.android` plugin | AGP 9.0–9.6 (deprecates `org.jetbrains.kotlin.android` in favor of built-in Kotlin; higher migration friction for MVP). See **`M1-OD-03`**. |
| **Kotlin** | **`2.3.0`** | Kotlin releases (`kotlinlang.org`) — released Dec 2025; K2 compiler default; Compose Compiler bundled at matching version `2.3.0` | Stable K2 toolchain supported by AGP 8.13.2; aligns cleanly with KSP `2.3.0` and modern coroutines/serialization | Kotlin `2.2.x` (slightly older, requires Kotlin-prefixed KSP) |
| **Compose Compiler Plugin** | **`2.3.0`** (matches Kotlin) | Kotlin 2.0+ bundled Compose Compiler Gradle plugin (`org.jetbrains.kotlin.plugin.compose`) | Zero separate `kotlinCompilerExtensionVersion` mismatch risk | N/A |
| **KSP** | **`2.3.0`** (or latest `2.3.x` patch verified at sync) | KSP / Android developer docs — starting with KSP 2.3.0, KSP versioning decoupled from Kotlin patch prefix | Required for Room annotation processing; faster than KAPT | KAPT (legacy/slower; avoid for new project) |

---

## 2. Core Runtime Libraries Matrix

> **Sync-time check caveat:** No Gradle sync has been run in this docs-only PR. Any library whose newest patch release occasionally bumps `minCompileSdk` to 37 (noted below) **must be verified during the first M1 Gradle sync**; if an AAR metadata check fails against `compileSdk 36`, pin to the highest patch supporting `compileSdk 36` and record it in the M1 implementation PR.

| Library / Artifact | Proposed Version | License | Needed in M1? | Purpose / Why Selected | Alternatives Considered |
|---|---|---|---|---|---|
| **`androidx.compose:compose-bom`** | **`2026.01.00`** *(check `2026.04.01` as optional alt — see `M1-OD-08`)* | Apache 2.0 | Yes | Manages compatible `ui`, `foundation`, `material3`, `ui-tooling-preview`, `ui-test-junit4` versions (Compose 1.10.x / Material 3 1.4 stability baseline compatible with `compileSdk 36` & AGP 8.13.2) | `2026.04.01` (Compose 1.11, changes default test dispatcher to `StandardTestDispatcher`); `2026.08.00`/`2026.11.01` (require `compileSdk 37` + AGP 9.x) |
| **`androidx.core:core` / `core-ktx`** | **`1.18.0`** *(verify `minCompileSdk <= 36` at sync)* | Apache 2.0 | Yes | `NotificationCompat`, `ContextCompat`, `PermissionChecker`, `ServiceCompat` compatibility helpers | Note: AndroidX merges KTX into base `core` from 1.19.0+; pin cleanly to 1.18.0 or compatible 36-target patch |
| **`androidx.activity:activity-compose`** | **`1.13.1`** *(verify `minCompileSdk <= 36` at sync)* | Apache 2.0 | Yes | `ComponentActivity`, `setContent`, `rememberLauncherForActivityResult` for runtime permissions | Legacy XML `AppCompatActivity` |
| **`androidx.lifecycle:lifecycle-runtime-compose` / `lifecycle-viewmodel-compose` / `lifecycle-service`** | **`2.11.1`** *(verify `minCompileSdk <= 36` at sync)* | Apache 2.0 | Yes | `collectAsStateWithLifecycle`, ViewModel scoping, lifecycle-aware `ReadingSessionService` support | Manual coroutine scope only in Service |
| **`androidx.navigation:navigation-compose`** | **`2.10.2`** *(verify `minCompileSdk <= 36` at sync)* | Apache 2.0 | Optional / Minimal | Lightweight navigation between Home/Session, Permissions Rationale, and placeholder Notebook/Settings screens | Simple Compose state enum (even lighter if only 2–3 M1 screens!) |
| **`androidx.room:room-runtime` / `room-ktx` / `room-compiler` (KSP) / `room-testing`** | **`2.8.4`** | Apache 2.0 | Yes | Mature Android SQLite persistence with coroutines/Flow, KSP codegen, `exportSchema = true`, and `MigrationTestHelper` | **Room `3.0.3`** (`androidx.room3`, KMP-first rewrite dropping blocking calls/legacy `SupportSQLiteDatabase`). Flagged as **`M1-OD-01`**. |
| **`org.jetbrains.kotlinx:kotlinx-coroutines-android` / `kotlinx-coroutines-core`** | **`1.11.0`** | Apache 2.0 | Yes | Structured concurrency, `StateFlow`/`SharedFlow`, non-blocking dispatcher isolation | RxJava (rejected — unnecessary complexity) |
| **`org.jetbrains.kotlinx:kotlinx-serialization-json`** | **`1.13.0`** *(with Kotlin Serialization plugin `2.3.0`)* | Apache 2.0 | Yes (schema JSON / future DTOs) | Zero-reflection JSON serialization for structured dictionary meaning payloads in Room and future M3 dictionary DTOs | Moshi, Gson (reflection/maintenance overhead) |
| **`androidx.datastore:datastore-preferences`** | **`1.3.0`** | Apache 2.0 | Deferred / Optional (add in M1 only if persisting pre-session disclosure flag) | Lightweight typed key-value storage for settings/disclosure flags — **never** used for vocabulary records | `SharedPreferences` (legacy, sync-disk ANR risk) |

### Deferred Runtime Dependencies (Do **NOT** Add in M1 Implementation)

| Library / Concern | Planned Milestone | Proposed Direction / Candidate | Why Deferred from M1 |
|---|---|---|---|
| **HTTP Client (`OkHttp`)** | **M3** | `com.squareup.okhttp3:okhttp` — **`4.12.1`** (conservative) vs. **`5.5.1`** (latest stable); see **`M1-OD-04`** | M1 contains **no** live dictionary networking. Defining `DictionaryProvider` interface in M1 avoids shipping unused network client code prematurely. |
| **Speech Engine (`sherpa-onnx` / `Vosk`) & Silero VAD** | **M2** | Benchmark both on physical hardware (ADR-003) | Unselected until M2 benchmark completes. Adding native `.so` binaries in M1 bloats build & violates milestone scope. |
| **Dependency Injection (Manual DI vs. Hilt)** | **M1** | **Manual Constructor DI (`AppContainer`)** — zero extra Gradle plugin or KSP/Hilt processor; see **`M1-OD-05`** | Simplest, fastest-building, most transparent lifecycle wiring for a single-module MVP. |
| **MockWebServer** | **M3** | Matches chosen `OkHttp` version | Only needed when HTTP adapter is implemented in M3. |

---

## 3. Testing Dependencies (Proposed for M1)

| Library / Artifact | Role | Exact Version Rule |
|---|---|---|
| `junit:junit` | JVM unit tests (state machine, invariants, fake repositories) | `4.13.2` (standard stable JUnit 4) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | `runTest`, `StandardTestDispatcher`, virtual time for non-blocking Pause/Stop tests | **`1.11.0`** (matches runtime coroutines) |
| `androidx.room:room-testing` | In-memory & migration tests (`MigrationTestHelper`) | **`2.8.4`** (matches Room runtime) |
| `androidx.test.ext:junit` & `androidx.test:runner` | Android instrumented test runner | Pin latest stable compatible with `compileSdk 36` at M1 Gradle sync |
| `androidx.compose.ui:ui-test-junit4` & `ui-test-manifest` | Compose permission/disclosure UI tests | Managed by `compose-bom:2026.01.00` |
| `app.cash.turbine:turbine` *(optional)* | Ergonomic `Flow` / `StateFlow` emission assertions | Optional; evaluate if standard coroutines test helpers suffice (avoid extra deps if unneeded) |

---

## 4. `android:allowBackup` & Data Extraction Policy (Proposed)

- **Proposed setting:** `android:allowBackup="false"` (plus explicit `<data-extraction-rules>` / `<full-backup-content>` exclusions when targeting API 31+ cloud backup and device-to-device transfer).
- **Rationale:** WordWhisper's privacy posture ([`SECURITY_AND_PRIVACY.md`](../SECURITY_AND_PRIVACY.md)) minimizes unexpected off-device data movement. Reading history and saved words should not silently sync to a user's cloud backup account without explicit opt-in/export features (post-MVP).
- **Trade-off:** If the user replaces their phone or uninstalls the app, saved vocabulary is not automatically restored until a future local export/import feature is built.
- **Open approval item:** **`M1-OD-06`** (Product Owner + ChatGPT confirmation).

---

## 5. Compatibility Risk & Verification Checklist (First M1 Gradle Sync)

1. Verify `androidx.core:core`, `activity-compose`, `lifecycle-*`, and `navigation-compose` resolved AARs satisfy `minCompileSdk <= 36`. If any patch demands API 37, step back one minor/patch version compatible with API 36 rather than silently bumping `compileSdk` or AGP.
2. Verify KSP `2.3.0` + Room `2.8.4` schema export (`schemas/*.json`) compiles cleanly with Kotlin `2.3.0` and AGP `8.13.2`.
3. Verify `kotlinx-serialization-json:1.13.0` compiles cleanly with Kotlin `2.3.0` serialization plugin.
4. Verify zero transitive analytics, ad, Play Services, or paid dependencies appear in `:app:dependencies`.
5. Confirm R8/minification smoke check rules for Room + `kotlinx.serialization` before leaving M1 or in M5/M6 release checks.

---

## 6. Research Sources & Verification Dates

All version notes above were checked via official documentation and release indexes on **`2026-12-27`**:

- Android Gradle Plugin 8.13 / 8.12 / 9.0 release notes — `developer.android.com/build/releases/past-releases/agp-8-13-0-release-notes` & `developer.android.com/build/releases/agp-preview`
- Android 16 (API 36) behavior changes & FGS rules — `developer.android.com/about/versions/16/behavior-changes-16` & `developer.android.com/develop/background-work/services/fgs/service-types`
- Jetpack Compose BOM & release notes (`2025.12.00`, `2026.01.00`, `2026.04.01`, `2026.08.00`, `2026.11.01`) — `developer.android.com/develop/ui/compose/bom`
- AndroidX Room (`2.8.4` vs `3.0.3`), Core (`1.18.0`), Lifecycle (`2.11.1`), Activity (`1.13.1`), Navigation Compose (`2.10.2`), DataStore (`1.3.0`) — `developer.android.com/jetpack/androidx/releases/*`
- Kotlin `2.3.0` & KSP `2.3.0` compatibility — `kotlinlang.org` & `developer.android.com/build/migrate-to-ksp`
- `kotlinx-coroutines` (`1.11.0`), `kotlinx-serialization-json` (`1.13.0`), `OkHttp` (`4.12.1` / `5.5.1`) — Maven Central / release indexes
- `sherpa-onnx` & `Vosk` Android `minSdk` compatibility notes (API 24+ practical baseline) — upstream GitHub docs/issues
