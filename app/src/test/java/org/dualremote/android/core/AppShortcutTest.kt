package org.dualremote.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppShortcutTest {
    @Test
    fun discoveredLaunchLinkOnlyAppliesToTheBoxThatProvidedIt() {
        val shortcut = AppShortcut("shortcut", "Example", "org.example.tv",
            boxLink = "example://", boxLinkDevice = "box1")
        assertEquals("example://", shortcut.launchTarget("box1"))
        assertEquals("org.example.tv", shortcut.launchTarget("box2"))
        assertEquals("org.example.tv", shortcut.copy(boxLink = "").launchTarget("box1"))
    }

    @Test
    fun packageNamesBecomeMarketLaunchLinks() {
        assertEquals("market://launch?id=org.jellyfin.androidtv", shortcutLaunchLink(" org.jellyfin.androidtv "))
    }

    @Test
    fun preservesContentAndSchemeOnlyLinks() {
        val link = "https://www.youtube.com/watch?v=example&start=20"
        assertEquals(link, shortcutLaunchLink(link))
        assertEquals("plex://", shortcutLaunchLink("plex://"))
        assertEquals("twitch://home", shortcutLaunchLink("twitch://home"))
    }

    @Test
    fun rejectsBlankAndInvalidTargets() {
        for (target in listOf("", "Jellyfin TV", "https://", "https:/missing-host", "app://has space")) {
            assertNull(target, shortcutLaunchLink(target))
        }
    }
}
