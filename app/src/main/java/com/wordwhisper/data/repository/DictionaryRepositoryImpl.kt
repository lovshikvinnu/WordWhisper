package com.wordwhisper.data.repository

import com.wordwhisper.data.local.dao.CachedDefinitionDao
import com.wordwhisper.data.local.dao.SavedWordDao
import com.wordwhisper.data.local.entity.CachedDefinitionEntity
import com.wordwhisper.data.local.entity.SavedWordEntity
import com.wordwhisper.data.remote.DictionaryApiClient
import com.wordwhisper.data.remote.DictionaryApiResponse
import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.model.SavedWord
import com.wordwhisper.domain.model.WordDefinition
import com.wordwhisper.domain.repository.DictionaryRepository
import com.wordwhisper.domain.util.FuzzyWordMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale

class DictionaryRepositoryImpl(
    private val cachedDefinitionDao: CachedDefinitionDao,
    private val savedWordDao: SavedWordDao,
    private val apiClient: DictionaryApiClient,
    private val wordMatcherProvider: (() -> FuzzyWordMatcher?)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : DictionaryRepository {

    override suspend fun lookupWord(rawWord: String, isSpokenWord: Boolean): LookupResult {
        val normalized = normalizeWord(rawWord)
        if (normalized.isEmpty()) {
            return LookupResult.EmptyInput
        }

        // 1. Check local Room cache first for the exact normalized word.
        cachedDefinitionDao.getByWord(normalized)?.let { cached ->
            return LookupResult.Success(cached.toDomain(fromCache = true))
        }

        // 2. For spoken words, run offline phonetic/fuzzy resolution first if the word isn't
        //    an exact wordlist match, avoiding a wasted 404 round-trip for near-misses like
        //    "plegmatic" -> "phlegmatic" or "surrendivity" -> "serendipity".
        if (isSpokenWord) {
            val matcher = getMatcherOnIo()
            val fuzzyMatch = matcher?.match(normalized)
            if (fuzzyMatch != null && !fuzzyMatch.isExact && fuzzyMatch.word != normalized) {
                val resolved = lookupExact(
                    targetWord = fuzzyMatch.word,
                    heardAs = normalized,
                    suggestions = fuzzyMatch.suggestions,
                )
                if (resolved is LookupResult.Success) {
                    return resolved
                }
            }
        }

        // 3. Fallback to the keyless Free Dictionary API (with 5xx retry in client).
        return when (val exactResult = lookupExact(normalized, heardAs = null, suggestions = emptyList())) {
            is LookupResult.NotFound -> {
                val matcher = getMatcherOnIo()
                val fuzzyMatch = matcher?.match(normalized)
                if (fuzzyMatch != null && fuzzyMatch.word != normalized) {
                    val corrected = lookupExact(
                        targetWord = fuzzyMatch.word,
                        heardAs = normalized,
                        suggestions = fuzzyMatch.suggestions,
                    )
                    if (corrected is LookupResult.Success) {
                        return corrected
                    }
                }
                val suggestions = matcher?.suggest(normalized, maxSuggestions = 2).orEmpty()
                LookupResult.NotFound(word = normalized, suggestions = suggestions)
            }
            else -> exactResult
        }
    }

    private suspend fun lookupExact(
        targetWord: String,
        heardAs: String?,
        suggestions: List<String>,
    ): LookupResult {
        cachedDefinitionDao.getByWord(targetWord)?.let { cached ->
            return LookupResult.Success(
                cached.toDomain(
                    fromCache = true,
                    heardAs = heardAs,
                    suggestions = suggestions,
                )
            )
        }

        return when (val response = apiClient.fetchDefinition(targetWord)) {
            is DictionaryApiResponse.Success -> {
                val remote = response.definition
                val now = clock()
                val entity = CachedDefinitionEntity(
                    word = targetWord,
                    phonetic = remote.phonetic,
                    partOfSpeech = remote.partOfSpeech,
                    definition = remote.definition,
                    example = remote.example,
                    cachedAt = now,
                )
                cachedDefinitionDao.upsert(entity)
                LookupResult.Success(
                    entity.toDomain(
                        fromCache = false,
                        heardAs = heardAs,
                        suggestions = suggestions,
                    )
                )
            }

            is DictionaryApiResponse.NotFound -> LookupResult.NotFound(targetWord)

            is DictionaryApiResponse.Error -> LookupResult.NetworkError(
                word = targetWord,
                message = response.message,
            )
        }
    }

    private suspend fun getMatcherOnIo(): FuzzyWordMatcher? {
        val provider = wordMatcherProvider ?: return null
        return withContext(Dispatchers.IO) { provider() }
    }

    override fun observeSavedWords(query: String): Flow<List<SavedWord>> {
        val trimmed = query.trim()
        val source = if (trimmed.isEmpty()) {
            savedWordDao.observeAll()
        } else {
            savedWordDao.search(trimmed)
        }
        return source.map { entities -> entities.map { it.toDomain() } }
    }

    override fun observeIsSaved(word: String): Flow<Boolean> =
        savedWordDao.observeIsSaved(normalizeWord(word))

    override suspend fun saveWord(word: String, definition: String) {
        val normalized = normalizeWord(word)
        if (normalized.isEmpty() || definition.isBlank()) return
        savedWordDao.upsert(
            SavedWordEntity(
                word = normalized,
                definition = definition.trim(),
                savedAt = clock(),
            )
        )
    }

    override suspend fun removeSavedWord(word: String) {
        val normalized = normalizeWord(word)
        if (normalized.isEmpty()) return
        savedWordDao.deleteByWord(normalized)
    }

    private fun CachedDefinitionEntity.toDomain(
        fromCache: Boolean,
        heardAs: String? = null,
        suggestions: List<String> = emptyList(),
    ): WordDefinition =
        WordDefinition(
            word = word,
            phonetic = phonetic,
            partOfSpeech = partOfSpeech,
            definition = definition,
            example = example,
            cachedAt = cachedAt,
            fromCache = fromCache,
            heardAs = heardAs,
            suggestions = suggestions,
        )

    private fun SavedWordEntity.toDomain(): SavedWord =
        SavedWord(
            word = word,
            definition = definition,
            savedAt = savedAt,
        )

    companion object {
        fun normalizeWord(raw: String): String = raw.trim().lowercase(Locale.ROOT)
    }
}
