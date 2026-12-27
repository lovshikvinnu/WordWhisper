package com.wordwhisper.domain.repository

import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.model.SavedWord
import kotlinx.coroutines.flow.Flow

interface DictionaryRepository {
    suspend fun lookupWord(rawWord: String, isSpokenWord: Boolean = false): LookupResult
    fun observeSavedWords(query: String = ""): Flow<List<SavedWord>>
    fun observeIsSaved(word: String): Flow<Boolean>
    suspend fun saveWord(word: String, definition: String)
    suspend fun removeSavedWord(word: String)
}
