package com.wordwhisper.domain.usecase

import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.repository.DictionaryRepository

class LookupWordUseCase(
    private val repository: DictionaryRepository,
) {
    suspend operator fun invoke(word: String): LookupResult = repository.lookupWord(word)
}
