package com.wordwhisper.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.wordwhisper.data.local.entity.SavedWordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedWordDao {
    @Query("SELECT * FROM saved_words ORDER BY savedAt DESC")
    fun observeAll(): Flow<List<SavedWordEntity>>

    @Query(
        """
        SELECT * FROM saved_words
        WHERE word LIKE '%' || :query || '%' COLLATE NOCASE
           OR definition LIKE '%' || :query || '%' COLLATE NOCASE
        ORDER BY savedAt DESC
        """
    )
    fun search(query: String): Flow<List<SavedWordEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM saved_words WHERE word = :word)")
    fun observeIsSaved(word: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SavedWordEntity)

    @Query("DELETE FROM saved_words WHERE word = :word")
    suspend fun deleteByWord(word: String)
}
