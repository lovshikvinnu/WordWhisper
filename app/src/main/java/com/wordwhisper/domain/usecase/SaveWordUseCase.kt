package com.wordwhisper.domain.usecase

import com.wordwhisper.domain.repository.DictionaryRepository

class SaveWordUseCase(
    private val repository: DictionaryRepository,
) {
    suspend operator fun invoke(word: String, definition: String) {
        repository.saveWord(word, definition)
    }
}
