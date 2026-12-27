package com.wordwhisper.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import com.wordwhisper.data.local.entity.ReadingSessionEntity
import com.wordwhisper.data.local.entity.SessionWordEntity
import kotlinx.coroutines.flow.Flow

data class ReadingSessionWithWords(
    @Embedded
    val session: ReadingSessionEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "sessionId",
    )
    val words: List<SessionWordEntity>,
)

@Dao
interface ReadingSessionDao {

    @Insert
    suspend fun insertSession(session: ReadingSessionEntity): Long

    @Query("UPDATE reading_sessions SET endedAt = :endedAt WHERE id = :sessionId AND endedAt IS NULL")
    suspend fun closeSession(sessionId: Long, endedAt: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM session_words WHERE sessionId = :sessionId AND word = :word)")
    suspend fun hasWordInSession(sessionId: Long, word: String): Boolean

    @Insert
    suspend fun insertSessionWord(word: SessionWordEntity)

    @Query(
        """
        UPDATE reading_sessions
        SET wordCount = (SELECT COUNT(*) FROM session_words WHERE sessionId = :sessionId)
        WHERE id = :sessionId
        """
    )
    suspend fun syncWordCount(sessionId: Long)

    /**
     * Atomically deduplicates exact words within a session, inserts the word row,
     * and recomputes `wordCount` from `session_words` so counts never drift even
     * on rapid consecutive lookups.
     */
    @Transaction
    suspend fun recordWordIfNew(word: SessionWordEntity): Boolean {
        if (hasWordInSession(word.sessionId, word.word)) {
            return false
        }
        insertSessionWord(word)
        syncWordCount(word.sessionId)
        return true
    }

    @Transaction
    @Query("SELECT * FROM reading_sessions ORDER BY startedAt DESC")
    fun observeSessionsWithWords(): Flow<List<ReadingSessionWithWords>>

    @Query("DELETE FROM reading_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)
}
