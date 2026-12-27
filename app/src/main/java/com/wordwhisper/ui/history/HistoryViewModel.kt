package com.wordwhisper.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wordwhisper.domain.model.ReadingSessionRecord
import com.wordwhisper.domain.model.SessionWordItem
import com.wordwhisper.domain.repository.SessionHistoryRepository
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import com.wordwhisper.domain.usecase.SaveWordUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HistoryUiState(
    val sessions: List<ReadingSessionRecord> = emptyList(),
    val savedWordSet: Set<String> = emptySet(),
    val expandedSessionIds: Set<Long> = emptySet(),
)

class HistoryViewModel(
    private val historyRepository: SessionHistoryRepository,
    observeSavedWordsUseCase: ObserveSavedWordsUseCase,
    private val saveWordUseCase: SaveWordUseCase,
    private val removeSavedWordUseCase: RemoveSavedWordUseCase,
) : ViewModel() {

    private val expandedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val savedWordSetFlow = observeSavedWordsUseCase()
        .map { list -> list.map { it.word }.toSet() }

    val uiState: StateFlow<HistoryUiState> = combine(
        historyRepository.observeHistory(),
        savedWordSetFlow,
        expandedIds,
    ) { sessions, savedSet, expanded ->
        HistoryUiState(
            sessions = sessions,
            savedWordSet = savedSet,
            expandedSessionIds = expanded,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HistoryUiState(),
    )

    fun onToggleExpanded(sessionId: Long) {
        expandedIds.value = if (sessionId in expandedIds.value) {
            expandedIds.value - sessionId
        } else {
            expandedIds.value + sessionId
        }
    }

    fun onToggleSaveWord(item: SessionWordItem) {
        val isSaved = item.word in uiState.value.savedWordSet
        viewModelScope.launch {
            if (isSaved) {
                removeSavedWordUseCase(item.word)
            } else {
                saveWordUseCase(item.word, item.definition)
            }
        }
    }

    fun onDeleteSession(sessionId: Long) {
        expandedIds.value = expandedIds.value - sessionId
        viewModelScope.launch {
            historyRepository.deleteSession(sessionId)
        }
    }

    companion object {
        fun factory(
            historyRepository: SessionHistoryRepository,
            observeSavedWordsUseCase: ObserveSavedWordsUseCase,
            saveWordUseCase: SaveWordUseCase,
            removeSavedWordUseCase: RemoveSavedWordUseCase,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HistoryViewModel(
                    historyRepository = historyRepository,
                    observeSavedWordsUseCase = observeSavedWordsUseCase,
                    saveWordUseCase = saveWordUseCase,
                    removeSavedWordUseCase = removeSavedWordUseCase,
                ) as T
            }
        }
    }
}
