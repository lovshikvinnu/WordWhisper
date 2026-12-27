package com.wordwhisper.di

import android.content.Context
import androidx.room.Room
import com.wordwhisper.data.local.WordWhisperDatabase
import com.wordwhisper.data.remote.DictionaryApiClient
import com.wordwhisper.data.remote.FreeDictionaryApiClient
import com.wordwhisper.data.repository.DictionaryRepositoryImpl
import com.wordwhisper.domain.repository.DictionaryRepository
import com.wordwhisper.domain.usecase.LookupWordUseCase
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import com.wordwhisper.domain.usecase.RemoveSavedWordUseCase
import com.wordwhisper.domain.usecase.SaveWordUseCase
import com.wordwhisper.service.ReadingSessionController

/**
 * Manual constructor-injection container for Milestone 1.
 */
class AppContainer(context: Context) {

    private val database: WordWhisperDatabase = Room.databaseBuilder(
        context.applicationContext,
        WordWhisperDatabase::class.java,
        WordWhisperDatabase.DATABASE_NAME,
    ).build()

    private val apiClient: DictionaryApiClient = FreeDictionaryApiClient()

    val dictionaryRepository: DictionaryRepository = DictionaryRepositoryImpl(
        cachedDefinitionDao = database.cachedDefinitionDao(),
        savedWordDao = database.savedWordDao(),
        apiClient = apiClient,
    )

    val lookupWordUseCase: LookupWordUseCase = LookupWordUseCase(dictionaryRepository)
    val saveWordUseCase: SaveWordUseCase = SaveWordUseCase(dictionaryRepository)
    val removeSavedWordUseCase: RemoveSavedWordUseCase = RemoveSavedWordUseCase(dictionaryRepository)
    val observeSavedWordsUseCase: ObserveSavedWordsUseCase =
        ObserveSavedWordsUseCase(dictionaryRepository)

    val sessionController: ReadingSessionController = ReadingSessionController()
}
