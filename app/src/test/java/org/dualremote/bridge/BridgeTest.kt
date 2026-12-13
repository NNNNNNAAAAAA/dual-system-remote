package org.dualremote.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

class BridgeTest {
    @Test
    fun catalogueKeepsTheTvNameAndIcon() {
        val apps = listOf(BoxApp("org.example.tv", "电视应用", "YXNkZg=="))
        assertEquals(apps, Bridge.readApps(encoded("selected-phone", apps), "selected-phone"))
    }

    @Test
    fun extendedCatalogueCarriesLinksAndKeepsTheLegacyFormatReadable() {
        val apps = listOf(
            BoxApp("com.netflix.ninja", "Netflix", "", "https://www.netflix.com/browse"),
            BoxApp("org.example.tv", "Example", "", "mytvapp://open")
        )
        assertEquals(apps, Bridge.readApps(encoded("session", apps, true), "session"))
        assertEquals(apps.map { it.copy(launchLink = "") }, Bridge.readApps(encoded("session", apps), "session"))
        assertEquals(emptyList<BoxApp>(), Bridge.readApps(encoded("session", emptyList(), true), "session"))
    }

    @Test
    fun extendedCatalogueRejectsUnsafeLinks() {
        val app = BoxApp("org.example.tv", "Example", "", "intent://launch")
        assertThrows(IOException::class.java) {
            Bridge.readApps(encoded("session", listOf(app), true), "session")
        }
    }

    @Test
    fun rejectsAReplyForAnotherSync() {
        assertThrows(IOException::class.java) {
            Bridge.readApps(encoded("wrong-session", emptyList()), "active-session")
        }
    }

    @Test
    fun rejectsAnInvalidPackageOrAnOversizedIcon() {
        for (app in listOf(BoxApp("bad/uri", "Label", ""), BoxApp("org.example.tv", "Label", "A".repeat(52_001)))) {
            assertThrows(IOException::class.java) { Bridge.readApps(encoded("session", listOf(app)), "session") }
        }
    }

    private fun encoded(token: String, apps: List<BoxApp>, withLinks: Boolean = false): DataInputStream {
        val output = ByteArrayOutputStream()
        Bridge.writeApps(DataOutputStream(output), token, apps, withLinks)
        return DataInputStream(output.toByteArray().inputStream())
    }
}
