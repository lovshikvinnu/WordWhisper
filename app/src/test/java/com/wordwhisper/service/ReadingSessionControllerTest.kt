package com.wordwhisper.service

import com.wordwhisper.domain.model.SessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingSessionControllerTest {

    @Test
    fun `transitions through listening paused stopped and error states`() {
        val controller = ReadingSessionController()

        assertEquals(SessionState.IDLE, controller.sessionState.value)

        controller.onStateChanged(SessionState.LISTENING)
        assertEquals(SessionState.LISTENING, controller.sessionState.value)
        assertNull(controller.statusMessage.value)

        controller.onStateChanged(SessionState.PAUSED)
        assertEquals(SessionState.PAUSED, controller.sessionState.value)

        controller.onStateChanged(SessionState.LISTENING)
        assertEquals(SessionState.LISTENING, controller.sessionState.value)

        controller.onError("Missing offline models.")
        assertEquals(SessionState.ERROR, controller.sessionState.value)
        assertEquals("Missing offline models.", controller.statusMessage.value)

        controller.onStateChanged(SessionState.STOPPED)
        assertEquals(SessionState.STOPPED, controller.sessionState.value)
        assertNull(controller.statusMessage.value)
    }

    @Test
    fun `emits recognized words and tracks last spoken word`() = runTest {
        val controller = ReadingSessionController()
        var emittedWord: String? = null

        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            emittedWord = controller.recognizedWords.first()
        }

        controller.onWordRecognized("eloquent")
        assertEquals("eloquent", controller.lastSpokenWord.value)
        assertEquals("eloquent", emittedWord)

        controller.reset()
        assertEquals(SessionState.IDLE, controller.sessionState.value)
        assertNull(controller.lastSpokenWord.value)

        job.cancel()
    }
}
