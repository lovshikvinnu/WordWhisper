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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

class DictionaryRepositoryImpl(
    private val cachedDefinitionDao: CachedDefinitionDao,
    private val savedWordDao: SavedWordDao,
    private val apiClient: DictionaryApiClient,
    private val clock: () -> Long = System::currentTimeMillis,
) : DictionaryRepository {

    override suspend fun lookupWord(rawWord: String): LookupResult {
        val normalized = normalizeWord(rawWord)
        if (normalized.isEmpty()) {
            return LookupResult.EmptyInput
        }

        // 1. Check local Room cache first.
        cachedDefinitionDao.getByWord(normalized)?.let { cached ->
            return LookupResult.Success(cached.toDomain(fromCache = true))
        }

        // 2. Fallback to the keyless Free Dictionary API (with 5xx retry in client).
        return when (val response = apiClient.fetchDefinition(normalized)) {
            is DictionaryApiResponse.Success -> {
                val remote = response.definition
                val now = clock()
                val entity = CachedDefinitionEntity(
                    word = normalized,
                    phonetic = remote.phonetic,
                    partOfSpeech = remote.partOfSpeech,
                    definition = remote.definition,
                    example = remote.example,
                    cachedAt = now,
                )
                cachedDefinitionDao.upsert(entity)
                LookupResult.Success(entity.toDomain(fromCache = false))
            }

            is DictionaryApiResponse.NotFound -> LookupResult.NotFound(normalized)

            is DictionaryApiResponse.Error -> LookupResult.NetworkError(
                word = normalized,
                message = response.message,
            )
        }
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

    private fun CachedDefinitionEntity.toDomain(fromCache: Boolean): WordDefinition =
        WordDefinition(
            word = word,
            phonetic = phonetic,
            partOfSpeech = partOfSpeech,
            definition = definition,
            example = example,
            cachedAt = cachedAt,
            fromCache = fromCache,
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
