package com.wordwhisper.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wordwhisper.data.local.DisplayPreferences
import com.wordwhisper.data.local.DisplaySettings
import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.model.SessionState
import com.wordwhisper.domain.model.WordDefinition
import com.wordwhisper.domain.usecase.LookupWordUseCase
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import com.wordwhisper.domain.usecase.SaveWordUseCase
import com.wordwhisper.service.ReadingSessionController
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReadingSessionUiState(
    val sessionState: SessionState = SessionState.IDLE,
    val sessionErrorMessage: String? = null,
    val lastSpokenWord: String? = null,
    val query: String = "",
    val isLoading: Boolean = false,
    val currentDefinition: WordDefinition? = null,
    val isCurrentWordSaved: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val notFoundSuggestions: List<String> = emptyList(),
    val displaySettings: DisplaySettings = DisplaySettings(),
)

class ReadingSessionViewModel(
    private val lookupWordUseCase: LookupWordUseCase,
    private val saveWordUseCase: SaveWordUseCase,
    private val removeSavedWordUseCase: RemoveSavedWordUseCase,
    private val observeSavedWordsUseCase: ObserveSavedWordsUseCase,
    private val sessionController: ReadingSessionController,
    private val displayPreferences: DisplayPreferences? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ReadingSessionUiState(
            displaySettings = displayPreferences?.settings?.value ?: DisplaySettings(),
        )
    )
    val uiState: StateFlow<ReadingSessionUiState> = _uiState.asStateFlow()

    private var savedObserverJob: Job? = null
    private var lookupJob: Job? = null

    init {
        viewModelScope.launch {
            sessionController.sessionState.collect { state ->
                _uiState.update { it.copy(sessionState = state) }
            }
        }
        viewModelScope.launch {
            sessionController.statusMessage.collect { message ->
                _uiState.update { it.copy(sessionErrorMessage = message) }
            }
        }
        viewModelScope.launch {
            sessionController.lastSpokenWord.collect { word ->
                _uiState.update { it.copy(lastSpokenWord = word) }
            }
        }
        // Spoken words are looked up once inside ReadingSessionService (so overlays & lock-screen
        // notifications work even when the app is backgrounded or screen is off).
        viewModelScope.launch {
            sessionController.recognizedWords.collect { spokenWord ->
                _uiState.update {
                    it.copy(
                        query = spokenWord,
                        isLoading = true,
                        errorMessage = null,
                        infoMessage = null,
                        notFoundSuggestions = emptyList(),
                    )
                }
            }
        }
        viewModelScope.launch {
            sessionController.spokenLookupResults.collect { result ->
                applyLookupResult(result)
            }
        }
        displayPreferences?.let { prefs ->
            viewModelScope.launch {
                prefs.settings.collect { settings ->
                    _uiState.update { it.copy(displaySettings = settings) }
                }
            }
        }
    }

    fun onPermissionDenied() {
        sessionController.onError(
            "Microphone permission is required for hands-free listening. " +
                "You can still use the manual lookup box below."
        )
    }

    fun onClearSessionError() {
        if (_uiState.value.sessionState == SessionState.ERROR) {
            sessionController.reset()
        }
    }

    fun onSetFloatingCardEnabled(enabled: Boolean) {
        displayPreferences?.setFloatingCardEnabled(enabled)
    }

    fun onSetLockScreenNotificationsEnabled(enabled: Boolean) {
        displayPreferences?.setLockScreenNotificationsEnabled(enabled)
    }

    fun onSetRequireTriggerPrefix(enabled: Boolean) {
        displayPreferences?.setRequireTriggerPrefix(enabled)
    }

    fun onQueryChanged(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
    }

    fun onLookupWord() {
        performLookup(_uiState.value.query, isSpokenWord = false)
    }

    fun onSuggestionSelected(word: String) {
        _uiState.update { it.copy(query = word) }
        performLookup(word, isSpokenWord = false)
    }

    private fun performLookup(rawWord: String, isSpokenWord: Boolean) {
        lookupJob?.cancel()
        lookupJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    infoMessage = null,
                    notFoundSuggestions = emptyList(),
                )
            }

            applyLookupResult(lookupWordUseCase(rawWord, isSpokenWord = isSpokenWord))
        }
    }

    private fun applyLookupResult(result: LookupResult) {
        when (result) {
            is LookupResult.Success -> {
                val definition = result.definition
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        currentDefinition = definition,
                        errorMessage = null,
                        infoMessage = null,
                        notFoundSuggestions = emptyList(),
                    )
                }
                observeSavedStatus(definition.word)
            }

            is LookupResult.NotFound -> {
                savedObserverJob?.cancel()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        currentDefinition = null,
                        isCurrentWordSaved = false,
                        errorMessage = null,
                        infoMessage = "No definition found for \"${result.word}\".",
                        notFoundSuggestions = result.suggestions,
                    )
                }
            }

            is LookupResult.NetworkError -> {
                savedObserverJob?.cancel()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        currentDefinition = null,
                        isCurrentWordSaved = false,
                        errorMessage = result.message,
                        infoMessage = null,
                        notFoundSuggestions = emptyList(),
                    )
                }
            }

            LookupResult.EmptyInput -> {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = null,
                        infoMessage = "Enter a word to look up.",
                        notFoundSuggestions = emptyList(),
                    )
                }
            }
        }
    }

    fun onToggleSaveCurrentWord() {
        val definition = _uiState.value.currentDefinition ?: return
        val currentlySaved = _uiState.value.isCurrentWordSaved
        viewModelScope.launch {
            if (currentlySaved) {
                removeSavedWordUseCase(definition.word)
            } else {
                saveWordUseCase(definition.word, definition.definition)
            }
        }
    }

    private fun observeSavedStatus(word: String) {
        savedObserverJob?.cancel()
        savedObserverJob = viewModelScope.launch {
            observeSavedWordsUseCase.observeIsSaved(word).collect { saved ->
                _uiState.update { state ->
                    if (state.currentDefinition?.word == word) {
                        state.copy(isCurrentWordSaved = saved)
                    } else {
                        state
                    }
                }
            }
        }
    }

    companion object {
        fun factory(
            lookupWordUseCase: LookupWordUseCase,
            saveWordUseCase: SaveWordUseCase,
            removeSavedWordUseCase: RemoveSavedWordUseCase,
            observeSavedWordsUseCase: ObserveSavedWordsUseCase,
            sessionController: ReadingSessionController,
            displayPreferences: DisplayPreferences,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReadingSessionViewModel(
                    lookupWordUseCase = lookupWordUseCase,
                    saveWordUseCase = saveWordUseCase,
                    removeSavedWordUseCase = removeSavedWordUseCase,
                    observeSavedWordsUseCase = observeSavedWordsUseCase,
                    sessionController = sessionController,
                    displayPreferences = displayPreferences,
                ) as T
            }
        }
    }
}
