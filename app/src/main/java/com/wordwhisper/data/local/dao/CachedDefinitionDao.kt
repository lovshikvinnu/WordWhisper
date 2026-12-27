package com.wordwhisper.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.wordwhisper.data.local.entity.CachedDefinitionEntity

@Dao
interface CachedDefinitionDao {
    @Query("SELECT * FROM cached_definitions WHERE word = :word LIMIT 1")
    suspend fun getByWord(word: String): CachedDefinitionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CachedDefinitionEntity)
}
