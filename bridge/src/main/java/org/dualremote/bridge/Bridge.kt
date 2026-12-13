package org.dualremote.bridge

import android.net.Uri
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64

data class BoxApp(val packageName: String, val name: String, val icon: String, val launchLink: String = "")

object Bridge {
    const val SCHEME = "dualremote-tv"
    const val MAX_APPS = 1024
    const val CATALOG_LINKS = "2"
    val defaultLaunchLinks = mapOf(
        "com.google.android.youtube.tv" to "https://www.youtube.com/tv",
        "com.netflix.ninja" to "https://www.netflix.com/browse",
        "com.spotify.tv.android" to "https://open.spotify.com/"
    )
    private val bareScheme = Regex("[A-Za-z][A-Za-z0-9+.-]*://")
    private val unsupportedSchemes = setOf(SCHEME, "market", "intent", "android-app", "javascript", "content",
        "file", "data", "ftp", "about", "tel", "mailto", "sms", "smsto", "geo", "settings")
    private const val MAX_ICON = 52_000
    private const val MAX_TRANSFER = 16 * 1024 * 1024
    val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    val fingerprintFormat = Regex("[a-f0-9]{64}")
    val tokenFormat = Regex("[A-Za-z0-9_-]{43}")

    fun uri(action: String) = Uri.Builder().scheme(SCHEME).authority(action)

    fun token(): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun launchMessage(fingerprint: String, target: String, timestamp: Long): ByteArray =
        listOf("dualremote-launch-1", fingerprint, target, timestamp.toString()).joinToString("\n").toByteArray(Charsets.UTF_8)

    fun isDirectLaunchLink(link: String): Boolean {
        if (link.isEmpty() || link.length > 1024) return false
        val scheme = link.substringBefore(':').lowercase()
        if (scheme in unsupportedSchemes) return false
        if (scheme != "http" && scheme != "https" && bareScheme.matches(link)) return true
        val uri = runCatching { URI(link) }.getOrNull() ?: return false
        return uri.host != null && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
    }

    fun writeApps(output: DataOutputStream, token: String, apps: List<BoxApp>, withLinks: Boolean = false) {
        output.writeUTF(token)
        // A negative count marks the extended format, sent only to clients that request it.
        output.writeInt(if (withLinks) -apps.size - 1 else apps.size)
        apps.forEach {
            output.writeUTF(it.packageName)
            output.writeUTF(it.name)
            output.writeUTF(it.icon)
            if (withLinks) output.writeUTF(it.launchLink)
        }
        output.flush()
    }

    fun readApps(input: DataInputStream, token: String): List<BoxApp> {
        val received = input.readUTF()
        if (!MessageDigest.isEqual(token.toByteArray(Charsets.UTF_8), received.toByteArray(Charsets.UTF_8))) {
            throw IOException("Unexpected sync token")
        }
        val header = input.readInt()
        val withLinks = header < 0
        val count = if (withLinks) -(header + 1) else header
        if (count !in 0..MAX_APPS) throw IOException("Invalid app count")
        var size = 0
        return List(count) {
            val pkg = input.readUTF()
            val label = input.readUTF()
            val icon = input.readUTF()
            val link = if (withLinks) input.readUTF() else ""
            size += icon.length + link.length
            if (!packageName.matches(pkg) || pkg.length > 255 || label.isBlank() || label.length > 256 ||
                icon.length > MAX_ICON || size > MAX_TRANSFER || (link.isNotEmpty() && !isDirectLaunchLink(link))) {
                throw IOException("Invalid app list")
            }
            BoxApp(pkg, label, icon, link)
        }
    }
}
