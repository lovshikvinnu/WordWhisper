package com.wordwhisper.data.repository

import com.wordwhisper.data.local.OfflineDictionary
import com.wordwhisper.data.local.OfflineDictionaryEntry
import com.wordwhisper.data.local.dao.CachedDefinitionDao
import com.wordwhisper.data.local.dao.SavedWordDao
import com.wordwhisper.data.local.entity.CachedDefinitionEntity
import com.wordwhisper.data.local.entity.SavedWordEntity
import com.wordwhisper.data.remote.DictionaryApiClient
import com.wordwhisper.data.remote.DictionaryApiResponse
import com.wordwhisper.data.remote.RemoteDefinition
import com.wordwhisper.domain.model.DefinitionSource
import com.wordwhisper.domain.model.LookupResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryRepositoryImplTest {

    @Test
    fun `blank input returns EmptyInput without querying cache or network`() = runTest {
        val fakeCache = FakeCachedDefinitionDao()
        val fakeApi = FakeDictionaryApiClient(DictionaryApiResponse.NotFound)
        val repo = DictionaryRepositoryImpl(fakeCache, FakeSavedWordDao(), fakeApi)

        val result = repo.lookupWord("   ")
        assertEquals(LookupResult.EmptyInput, result)
        assertEquals(0, fakeCache.readCount)
        assertEquals(0, fakeApi.callCount)
    }

    @Test
    fun `cache hit returns cached result and skips API`() = runTest {
        val fakeCache = FakeCachedDefinitionDao().apply {
            upsert(
                CachedDefinitionEntity(
                    word = "eloquent",
                    phonetic = "/ˈɛl.ə.kwənt/",
                    partOfSpeech = "adjective",
                    definition = "Fluent or persuasive in speaking or writing.",
                    example = "An eloquent speech.",
                    cachedAt = 1_000L,
                )
            )
        }
        val fakeApi = FakeDictionaryApiClient(DictionaryApiResponse.NotFound)
        val repo = DictionaryRepositoryImpl(fakeCache, FakeSavedWordDao(), fakeApi)

        val result = repo.lookupWord("  Eloquent ")
        assertTrue(result is LookupResult.Success)
        val wordDef = (result as LookupResult.Success).definition
        assertTrue(wordDef.fromCache)
        assertEquals(DefinitionSource.CACHED, wordDef.source)
        assertEquals("eloquent", wordDef.word)
        assertEquals(0, fakeApi.callCount)
    }

    @Test
    fun `offline dictionary hit skips API in airplane mode`() = runTest {
        val fakeOffline = FakeOfflineDictionary(
            mapOf(
                "ephemeral" to OfflineDictionaryEntry(
                    word = "ephemeral",
                    partOfSpeech = "adjective",
                    definition = "Lasting a very short time.",
                    example = null,
                )
            )
        )
        val fakeApi = FakeDictionaryApiClient(DictionaryApiResponse.Error("No network"))
        val repo = DictionaryRepositoryImpl(
            cachedDefinitionDao = FakeCachedDefinitionDao(),
            savedWordDao = FakeSavedWordDao(),
            apiClient = fakeApi,
            offlineDictionary = fakeOffline,
            isOnline = { false },
        )

        val result = repo.lookupWord("ephemeral") as LookupResult.Success
        assertEquals(DefinitionSource.OFFLINE_DICTIONARY, result.definition.source)
        assertEquals("Lasting a very short time.", result.definition.definition)
        assertEquals(0, fakeApi.callCount)
    }

    @Test
    fun `offline dictionary hit falls back cleanly when online API fails`() = runTest {
        val fakeOffline = FakeOfflineDictionary(
            mapOf(
                "phlegmatic" to OfflineDictionaryEntry(
                    word = "phlegmatic",
                    partOfSpeech = "adjective",
                    definition = "Having an unemotional and stolidly calm disposition.",
                    example = null,
                )
            )
        )
        val fakeApi = FakeDictionaryApiClient(DictionaryApiResponse.Error("HTTP 503", statusCode = 503))
        val repo = DictionaryRepositoryImpl(
            cachedDefinitionDao = FakeCachedDefinitionDao(),
            savedWordDao = FakeSavedWordDao(),
            apiClient = fakeApi,
            offlineDictionary = fakeOffline,
            isOnline = { true },
        )

        val result = repo.lookupWord("phlegmatic") as LookupResult.Success
        assertEquals(DefinitionSource.OFFLINE_DICTIONARY, result.definition.source)
        assertEquals(1, fakeApi.callCount)
    }

    @Test
    fun `offline dictionary hit enriches and caches when online API succeeds`() = runTest {
        val fakeCache = FakeCachedDefinitionDao()
        val fakeOffline = FakeOfflineDictionary(
            mapOf(
                "quell" to OfflineDictionaryEntry(
                    word = "quell",
                    partOfSpeech = "verb",
                    definition = "Offline gloss for quell.",
                    example = null,
                )
            )
        )
        val fakeApi = FakeDictionaryApiClient(
            DictionaryApiResponse.Success(
                RemoteDefinition(
                    word = "quell",
                    phonetic = "/kwɛl/",
                    partOfSpeech = "verb",
                    definition = "Put an end to, typically by force.",
                    example = "Extra troops were called to quell the unrest.",
                )
            )
        )
        val repo = DictionaryRepositoryImpl(
            cachedDefinitionDao = fakeCache,
            savedWordDao = FakeSavedWordDao(),
            apiClient = fakeApi,
            offlineDictionary = fakeOffline,
            isOnline = { true },
            clock = { 55_000L },
        )

        val first = repo.lookupWord("quell") as LookupResult.Success
        assertEquals(DefinitionSource.ONLINE, first.definition.source)
        assertEquals("/kwɛl/", first.definition.phonetic)
        assertEquals(1, fakeApi.callCount)

        val second = repo.lookupWord("quell") as LookupResult.Success
        assertEquals(DefinitionSource.CACHED, second.definition.source)
        assertEquals(1, fakeApi.callCount)
    }

    @Test
    fun `lemmatizer resolves inflected word against offline dictionary`() = runTest {
        val fakeOffline = FakeOfflineDictionary(
            mapOf(
                "ephemeral" to OfflineDictionaryEntry(
                    word = "ephemeral",
                    partOfSpeech = "adjective",
                    definition = "Lasting a very short time.",
                    example = null,
                )
            )
        )
        val repo = DictionaryRepositoryImpl(
            cachedDefinitionDao = FakeCachedDefinitionDao(),
            savedWordDao = FakeSavedWordDao(),
            apiClient = FakeDictionaryApiClient(DictionaryApiResponse.NotFound),
            offlineDictionary = fakeOffline,
            isOnline = { false },
        )

        val result = repo.lookupWord("ephemerally") as LookupResult.Success
        assertEquals("ephemeral", result.definition.word)
        assertEquals("ephemerally", result.definition.heardAs)
        assertEquals(DefinitionSource.OFFLINE_DICTIONARY, result.definition.source)
    }

    @Test
    fun `cache miss fetches from API and persists to cache`() = runTest {
        val fakeCache = FakeCachedDefinitionDao()
        val fakeApi = FakeDictionaryApiClient(
            DictionaryApiResponse.Success(
                RemoteDefinition(
                    word = "sonder",
                    phonetic = null,
                    partOfSpeech = "noun",
                    definition = "The realization that every passerby has a vivid life.",
                    example = null,
                )
            )
        )
        val repo = DictionaryRepositoryImpl(
            cachedDefinitionDao = fakeCache,
            savedWordDao = FakeSavedWordDao(),
            apiClient = fakeApi,
            clock = { 42_000L },
        )

        val first = repo.lookupWord("Sonder") as LookupResult.Success
        assertFalse(first.definition.fromCache)
        assertEquals(DefinitionSource.ONLINE, first.definition.source)
        assertEquals(42_000L, first.definition.cachedAt)
        assertEquals(1, fakeApi.callCount)

        val second = repo.lookupWord("sonder") as LookupResult.Success
        assertTrue(second.definition.fromCache)
        assertEquals(DefinitionSource.CACHED, second.definition.source)
        assertEquals(1, fakeApi.callCount)
    }

    @Test
    fun `not found response is not cached`() = runTest {
        val fakeCache = FakeCachedDefinitionDao()
        val fakeApi = FakeDictionaryApiClient(DictionaryApiResponse.NotFound)
        val repo = DictionaryRepositoryImpl(fakeCache, FakeSavedWordDao(), fakeApi)

        val result = repo.lookupWord("qwertyuiop")
        assertEquals(LookupResult.NotFound("qwertyuiop"), result)
        assertEquals(null, fakeCache.getByWord("qwertyuiop"))
    }

    @Test
    fun `save search and delete saved words works`() = runTest {
        val fakeSaved = FakeSavedWordDao()
        val repo = DictionaryRepositoryImpl(
            cachedDefinitionDao = FakeCachedDefinitionDao(),
            savedWordDao = fakeSaved,
            apiClient = FakeDictionaryApiClient(DictionaryApiResponse.NotFound),
            clock = { 99_000L },
        )

        repo.saveWord("Ephemeral", "Lasting for a very short time.")
        repo.saveWord("Resilient", "Able to recover quickly from difficulties.")

        assertTrue(repo.observeIsSaved("ephemeral").first())
        assertEquals(1, repo.observeSavedWords("short").first().size)

        repo.removeSavedWord("ephemeral")
        assertFalse(repo.observeIsSaved("ephemeral").first())
        assertEquals(1, repo.observeSavedWords().first().size)
    }

    private class FakeOfflineDictionary(
        private val entries: Map<String, OfflineDictionaryEntry>,
    ) : OfflineDictionary {
        override suspend fun lookup(word: String): OfflineDictionaryEntry? = entries[word]
    }

    private class FakeCachedDefinitionDao : CachedDefinitionDao {
        private val store = mutableMapOf<String, CachedDefinitionEntity>()
        var readCount = 0

        override suspend fun getByWord(word: String): CachedDefinitionEntity? {
            readCount++
            return store[word]
        }

        override suspend fun upsert(entity: CachedDefinitionEntity) {
            store[entity.word] = entity
        }
    }

    private class FakeSavedWordDao : SavedWordDao {
        private val flow = MutableStateFlow<Map<String, SavedWordEntity>>(emptyMap())

        override fun observeAll(): Flow<List<SavedWordEntity>> =
            flow.map { it.values.sortedByDescending(SavedWordEntity::savedAt) }

        override fun search(query: String): Flow<List<SavedWordEntity>> =
            flow.map { map ->
                map.values
                    .filter {
                        it.word.contains(query, ignoreCase = true) ||
                            it.definition.contains(query, ignoreCase = true)
                    }
                    .sortedByDescending(SavedWordEntity::savedAt)
            }

        override fun observeIsSaved(word: String): Flow<Boolean> =
            flow.map { it.containsKey(word) }

        override suspend fun upsert(entity: SavedWordEntity) {
            flow.value = flow.value + (entity.word to entity)
        }

        override suspend fun deleteByWord(word: String) {
            flow.value = flow.value - word
        }
    }

    private class FakeDictionaryApiClient(
        private val response: DictionaryApiResponse,
    ) : DictionaryApiClient {
        var callCount = 0

        override suspend fun fetchDefinition(normalizedWord: String): DictionaryApiResponse {
            callCount++
            return response
        }
    }
}
