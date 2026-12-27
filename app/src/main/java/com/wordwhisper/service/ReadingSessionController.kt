package com.wordwhisper.service

import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.model.SessionState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory bridge between [ReadingSessionService] and the UI layer.
 * Owned by [com.wordwhisper.di.AppContainer].
 */
class ReadingSessionController {

    private val _sessionState = MutableStateFlow(SessionState.IDLE)
    val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _lastSpokenWord = MutableStateFlow<String?>(null)
    val lastSpokenWord: StateFlow<String?> = _lastSpokenWord.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    private val _recognizedWords = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val recognizedWords: SharedFlow<String> = _recognizedWords.asSharedFlow()

    private val _spokenLookupResults = MutableSharedFlow<LookupResult>(extraBufferCapacity = 16)
    val spokenLookupResults: SharedFlow<LookupResult> = _spokenLookupResults.asSharedFlow()

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    fun onStateChanged(state: SessionState, message: String? = null) {
        _sessionState.value = state
        _statusMessage.value = message
    }

    fun onError(message: String) {
        _sessionState.value = SessionState.ERROR
        _statusMessage.value = message
    }

    fun onWordRecognized(word: String) {
        _lastSpokenWord.value = word
        _recognizedWords.tryEmit(word)
    }

    fun onSpokenLookupResult(result: LookupResult) {
        _spokenLookupResults.tryEmit(result)
    }

    fun reset() {
        _sessionState.value = SessionState.IDLE
        _statusMessage.value = null
        _lastSpokenWord.value = null
    }
}
