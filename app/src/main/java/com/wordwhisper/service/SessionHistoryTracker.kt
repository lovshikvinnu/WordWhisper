package com.wordwhisper.service

import com.wordwhisper.domain.repository.SessionHistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates reading-session history row creation, word recording, and closure across
 * service lifecycle transitions (`START`, `PAUSE`, `RESUME`, `STOP`, `onDestroy`) without
 * blocking the main thread or leaving orphaned/unclosed rows.
 *
 * All repository operations run on [scope] (typically `applicationScope`, which outlives
 * `ReadingSessionService.serviceScope`) and are serialized with a suspending [Mutex].
 * Synchronous generation tracking ensures that a `Stop` or teardown issued while
 * [SessionHistoryRepository.startSession] is still in flight cancels or cleans up that
 * delayed row instead of leaking an unclosed session.
 */
class SessionHistoryTracker(
    private val repository: SessionHistoryRepository,
    private val scope: CoroutineScope,
) {
    private val stateLock = Any()
    private val mutex = Mutex()

    // Guarded by stateLock (never held across suspension).
    private var sessionWanted = false
    private var activeGeneration = 0L

    // Guarded by mutex.
    private var currentSessionId = 0L

    /**
     * Ensures a single history row exists for the active session.
     * Safe to call repeatedly on rapid Start/Resume events.
     */
    fun ensureStarted() {
        val generation = synchronized(stateLock) {
            if (!sessionWanted) {
                sessionWanted = true
                activeGeneration++
            }
            activeGeneration
        }

        scope.launch {
            mutex.withLock {
                if (!isGenerationActive(generation) || currentSessionId > 0L) {
                    return@withLock
                }

                val createdId = repository.startSession()
                if (createdId <= 0L) {
                    return@withLock
                }

                if (isGenerationActive(generation)) {
                    currentSessionId = createdId
                } else {
                    // Stop/teardown arrived while startSession() was in flight.
                    // Clean up the delayed row so it can never escape as an unclosed session.
                    withContext(NonCancellable) {
                        repository.deleteSession(createdId)
                    }
                }
            }
        }
    }

    /**
     * Records a resolved word in the active session, waiting behind any pending creation.
     * Stale calls issued before a `Stop`/teardown are safely dropped once closed.
     */
    fun recordWord(word: String, definition: String) {
        val generation = synchronized(stateLock) {
            if (!sessionWanted) return
            activeGeneration
        }

        scope.launch {
            mutex.withLock {
                if (!isGenerationActive(generation)) {
                    return@withLock
                }
                val sessionId = currentSessionId
                if (sessionId > 0L) {
                    repository.recordWord(
                        sessionId = sessionId,
                        word = word,
                        definition = definition,
                    )
                }
            }
        }
    }

    /**
     * Marks the current session inactive synchronously and schedules serialized closure
     * on [scope] so teardown survives `serviceScope` cancellation.
     */
    fun close() {
        synchronized(stateLock) {
            sessionWanted = false
            activeGeneration++
        }

        scope.launch {
            mutex.withLock {
                val sessionId = currentSessionId
                currentSessionId = 0L
                if (sessionId > 0L) {
                    withContext(NonCancellable) {
                        repository.endSession(sessionId)
                    }
                }
            }
        }
    }

    private fun isGenerationActive(generation: Long): Boolean =
        synchronized(stateLock) {
            sessionWanted && activeGeneration == generation
        }
}
