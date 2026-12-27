package com.wordwhisper.domain.usecase

import com.wordwhisper.domain.repository.DictionaryRepository

class RemoveSavedWordUseCase(
    private val repository: DictionaryRepository,
) {
    suspend operator fun invoke(word: String) {
        repository.removeSavedWord(word)
    }
}
