package org.dualremote.android.core

import java.net.URI

internal data class AppShortcut(
    val id: String,
    val name: String,
    val target: String,
    val icon: String = "",
    val boxIcon: String = "",
    val boxLink: String = "",
    val boxLinkDevice: String = ""
) {
    fun launchTarget(deviceId: String?): String =
        if (deviceId == boxLinkDevice && boxLink.isNotEmpty()) boxLink else target
}

private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
private val schemeOnlyLink = Regex("[A-Za-z][A-Za-z0-9+.-]*://")

internal fun shortcutLaunchLink(target: String): String? {
    val value = target.trim()
    if (packageName.matches(value)) return "market://launch?id=" + value
    if (schemeOnlyLink.matches(value)) {
        val scheme = value.substringBefore(':').lowercase()
        return value.takeUnless { scheme == "https" || scheme == "http" }
    }
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if ((scheme == "http" || scheme == "https") && uri.host == null) return null
    return value.takeUnless { uri.rawSchemeSpecificPart.isNullOrBlank() }
}
