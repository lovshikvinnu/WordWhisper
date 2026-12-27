# WordWhisper — M1 Room Database and Storage Design

**Status:** Proposed (M1.4 planning specification; **no Room code or migrations created yet**)  
**Database Engine:** AndroidX Room `2.8.5` (`androidx.room.*`, KSP `2.3.6`, `exportSchema = true`) — see [`M1_TOOLCHAIN_AND_DEPENDENCIES.md`](M1_TOOLCHAIN_AND_DEPENDENCIES.md) and **`M1-OD-01`**.  
**Traceability:** `FR-05`, `FR-07`, `AC-07`, `AC-08`, `AC-09`, `ADR-004`, `ADR-008`, `ADR-013`, `RISK-10`.

> **Core invariant:** **Dictionary Cache**, **Saved Vocabulary**, and **Session History** are **three independently owned concepts**. No session record owns reusable dictionary payloads. Clearing cache, deleting a saved word, and deleting session history must each succeed independently without unintended side effects.

---

## 1. Entity-Relationship (ER) Diagram

```mermaid
erDiagram
    DICTIONARY_CACHE_ENTRIES {
        string normalized_word PK
        string display_word
        string phonetic_text "nullable"
        string meanings_json "versioned schema"
        string source_provider
        string source_url "nullable"
        int schema_version
        int fetched_at_epoch_ms
        int updated_at_epoch_ms
    }

    SAVED_VOCABULARY_ITEMS {
        int id PK "autoincrement"
        string normalized_word UK
        string display_word
        string phonetic_text "nullable"
        string meanings_json "self-contained snapshot"
        string source_provider "nullable"
        string source_url "nullable"
        int snapshot_schema_version
        string user_note "nullable"
        int saved_at_epoch_ms
    }

    READING_SESSIONS {
        string id PK "UUID"
        int started_at_epoch_ms
        int ended_at_epoch_ms "nullable"
        string state
        int is_closed "1 once STOPPED"
        int active_duration_ms
        string duration_status "KNOWN | INDETERMINATE"
        int cleanup_indeterminate "1 if unconfirmed/failed"
        int words_accepted_count
        string last_error_code "nullable"
    }

    SESSION_WORDS {
        int id PK "autoincrement"
        string session_id FK "ON DELETE CASCADE"
        string recognized_text
        string normalized_word "soft key, NO hard FK"
        string lookup_status
        string recognition_model_id
        real confidence "nullable"
        int recognized_at_epoch_ms
    }

    READING_SESSIONS ||--o{ SESSION_WORDS : "contains"
    DICTIONARY_CACHE_ENTRIES ||..o{ SESSION_WORDS : "soft lookup by normalized_word (no FK)"
    DICTIONARY_CACHE_ENTRIES ||..o| SAVED_VOCABULARY_ITEMS : "copied on explicit save (no FK)"
```

---

## 2. Snapshot vs. Shared-Reference Trade-Off Analysis (`M1-OD-07`)

How should `saved_vocabulary_items` retain definitions when the user clears `dictionary_cache_entries`?

| Option | How It Works | Pros | Cons |
|---|---|---|---|
| **Option A — Definition Snapshot on Save *(Recommended Proposal)*** | When the user saves a word, copy its current `displayWord`, `phoneticText`, `meaningsJson`, `sourceProvider`, and `sourceUrl` into `saved_vocabulary_items`. No hard FK to `dictionary_cache_entries`. | **Mathematically enforces** independent deletion (`DELETE FROM dictionary_cache_entries` cannot break or accidentally drop saved words); trivial transactions; saved word stays frozen/available offline even if cache is wiped or provider schema later changes. | Slight duplicate JSON storage (~1–3 KB per saved word; negligible for hundreds/thousands of saved words). Updating a saved word's definition requires an explicit user refresh action. |
| **Option B — Shared Definition Table with `is_pinned` / Reference Count** | One `definitions` table; clearing cache runs `DELETE FROM definitions WHERE is_saved = 0` (or checks `NOT EXISTS` in `saved_vocabulary_items`). | Zero JSON duplication; single canonical copy of each definition. | Coupled tables increase migration/transaction complexity; accidental bug in `clearCache()` SQL risks deleting saved definitions; deleting a saved word must decide whether to leave or evict the shared row. |

**Recommendation for M1:** **Option A (Snapshot on Save)** — simplest, safest, zero coupling between cache lifecycle and user bookmarks, tiny storage cost. *(Flagged as **`M1-OD-07`** for ChatGPT sign-off.)*

> **Note on `meanings_json` vs. normalized child tables (`M1-OD-07`):** A versioned JSON column (`meanings_json` + `schema_version`) encoded via `kotlinx.serialization` avoids 2–3 extra child tables and multi-join queries for single-word cards, while keeping `normalized_word` uniquely indexed for instant offline lookup. If full-text search inside individual example sentences becomes required post-MVP, SQLite FTS4/normalized tables can be introduced via a standard Room migration.

---

## 3. Proposed Schema Tables (v1)

### Table 1: `dictionary_cache_entries` (Reusable Dictionary Cache)

| Column | SQLite Type | Constraints | Notes |
|---|---|---|---|
| `normalized_word` | `TEXT` | `PRIMARY KEY NOT NULL` | Lowercase trimmed canonical English token |
| `display_word` | `TEXT` | `NOT NULL` | Display casing from provider |
| `phonetic_text` | `TEXT` | `NULL` | Pronunciation text only (no audio URLs stored/fetched) |
| `meanings_json` | `TEXT` | `NOT NULL` | Versioned serialized list of `{partOfSpeech, definitions[{definition, example?, synonyms[], antonyms[]}]}` |
| `source_provider` | `TEXT` | `NOT NULL` | e.g., `dictionaryapi.dev` |
| `source_url` | `TEXT` | `NULL` | Attribution link (e.g., Wiktionary URL for CC BY-SA) |
| `schema_version` | `INTEGER` | `NOT NULL DEFAULT 1` | Version of `meanings_json` payload contract |
| `fetched_at_epoch_ms` | `INTEGER` | `NOT NULL` | Remote fetch timestamp |
| `updated_at_epoch_ms` | `INTEGER` | `NOT NULL` | Last cache write/refresh |

- **Indexes:** Primary key index on `normalized_word`; index on `fetched_at_epoch_ms` (supports optional age-based inspection/cleanup later).
- **Never stores:** failed lookups (`404`, `429`, `5xx`, malformed JSON), raw audio, or user notes.

### Table 2: `saved_vocabulary_items` (User-Saved Vocabulary)

| Column | SQLite Type | Constraints | Notes |
|---|---|---|---|
| `id` | `INTEGER` | `PRIMARY KEY AUTOINCREMENT NOT NULL` | Surrogate row ID |
| `normalized_word` | `TEXT` | `NOT NULL`, `UNIQUE INDEX` | One bookmark per canonical word |
| `display_word` | `TEXT` | `NOT NULL` | Snapshot display word |
| `phonetic_text` | `TEXT` | `NULL` | Snapshot phonetic text |
| `meanings_json` | `TEXT` | `NOT NULL` | Self-contained snapshot (empty array allowed if user saves an uncached word for offline reminder — see **`M1-OD-10`**) |
| `source_provider` | `TEXT` | `NULL` | Provider attribution snapshot |
| `source_url` | `TEXT` | `NULL` | Source attribution link snapshot |
| `snapshot_schema_version` | `INTEGER` | `NOT NULL DEFAULT 1` | Matches JSON contract version |
| `user_note` | `TEXT` | `NULL` | Optional personal reading note (M6 UX) |
| `saved_at_epoch_ms` | `INTEGER` | `NOT NULL` | Bookmark timestamp |

- **Indexes:** `UNIQUE` index on `normalized_word`; index on `saved_at_epoch_ms DESC` (for notebook sorting).

### Table 3: `reading_sessions` (Session Metadata)

| Column | SQLite Type | Constraints | Notes |
|---|---|---|---|
| `id` | `TEXT` | `PRIMARY KEY NOT NULL` | UUID string |
| `started_at_epoch_ms` | `INTEGER` | `NOT NULL` | Session creation timestamp |
| `ended_at_epoch_ms` | `INTEGER` | `NULL` | Set on `STOPPED` or terminal `ERROR` **when stop timestamp is known**; stays `NULL` if active/paused or termination time unavailable |
| `state` | `TEXT` | `NOT NULL` | Canonical `SessionState.name` |
| `is_closed` | `INTEGER` | `NOT NULL DEFAULT 0` | `1` once `STOPPED`; permanently prevents further `Start`/`Resume`/`Supersede` on this `id` |
| `active_duration_ms` | `INTEGER` | `NOT NULL DEFAULT 0` | Cumulative finalized `LISTENING` duration (excludes `PAUSED`; never double-counted or fabricated) |
| `duration_status` | `TEXT` | `NOT NULL DEFAULT 'KNOWN'` | `KNOWN` or `INDETERMINATE` (marked `INDETERMINATE` if any attempt had missing timestamps or unconfirmed/failed cleanup — see **`M1-OD-15`**) |
| `cleanup_indeterminate` | `INTEGER` | `NOT NULL DEFAULT 0` | `1` if any teardown/destruction returned `FAILED` or `IN_FLIGHT_UNCONFIRMED` (or row orphaned at process kill) |
| `words_accepted_count` | `INTEGER` | `NOT NULL DEFAULT 0` | Count of accepted words logged in session |
| `last_error_code` | `TEXT` | `NULL` | Typed error code (no PII / no ambient transcript; also set to `SERVICE_INTERRUPTED` if user `Stop` raced with `onDestroy()` so `state = STOPPED, is_closed = 1` still records the interruption honestly) |

- **Indexes:** Index on `started_at_epoch_ms DESC`; index on `state` (fast cold-launch reconciliation of orphaned `STARTING`/`LISTENING`/`STOPPING` rows).

### Table 4: `session_words` (Per-Session Recognition & Lookup History)

| Column | SQLite Type | Constraints | Notes |
|---|---|---|---|
| `id` | `INTEGER` | `PRIMARY KEY AUTOINCREMENT NOT NULL` | Surrogate row ID |
| `session_id` | `TEXT` | `NOT NULL`, `FK → reading_sessions(id) ON DELETE CASCADE` | Deleting a session deletes its child event log |
| `recognized_text` | `TEXT` | `NOT NULL` | Accepted word text |
| `normalized_word` | `TEXT` | `NOT NULL` | **Soft key only (NO hard FK to cache or saved table!)** |
| `lookup_status` | `TEXT` | `NOT NULL` | `CACHED`, `FETCHED`, `NOT_FOUND`, `OFFLINE`, `RATE_LIMITED`, `ERROR`, `PENDING_M3` |
| `recognition_model_id` | `TEXT` | `NOT NULL` | Model identifier (e.g., `"stub-m1"`) |
| `confidence` | `REAL` | `NULL` | Nullable — **never fabricated** |
| `recognized_at_epoch_ms` | `INTEGER` | `NOT NULL` | Event timestamp |

- **Indexes:** Index on `session_id`; index on `normalized_word`; index on `recognized_at_epoch_ms DESC`.
- **Why NO hard FK to `dictionary_cache_entries` or `saved_vocabulary_items`:** Guarantees `clearCache()` and `deleteSavedWord()` never fail FK checks, never cascade-delete history, and allow logging `NOT_FOUND` / `OFFLINE` words that have no dictionary row at all.

> **Privacy check:** Zero BLOB columns, zero raw audio paths, zero ambient multi-word transcripts.

---

## 4. Explicit Deletion Invariants Matrix

| Operation | SQL Effect | `dictionary_cache_entries` | `saved_vocabulary_items` | `reading_sessions` & `session_words` |
|---|---|---|---|---|
| **Clear dictionary cache** | `DELETE FROM dictionary_cache_entries` | All rows deleted | **100% preserved** (self-contained snapshots remain viewable offline) | **100% preserved** (FK-independent) |
| **Delete one saved word** | `DELETE FROM saved_vocabulary_items WHERE normalized_word = :word` | **100% preserved** | Only target row deleted | **100% preserved** |
| **Delete all saved vocabulary** | `DELETE FROM saved_vocabulary_items` | **100% preserved** | All rows deleted | **100% preserved** |
| **Delete one reading session** | `DELETE FROM reading_sessions WHERE id = :id` (`ON DELETE CASCADE` removes its `session_words`) | **100% preserved** | **100% preserved** | Target session + its `session_words` deleted |
| **Delete all session history** | `DELETE FROM reading_sessions` (cascades `session_words`) | **100% preserved** | **100% preserved** | All session logs deleted |
| **Wipe all user data** *(explicit Settings action, M6)* | `@Transaction` deleting all 4 tables | Cleared | Cleared | Cleared |

---

## 5. DAO & Repository Contracts

### DAOs (`core/database/dao`)
1. **`DictionaryCacheDao`:** `getByWord(normalizedWord): DictionaryCacheEntity?`, `observeByWord(...)`, `upsert(entity)`, `deleteByWord(...)`, `clearAll()`, `count()`.
2. **`SavedVocabularyDao`:** `observeAll(): Flow<List<SavedVocabularyEntity>>`, `search(query): Flow<List<SavedVocabularyEntity>>`, `getByWord(normalizedWord)`, `upsert(entity)`, `updateNote(word, note)`, `deleteByWord(word)`, `clearAll()`.
3. **`SessionHistoryDao`:** `insertSession(session)`, `updateSession(session)`, `getOrphanedActiveSessions(): List<ReadingSessionEntity>`, `insertSessionWord(word)`, `observeSessions()`, `observeWordsForSession(sessionId)`, `deleteSessionById(id)`, `clearAllSessions()`, `markOrphanedSessionsInterrupted(errorCode, endedAt)`.

### Transaction Boundaries (`database.withTransaction`)
1. **`saveWordFromCacheOrSnapshot(word, note?)`:** Reads `dictionary_cache_entries` (if present) and writes snapshot into `saved_vocabulary_items` atomically.
2. **`recordAcceptedWord(sessionId, wordEvent, cachedEntry?)`:** Writes `session_words` row, increments `reading_sessions.words_accepted_count`, and (when `cachedEntry != null`) upserts `dictionary_cache_entries` atomically — ensuring word counts never drift from logged rows.
3. **`reconcileOrphanedSessions()` (cold start):** Finds rows in `STARTING`, `LISTENING`, or `STOPPING`, updates `state = ERROR`, `last_error_code = 'SERVICE_INTERRUPTED'`, `duration_status = 'INDETERMINATE'`, `cleanup_indeterminate = 1`, leaving `ended_at_epoch_ms = NULL` if stop time is unavailable — atomically, **never** inventing duration values and **never** restarting microphone capture.
4. **`deleteAllUserData()` (M6):** Single transaction wiping all 4 tables.
5. **At-most-once session/attempt finalization:** `SessionCoordinator` enforces idempotency per `AttemptIdentity(sessionId, attemptId, attemptSeq)` before writing cumulative `active_duration_ms`, `duration_status`, `cleanup_indeterminate`, and `is_closed = 1` (`STOPPED`). A duplicate or delayed terminal event never double-counts `active_duration_ms` or reopens a closed session.

### Offline Display Lookup Order (For Future M3/M6 Reads)
1. Query `saved_vocabulary_items` (if explicitly viewing Saved Notebook) or `dictionary_cache_entries` first → fall back to `saved_vocabulary_items` snapshot so previously saved words **always** open offline even right after clearing cache.

---

## 6. Migration & Schema Governance Strategy

- **Export schemas from v1:** Configure Room KSP argument `room.schemaLocation` (or Room Gradle plugin) to commit `schemas/com.wordwhisper.app.core.database.WordWhisperDatabase/1.json` in Git.
- **No silent destructive fallbacks in release:** Never enable `fallbackToDestructiveMigration()` in production builds — losing saved vocabulary on upgrade violates user trust.
- **Every schema change (vN → vN+1):** Must ship with an explicit `Migration(N, N+1)`, committed schema JSON, and a `MigrationTestHelper` instrumented test validating row preservation and deletion invariants.
- **Foreign keys enforced:** Confirm SQLite `PRAGMA foreign_keys = ON` (Room enables this automatically when FKs are declared; verify in tests).

---

## 7. Database Test Scenarios Required in M1

1. Upsert & offline lookup on `dictionary_cache_entries` (case-normalized uniqueness).
2. `clearCache()` preserves all `saved_vocabulary_items` (snapshot readable offline) and all `reading_sessions` / `session_words`.
3. `deleteSavedWord()` preserves `dictionary_cache_entries` and all `reading_sessions` / `session_words`.
4. `deleteSessionById()` cascades to its `session_words` while preserving other sessions, `dictionary_cache_entries`, and `saved_vocabulary_items`.
5. `clearAllSessions()` preserves `dictionary_cache_entries` and `saved_vocabulary_items`.
6. Saving the same word twice updates/replaces cleanly without violating unique constraint on `normalized_word`.
7. `recordAcceptedWord()` atomically increments `words_accepted_count` and inserts `session_words` (rollback test if failure simulated).
8. `reconcileOrphanedSessions()` converts stuck `STARTING`/`LISTENING`/`STOPPING` rows to `ERROR(SERVICE_INTERRUPTED)` with `duration_status = INDETERMINATE`, `cleanup_indeterminate = 1`, and `ended_at_epoch_ms = NULL` (no invented stop time), without touching `PAUSED` or `STOPPED` rows.
9. `MigrationTestHelper` validates v1 schema creation matches exported `1.json` and exercises a dry-run test-only migration harness (v1 → synthetic v2 column addition or schema validation baseline) so migration testing infrastructure is proven in M1.
10. Verify `session_words.confidence` accepts `null` without fabricating `0.0`.
11. Permanent closure & duration accounting (`DB-10`): verify `STOPPED` sets `is_closed = 1`, `active_duration_ms` reflects finalized segments without double-counting, `duration_status` / `cleanup_indeterminate` persist accurately, and closed sessions reject further updates targeting `STARTING`/`LISTENING`/`PAUSED`.
