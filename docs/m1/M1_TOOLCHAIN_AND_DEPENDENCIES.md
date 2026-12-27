# WordWhisper — M1 Toolchain and Dependency Decisions

**Status:** Proposed (M1.1 planning specification; **no dependencies installed and no Gradle files created**)  
**Research Verification Date:** `2026-12-27`  
**Cost Constraint:** \$0 recurring cost; open-source/free dependencies only; no analytics, crash, ad, or cloud STT SDKs.

> **Toolchain coherence guarantee:** Every version below belongs to **one mutually compatible, all-stable set** anchored on **`compileSdk 36` + AGP `8.13.0` + Gradle `8.13` + JDK `17` + Kotlin `2.3.0`**. Known published incompatibilities from the initial draft (`AGP 8.13.2` vs Kotlin `2.3.0`'s documented max `8.13.0`, `kotlinx-serialization-json:1.13.0` built on Kotlin `2.4.10`, `core:1.18.0` requiring API `36.1`, and `lifecycle:2.11.1` calling for AGP `9.2.0`) have been **resolved directly** below rather than deferred to Gradle sync.

---

## 1. Unified Compatibility Matrix (All-Stable, Coherent Set)

| Component / Artifact | Selected Version | Channel & Release Date | Documented Compatibility Range | Official Source |
|---|---|---|---|---|
| **`compileSdk` / `targetSdk`** | **`36`** (Android 16) | Stable (`2025-06-10`) | Supported by AGP `8.13.0` *(AGP `8.13.0` is the **minimum** AGP version supporting API **`36.1`** — `compileSdk 36` is a deliberate conservative baseline pin, not an AGP limitation)* | https://developer.android.com/about/versions/16/behavior-changes-16 · https://developer.android.com/build/releases/about-agp |
| **`minSdk`** | **`26`** (Android 8.0) | Stable | ≥ Room `2.8.x` (`23`), ≥ `sherpa-onnx`/`Vosk` modern builds (`24`); native notification channels & `java.time`; `isClientSilenced()` guarded by `API >= 29` | https://developer.android.com/jetpack/androidx/releases/room |
| **JDK** | **`17`** | Stable LTS | Required baseline for AGP `8.13.0` & Gradle `8.13` | https://developer.android.com/build/releases/past-releases/agp-8-13-0-release-notes |
| **Gradle** | **`8.13`** | Stable | AGP `8.13.0` min/default = `8.13`; Kotlin `2.3.0` supports `7.6.3–9.0.0` | https://kotlinlang.org/docs/gradle-configure-project.html |
| **Android Gradle Plugin (AGP)** | **`8.13.0`** | Stable (`2025-09`) | Kotlin `2.3.0` fully supported AGP range = **`8.2.2–8.13.0`**; minimum AGP version supporting API **`36.1`** (so it supports both API `36` and `36.1`) | https://developer.android.com/build/kotlin-support · https://developer.android.com/build/releases/about-agp · https://kotlinlang.org/docs/gradle-configure-project.html |
| **Kotlin (`org.jetbrains.kotlin.android`, Compose Compiler, Serialization Plugin)** | **`2.3.0`** | Stable (`2025-12-16`) | Gradle `7.6.3–9.0.0`; AGP **`8.2.2–8.13.0`**; K2 compiler default; Compose Compiler & Serialization plugins locked to `2.3.0` | https://kotlinlang.org/docs/gradle-configure-project.html |
| **KSP (`com.google.devtools.ksp`)** | **`2.3.6`** | Stable (standalone KSP2 line) | KSP versioning decoupled from Kotlin patch since `2.3.0`; KSP `2.3.6` tag sets **`kotlinBaseVersion=2.3.0`** directly in `gradle.properties` | https://github.com/google/ksp/releases · https://raw.githubusercontent.com/google/ksp/2.3.6/gradle.properties |
| **`androidx.compose:compose-bom`** | **`2026.01.00`** | Stable (`2026-01-14`) | Compose `1.10.x` / Material 3 `1.4` line aligned with `compileSdk 36` & AGP `8.13.0` *(avoids `2026.08+` requiring `compileSdk 37` / AGP 9.x)* | https://developer.android.com/develop/ui/compose/bom |
| **`androidx.core:core` / `core-ktx`** | **`1.17.0`** | Stable (`2025-08-13`) | Requires **`compileSdk 36+`**, AGP `8.9.1+`, KGP `2.0.0+` *(deliberately pinned below `1.18.0`, which requires API `36.1`, to match our chosen `compileSdk 36` baseline — not an AGP `8.13.0` limitation)* | https://developer.android.com/jetpack/androidx/releases/core |
| **`androidx.activity:activity-compose`** | **`1.12.2`** | Stable (`2025-12-17`) | Compatible with `compileSdk 36` & Compose BOM `2026.01.00` *(replaces `1.13.1`)* | https://developer.android.com/jetpack/androidx/releases/activity |
| **`androidx.lifecycle:*`** (`runtime-compose`, `viewmodel-compose`, `lifecycle-service`) | **`2.10.0`** | Stable (`2025-11-19`) | Compatible with `compileSdk 36` & AGP `8.13.0` *(replaces `2.11.1`, whose Compose compile-SDK reqs call for AGP `9.2.0`)* | https://developer.android.com/jetpack/androidx/releases/lifecycle |
| **`androidx.navigation:navigation-compose`** | **`2.9.7`** | Stable (`2026-01-28`) | Navigation `2.9.x` line compatible with `compileSdk 36` & AGP `8.13.0` *(optional; minimal routing)* | https://developer.android.com/jetpack/androidx/releases/navigation |
| **`androidx.room:*`** (`room-runtime`, `room-ktx`, `room-compiler` via KSP, `room-testing`) | **`2.8.5`** | Stable (`2026-09-09`) | Current stable `2.8` patch; minSdk `23+`, AGP `8.4+`; fixes closed-DB suspending query/invalidation error handling | https://developer.android.com/jetpack/androidx/releases/room |
| **`org.jetbrains.kotlinx:kotlinx-coroutines-android` / `-core` / `-test`** | **`1.11.0`** *(alt: `1.10.2`, `2025-04-08`)* | Stable (`2026-05-09`) | Built with Kotlin `2.2.20`; forward-compatible with Kotlin `2.3.0` compiler metadata | https://github.com/Kotlin/kotlinx.coroutines/releases |
| **`org.jetbrains.kotlinx:kotlinx-serialization-json`** | **`1.10.0`** | Stable (`2026-01-21`) | Built specifically in tandem with **Kotlin `2.3.0`** *(replaces `1.13.0`, which is based on Kotlin `2.4.10`)* | https://github.com/Kotlin/kotlinx.serialization/releases |
| **`androidx.datastore:datastore-preferences`** *(optional / deferred unless needed)* | **`1.2.0`** | Stable (`2025-11-19`) | Compatible with `compileSdk 36` & AGP `8.13.0` *(not needed in M1 if `M1-OD-13` selects inline disclosure banner)* | https://developer.android.com/jetpack/androidx/releases/datastore |
| **`junit:junit`** (unit test) | **`4.13.2`** | Stable | Standard JVM JUnit 4 | https://junit.org/junit4/ |

> **Preview releases:** **None selected.** Every dependency above is a **stable** release.

---

## 2. Why Specific Upgrades/Alternatives Were Rejected for M1

| Rejected / Deferred Option | Reason |
|---|---|
| **AGP `8.13.2` with Kotlin `2.3.0`** | Kotlin's official KGP compatibility table documents Kotlin `2.3.0` as supported through **AGP `8.13.0`**. Pairing `8.13.0` stays inside the documented matrix. *(Alternative: Kotlin `2.3.20` expands support to AGP `9.0.0`, tracked as an option under **`M1-OD-03`**.)* |
| **AGP `9.x` + `compileSdk 37` + Lifecycle `2.11.1` + Compose BOM `2026.08+`** | Introduces breaking `org.jetbrains.kotlin.android` deprecation and platform bump churn. Revisit coherently post-MVP. |
| **`kotlinx-serialization-json:1.13.0`** | Built on Kotlin `2.4.10`, incompatible with Kotlin `2.3.0`. Replaced with **`1.10.0`** (Kotlin `2.3.0`). |
| **`androidx.core:core:1.18.0`** | Requires API **`36.1`**; excluded solely due to our **deliberate conservative `compileSdk 36` baseline pin** (AGP `8.13.0` itself supports API `36.1`). Replaced with **`1.17.0`** (API `36`). |
| **Room `3.0.3` (`androidx.room3`)** | Major KMP-first rewrite dropping blocking calls and legacy `SupportSQLiteDatabase`. **`2.8.5`** is the latest stable Android `2.8.x` patch (**`M1-OD-01`**). |
| **Hilt / Koin (`ADR-012`)** | Unnecessary codegen/plugin complexity for a single-module MVP; **Manual Constructor DI (`AppContainer`)** proposed (**`M1-OD-05`**). |
| **KAPT** | Legacy and slower than KSP; Room `2.8.5` uses KSP `2.3.6`. |

---

## 3. Deferred Runtime Dependencies (Do **NOT** Add in M1)

| Concern | Target Milestone | Proposed Direction / Note |
|---|---|---|
| **HTTP Client (`OkHttp`) + `MockWebServer`** | **M3** | `OkHttp` (`4.12.1` conservative vs `5.5.1` latest stable — verify Kotlin compatibility in M3 planning; **`M1-OD-04`**). M1 has **no** live dictionary networking. |
| **Speech Engine (`sherpa-onnx` / `Vosk`) & Silero VAD** | **M2** | Unselected until M2 physical-device benchmark (`ADR-003`). |
| **Compose UI Test Runner / AndroidX Test Runner** | **M1 implementation PR** | `androidx.compose.ui:ui-test-junit4` & `ui-test-manifest` managed by `compose-bom:2026.01.00`; pin latest stable `androidx.test.ext:junit` & `androidx.test:runner` compatible with `compileSdk 36` at sync. |
| **`app.cash.turbine:turbine`** | Optional | Add only if standard `kotlinx-coroutines-test` helpers prove insufficient. |

---

## 4. `android:allowBackup` Policy (`M1-OD-06` — Proposed)

- **Proposed setting:** `android:allowBackup="false"` (plus explicit API 31+ `<data-extraction-rules>` / `<full-backup-content>` exclusions).
- **Rationale:** Matches WordWhisper's privacy posture ([`SECURITY_AND_PRIVACY.md`](../SECURITY_AND_PRIVACY.md)) — prevents silent cloud backup of reading history/saved vocabulary without user opt-in.
- **Trade-off:** No automatic device-restore until a future explicit export/import feature exists.

---

## 5. Final Sync-Time Verification Checklist (First M1 Gradle Sync — Not Deferred Mismatches)

All **known** compile-SDK and Kotlin compatibility mismatches have been resolved in Section 1. The first Gradle sync inside the approved M1 implementation PR will still perform a final sanity check to confirm:
1. All resolved AAR metadata passes `minCompileSdk <= 36` under AGP `8.13.0` (including transitive deps of `activity-compose:1.12.2`, `lifecycle-*:2.10.0`, `navigation-compose:2.9.7`, and `room-*:2.8.5`).
2. `KSP 2.3.6` + `Room 2.8.5` + `Kotlin 2.3.0` generates DAOs and exports `schemas/.../1.json` cleanly.
3. `kotlinx-serialization-json:1.10.0` compiles cleanly with Kotlin Serialization plugin `2.3.0`.
4. Zero transitive analytics, ad, Play Services, or paid dependencies appear in `:app:dependencies`.
5. R8/minification smoke check rules for Room + `kotlinx.serialization` verified before release milestones.
