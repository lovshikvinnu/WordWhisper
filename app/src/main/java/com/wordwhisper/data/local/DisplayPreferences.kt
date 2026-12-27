package com.wordwhisper.data.local

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DisplaySettings(
    val floatingCardEnabled: Boolean = true,
    val lockScreenNotificationsEnabled: Boolean = true,
    val requireTriggerPrefix: Boolean = false,
)

/**
 * Lightweight SharedPreferences-backed holder for display and trigger toggles.
 */
class DisplayPreferences(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(
        DisplaySettings(
            floatingCardEnabled = prefs.getBoolean(KEY_FLOATING_CARD, true),
            lockScreenNotificationsEnabled = prefs.getBoolean(KEY_LOCK_SCREEN_NOTIFICATIONS, true),
            requireTriggerPrefix = prefs.getBoolean(KEY_REQUIRE_TRIGGER_PREFIX, false),
        )
    )
    val settings: StateFlow<DisplaySettings> = _settings.asStateFlow()

    fun setFloatingCardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FLOATING_CARD, enabled).apply()
        _settings.value = _settings.value.copy(floatingCardEnabled = enabled)
    }

    fun setLockScreenNotificationsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCK_SCREEN_NOTIFICATIONS, enabled).apply()
        _settings.value = _settings.value.copy(lockScreenNotificationsEnabled = enabled)
    }

    fun setRequireTriggerPrefix(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REQUIRE_TRIGGER_PREFIX, enabled).apply()
        _settings.value = _settings.value.copy(requireTriggerPrefix = enabled)
    }

    companion object {
        private const val PREFS_NAME = "wordwhisper_display_prefs"
        private const val KEY_FLOATING_CARD = "floating_card_enabled"
        private const val KEY_LOCK_SCREEN_NOTIFICATIONS = "lock_screen_notifications_enabled"
        private const val KEY_REQUIRE_TRIGGER_PREFIX = "require_trigger_prefix"
    }
}
