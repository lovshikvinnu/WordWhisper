package com.wordwhisper.data.remote.dto

import kotlinx.serialization.Serializable

/**
 * Nullable DTOs mirroring the keyless Free Dictionary API schema:
 * https://api.dictionaryapi.dev/api/v2/entries/en/{word}
 */
@Serializable
data class DictionaryEntryDto(
    val word: String? = null,
    val phonetic: String? = null,
    val phonetics: List<PhoneticDto>? = null,
    val meanings: List<MeaningDto>? = null,
)

@Serializable
data class PhoneticDto(
    val text: String? = null,
)

@Serializable
data class MeaningDto(
    val partOfSpeech: String? = null,
    val definitions: List<DefinitionItemDto>? = null,
)

@Serializable
data class DefinitionItemDto(
    val definition: String? = null,
    val example: String? = null,
)
