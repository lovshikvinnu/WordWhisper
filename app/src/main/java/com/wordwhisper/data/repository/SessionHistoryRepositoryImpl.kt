package com.wordwhisper.data.repository

import com.wordwhisper.data.local.dao.ReadingSessionDao
import com.wordwhisper.data.local.dao.ReadingSessionWithWords
import com.wordwhisper.data.local.entity.ReadingSessionEntity
import com.wordwhisper.data.local.entity.SessionWordEntity
import com.wordwhisper.domain.model.ReadingSessionRecord
import com.wordwhisper.domain.model.SessionWordItem
import com.wordwhisper.domain.repository.SessionHistoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

class SessionHistoryRepositoryImpl(
    private val readingSessionDao: ReadingSessionDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : SessionHistoryRepository {

    override suspend fun startSession(): Long =
        readingSessionDao.insertSession(
            ReadingSessionEntity(
                startedAt = clock(),
                endedAt = null,
                wordCount = 0,
            )
        )

    override suspend fun recordWord(sessionId: Long, word: String, definition: String): Boolean {
        val normalized = word.trim().lowercase(Locale.ROOT)
        if (sessionId <= 0L || normalized.isEmpty() || definition.isBlank()) return false
        return readingSessionDao.recordWordIfNew(
            SessionWordEntity(
                sessionId = sessionId,
                word = normalized,
                definition = definition.trim(),
                lookedUpAt = clock(),
            )
        )
    }

    override suspend fun endSession(sessionId: Long) {
        if (sessionId <= 0L) return
        readingSessionDao.closeSession(sessionId = sessionId, endedAt = clock())
    }

    override fun observeHistory(): Flow<List<ReadingSessionRecord>> =
        readingSessionDao.observeSessionsWithWords().map { rows ->
            rows.map { it.toDomain() }
        }

    override suspend fun deleteSession(sessionId: Long) {
        readingSessionDao.deleteSession(sessionId)
    }

    private fun ReadingSessionWithWords.toDomain(): ReadingSessionRecord =
        ReadingSessionRecord(
            id = session.id,
            startedAt = session.startedAt,
            endedAt = session.endedAt,
            wordCount = session.wordCount,
            words = words
                .sortedByDescending { it.lookedUpAt }
                .map { entity ->
                    SessionWordItem(
                        id = entity.id,
                        sessionId = entity.sessionId,
                        word = entity.word,
                        definition = entity.definition,
                        lookedUpAt = entity.lookedUpAt,
                    )
                },
        )
}
