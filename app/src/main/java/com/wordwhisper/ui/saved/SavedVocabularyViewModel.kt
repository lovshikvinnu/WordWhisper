package com.wordwhisper.ui.saved

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wordwhisper.domain.model.SavedWord
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SavedVocabularyUiState(
    val searchQuery: String = "",
    val words: List<SavedWord> = emptyList(),
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SavedVocabularyViewModel(
    private val observeSavedWordsUseCase: ObserveSavedWordsUseCase,
    private val removeSavedWordUseCase: RemoveSavedWordUseCase,
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")

    private val wordsFlow = searchQuery
        .debounce(150L)
        .distinctUntilChanged()
        .flatMapLatest { query -> observeSavedWordsUseCase(query) }

    val uiState: StateFlow<SavedVocabularyUiState> = combine(
        searchQuery,
        wordsFlow,
    ) { query, words ->
        SavedVocabularyUiState(
            searchQuery = query,
            words = words,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SavedVocabularyUiState(),
    )

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
    }

    fun onDeleteWord(word: String) {
        viewModelScope.launch {
            removeSavedWordUseCase(word)
        }
    }

    companion object {
        fun factory(
            observeSavedWordsUseCase: ObserveSavedWordsUseCase,
            removeSavedWordUseCase: RemoveSavedWordUseCase,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SavedVocabularyViewModel(
                    observeSavedWordsUseCase = observeSavedWordsUseCase,
                    removeSavedWordUseCase = removeSavedWordUseCase,
                ) as T
            }
        }
    }
}
