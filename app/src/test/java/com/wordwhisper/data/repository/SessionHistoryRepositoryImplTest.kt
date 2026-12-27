package com.wordwhisper.data.repository

import com.wordwhisper.data.local.dao.ReadingSessionDao
import com.wordwhisper.data.local.dao.ReadingSessionWithWords
import com.wordwhisper.data.local.entity.ReadingSessionEntity
import com.wordwhisper.data.local.entity.SessionWordEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionHistoryRepositoryImplTest {

    @Test
    fun `tracks session lifecycle deduplicates words per session and syncs wordCount`() = runTest {
        var now = 1_000L
        val fakeDao = FakeReadingSessionDao()
        val repo = SessionHistoryRepositoryImpl(fakeDao, clock = { now })

        val sessionId = repo.startSession()
        assertTrue(sessionId > 0L)

        now = 2_000L
        assertTrue(repo.recordWord(sessionId, "Ephemeral", "Lasting a short time."))
        now = 3_000L
        assertFalse(repo.recordWord(sessionId, "ephemeral", "Duplicate in same session."))
        now = 4_000L
        assertTrue(repo.recordWord(sessionId, "quell", "Put an end to."))

        val inProgress = repo.observeHistory().first().single()
        assertEquals(2, inProgress.wordCount)
        assertNull(inProgress.endedAt)
        assertEquals(listOf("quell", "ephemeral"), inProgress.words.map { it.word })

        now = 10_000L
        repo.endSession(sessionId)
        val closed = repo.observeHistory().first().single()
        assertEquals(10_000L, closed.endedAt)

        // Same word in a new session IS recorded.
        now = 20_000L
        val secondSessionId = repo.startSession()
        assertTrue(repo.recordWord(secondSessionId, "ephemeral", "Lasting a short time."))
        val history = repo.observeHistory().first()
        assertEquals(2, history.size)
        assertEquals(1, history.first { it.id == secondSessionId }.wordCount)
        assertNotNull(history.first { it.id == sessionId }.endedAt)

        // Deleting a session cascades its words.
        repo.deleteSession(sessionId)
        assertEquals(listOf(secondSessionId), repo.observeHistory().first().map { it.id })
    }

    private class FakeReadingSessionDao : ReadingSessionDao {
        private var nextSessionId = 1L
        private var nextWordId = 1L
        private val sessions = MutableStateFlow<Map<Long, ReadingSessionEntity>>(emptyMap())
        private val words = MutableStateFlow<List<SessionWordEntity>>(emptyList())

        override suspend fun insertSession(session: ReadingSessionEntity): Long {
            val id = nextSessionId++
            sessions.value = sessions.value + (id to session.copy(id = id))
            return id
        }

        override suspend fun closeSession(sessionId: Long, endedAt: Long) {
            val current = sessions.value[sessionId] ?: return
            if (current.endedAt == null) {
                sessions.value = sessions.value + (sessionId to current.copy(endedAt = endedAt))
            }
        }

        override suspend fun hasWordInSession(sessionId: Long, word: String): Boolean =
            words.value.any { it.sessionId == sessionId && it.word == word }

        override suspend fun insertSessionWord(word: SessionWordEntity) {
            words.value = words.value + word.copy(id = nextWordId++)
        }

        override suspend fun syncWordCount(sessionId: Long) {
            val current = sessions.value[sessionId] ?: return
            val count = words.value.count { it.sessionId == sessionId }
            sessions.value = sessions.value + (sessionId to current.copy(wordCount = count))
        }

        override fun observeSessionsWithWords(): Flow<List<ReadingSessionWithWords>> =
            sessions.map { map ->
                map.values
                    .sortedByDescending { it.startedAt }
                    .map { session ->
                        ReadingSessionWithWords(
                            session = session,
                            words = words.value.filter { it.sessionId == session.id },
                        )
                    }
            }

        override suspend fun deleteSession(sessionId: Long) {
            sessions.value = sessions.value - sessionId
            words.value = words.value.filterNot { it.sessionId == sessionId }
        }
    }
}
