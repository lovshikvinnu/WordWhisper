package com.wordwhisper.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.wordwhisper.data.local.dao.CachedDefinitionDao
import com.wordwhisper.data.local.dao.ReadingSessionDao
import com.wordwhisper.data.local.dao.SavedWordDao
import com.wordwhisper.data.local.entity.CachedDefinitionEntity
import com.wordwhisper.data.local.entity.ReadingSessionEntity
import com.wordwhisper.data.local.entity.SavedWordEntity
import com.wordwhisper.data.local.entity.SessionWordEntity

@Database(
    entities = [
        CachedDefinitionEntity::class,
        SavedWordEntity::class,
        ReadingSessionEntity::class,
        SessionWordEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class WordWhisperDatabase : RoomDatabase() {
    abstract fun cachedDefinitionDao(): CachedDefinitionDao
    abstract fun savedWordDao(): SavedWordDao
    abstract fun readingSessionDao(): ReadingSessionDao

    companion object {
        const val DATABASE_NAME = "wordwhisper.db"

        /**
         * Explicit non-destructive migration from v1 to v2.
         * Preserves `cached_definitions` and `saved_words` intact while adding
         * `reading_sessions` and `session_words` (matching `schemas/.../2.json`).
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `reading_sessions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`startedAt` INTEGER NOT NULL, " +
                        "`endedAt` INTEGER, " +
                        "`wordCount` INTEGER NOT NULL" +
                        ")"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_words` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sessionId` INTEGER NOT NULL, " +
                        "`word` TEXT NOT NULL, " +
                        "`definition` TEXT NOT NULL, " +
                        "`lookedUpAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`sessionId`) REFERENCES `reading_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE" +
                        ")"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_session_words_sessionId` ON `session_words` (`sessionId`)"
                )
            }
        }
    }
}
