package org.dualremote.bridge.update

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.net.*
import java.security.MessageDigest
import java.util.Collections

internal data class UpdateState(
    val automatic: Boolean = true, val busy: Boolean = false,
    val message: String = "打开应用时自动检查并下载新版", val version: String = "", val ready: Boolean = false,
)

internal class LanUpdater(app: Application) : AndroidViewModel(app) {
    private data class Candidate(val release: UpdateRelease, val apk: URL, val github: Boolean)

    private val packageName = app.packageName
    @Suppress("DEPRECATION")
    private val packageInfo = app.packageManager.getPackageInfo(packageName, 0)
    val versionName: String = packageInfo.versionName.orEmpty()
    private val installedCode = PackageInfoCompat.getLongVersionCode(packageInfo)
    @Suppress("DEPRECATION")
    private val githubRepository = app.packageManager
        .getApplicationInfo(packageName, PackageManager.GET_META_DATA)
        .metaData?.getString("org.dualremote.update.GITHUB_REPOSITORY").orEmpty()
    private val prefs = app.getSharedPreferences("lan_update", 0)
    private val _state = MutableStateFlow(UpdateState(automatic = prefs.getBoolean("automatic", true)))
    val state = _state.asStateFlow()
    private var poll: Job? = null
    private var work: Job? = null
    private var active = false
    private val target = File(app.cacheDir, "lan_update/update.apk")
    private var readyRelease: UpdateRelease? = null

    fun start() {
        if (active) return
        active = true
        poll = viewModelScope.launch {
            while (isActive) {
                if (_state.value.automatic) check()
                delay(if (githubRepository.isBlank()) 60_000 else 60 * 60_000L)
            }
        }
    }

    fun stop() {
        active = false
        poll?.cancel()
        poll = null
    }

    fun toggleAutomatic() {
        val enabled = !_state.value.automatic
        prefs.edit().putBoolean("automatic", enabled).apply()
        _state.update { it.copy(automatic = enabled) }
        if (enabled) check()
    }

    fun check(manual: Boolean = false) {
        if (!active || work?.isCompleted == false) return
        work = viewModelScope.launch {
            _state.update { it.copy(busy = true, message = "正在检查更新…") }
            try {
                val available = withContext(Dispatchers.IO) { findUpdates() }
                val candidates = available.filter { it.release.code > installedCode }
                if (candidates.isEmpty()) {
                    val message = when {
                        available.firstOrNull()?.github == true -> "当前已是 GitHub 上的最新版本"
                        available.isNotEmpty() -> "当前已是局域网中的最新版本"
                        manual && githubRepository.isNotBlank() -> "暂时无法访问 GitHub，也未发现局域网更新服务"
                        manual -> "未发现局域网更新服务"
                        else -> "暂未获取到更新，可以手动重试"
                    }
                    _state.update { it.copy(message = if (it.ready) "新版已就绪，等待安装" else message) }
                } else {
                    var lastError: Exception? = null
                    var completed = false
                    for (candidate in candidates) {
                        val release = candidate.release
                        if (readyRelease == release && target.isFile) { completed = true; break }
                        if ((readyRelease?.code ?: 0) > release.code && target.isFile) { completed = true; break }
                        try {
                            _state.update { it.copy(message = "正在下载新版…") }
                            withContext(Dispatchers.IO) { download(candidate) }
                            readyRelease = release
                            completed = true
                            break
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { lastError = error }
                    }
                    if (!completed) throw lastError ?: IllegalStateException("没有可用更新源")
                    _state.update { it.copy(ready = true, version = readyRelease?.name.orEmpty(), message = "新版已下载并校验，可以安装") }
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(message = if (it.ready) "新版已就绪，等待安装" else "更新已暂停，空闲时继续检查") }
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(message = "更新失败：" + (error.message ?: "连接失败")) }
            } finally { _state.update { it.copy(busy = false) } }
        }
    }

    private suspend fun findUpdates(): List<Candidate> {
        if (githubRepository.isNotBlank()) {
            try {
                val manifest = fetchManifest(UpdateProtocol.githubManifest(githubRepository, packageName), github = true)
                val release = UpdateProtocol.parse(manifest, packageName)
                val apk = UpdateProtocol.githubApk(githubRepository, release, packageName)
                return listOf(Candidate(release, apk, github = true))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
            }
        }

        return discover().mapNotNull { source ->
            currentCoroutineContext().ensureActive()
            try {
                val url = URL(source.url("${UpdateProtocol.channel(packageName)}/update.json"))
                val release = UpdateProtocol.parse(fetchManifest(url, github = false), packageName)
                Candidate(release, URL(source.url(release.path)), github = false)
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.release.code }
    }

    private suspend fun discover(): List<UpdateSource> = withContext(Dispatchers.IO) {
        val sources = linkedSetOf<UpdateSource>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 300
            val broadcasts = mutableSetOf(InetAddress.getByName("255.255.255.255"))
            Collections.list(NetworkInterface.getNetworkInterfaces()).filter { it.isUp && !it.isLoopback }.forEach { network ->
                network.interfaceAddresses.mapNotNullTo(broadcasts) { it.broadcast }
            }
            // Also probe the network gateway: useful for a PC hotspot or an emulator host.
            val connectivity = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
            connectivity.getLinkProperties(connectivity.activeNetwork)?.routes
                ?.filter { it.isDefaultRoute }?.mapNotNull { it.gateway }
                ?.filter { it is Inet4Address && it.isSiteLocalAddress }?.forEach { broadcasts.add(it) }
            val request = UpdateProtocol.QUERY.toByteArray(Charsets.US_ASCII)
            broadcasts.forEach { address -> runCatching { socket.send(DatagramPacket(request, request.size, address, UpdateProtocol.PORT)) } }
            val deadline = System.nanoTime() + 2_000_000_000
            while (System.nanoTime() < deadline && sources.size < 8) {
                ensureActive()
                val packet = DatagramPacket(ByteArray(128), 128)
                try {
                    socket.receive(packet)
                    val lines = String(packet.data, 0, packet.length, Charsets.US_ASCII).split('\n')
                    if (lines.size == 2 && lines[0] == UpdateProtocol.QUERY) {
                        lines[1].toIntOrNull()?.takeIf { it in 1..65535 }?.let { port ->
                            runCatching { UpdateSource(packet.address, port) }.getOrNull()?.let(sources::add)
                        }
                    }
                } catch (_: SocketTimeoutException) { }
            }
        }
        sources.toList()
    }

    private fun connection(initialUrl: URL, github: Boolean): HttpURLConnection {
        var url = initialUrl
        repeat(5) {
            check(!github || UpdateProtocol.isGitHubDownload(url)) { "GitHub 下载地址无效" }
            val opened = if (github) url.openConnection() else url.openConnection(Proxy.NO_PROXY)
            val connection = (opened as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = if (github) 6_000 else 3_000
                readTimeout = 15_000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Accept-Encoding", "identity")
            }
            try {
                val status = connection.responseCode
                if (!github || status !in setOf(301, 302, 303, 307, 308)) return connection
                url = URL(url, connection.getHeaderField("Location") ?: error("GitHub 下载地址缺失"))
            } catch (error: Exception) {
                connection.disconnect()
                if (github) throw IllegalStateException("无法连接 GitHub", error)
                throw error
            }
            connection.disconnect()
        }
        error("GitHub 下载跳转次数过多")
    }

    private fun fetchManifest(url: URL, github: Boolean): String {
        val connection = connection(url, github)
        try {
            check(connection.responseCode == 200) { "更新服务没有返回清单" }
            val bytes = connection.inputStream.use { input ->
                val buffer = ByteArray(4096)
                val result = java.io.ByteArrayOutputStream()
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    check(result.size() + read <= 16_384) { "更新清单过大" }
                    result.write(buffer, 0, read)
                }
                result.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally { connection.disconnect() }
    }

    private suspend fun download(candidate: Candidate) {
        val release = candidate.release
        target.parentFile!!.mkdirs()
        val part = File(target.parentFile, "download.apk")
        val connection = connection(candidate.apk, candidate.github)
        try {
            check(connection.responseCode == 200) { "更新服务未返回 APK（HTTP ${connection.responseCode}）" }
            val contentLength = connection.contentLengthLong
            check(contentLength < 0 || contentLength == release.size) { "更新包大小与清单不符" }
            val hash = MessageDigest.getInstance("SHA-256")
            var count = 0L
            var progressAt = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        count += read
                        check(count <= release.size) { "更新包超过预期大小" }
                        output.write(buffer, 0, read); hash.update(buffer, 0, read)
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - progressAt > 250) {
                            progressAt = now
                            _state.update { it.copy(message = "下载更新 " + (count * 100 / release.size) + "%") }
                        }
                    }
                }
            }
            val digest = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            check(count == release.size && digest == release.sha256) { "更新包 SHA-256 校验失败" }
            verifyApk(part, release)
            check(part.renameTo(target)) { "无法保存更新包" }
        } finally { connection.disconnect(); part.delete() }
    }

    @Suppress("DEPRECATION")
    private fun verifyApk(file: File, release: UpdateRelease) {
        val pm = getApplication<Application>().packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: error("更新包无法解析")
        val installed = pm.getPackageInfo(packageName, flags)
        fun signers(info: PackageInfo): Set<String> {
            val values = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            return values.orEmpty().map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
            }.toSet()
        }
        UpdateProtocol.validateIdentity(packageName, release.code, archive.packageName, PackageInfoCompat.getLongVersionCode(archive),
            installedCode, signers(installed), signers(archive))
    }

    fun install() {
        runCatching {
            check(!_state.value.busy) { "正在检查更新" }
            check(_state.value.ready && target.isFile) { "请先下载更新" }
            val context = getApplication<Application>()
            if (!context.packageManager.canRequestPackageInstalls()) {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                _state.update { it.copy(message = "允许安装未知应用后，返回再点安装") }
                return
            }
            val uri = FileProvider.getUriForFile(context, packageName + ".updates", target)
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                clipData = android.content.ClipData.newRawUri("DualSystemRemote update", uri)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }.onFailure { error -> _state.update { it.copy(message = "无法启动安装：" + error.message) } }
    }

    override fun onCleared() { stop() }
}
