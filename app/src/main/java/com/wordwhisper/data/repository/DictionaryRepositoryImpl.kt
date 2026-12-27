package com.wordwhisper.data.repository

import com.wordwhisper.data.local.OfflineDictionary
import com.wordwhisper.data.local.OfflineDictionaryEntry
import com.wordwhisper.data.local.dao.CachedDefinitionDao
import com.wordwhisper.data.local.dao.SavedWordDao
import com.wordwhisper.data.local.entity.CachedDefinitionEntity
import com.wordwhisper.data.local.entity.SavedWordEntity
import com.wordwhisper.data.remote.DictionaryApiClient
import com.wordwhisper.data.remote.DictionaryApiResponse
import com.wordwhisper.domain.model.DefinitionSource
import com.wordwhisper.domain.model.LookupResult
import com.wordwhisper.domain.model.SavedWord
import com.wordwhisper.domain.model.WordDefinition
import com.wordwhisper.domain.repository.DictionaryRepository
import com.wordwhisper.domain.util.FuzzyWordMatcher
import com.wordwhisper.domain.util.Lemmatizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale

class DictionaryRepositoryImpl(
    private val cachedDefinitionDao: CachedDefinitionDao,
    private val savedWordDao: SavedWordDao,
    private val apiClient: DictionaryApiClient,
    private val offlineDictionary: OfflineDictionary? = null,
    private val wordMatcherProvider: (() -> FuzzyWordMatcher?)? = null,
    private val isOnline: () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
) : DictionaryRepository {

    override suspend fun lookupWord(rawWord: String, isSpokenWord: Boolean): LookupResult {
        val normalized = normalizeWord(rawWord)
        if (normalized.isEmpty()) {
            return LookupResult.EmptyInput
        }

        // 1. Exact Room cached_definitions hit.
        cachedDefinitionDao.getByWord(normalized)?.let { cached ->
            return LookupResult.Success(cached.toDomain(source = DefinitionSource.CACHED))
        }

        // 2. Exact bundled offline dictionary hit (instant, works in airplane mode).
        //    When online, attempt Free Dictionary API enrichment; on any error/404,
        //    return the offline entry seamlessly without error.
        resolveFromOfflineOrEnrich(
            targetWord = normalized,
            heardAs = null,
            suggestions = emptyList(),
        )?.let { return it }

        // 3. Exact online API lookup when offline dictionary does not have the word.
        var exactOnlineError: LookupResult.NetworkError? = null
        if (isOnline()) {
            when (val onlineResult = fetchOnlineAndCache(normalized, heardAs = null, suggestions = emptyList())) {
                is LookupResult.Success -> return onlineResult
                is LookupResult.NetworkError -> exactOnlineError = onlineResult
                is LookupResult.NotFound, LookupResult.EmptyInput -> Unit
            }
        }

        // 4. Lightweight lemmatization / inflection fallback (e.g. "ephemerally" -> "ephemeral").
        for (lemma in Lemmatizer.candidates(normalized)) {
            resolveCandidate(
                candidate = lemma,
                heardAs = normalized,
                suggestions = emptyList(),
            )?.let { return it }
        }

        // 5. Phonetic + Levenshtein fuzzy match fallback.
        val matcher = getMatcherOnIo()
        val fuzzyMatch = matcher?.match(normalized)
        if (fuzzyMatch != null && fuzzyMatch.word != normalized) {
            resolveCandidate(
                candidate = fuzzyMatch.word,
                heardAs = normalized,
                suggestions = fuzzyMatch.suggestions,
            )?.let { return it }
        }

        if (exactOnlineError != null && offlineDictionary == null) {
            return exactOnlineError
        }

        val suggestions = matcher?.suggest(normalized, maxSuggestions = 2).orEmpty()
        return LookupResult.NotFound(word = normalized, suggestions = suggestions)
    }

    private suspend fun resolveCandidate(
        candidate: String,
        heardAs: String,
        suggestions: List<String>,
    ): LookupResult.Success? {
        cachedDefinitionDao.getByWord(candidate)?.let { cached ->
            return LookupResult.Success(
                cached.toDomain(
                    source = DefinitionSource.CACHED,
                    heardAs = heardAs,
                    suggestions = suggestions,
                )
            )
        }

        resolveFromOfflineOrEnrich(candidate, heardAs, suggestions)?.let { return it }

        if (isOnline()) {
            val onlineResult = fetchOnlineAndCache(candidate, heardAs, suggestions)
            if (onlineResult is LookupResult.Success) {
                return onlineResult
            }
        }
        return null
    }

    private suspend fun resolveFromOfflineOrEnrich(
        targetWord: String,
        heardAs: String?,
        suggestions: List<String>,
    ): LookupResult.Success? {
        val offlineEntry = offlineDictionary?.lookup(targetWord) ?: return null

        if (isOnline()) {
            val enriched = fetchOnlineAndCache(targetWord, heardAs = heardAs, suggestions = suggestions)
            if (enriched is LookupResult.Success) {
                return enriched
            }
        }

        return LookupResult.Success(
            offlineEntry.toDomain(
                heardAs = heardAs,
                suggestions = suggestions,
                timestamp = clock(),
            )
        )
    }

    private suspend fun fetchOnlineAndCache(
        targetWord: String,
        heardAs: String?,
        suggestions: List<String>,
    ): LookupResult =
        when (val response = apiClient.fetchDefinition(targetWord)) {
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
                        source = DefinitionSource.ONLINE,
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
        source: DefinitionSource,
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
            fromCache = source == DefinitionSource.CACHED,
            source = source,
            heardAs = heardAs,
            suggestions = suggestions,
        )

    private fun OfflineDictionaryEntry.toDomain(
        heardAs: String?,
        suggestions: List<String>,
        timestamp: Long,
    ): WordDefinition =
        WordDefinition(
            word = word,
            phonetic = null,
            partOfSpeech = partOfSpeech,
            definition = definition,
            example = example,
            cachedAt = timestamp,
            fromCache = false,
            source = DefinitionSource.OFFLINE_DICTIONARY,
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
