package com.wordwhisper.service.display

import org.junit.Assert.assertEquals
import org.junit.Test

class DefinitionDisplayRouterTest {

    @Test
    fun `screen off routes to lock-screen notification when enabled`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = false,
            isScreenInteractive = false,
            hasOverlayPermission = true,
            floatingCardEnabled = true,
            lockScreenNotificationsEnabled = true,
        )
        assertEquals(DefinitionDisplayTarget.LOCK_SCREEN_NOTIFICATION, target)
    }

    @Test
    fun `screen off never shows overlay and returns NONE when notifications disabled`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = true,
            isScreenInteractive = false,
            hasOverlayPermission = true,
            floatingCardEnabled = true,
            lockScreenNotificationsEnabled = false,
        )
        assertEquals(DefinitionDisplayTarget.NONE, target)
    }

    @Test
    fun `app in foreground with screen on routes IN_APP`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = true,
            isScreenInteractive = true,
            hasOverlayPermission = true,
            floatingCardEnabled = true,
            lockScreenNotificationsEnabled = true,
        )
        assertEquals(DefinitionDisplayTarget.IN_APP, target)
    }

    @Test
    fun `background with screen on and overlay permission shows FLOATING_OVERLAY`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = false,
            isScreenInteractive = true,
            hasOverlayPermission = true,
            floatingCardEnabled = true,
            lockScreenNotificationsEnabled = true,
        )
        assertEquals(DefinitionDisplayTarget.FLOATING_OVERLAY, target)
    }

    @Test
    fun `background without overlay permission falls back to notification when enabled`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = false,
            isScreenInteractive = true,
            hasOverlayPermission = false,
            floatingCardEnabled = true,
            lockScreenNotificationsEnabled = true,
        )
        assertEquals(DefinitionDisplayTarget.LOCK_SCREEN_NOTIFICATION, target)
    }

    @Test
    fun `background without overlay permission returns NONE when notifications disabled`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = false,
            isScreenInteractive = true,
            hasOverlayPermission = false,
            floatingCardEnabled = true,
            lockScreenNotificationsEnabled = false,
        )
        assertEquals(DefinitionDisplayTarget.NONE, target)
    }

    @Test
    fun `background with floating toggle off falls back to notification when enabled`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = false,
            isScreenInteractive = true,
            hasOverlayPermission = true,
            floatingCardEnabled = false,
            lockScreenNotificationsEnabled = true,
        )
        assertEquals(DefinitionDisplayTarget.LOCK_SCREEN_NOTIFICATION, target)
    }

    @Test
    fun `background with both toggles off returns NONE`() {
        val target = DefinitionDisplayRouter.route(
            isAppInForeground = false,
            isScreenInteractive = true,
            hasOverlayPermission = true,
            floatingCardEnabled = false,
            lockScreenNotificationsEnabled = false,
        )
        assertEquals(DefinitionDisplayTarget.NONE, target)
    }
}
