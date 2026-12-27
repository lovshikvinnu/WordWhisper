package com.wordwhisper.domain.repository

import com.wordwhisper.domain.model.ReadingSessionRecord
import kotlinx.coroutines.flow.Flow

interface SessionHistoryRepository {
    suspend fun startSession(): Long
    suspend fun recordWord(sessionId: Long, word: String, definition: String): Boolean
    suspend fun endSession(sessionId: Long)
    fun observeHistory(): Flow<List<ReadingSessionRecord>>
    suspend fun deleteSession(sessionId: Long)
}
