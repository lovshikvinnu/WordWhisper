package com.wordwhisper.service

import com.wordwhisper.domain.model.ReadingSessionRecord
import com.wordwhisper.domain.model.SessionWordItem
import com.wordwhisper.domain.repository.SessionHistoryRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionHistoryTrackerTest {

    @Test
    fun `start followed immediately by stop leaves no unclosed or orphaned session`() = runTest {
        val startGate = CompletableDeferred<Unit>()
        val repo = FakeSessionHistoryRepository(startGate = startGate)
        val tracker = SessionHistoryTracker(repo, this)

        tracker.ensureStarted()
        tracker.close()

        // Release any delayed creation and drain queued work.
        startGate.complete(Unit)
        advanceUntilIdle()

        assertTrue("Expected no orphaned or unclosed sessions, got ${repo.sessions}", repo.sessions.isEmpty())
        assertEquals(0, repo.startCalls)
        assertEquals(0, repo.endCalls)
    }

    @Test
    fun `stop arriving while startSession is suspended deletes delayed row cleanly`() = runTest {
        val startEntered = CompletableDeferred<Unit>()
        val startGate = CompletableDeferred<Unit>()
        val repo = FakeSessionHistoryRepository(
            startEntered = startEntered,
            startGate = startGate,
        )
        val tracker = SessionHistoryTracker(repo, this)

        tracker.ensureStarted()
        // Advance until startSession() has entered and is suspended.
        testScheduler.runCurrent()
        assertTrue(startEntered.isCompleted)
        assertEquals(1, repo.startCalls)

        // Stop arrives while row creation is still pending.
        tracker.close()
        testScheduler.runCurrent()

        // Complete the suspended insert; tracker must clean it up immediately.
        startGate.complete(Unit)
        advanceUntilIdle()

        assertTrue("Delayed row should have been cleaned up, got ${repo.sessions}", repo.sessions.isEmpty())
        assertEquals(listOf(1L), repo.deletedIds)
        assertEquals(0, repo.endCalls)
    }

    @Test
    fun `start followed by pause while creation is pending keeps single session and closes on stop`() = runTest {
        val startEntered = CompletableDeferred<Unit>()
        val startGate = CompletableDeferred<Unit>()
        val repo = FakeSessionHistoryRepository(
            startEntered = startEntered,
            startGate = startGate,
        )
        val tracker = SessionHistoryTracker(repo, this)

        // Start begins async creation.
        tracker.ensureStarted()
        testScheduler.runCurrent()
        assertTrue(startEntered.isCompleted)

        // Pause releases the mic without closing the session tracker.
        // Resume arrives later while the session is still active.
        tracker.ensureStarted()
        startGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, repo.startCalls)
        assertEquals(1, repo.sessions.size)
        val active = repo.sessions.values.single()
        assertNull(active.endedAt)

        // Subsequent Stop closes that single session cleanly.
        tracker.close()
        advanceUntilIdle()

        assertEquals(1, repo.sessions.size)
        assertNotNull(repo.sessions.values.single().endedAt)
        assertEquals(1, repo.endCalls)
        assertTrue(repo.deletedIds.isEmpty())
    }

    @Test
    fun `service teardown while creation is pending cleans up via application scope`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = CoroutineScope(SupervisorJob() + dispatcher)
        val serviceScope = CoroutineScope(SupervisorJob() + dispatcher)
        val startEntered = CompletableDeferred<Unit>()
        val startGate = CompletableDeferred<Unit>()
        val repo = FakeSessionHistoryRepository(
            startEntered = startEntered,
            startGate = startGate,
        )
        val tracker = SessionHistoryTracker(repo, appScope)

        tracker.ensureStarted()
        testScheduler.runCurrent()
        assertTrue(startEntered.isCompleted)

        // Simulate ReadingSessionService.onDestroy(): close tracker and cancel serviceScope.
        tracker.close()
        serviceScope.cancel()
        testScheduler.runCurrent()

        startGate.complete(Unit)
        advanceUntilIdle()

        assertTrue("Teardown must not leak an unclosed row, got ${repo.sessions}", repo.sessions.isEmpty())
        assertEquals(listOf(1L), repo.deletedIds)
        appScope.cancel()
    }

    @Test
    fun `rapid repeated start and resume calls create only one session row`() = runTest {
        val repo = FakeSessionHistoryRepository()
        val tracker = SessionHistoryTracker(repo, this)

        repeat(6) {
            tracker.ensureStarted()
        }
        advanceUntilIdle()

        assertEquals(1, repo.startCalls)
        assertEquals(1, repo.sessions.size)
        assertNull(repo.sessions.values.single().endedAt)

        tracker.close()
        advanceUntilIdle()

        assertEquals(1, repo.sessions.size)
        assertNotNull(repo.sessions.values.single().endedAt)
    }

    @Test
    fun `normal start pause resume stop lifecycle preserves words and wordCount`() = runTest {
        val repo = FakeSessionHistoryRepository()
        val tracker = SessionHistoryTracker(repo, this)

        // Start
        tracker.ensureStarted()
        tracker.recordWord("ephemeral", "Lasting a short time.")
        tracker.recordWord("ephemeral", "Duplicate in same session.")

        // Pause (does not close session) & Resume
        tracker.ensureStarted()
        tracker.recordWord("quell", "Put an end to.")
        advanceUntilIdle()

        assertEquals(1, repo.startCalls)
        val openSession = repo.sessions.values.single()
        assertNull(openSession.endedAt)
        assertEquals(2, openSession.wordCount)
        assertEquals(listOf("ephemeral", "quell"), openSession.words.map { it.word })

        // Stop
        tracker.close()
        // Word arriving after Stop is ignored.
        tracker.recordWord("serendipity", "Should not be attached to closed session.")
        advanceUntilIdle()

        val closedSession = repo.sessions.values.single()
        assertNotNull(closedSession.endedAt)
        assertEquals(2, closedSession.wordCount)
        assertEquals(listOf("ephemeral", "quell"), closedSession.words.map { it.word })

        // Starting a fresh session afterwards creates a second row cleanly.
        tracker.ensureStarted()
        tracker.recordWord("serendipity", "Happy accident.")
        advanceUntilIdle()

        assertEquals(2, repo.startCalls)
        assertEquals(2, repo.sessions.size)
        val secondSession = repo.sessions[2L]!!
        assertNull(secondSession.endedAt)
        assertEquals(1, secondSession.wordCount)
        assertEquals(listOf("serendipity"), secondSession.words.map { it.word })
    }

    private class FakeSessionHistoryRepository(
        private val startEntered: CompletableDeferred<Unit>? = null,
        private val startGate: CompletableDeferred<Unit>? = null,
    ) : SessionHistoryRepository {

        private var nextId = 1L
        private var clock = 1_000L
        var startCalls = 0
            private set
        var endCalls = 0
            private set
        val deletedIds = mutableListOf<Long>()
        val sessions = linkedMapOf<Long, ReadingSessionRecord>()
        private val flow = MutableStateFlow<List<ReadingSessionRecord>>(emptyList())

        override suspend fun startSession(): Long {
            startCalls++
            startEntered?.complete(Unit)
            startGate?.await()
            val id = nextId++
            sessions[id] = ReadingSessionRecord(
                id = id,
                startedAt = clock++,
                endedAt = null,
                wordCount = 0,
                words = emptyList(),
            )
            emit()
            return id
        }

        override suspend fun recordWord(sessionId: Long, word: String, definition: String): Boolean {
            val current = sessions[sessionId] ?: return false
            val normalized = word.trim().lowercase()
            if (current.words.any { it.word == normalized }) {
                return false
            }
            val updatedWords = current.words + SessionWordItem(
                id = (current.words.size + 1).toLong(),
                sessionId = sessionId,
                word = normalized,
                definition = definition,
                lookedUpAt = clock++,
            )
            sessions[sessionId] = current.copy(
                wordCount = updatedWords.size,
                words = updatedWords,
            )
            emit()
            return true
        }

        override suspend fun endSession(sessionId: Long) {
            endCalls++
            val current = sessions[sessionId] ?: return
            if (current.endedAt == null) {
                sessions[sessionId] = current.copy(endedAt = clock++)
                emit()
            }
        }

        override fun observeHistory(): Flow<List<ReadingSessionRecord>> = flow

        override suspend fun deleteSession(sessionId: Long) {
            deletedIds.add(sessionId)
            sessions.remove(sessionId)
            emit()
        }

        private fun emit() {
            flow.value = sessions.values.toList()
        }
    }
}
