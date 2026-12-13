package org.dualremote.agent

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import android.net.Uri
import org.dualremote.bridge.Bridge
import org.xmlpull.v1.XmlPullParser

internal class AppLaunchLinks(private val context: Context) {
    @Suppress("DEPRECATION")
    fun find(packageName: String): String {
        val packages = context.packageManager
        val app = runCatching { packages.getApplicationInfo(packageName, 0) }.getOrNull()
            ?: return ""
        val paths = listOf(app.publicSourceDir) + app.splitPublicSourceDirs.orEmpty()
            .filterNot { it.substringAfterLast('/').startsWith("split_config.") }
        val declared = paths.asSequence().flatMap { path ->
            // Select each manifest separately. A split APK's manifest can shadow the base manifest.
            val source = ApplicationInfo(app).apply {
                sourceDir = path
                publicSourceDir = path
                splitSourceDirs = null
                splitPublicSourceDirs = null
            }
            runCatching {
                packages.getResourcesForApplication(source).assets
                    .openXmlResourceParser("AndroidManifest.xml").use(::readLinks)
            }.getOrDefault(emptyList())
        }
        return (listOfNotNull(Bridge.defaultLaunchLinks[packageName]).asSequence() + declared)
            .distinct().firstOrNull { link ->
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
            val activity = packages.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            activity?.packageName == packageName && activity.exported && activity.enabled
        }.orEmpty()
    }

    private fun readLinks(xml: XmlResourceParser): List<String> = buildList {
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG && xml.name == "intent-filter") addAll(readFilter(xml))
        }
    }

    private fun readFilter(xml: XmlResourceParser): List<String> {
        val depth = xml.depth
        var views = false
        val categories = mutableSetOf<String>()
        val schemes = linkedSetOf<String>()
        val hosts = linkedSetOf<String>()
        val paths = linkedSetOf<String>()
        var constrainedPath = false
        var restricted = false
        while (xml.next() != XmlPullParser.END_DOCUMENT && xml.depth > depth) {
            if (xml.eventType != XmlPullParser.START_TAG || xml.depth != depth + 1) continue
            when (xml.name) {
                "action" -> views = views || xml.android("name") == Intent.ACTION_VIEW
                "category" -> xml.android("name")?.let(categories::add)
                "data" -> {
                    xml.android("scheme")?.let(schemes::add)
                    xml.android("host")?.let(hosts::add)
                    xml.android("path")?.let(paths::add)
                    constrainedPath = constrainedPath || pathAttributes.any { xml.android(it) != null }
                    restricted = restricted || otherAttributes.any { xml.android(it) != null }
                }
                "uri-relative-filter-group" -> restricted = true
            }
        }
        if (!views || Intent.CATEGORY_BROWSABLE !in categories || Intent.CATEGORY_DEFAULT !in categories ||
            restricted) return emptyList()
        return buildList {
            for (scheme in schemes) {
                if (scheme == "https" || scheme == "http") {
                    val homePaths = (paths.filter { it in homepagePaths } + homepagePaths).distinct()
                    for (host in hosts.filter { hostname.matches(it) }) {
                        for (path in homePaths) add("$scheme://$host$path")
                    }
                } else if (hosts.isEmpty() && !constrainedPath) {
                    add("$scheme://")
                } else {
                    for (host in hosts.filter { hostname.matches(it) }) {
                        if (!constrainedPath && host in launchHosts) add("$scheme://$host")
                        for (path in paths.filter { it in namedHomepagePaths }) {
                            add("$scheme://$host$path")
                        }
                    }
                }
            }
        }.filter(Bridge::isDirectLaunchLink)
    }

    private fun XmlResourceParser.android(attribute: String): String? =
        getAttributeValue("http://schemas.android.com/apk/res/android", attribute)

    private companion object {
        val hostname = Regex("[A-Za-z0-9][A-Za-z0-9.-]*")
        val launchHosts = setOf("open", "launch", "home", "start")
        val namedHomepagePaths = setOf("/home", "/browse", "/tv")
        val homepagePaths = setOf("/") + namedHomepagePaths
        val pathAttributes = listOf("path", "pathPrefix", "pathPattern", "pathAdvancedPattern", "pathSuffix")
        val otherAttributes = listOf("port", "mimeType", "schemeSpecificPart", "ssp", "sspPrefix", "sspPattern",
            "sspAdvancedPattern", "sspSuffix")
    }
}
