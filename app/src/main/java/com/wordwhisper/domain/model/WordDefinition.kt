package com.wordwhisper.domain.model

data class WordDefinition(
    val word: String,
    val phonetic: String?,
    val partOfSpeech: String?,
    val definition: String,
    val example: String?,
    val cachedAt: Long,
    val fromCache: Boolean,
    val heardAs: String? = null,
    val suggestions: List<String> = emptyList(),
)
