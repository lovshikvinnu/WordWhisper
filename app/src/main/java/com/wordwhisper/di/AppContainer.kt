package com.wordwhisper.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import com.wordwhisper.data.local.DisplayPreferences
import com.wordwhisper.data.local.OfflineDictionary
import com.wordwhisper.data.local.SqliteOfflineDictionary
import com.wordwhisper.data.local.WordWhisperDatabase
import com.wordwhisper.data.remote.DictionaryApiClient
import com.wordwhisper.data.remote.FreeDictionaryApiClient
import com.wordwhisper.data.repository.DictionaryRepositoryImpl
import com.wordwhisper.data.repository.SessionHistoryRepositoryImpl
import com.wordwhisper.domain.repository.DictionaryRepository
import com.wordwhisper.domain.repository.SessionHistoryRepository
import com.wordwhisper.domain.usecase.LookupWordUseCase
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import com.wordwhisper.domain.usecase.SaveWordUseCase
import com.wordwhisper.domain.util.FuzzyWordMatcher
import com.wordwhisper.service.ReadingSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual constructor-injection container.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(ConnectivityManager::class.java)

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val database: WordWhisperDatabase = Room.databaseBuilder(
        appContext,
        WordWhisperDatabase::class.java,
        WordWhisperDatabase.DATABASE_NAME,
    )
        .addMigrations(WordWhisperDatabase.MIGRATION_1_2)
        .build()

    private val offlineDictionary: OfflineDictionary = SqliteOfflineDictionary(appContext)

    // Lazily loaded off the main thread on first spoken-word or fuzzy fallback lookup.
    private val fuzzyWordMatcherLazy: FuzzyWordMatcher? by lazy {
        runCatching {
            appContext.assets.open("wordlist_en.txt").use { stream ->
                FuzzyWordMatcher.fromStream(stream)
            }
        }.getOrNull()
    }

    fun getFuzzyWordMatcher(): FuzzyWordMatcher? = fuzzyWordMatcherLazy

    private fun isNetworkValidated(): Boolean {
        val cm = connectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private val apiClient: DictionaryApiClient = FreeDictionaryApiClient()

    val dictionaryRepository: DictionaryRepository = DictionaryRepositoryImpl(
        cachedDefinitionDao = database.cachedDefinitionDao(),
        savedWordDao = database.savedWordDao(),
        apiClient = apiClient,
        offlineDictionary = offlineDictionary,
        wordMatcherProvider = ::getFuzzyWordMatcher,
        isOnline = ::isNetworkValidated,
    )

    val lookupWordUseCase: LookupWordUseCase = LookupWordUseCase(dictionaryRepository)
    val saveWordUseCase: SaveWordUseCase = SaveWordUseCase(dictionaryRepository)
    val removeSavedWordUseCase: RemoveSavedWordUseCase = RemoveSavedWordUseCase(dictionaryRepository)
    val observeSavedWordsUseCase: ObserveSavedWordsUseCase =
        ObserveSavedWordsUseCase(dictionaryRepository)

    val sessionController: ReadingSessionController = ReadingSessionController()
    val displayPreferences: DisplayPreferences = DisplayPreferences(appContext)
    val sessionHistoryRepository: SessionHistoryRepository =
        SessionHistoryRepositoryImpl(database.readingSessionDao())
}
