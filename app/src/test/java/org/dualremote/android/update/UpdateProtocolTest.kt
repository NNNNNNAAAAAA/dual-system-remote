package org.dualremote.android.update

import org.dualremote.bridge.update.UpdateProtocol
import org.dualremote.bridge.update.UpdateRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.URL

class UpdateProtocolTest {
    @Test
    fun githubUsesSeparateManifestsAndPinsTheApkToItsReleaseTag() {
        val repo = "example/remote"
        val root = "https://github.com/$repo/releases"
        assertEquals("$root/latest/download/dualremote-update.json",
            UpdateProtocol.githubManifest(repo, UpdateProtocol.PHONE_PACKAGE).toString())
        assertEquals("$root/latest/download/dualremote-tv-update.json",
            UpdateProtocol.githubManifest(repo, UpdateProtocol.TV_PACKAGE).toString())
        val release = UpdateRelease(7, "0.1.6", 100, "a".repeat(64), "", "v0.1.18")
        assertEquals("$root/download/v0.1.18/DualSystemRemote-TV-Assistant-0.1.6.apk",
            UpdateProtocol.githubApk(repo, release, UpdateProtocol.TV_PACKAGE).toString())
        assertThrows(IllegalArgumentException::class.java) {
            UpdateProtocol.githubApk(repo, release.copy(githubTag = "../other/tag"), UpdateProtocol.TV_PACKAGE)
        }
    }

    @Test
    fun githubRedirectsRequireHttpsAndAnAllowedHost() {
        assertTrue(UpdateProtocol.isGitHubDownload(URL("https://release-assets.githubusercontent.com/file.apk")))
        for (invalid in listOf(
            "http://github.com/file.apk",
            "https://github.com.example.com/file.apk",
            "https://release-assets.githubusercontent.com.example.com/file.apk",
            "https://github.com:8080/file.apk",
            "https://user@github.com/file.apk",
        )) {
            assertFalse(invalid, UpdateProtocol.isGitHubDownload(URL(invalid)))
        }
    }

    @Test
    fun acceptsOnlyNewerReleaseWithMatchingPackageAndSigner() {
        val signers = setOf("signer")
        UpdateProtocol.validateIdentity(UpdateProtocol.PHONE_PACKAGE, 10, UpdateProtocol.PHONE_PACKAGE, 10, 9, signers, signers)
        assertThrows(IllegalArgumentException::class.java) {
            UpdateProtocol.validateIdentity(UpdateProtocol.PHONE_PACKAGE, 10, "other.app", 10, 9, signers, signers)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateProtocol.validateIdentity(UpdateProtocol.PHONE_PACKAGE, 10, UpdateProtocol.PHONE_PACKAGE, 10, 10, signers, signers)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateProtocol.validateIdentity(UpdateProtocol.PHONE_PACKAGE, 10, UpdateProtocol.PHONE_PACKAGE, 10, 9, signers, setOf("another"))
        }
    }
}
