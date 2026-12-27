package com.wordwhisper.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wordwhisper.data.local.DisplayPreferences
import com.wordwhisper.data.local.DisplaySettings
import com.wordwhisper.domain.model.SavedWord
import com.wordwhisper.domain.usecase.ObserveSavedWordsUseCase
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class SettingsUiState(
    val displaySettings: DisplaySettings = DisplaySettings(),
    val savedWords: List<SavedWord> = emptyList(),
)

class SettingsViewModel(
    private val displayPreferences: DisplayPreferences,
    observeSavedWordsUseCase: ObserveSavedWordsUseCase,
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> = combine(
        displayPreferences.settings,
        observeSavedWordsUseCase(),
    ) { settings, saved ->
        SettingsUiState(
            displaySettings = settings,
            savedWords = saved,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(displaySettings = displayPreferences.settings.value),
    )

    fun onSetFloatingCardEnabled(enabled: Boolean) {
        displayPreferences.setFloatingCardEnabled(enabled)
    }

    fun onSetLockScreenNotificationsEnabled(enabled: Boolean) {
        displayPreferences.setLockScreenNotificationsEnabled(enabled)
    }

    fun onSetRequireTriggerPrefix(enabled: Boolean) {
        displayPreferences.setRequireTriggerPrefix(enabled)
    }

    companion object {
        fun factory(
            displayPreferences: DisplayPreferences,
            observeSavedWordsUseCase: ObserveSavedWordsUseCase,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(
                    displayPreferences = displayPreferences,
                    observeSavedWordsUseCase = observeSavedWordsUseCase,
                ) as T
            }
        }
    }
}
