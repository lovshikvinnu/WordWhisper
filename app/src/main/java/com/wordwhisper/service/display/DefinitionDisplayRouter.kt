package com.wordwhisper.service.display

enum class DefinitionDisplayTarget {
    IN_APP,
    FLOATING_OVERLAY,
    LOCK_SCREEN_NOTIFICATION,
    NONE,
}

/**
 * Pure Kotlin routing policy deciding where a resolved spoken-word definition should appear.
 */
object DefinitionDisplayRouter {

    fun route(
        isAppInForeground: Boolean,
        isScreenInteractive: Boolean,
        hasOverlayPermission: Boolean,
        floatingCardEnabled: Boolean,
        lockScreenNotificationsEnabled: Boolean,
    ): DefinitionDisplayTarget {
        // 1. Screen off: never attach an overlay; show silent lock-screen notification if enabled.
        if (!isScreenInteractive) {
            return if (lockScreenNotificationsEnabled) {
                DefinitionDisplayTarget.LOCK_SCREEN_NOTIFICATION
            } else {
                DefinitionDisplayTarget.NONE
            }
        }

        // 2. App already visible in foreground: update in-app VocabularyCard directly.
        if (isAppInForeground) {
            return DefinitionDisplayTarget.IN_APP
        }

        // 3. Screen on & another app is open: prefer floating overlay, else honor notification toggle.
        return when {
            floatingCardEnabled && hasOverlayPermission -> DefinitionDisplayTarget.FLOATING_OVERLAY
            lockScreenNotificationsEnabled -> DefinitionDisplayTarget.LOCK_SCREEN_NOTIFICATION
            else -> DefinitionDisplayTarget.NONE
        }
    }
}
