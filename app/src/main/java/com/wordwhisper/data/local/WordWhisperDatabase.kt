package com.wordwhisper.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.wordwhisper.data.local.dao.CachedDefinitionDao
import com.wordwhisper.data.local.dao.SavedWordDao
import com.wordwhisper.data.local.entity.CachedDefinitionEntity
import com.wordwhisper.data.local.entity.SavedWordEntity

@Database(
    entities = [
        CachedDefinitionEntity::class,
        SavedWordEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class WordWhisperDatabase : RoomDatabase() {
    abstract fun cachedDefinitionDao(): CachedDefinitionDao
    abstract fun savedWordDao(): SavedWordDao

    companion object {
        const val DATABASE_NAME = "wordwhisper.db"
    }
}
