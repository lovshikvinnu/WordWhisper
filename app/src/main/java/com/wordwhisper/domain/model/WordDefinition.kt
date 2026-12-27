package com.wordwhisper.domain.model

enum class DefinitionSource {
    CACHED,
    OFFLINE_DICTIONARY,
    ONLINE,
}

data class WordDefinition(
    val word: String,
    val phonetic: String?,
    val partOfSpeech: String?,
    val definition: String,
    val example: String?,
    val cachedAt: Long,
    val fromCache: Boolean,
    val source: DefinitionSource = if (fromCache) DefinitionSource.CACHED else DefinitionSource.ONLINE,
    val heardAs: String? = null,
    val suggestions: List<String> = emptyList(),
)
