package com.wordwhisper.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import com.wordwhisper.ui.settings.SettingsScreen
import com.wordwhisper.ui.settings.SettingsViewModel

private const val ROUTE_SETTINGS = "settings"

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
    val showBottomBar = currentDestination?.route != ROUTE_SETTINGS

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp,
                ) {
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
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = WordWhisperDestination.READING.route,
            modifier = Modifier.padding(innerPadding),
            enterTransition = { fadeIn(tween(220)) },
            exitTransition = { fadeOut(tween(180)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { fadeOut(tween(180)) },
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
                ReadingSessionScreen(
                    viewModel = sessionViewModel,
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                )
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

            composable(
                route = ROUTE_SETTINGS,
                enterTransition = {
                    slideInHorizontally(tween(240)) { it / 4 } + fadeIn(tween(220))
                },
                exitTransition = {
                    slideOutHorizontally(tween(200)) { it / 4 } + fadeOut(tween(160))
                },
                popEnterTransition = { fadeIn(tween(220)) },
                popExitTransition = {
                    slideOutHorizontally(tween(220)) { it / 4 } + fadeOut(tween(180))
                },
            ) {
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.factory(
                        displayPreferences = container.displayPreferences,
                        observeSavedWordsUseCase = container.observeSavedWordsUseCase,
                    ),
                )
                SettingsScreen(
                    viewModel = settingsViewModel,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
