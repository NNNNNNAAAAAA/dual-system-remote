package org.dualremote.bridge.update

import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL

internal data class UpdateRelease(
    val code: Int, val name: String, val size: Long, val sha256: String, val path: String, val githubTag: String = "",
)

internal data class UpdateSource(val address: InetAddress, val port: Int) {
    init {
        require(address is Inet4Address)
        require(address.isSiteLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress)
        require(port in 1..65535)
    }

    fun url(path: String) = "http://${address.hostAddress}:$port$path"
}

internal object UpdateProtocol {
    const val QUERY = "LOCALCAST_UPDATE_V1"
    const val PORT = 18779
    const val MAX_APK = 256L * 1024 * 1024
    const val PHONE_PACKAGE = "org.dualremote.android"
    const val TV_PACKAGE = "org.dualremote.agent"
    private val releaseSegment = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")

    fun channel(packageName: String): String = when (packageName) {
        PHONE_PACKAGE -> "/dualremote"
        TV_PACKAGE -> "/dualremote-tv"
        else -> error("Unsupported update package")
    }

    fun githubManifest(repository: String, packageName: String): URL {
        require(Regex("[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9_][A-Za-z0-9_.-]*").matches(repository))
        return URL("https://github.com/$repository/releases/latest/download${channel(packageName)}-update.json")
    }

    fun githubApk(repository: String, release: UpdateRelease, packageName: String): URL {
        require(releaseSegment.matches(release.githubTag) && releaseSegment.matches(release.name)) { "无效的 GitHub 发布版本" }
        val prefix = if (packageName == PHONE_PACKAGE) "DualSystemRemote" else "DualSystemRemote-TV-Assistant"
        return URL("https://github.com/$repository/releases/download/${release.githubTag}/$prefix-${release.name}.apk")
    }

    fun isGitHubDownload(url: URL): Boolean {
        val host = url.host.lowercase()
        return url.protocol == "https" && url.userInfo == null && (url.port == -1 || url.port == 443) &&
            (host == "github.com" || host.endsWith(".githubusercontent.com"))
    }

    fun parse(text: String, packageName: String): UpdateRelease {
        val json = JSONObject(text)
        require(json.getInt("schema") == 1 && json.getString("package_name") == packageName) {
            "更新清单不属于本应用"
        }
        val code = json.getInt("version_code")
        val name = json.getString("version_name")
        val size = json.getLong("size_bytes")
        val hash = json.getString("sha256").lowercase()
        val path = json.getString("apk_path")
        require(code > 0 && name.isNotBlank() && name.length <= 80)
        require(size in 1..MAX_APK && Regex("[0-9a-f]{64}").matches(hash))
        require(path == "${channel(packageName)}/release-$code-$hash.apk") { "无效的局域网更新路径" }
        return UpdateRelease(code, name, size, hash, path, json.optString("github_tag"))
    }

    fun validateIdentity(expectedPackage: String, expectedCode: Int, packageName: String, actualCode: Long, installedCode: Long,
        installedSigners: Set<String>, archiveSigners: Set<String>) {
        require(packageName == expectedPackage && actualCode == expectedCode.toLong() && actualCode > installedCode) {
            "更新包的包名或版本不匹配"
        }
        require(installedSigners.isNotEmpty() && installedSigners == archiveSigners) {
            "更新包签名与已安装应用不一致"
        }
    }
}
