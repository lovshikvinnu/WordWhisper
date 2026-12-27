package com.wordwhisper.di

import android.content.Context
import androidx.room.Room
import com.wordwhisper.data.local.DisplayPreferences
import com.wordwhisper.data.local.WordWhisperDatabase
import com.wordwhisper.data.remote.DictionaryApiClient
import com.wordwhisper.data.remote.FreeDictionaryApiClient
import com.wordwhisper.data.repository.DictionaryRepositoryImpl
import com.wordwhisper.domain.repository.DictionaryRepository
import com.wordwhisper.domain.usecase.LookupWordUseCase
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import com.wordwhisper.domain.usecase.SaveWordUseCase
import com.wordwhisper.domain.util.FuzzyWordMatcher
import com.wordwhisper.service.ReadingSessionController

/**
 * Manual constructor-injection container for Milestone 1.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    private val database: WordWhisperDatabase = Room.databaseBuilder(
        appContext,
        WordWhisperDatabase::class.java,
        WordWhisperDatabase.DATABASE_NAME,
    ).build()

    // Lazily loaded off the main thread on first spoken-word or fuzzy fallback lookup.
    private val fuzzyWordMatcherLazy: FuzzyWordMatcher? by lazy {
        runCatching {
            appContext.assets.open("wordlist_en.txt").use { stream ->
                FuzzyWordMatcher.fromStream(stream)
            }
        }.getOrNull()
    }

    fun getFuzzyWordMatcher(): FuzzyWordMatcher? = fuzzyWordMatcherLazy

    private val apiClient: DictionaryApiClient = FreeDictionaryApiClient()

    val dictionaryRepository: DictionaryRepository = DictionaryRepositoryImpl(
        cachedDefinitionDao = database.cachedDefinitionDao(),
        savedWordDao = database.savedWordDao(),
        apiClient = apiClient,
        wordMatcherProvider = ::getFuzzyWordMatcher,
    )

    val lookupWordUseCase: LookupWordUseCase = LookupWordUseCase(dictionaryRepository)
    val saveWordUseCase: SaveWordUseCase = SaveWordUseCase(dictionaryRepository)
    val removeSavedWordUseCase: RemoveSavedWordUseCase = RemoveSavedWordUseCase(dictionaryRepository)
    val observeSavedWordsUseCase: ObserveSavedWordsUseCase =
        ObserveSavedWordsUseCase(dictionaryRepository)

    val sessionController: ReadingSessionController = ReadingSessionController()
    val displayPreferences: DisplayPreferences = DisplayPreferences(appContext)
}
