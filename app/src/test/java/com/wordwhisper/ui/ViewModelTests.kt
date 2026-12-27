package com.wordwhisper.ui

import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.model.SavedWord
import com.wordwhisper.domain.model.SessionState
import com.wordwhisper.domain.model.WordDefinition
import com.wordwhisper.domain.repository.DictionaryRepository
import com.wordwhisper.domain.usecase.LookupWordUseCase
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import com.wordwhisper.domain.usecase.SaveWordUseCase
import com.wordwhisper.service.ReadingSessionController
import com.wordwhisper.ui.saved.SavedVocabularyViewModel
import com.wordwhisper.ui.session.ReadingSessionViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTests {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `session controller updates view model state and error message`() = runTest {
        val repo = FakeDictionaryRepository()
        val controller = ReadingSessionController()
        val vm = ReadingSessionViewModel(
            lookupWordUseCase = LookupWordUseCase(repo),
            saveWordUseCase = SaveWordUseCase(repo),
            removeSavedWordUseCase = RemoveSavedWordUseCase(repo),
            observeSavedWordsUseCase = ObserveSavedWordsUseCase(repo),
            sessionController = controller,
        )

        advanceUntilIdle()
        assertEquals(SessionState.IDLE, vm.uiState.value.sessionState)

        controller.onStateChanged(SessionState.LISTENING)
        advanceUntilIdle()
        assertEquals(SessionState.LISTENING, vm.uiState.value.sessionState)

        controller.onStateChanged(SessionState.PAUSED)
        advanceUntilIdle()
        assertEquals(SessionState.PAUSED, vm.uiState.value.sessionState)

        controller.onError("Missing models.")
        advanceUntilIdle()
        assertEquals(SessionState.ERROR, vm.uiState.value.sessionState)
        assertEquals("Missing models.", vm.uiState.value.sessionErrorMessage)
    }

    @Test
    fun `spoken lookup result from service updates card without duplicate lookup`() = runTest {
        val repo = FakeDictionaryRepository()
        val controller = ReadingSessionController()
        val vm = ReadingSessionViewModel(
            lookupWordUseCase = LookupWordUseCase(repo),
            saveWordUseCase = SaveWordUseCase(repo),
            removeSavedWordUseCase = RemoveSavedWordUseCase(repo),
            observeSavedWordsUseCase = ObserveSavedWordsUseCase(repo),
            sessionController = controller,
        )

        advanceUntilIdle()
        controller.onWordRecognized("ephemeral")
        advanceUntilIdle()
        assertEquals("ephemeral", vm.uiState.value.lastSpokenWord)
        assertEquals("ephemeral", vm.uiState.value.query)
        assertTrue(vm.uiState.value.isLoading)

        controller.onSpokenLookupResult(
            LookupResult.Success(
                WordDefinition(
                    word = "ephemeral",
                    phonetic = "/ɪˈfɛm.ə.ɹəl/",
                    partOfSpeech = "adjective",
                    definition = "Lasting for a very short time.",
                    example = null,
                    cachedAt = 1_000L,
                    fromCache = false,
                )
            )
        )
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertEquals("ephemeral", vm.uiState.value.currentDefinition?.word)
    }

    @Test
    fun `manual lookup displays card and toggles saved state`() = runTest {
        val repo = FakeDictionaryRepository()
        val controller = ReadingSessionController()
        val vm = ReadingSessionViewModel(
            lookupWordUseCase = LookupWordUseCase(repo),
            saveWordUseCase = SaveWordUseCase(repo),
            removeSavedWordUseCase = RemoveSavedWordUseCase(repo),
            observeSavedWordsUseCase = ObserveSavedWordsUseCase(repo),
            sessionController = controller,
        )

        vm.onQueryChanged("vivid")
        vm.onLookupWord()
        advanceUntilIdle()

        assertEquals("vivid", vm.uiState.value.currentDefinition?.word)
        assertFalse(vm.uiState.value.isCurrentWordSaved)

        vm.onToggleSaveCurrentWord()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isCurrentWordSaved)

        vm.onToggleSaveCurrentWord()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isCurrentWordSaved)
    }

    @Test
    fun `saved vocabulary screen filters and deletes words`() = runTest {
        val repo = FakeDictionaryRepository()
        repo.saveWord("vivid", "Producing powerful feelings or clear images.")
        repo.saveWord("candid", "Truthful and straightforward.")

        val vm = SavedVocabularyViewModel(
            observeSavedWordsUseCase = ObserveSavedWordsUseCase(repo),
            removeSavedWordUseCase = RemoveSavedWordUseCase(repo),
        )

        val collectJob = launch { vm.uiState.collect() }
        advanceTimeBy(200L)
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.words.size)

        vm.onSearchQueryChanged("can")
        advanceTimeBy(200L)
        advanceUntilIdle()
        assertEquals(listOf("candid"), vm.uiState.value.words.map { it.word })

        vm.onDeleteWord("candid")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.words.isEmpty())

        collectJob.cancel()
    }

    private class FakeDictionaryRepository : DictionaryRepository {
        private val saved = MutableStateFlow<Map<String, SavedWord>>(emptyMap())

        override suspend fun lookupWord(rawWord: String, isSpokenWord: Boolean): LookupResult {
            val normalized = rawWord.trim().lowercase()
            if (normalized.isEmpty()) return LookupResult.EmptyInput
            return LookupResult.Success(
                WordDefinition(
                    word = normalized,
                    phonetic = null,
                    partOfSpeech = "adjective",
                    definition = "Sample definition for $normalized.",
                    example = null,
                    cachedAt = 1_000L,
                    fromCache = false,
                )
            )
        }

        override fun observeSavedWords(query: String): Flow<List<SavedWord>> =
            saved.map { map ->
                val trimmed = query.trim()
                map.values.filter {
                    trimmed.isEmpty() ||
                        it.word.contains(trimmed, ignoreCase = true) ||
                        it.definition.contains(trimmed, ignoreCase = true)
                }
            }

        override fun observeIsSaved(word: String): Flow<Boolean> =
            saved.map { it.containsKey(word.trim().lowercase()) }

        override suspend fun saveWord(word: String, definition: String) {
            val normalized = word.trim().lowercase()
            saved.value = saved.value + (normalized to SavedWord(normalized, definition, 2_000L))
        }

        override suspend fun removeSavedWord(word: String) {
            saved.value = saved.value - word.trim().lowercase()
        }
    }
}
