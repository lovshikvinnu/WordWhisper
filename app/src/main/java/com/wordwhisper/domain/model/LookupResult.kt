package com.wordwhisper.domain.model

sealed interface LookupResult {
    data class Success(val definition: WordDefinition) : LookupResult
    data class NotFound(val word: String) : LookupResult
    data class NetworkError(val word: String, val message: String) : LookupResult
    data object EmptyInput : LookupResult
}
