package com.wordwhisper.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.wordwhisper.R
import com.wordwhisper.di.AppContainer
import com.wordwhisper.ui.history.HistoryScreen
import com.wordwhisper.ui.history.HistoryViewModel
import com.wordwhisper.ui.saved.SavedVocabularyScreen
import com.wordwhisper.ui.saved.SavedVocabularyViewModel
import com.wordwhisper.ui.session.ReadingSessionScreen
import com.wordwhisper.ui.session.ReadingSessionViewModel

private enum class WordWhisperDestination(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
) {
    READING("reading", R.string.tab_reading, Icons.AutoMirrored.Filled.MenuBook),
    SAVED("saved", R.string.tab_saved, Icons.Filled.Bookmark),
    HISTORY("history", R.string.tab_history, Icons.Filled.History),
}

@Composable
fun WordWhisperNavHost(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar {
                WordWhisperDestination.entries.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any {
                        it.route == destination.route
                    } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = stringResource(destination.labelRes),
                            )
                        },
                        label = { Text(stringResource(destination.labelRes)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = WordWhisperDestination.READING.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(WordWhisperDestination.READING.route) {
                val sessionViewModel: ReadingSessionViewModel = viewModel(
                    factory = ReadingSessionViewModel.factory(
                        lookupWordUseCase = container.lookupWordUseCase,
                        saveWordUseCase = container.saveWordUseCase,
                        removeSavedWordUseCase = container.removeSavedWordUseCase,
                        observeSavedWordsUseCase = container.observeSavedWordsUseCase,
                        sessionController = container.sessionController,
                        displayPreferences = container.displayPreferences,
                    ),
                )
                ReadingSessionScreen(viewModel = sessionViewModel)
            }

            composable(WordWhisperDestination.SAVED.route) {
                val savedViewModel: SavedVocabularyViewModel = viewModel(
                    factory = SavedVocabularyViewModel.factory(
                        observeSavedWordsUseCase = container.observeSavedWordsUseCase,
                        removeSavedWordUseCase = container.removeSavedWordUseCase,
                    ),
                )
                SavedVocabularyScreen(viewModel = savedViewModel)
            }

            composable(WordWhisperDestination.HISTORY.route) {
                val historyViewModel: HistoryViewModel = viewModel(
                    factory = HistoryViewModel.factory(
                        historyRepository = container.sessionHistoryRepository,
                        observeSavedWordsUseCase = container.observeSavedWordsUseCase,
                        saveWordUseCase = container.saveWordUseCase,
                        removeSavedWordUseCase = container.removeSavedWordUseCase,
                    ),
                )
                HistoryScreen(viewModel = historyViewModel)
            }
        }
    }
}
