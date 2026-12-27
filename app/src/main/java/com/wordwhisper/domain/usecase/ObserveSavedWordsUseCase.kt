package com.wordwhisper.domain.usecase

import com.wordwhisper.domain.model.SavedWord
import com.wordwhisper.domain.repository.DictionaryRepository
import kotlinx.coroutines.flow.Flow

class ObserveSavedWordsUseCase(
    private val repository: DictionaryRepository,
) {
    operator fun invoke(query: String = ""): Flow<List<SavedWord>> =
        repository.observeSavedWords(query)

    fun observeIsSaved(word: String): Flow<Boolean> =
        repository.observeIsSaved(word)
}
