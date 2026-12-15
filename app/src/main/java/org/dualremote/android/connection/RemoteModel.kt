package org.dualremote.android.connection

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.dualremote.android.core.AppShortcut
import org.dualremote.android.core.AuthFailure
import org.dualremote.android.core.Capability
import org.dualremote.android.core.CommandFailure
import org.dualremote.android.core.ConnectionMode
import org.dualremote.android.core.Device
import org.dualremote.android.core.FoundService
import org.dualremote.android.core.KeyPress
import org.dualremote.android.core.Playback
import org.dualremote.android.core.RemoteController
import org.dualremote.android.core.RemoteKey
import org.dualremote.android.core.SystemKind
import org.dualremote.android.core.VolumePresets
import org.dualremote.android.core.shortcutLaunchLink
import org.dualremote.android.data.DeviceStore
import org.dualremote.android.data.IrDevice
import org.dualremote.android.data.readShortcutIcon
import org.dualremote.android.discovery.LanDiscovery
import org.dualremote.android.ir.Infrared
import org.dualremote.android.ir.Pronto
import org.dualremote.android.kodi.Kodi
import org.dualremote.android.kodi.KodiError
import org.dualremote.android.kodi.LibraryItem
import org.dualremote.android.kodi.LibraryKind
import org.dualremote.android.tv.AndroidTv
import org.dualremote.android.tv.BoxAssistant
import org.dualremote.android.tv.TvIdentity
import org.dualremote.bridge.BoxApp
import org.dualremote.bridge.Bridge
import org.dualremote.android.tv.TvInfo
import org.dualremote.android.tv.TvPairing
import org.dualremote.android.yamaha.YamahaVolume
import java.io.File
import java.io.IOException
import java.util.UUID

internal enum class Phase { EMPTY, CONNECTING, CONNECTED, OFFLINE, AUTH }
internal enum class PairStep { STARTING, CODE, SENDING }

internal data class Status(
    val phase: Phase = Phase.EMPTY,
    val title: String = "尚未添加设备",
    val details: String = "搜索同一局域网中的设备，或手动填写 IP。",
    val kind: SystemKind? = null,
    val capabilities: Set<Capability> = emptySet()
)

internal data class RemoteState(
    val devices: List<Device>,
    val selectedId: String?,
    val found: List<FoundService> = emptyList(),
    val status: Status = Status(),
    val pairing: PairStep? = null,
    val pairError: String? = null,
    val notice: String? = null,
    val tv: TvInfo = TvInfo(),
    val keyboardRequest: Int = 0,
    val playback: Playback? = null,
    val library: LibraryState? = null,
    val libraryKinds: List<LibraryKind> = emptyList(),
    val irCodes: Map<IrDevice, String> = emptyMap(),
    val shortcuts: List<AppShortcut> = emptyList(),
    val boxApps: List<BoxApp>? = null,
    val boxCode: String? = null,
    val boxError: String? = null,
    val loadingBoxApps: Boolean = false,
    val capturing: Boolean = false,
    val screenshotCode: String? = null,
    val screenshot: File? = null
) {
    val device get() = devices.firstOrNull { it.id == selectedId }

    val boxStatusLabel: String
        get() {
            if (device == null) return "未选择盒子"
            return when (status.kind.takeIf { status.phase == Phase.CONNECTED }) {
                SystemKind.TV -> when (tv.poweredOn) {
                    true -> "Android TV · 已唤醒"
                    false -> "Android TV · 待机"
                    null -> "Android TV · 电源状态未知"
                }
                SystemKind.KODI -> "Kodi 在线"
                null -> "状态未知"
            }
        }
}

internal data class LibraryState(
    val kind: LibraryKind,
    val show: LibraryItem? = null,
    val items: List<LibraryItem> = emptyList(),
    val next: Int? = null,
    val loading: Boolean = true,
    val error: String? = null
)

internal class RemoteModel(app: Application) : AndroidViewModel(app) {
    private val store = DeviceStore(app)
    private val infrared = Infrared(app)
    val hasInfrared = runCatching { infrared.available }.getOrDefault(false)
    private val stateFlow = MutableStateFlow(
        RemoteState(store.devices(), store.selected(), irCodes = store.irCodes(), shortcuts = store.shortcuts())
    )
    val state = stateFlow.asStateFlow()
    private val powerFailureEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val powerFailures = powerFailureEvents.asSharedFlow()

    private fun reportPowerFailure() {
        if (foreground) powerFailureEvents.tryEmit(Unit)
    }

    private var ui: RemoteState
        get() = stateFlow.value
        set(value) { stateFlow.value = value }
    private val discovery = LanDiscovery(app, ::updateDiscovery)
    private var foreground = false
    private var connectionJob: Job? = null
    private var active: RemoteController? = null
    private var reconnectingTv = false
    private var pendingDirection: RemoteKey? = null
    private var pairJob: Job? = null
    private var pairExpiry: Job? = null
    private var pairSocket: TvPairing? = null
    private var pairDevice: Device? = null
    private var libraryJob: Job? = null
    private var catalogJob: Job? = null
    private var screenshotJob: Job? = null
    private val commands = Channel<Pending>(24)
    private val receiverCommands = Mutex()
    private var presetRequest = 0L

    init {
        viewModelScope.launch {
            for ((controller, operation, capability) in commands) {
                if (active !== controller) {
                    if (capability == Capability.POWER) reportPowerFailure()
                    continue
                }
                try {
                    withContext(Dispatchers.IO) { operation(controller) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (active === controller) {
                        if (capability == Capability.POWER) reportPowerFailure()
                        val expected = e is CommandFailure || e is KodiError
                        notice(if (expected) e.message.orEmpty() else "指令发送失败，正在检查连接")
                        if (!expected) refresh()
                    }
                }
            }
        }
    }

    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (value) {
            discovery.start()
            refresh()
        } else {
            discovery.stop()
            clearPairing()
            disconnect()
        }
    }

    fun rescan() {
        discovery.stop()
        if (foreground) discovery.start()
    }

    private fun updateDiscovery(found: List<FoundService>) {
        ui = ui.copy(found = found)
        val device = ui.device ?: return
        val kind = active?.kind ?: return
        val service = found.filter {
            it.kind == kind && when (kind) {
                SystemKind.TV -> device.tvService.isEmpty() && it.host == device.tvHost
                SystemKind.KODI -> device.kodiService.isEmpty() && it.host == device.kodiHost && it.port == device.kodiPort
            }
        }.singleOrNull() ?: return
        remember(when (kind) {
            SystemKind.TV -> device.copy(tvService = service.name)
            SystemKind.KODI -> device.copy(kodiService = service.name)
        })
    }

    fun select(id: String) {
        if (ui.devices.none { it.id == id }) return
        store.select(id)
        ui = ui.copy(selectedId = id)
        refresh()
    }

    fun save(device: Device, password: String?): Boolean {
        val before = ui.devices.firstOrNull { it.id == device.id }
        val updated = if (before != null) {
            val sameTv = before.tvHost == device.tvHost ||
                (before.tvService.isNotEmpty() && before.tvService == device.tvService)
            device.copy(tvFingerprint = if (sameTv) before.tvFingerprint else "", volumePresets = before.volumePresets)
        } else device
        val devices = if (before == null) ui.devices + updated else ui.devices.map { if (it.id == updated.id) updated else it }
        try {
            store.save(devices, updated.id, password)
        } catch (_: Exception) {
            notice("保存失败，无法写入系统安全存储")
            return false
        }
        ui = ui.copy(devices = devices, selectedId = updated.id)
        refresh()
        return true
    }

    fun delete(id: String) {
        val devices = ui.devices.filterNot { it.id == id }
        val selected = if (ui.selectedId == id) devices.firstOrNull()?.id else ui.selectedId
        store.delete(devices, id, selected)
        ui = ui.copy(devices = devices, selectedId = selected)
        refresh()
    }

    fun mode(mode: ConnectionMode) {
        val device = ui.device ?: return
        if (device.mode == mode) return
        remember(device.copy(mode = mode))
        refresh()
    }

    fun refresh() {
        clearPairing()
        disconnect()
        val id = ui.selectedId
        if (!foreground || id == null || ui.device == null) {
            ui = ui.copy(status = Status())
            return
        }
        ui = ui.copy(status = Status(Phase.CONNECTING, "正在连接", "正在验证局域网遥控服务…"))
        connectionJob = viewModelScope.launch { connectLoop(id) }
    }

    private fun disconnect() {
        closeBoxApps()
        cancelScreenshot()
        val previous = active
        active = null
        reconnectingTv = false
        pendingDirection = null
        connectionJob?.cancel()
        connectionJob = null
        previous?.close()
        libraryJob?.cancel()
        val status = if (ui.device == null) Status() else Status(Phase.OFFLINE, "未连接", "等待重新连接盒子。")
        ui = ui.copy(status = status, tv = TvInfo(), playback = null, library = null, libraryKinds = emptyList())
    }

    private suspend fun connectLoop(id: String) {
        var retry = 0
        var fastEndpoint: Endpoint? = null
        var lastFastRetry: Long? = null
        while (ui.selectedId == id && foreground) {
            currentCoroutineContext().ensureActive()
            val reconnect = fastEndpoint
            fastEndpoint = null
            val device = ui.device ?: return
            val tvEndpoints = reconnect?.let { listOf(it) } ?: endpoints(device, SystemKind.TV)
            val kodiEndpoints = endpoints(device, SystemKind.KODI)
            var openedTv: AndroidTv? = null
            var controller: RemoteController? = null
            var connectedEndpoint: Endpoint? = null
            val showReconnect = if (reconnect != null) viewModelScope.launch {
                delay(450)
                if (reconnectingTv) {
                    pendingDirection = null
                    reconnectingTv = false
                    status(Status(Phase.CONNECTING, "正在重连", "正在恢复 Android TV 连接…"))
                }
            } else null
            try {
                val (tv, kodi) = coroutineScope {
                    val tvAttempt = async(Dispatchers.IO) {
                        if (!device.mode.permits(SystemKind.TV) || device.tvFingerprint.isEmpty()) Probe<AndroidTv>()
                        else probe(tvEndpoints) {
                            AndroidTv.connect(it.host, device.tvFingerprint).also { session -> openedTv = session }
                        }
                    }
                    val kodiAttempt = async(Dispatchers.IO) {
                        if (reconnect != null || !device.mode.permits(SystemKind.KODI) || kodiEndpoints.isEmpty()) Probe<Kodi>()
                        else {
                            val password = try {
                                store.password(device.id)
                            } catch (_: Exception) {
                                return@async Probe<Kodi>(auth = "Kodi 密码无法解密，请在设备设置中重新保存")
                            }
                            probe(kodiEndpoints) { Kodi.connect(it.host, it.port, device.kodiUser, password) }
                        }
                    }
                    tvAttempt.await() to kodiAttempt.await()
                }
                currentCoroutineContext().ensureActive()
                showReconnect?.cancel()
                if (reconnect != null && tv.controller == null) {
                    reconnectingTv = false
                    pendingDirection = null
                    status(Status(Phase.CONNECTING, "正在重连", "正在重新识别盒子当前运行的系统。"))
                    continue
                }
                controller = tv.controller ?: kodi.controller
                val endpoint = tv.endpoint ?: kodi.endpoint
                if (controller != null && endpoint != null) {
                    active = controller
                    connectedEndpoint = endpoint
                    retry = 0
                    val latest = ui.device ?: return
                    val updated = when (controller.kind) {
                        SystemKind.TV -> latest.copy(tvHost = endpoint.host, tvService = endpoint.name)
                        SystemKind.KODI -> latest.copy(kodiHost = endpoint.host, kodiPort = endpoint.port, kodiService = endpoint.name)
                    }
                    if (latest != updated) remember(updated)
                    val address = if (controller is Kodi) "${endpoint.host} · API ${controller.api}" else endpoint.host
                    ui = ui.copy(
                        status = Status(Phase.CONNECTED, controller.kind.title, address, controller.kind, controller.capabilities),
                        tv = (controller as? AndroidTv)?.info ?: TvInfo(),
                        libraryKinds = (controller as? Kodi)?.libraryKinds.orEmpty()
                    )
                    if (reconnect != null) {
                        reconnectingTv = false
                        val direction = pendingDirection
                        pendingDirection = null
                        if (direction != null) key(direction)
                    }
                    debug("connected ${controller.kind}")
                    watch(controller)
                } else {
                    val auth = tv.auth ?: kodi.auth
                    val needsPair = device.mode.permits(SystemKind.TV) && device.tvFingerprint.isEmpty() && tvEndpoints.isNotEmpty()
                    val pairDiscovered = needsPair && tvEndpoints.any { it.name.isNotEmpty() }
                    status(when {
                        auth != null -> Status(Phase.AUTH, "认证失败", auth)
                        pairDiscovered -> Status(Phase.OFFLINE, "发现 Android TV", "选择配对，在电视上获取连接码。")
                        needsPair -> Status(Phase.OFFLINE, "未连接", "若盒子正在运行 Android TV，请先完成配对。")
                        tv.failed || kodi.failed -> Status(Phase.OFFLINE, "连接失败", "服务没有完成握手。请检查网络、地址或端口，应用会自动重试。")
                        else -> Status(Phase.OFFLINE, "设备离线", "正在等待设备上线并自动重连。")
                    })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                debug("disconnected ${e.javaClass.simpleName}")
                val now = SystemClock.elapsedRealtime()
                if (controller is AndroidTv && connectedEndpoint != null &&
                    (lastFastRetry == null || now - lastFastRetry >= 10_000)) {
                    lastFastRetry = now
                    fastEndpoint = connectedEndpoint
                    reconnectingTv = true
                } else {
                    reconnectingTv = false
                    pendingDirection = null
                    status(Status(Phase.OFFLINE, "连接中断", "正在重新识别盒子当前运行的系统。"))
                }
            } finally {
                showReconnect?.cancel()
                openedTv?.close()
                if (active === controller && controller != null) {
                    active = null
                    libraryJob?.cancel()
                    if (fastEndpoint == null) {
                        ui = ui.copy(tv = TvInfo(), playback = null, library = null, libraryKinds = emptyList())
                    }
                }
            }
            if (fastEndpoint != null) continue
            retry++
            delay(if (retry <= 2) 1200 else if (retry <= 5) 2600 else 5000)
        }
    }

    private suspend fun watch(controller: RemoteController) {
        when (controller) {
            is AndroidTv -> {
                var keyboardRequests = 0
                withContext(Dispatchers.IO) {
                    controller.readEvents { info ->
                        viewModelScope.launch {
                            if (active === controller) {
                                val request = info.keyboardRequest != keyboardRequests
                                keyboardRequests = info.keyboardRequest
                                ui = ui.copy(tv = info, keyboardRequest = ui.keyboardRequest + if (request) 1 else 0)
                            }
                        }
                    }
                }
            }
            is Kodi -> {
                var iteration = 0
                while (true) {
                    val playback = withContext(Dispatchers.IO) {
                        if (iteration++ % 3 == 0) controller.ping()
                        if (Capability.PLAYBACK in controller.capabilities) {
                            try { controller.playback() } catch (_: KodiError) { null }
                        } else null
                    }
                    if (active === controller) ui = ui.copy(playback = playback)
                    delay(1900)
                }
            }
        }
    }

    private fun status(value: Status) {
        if (ui.status != value) {
            ui = ui.copy(status = value)
            debug(value.phase.name)
        }
    }

    private fun endpoints(device: Device, kind: SystemKind): List<Endpoint> {
        val tv = kind == SystemKind.TV
        val configured = (if (tv) device.tvHost else device.kodiHost)
        val fallback = if (tv) device.kodiHost else device.tvHost
        val custom = configured.ifBlank { fallback }
        val port = if (tv) 6466 else device.kodiPort
        val name = if (tv) device.tvService else device.kodiService
        val matching = ui.found.filter { it.kind == kind && if (name.isNotBlank()) it.name == name
            else it.host == custom && (tv || it.port == port) }
        val discovered = matching.singleOrNull()
        return listOfNotNull(
            discovered?.let { Endpoint(it.host, if (tv) 6466 else it.port, it.name) },
            custom.takeIf(String::isNotBlank)?.let { Endpoint(it, port, name) }
        ).distinctBy { it.host to it.port }
    }

    private fun <T : RemoteController> probe(endpoints: List<Endpoint>, open: (Endpoint) -> T): Probe<T> {
        var auth: String? = null
        var failed = false
        for (endpoint in endpoints) {
            try {
                return Probe(open(endpoint), endpoint)
            } catch (e: AuthFailure) {
                auth = e.message
            } catch (e: Exception) {
                failed = failed || e !is java.net.ConnectException && e !is java.net.NoRouteToHostException
                debug("probe ${e.javaClass.simpleName}")
            }
        }
        return Probe(auth = auth, failed = failed)
    }

    fun startPair() {
        if (ui.pairing != null) return
        val device = ui.device ?: return
        val endpoint = endpoints(device, SystemKind.TV).firstOrNull() ?: return notice("请先填写 Android TV 的地址")
        disconnect()
        pairDevice = device.copy(tvHost = endpoint.host, tvService = endpoint.name)
        ui = ui.copy(pairing = PairStep.STARTING, pairError = null)
        pairJob = viewModelScope.launch {
            var created: TvPairing? = null
            try {
                pairSocket = withContext(Dispatchers.IO) { TvPairing.start(endpoint.host).also { created = it } }
                ui = ui.copy(pairing = PairStep.CODE)
                pairExpiry = launch {
                    delay(90_000)
                    refresh()
                    notice("配对码已过期，请重新获取")
                }
            } catch (e: CancellationException) {
                created?.close()
                throw e
            } catch (e: Exception) {
                debug("pair start ${e.javaClass.simpleName}")
                cancelPair()
                notice("无法打开 Android TV 配对。请确认盒子已启动 Android TV，且与手机在同一网络。")
            }
        }
    }

    fun finishPair(code: String) {
        val session = pairSocket ?: return
        val device = pairDevice ?: return
        if (ui.pairing != PairStep.CODE) return
        ui = ui.copy(pairing = PairStep.SENDING, pairError = null)
        pairJob = viewModelScope.launch {
            try {
                val pin = withContext(Dispatchers.IO) { session.finish(code.trim()) }
                val latest = ui.device?.takeIf { it.id == device.id } ?: return@launch
                remember(latest.copy(tvHost = device.tvHost, tvService = device.tvService,
                    tvFingerprint = pin, mode = if (latest.mode == ConnectionMode.KODI) ConnectionMode.AUTO else latest.mode))
                debug("paired")
                cancelPair()
                notice("Android TV 已配对")
            } catch (e: CancellationException) {
                throw e
            } catch (e: CommandFailure) {
                ui = ui.copy(pairing = PairStep.CODE, pairError = e.message)
            } catch (e: Exception) {
                debug("pair finish ${e.javaClass.simpleName}")
                cancelPair()
                notice(if (e is AuthFailure) e.message.orEmpty() else "电视结束了配对，请重新获取配对码")
            }
        }
    }

    fun cancelPair() = refresh()

    private fun clearPairing() {
        pairJob?.cancel()
        pairExpiry?.cancel()
        pairSocket?.close()
        pairJob = null
        pairExpiry = null
        pairSocket = null
        pairDevice = null
        ui = ui.copy(pairing = null, pairError = null)
    }

    private fun remember(device: Device) {
        val devices = ui.devices.map { if (it.id == device.id) device else it }
        store.save(devices)
        ui = ui.copy(devices = devices)
    }

    fun saveVolumePresets(presets: VolumePresets) {
        val device = ui.device ?: return
        presets.validationError()?.let { return notice(it) }
        remember(device.copy(volumePresets = presets))
    }

    fun applyVolumePreset(high: Boolean) {
        val device = ui.device ?: return
        val presets = device.volumePresets
        if (presets.receiverHost.isEmpty()) return notice("请先在功放设置里填写 IP 地址")
        val db = if (high) presets.highDb else presets.lowDb
        val request = ++presetRequest
        fun stillCurrent() = request == presetRequest && ui.device?.id == device.id && ui.device?.volumePresets == presets
        viewModelScope.launch {
            receiverCommands.withLock {
                if (!stillCurrent()) return@withLock
                val message = try {
                    withContext(Dispatchers.IO) { YamahaVolume.set(presets.receiverHost, db) }
                    "功放音量已设为 $db dB"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.message ?: "调节失败，请检查功放连接"
                }
                if (stillCurrent()) notice(message)
            }
        }
    }

    fun key(key: RemoteKey, press: KeyPress = KeyPress.TAP) {
        if (reconnectingTv && press == KeyPress.TAP &&
            key in setOf(RemoteKey.UP, RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT)) {
            pendingDirection = key
            return
        }
        val needed = when (key) {
            RemoteKey.POWER -> Capability.POWER
            RemoteKey.VOL_UP, RemoteKey.VOL_DOWN, RemoteKey.MUTE -> Capability.VOLUME
            else -> Capability.KEYS
        }
        send(needed) { it.sendKey(key, press) }
    }

    fun longKey(key: RemoteKey) {
        send(Capability.KEYS) { controller ->
            if (controller is AndroidTv) {
                controller.sendKey(key, KeyPress.HOLD)
                try {
                    delay(450)
                } finally {
                    controller.sendKey(key, KeyPress.RELEASE)
                }
            } else {
                controller.sendKey(if (key == RemoteKey.OK) RemoteKey.MENU else key)
            }
        }
    }

    fun text(value: String) {
        if (value.isNotEmpty()) send(Capability.TEXT) { it.sendText(value.take(2000)) }
    }

    fun app(shortcut: AppShortcut) {
        val target = shortcut.launchTarget(ui.selectedId)
        val link = shortcutLaunchLink(target) ?: return notice("无法识别此启动链接")
        val useAssistant = Bridge.packageName.matches(target) && ui.selectedId?.let(store::hasAssistant) == true
        send(Capability.APP_LINK) {
            (it as AndroidTv).launch(if (useAssistant) BoxAssistant.launchLink(target) else link)
        }
    }

    fun requestScreenshot() {
        val tv = active as? AndroidTv ?: return notice("请先连接 Android TV")
        val selected = ui.selectedId ?: return
        if (ui.capturing || ui.screenshot != null) return
        if (Capability.APP_LINK !in tv.capabilities) return notice("这个 Android TV 未启用遥控助手启动功能")
        if (!store.hasAssistant(selected)) {
            return notice("请先在「应用快捷方式」里点「从盒子选择」，完成助手配对")
        }
        ui = ui.copy(capturing = true)
        val started = SystemClock.elapsedRealtime()
        screenshotJob = viewModelScope.launch {
            var image: File? = null
            var shared = false
            try {
                val identity = withContext(Dispatchers.IO) { TvIdentity.load() }
                ui = ui.copy(screenshotCode = BoxAssistant.pin(identity).take(8).uppercase())
                val cache = File(getApplication<Application>().cacheDir, "screenshots")
                val captured = withContext(Dispatchers.IO) {
                    if (!cache.isDirectory && !cache.mkdirs()) throw IOException("Screenshot cache unavailable")
                    val expired = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                    cache.listFiles()?.filter { it.lastModified() < expired }?.forEach { it.delete() }
                    val target = File.createTempFile("TV-", ".png", cache)
                    image = target
                    if (BoxAssistant.screenshot(tv, identity, target)) {
                        val jpeg = File(cache, target.nameWithoutExtension + ".jpg")
                        if (!target.renameTo(jpeg)) throw IOException("Screenshot rename failed")
                        image = jpeg
                        jpeg
                    } else target
                }
                if (active !== tv || ui.selectedId != selected) {
                    cancelScreenshot()
                    return@launch
                }
                ui = ui.copy(capturing = false, screenshotCode = null, screenshot = captured)
                shared = true
                Log.d("DualRemoteShot", "Screenshot ready in " + (SystemClock.elapsedRealtime() - started) + " ms")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ui = ui.copy(capturing = false, screenshotCode = null)
                notice(if (e is CommandFailure) e.message.orEmpty() else "无法获取电视截图，请重试")
            } finally {
                if (!shared) image?.delete()
            }
        }
    }

    fun cancelScreenshot() {
        screenshotJob?.cancel()
        screenshotJob = null
        ui = ui.copy(capturing = false, screenshotCode = null)
    }

    fun screenshotShared() {
        ui = ui.copy(screenshot = null)
    }

    fun loadBoxApps() {
        val tv = active as? AndroidTv ?: return
        val id = ui.selectedId ?: return
        if (Capability.APP_LINK !in tv.capabilities) return
        closeBoxApps()
        ui = ui.copy(loadingBoxApps = true)
        catalogJob = viewModelScope.launch {
            try {
                val identity = withContext(Dispatchers.IO) { TvIdentity.load() }
                ui = ui.copy(boxCode = BoxAssistant.pin(identity).take(8).uppercase())
                val apps = withContext(Dispatchers.IO) { BoxAssistant.catalog(tv, identity) }
                if (active !== tv) {
                    ui = ui.copy(boxError = "连接已变化，请重新同步", loadingBoxApps = false)
                    return@launch
                }
                store.rememberAssistant(id)
                val byPackage = apps.associateBy(BoxApp::packageName)
                val updated = ui.shortcuts.map { shortcut ->
                    val app = byPackage[shortcut.target]
                    if (app != null) {
                        shortcut.copy(boxIcon = app.icon.ifEmpty { shortcut.boxIcon },
                            boxLink = app.launchLink, boxLinkDevice = id)
                    } else {
                        val icon = Bridge.defaultLaunchLinks.entries.firstOrNull { it.value == shortcut.target }
                            ?.key?.let(byPackage::get)?.icon
                        if (icon.isNullOrEmpty()) shortcut else shortcut.copy(boxIcon = icon)
                    }
                }
                if (updated != ui.shortcuts) setShortcuts(updated)
                ui = ui.copy(boxApps = apps, loadingBoxApps = false, boxCode = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ui = ui.copy(boxError = if (e is CommandFailure) e.message else "无法读取盒子的应用列表",
                    loadingBoxApps = false, boxCode = null)
            }
        }
    }

    fun addBoxShortcut(app: BoxApp) {
        val id = ui.selectedId ?: return
        if (hasBoxShortcut(app)) return
        setShortcuts(ui.shortcuts + AppShortcut(UUID.randomUUID().toString(), app.name, app.packageName,
            boxIcon = app.icon, boxLink = app.launchLink, boxLinkDevice = id))
    }

    fun hasBoxShortcut(app: BoxApp): Boolean = ui.shortcuts.any {
        it.target == app.packageName || it.target == Bridge.defaultLaunchLinks[app.packageName] ||
            (app.launchLink.isNotEmpty() && it.target == app.launchLink)
    }

    fun closeBoxApps() {
        catalogJob?.cancel()
        catalogJob = null
        ui = ui.copy(boxApps = null, loadingBoxApps = false, boxCode = null, boxError = null)
    }

    suspend fun readShortcutIcon(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching { readShortcutIcon(getApplication<Application>().contentResolver, uri) }.getOrNull()
    }

    fun saveShortcut(id: String?, name: String, target: String, icon: String): String? {
        if (name.isBlank()) return "请填写名称"
        if (shortcutLaunchLink(target) == null) return "请输入有效的应用包名或启动链接"
        val previous = ui.shortcuts.firstOrNull { it.id == id && it.target == target.trim() }
        val shortcut = AppShortcut(id ?: UUID.randomUUID().toString(), name.trim(), target.trim(), icon,
            previous?.boxIcon.orEmpty(), previous?.boxLink.orEmpty(), previous?.boxLinkDevice.orEmpty())
        setShortcuts(if (id == null) ui.shortcuts + shortcut else ui.shortcuts.map {
            if (it.id == id) shortcut else it
        })
        return null
    }

    fun deleteShortcut(id: String) = setShortcuts(ui.shortcuts.filterNot { it.id == id })

    private fun setShortcuts(shortcuts: List<AppShortcut>) {
        store.saveShortcuts(shortcuts)
        ui = ui.copy(shortcuts = shortcuts)
    }
    fun seek(id: Int, value: Float) = send(Capability.SEEK) { (it as Kodi).seek(id, value) }
    fun subtitle(id: Int, index: Any) = send(Capability.SUBTITLE) { (it as Kodi).subtitle(id, index) }
    fun audio(id: Int, index: Int) = send(Capability.AUDIO) { (it as Kodi).audio(id, index) }
    fun play(kind: LibraryKind, id: Int) = send(Capability.LIBRARY) { (it as Kodi).play(kind, id) }

    private fun send(capability: Capability, action: suspend (RemoteController) -> Unit) {
        val controller = active
        if (controller == null) {
            if (capability == Capability.POWER) reportPowerFailure()
            if (reconnectingTv) notice("正在重连，指令未发送")
            return
        }
        if (capability !in controller.capabilities) {
            if (capability == Capability.POWER) reportPowerFailure()
            return
        }
        if (commands.trySend(Pending(controller, action, capability)).isFailure) {
            if (capability == Capability.POWER) reportPowerFailure()
            notice("指令较多，请稍候再试")
        }
    }

    suspend fun artwork(reference: String): Bitmap? {
        val controller = active as? Kodi ?: return null
        return withContext(Dispatchers.IO) { runCatching { controller.artwork(reference) }.getOrNull() }
            .takeIf { active === controller }
    }

    fun library(kind: LibraryKind, show: LibraryItem? = null, append: Boolean = false) {
        val controller = active as? Kodi ?: return
        if (Capability.LIBRARY !in controller.capabilities) return
        val previous = ui.library.takeIf { append } ?: LibraryState(kind, show)
        val start = if (append) previous.next ?: return else 0
        libraryJob?.cancel()
        ui = ui.copy(library = previous.copy(loading = true, error = null))
        libraryJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) { controller.library(kind, start, show?.id) }
                if (active === controller) ui = ui.copy(library = previous.copy(
                    items = previous.items + page.items, next = page.next, loading = false
                ))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (active === controller) ui = ui.copy(library = previous.copy(loading = false, error = "无法读取媒体库"))
            }
        }
    }

    fun closeLibrary() {
        libraryJob?.cancel()
        ui = ui.copy(library = null)
    }

    fun irSend(device: IrDevice, code: String? = ui.irCodes[device]) {
        if (code.isNullOrBlank()) return notice("请先填写${device.title}的红外电源码")
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { infrared.transmit(code) }
                notice("已发射${device.title}电源信号")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportPowerFailure()
                notice(if (e is CommandFailure) e.message.orEmpty() else "手机无法发射这个红外信号")
            }
        }
    }

    fun irSave(device: IrDevice, code: String): Boolean {
        try {
            if (code.isNotBlank()) Pronto.parse(code)
        } catch (e: CommandFailure) {
            notice(e.message.orEmpty())
            return false
        }
        store.saveIr(device, code.trim())
        ui = ui.copy(irCodes = store.irCodes())
        return true
    }

    fun notice(message: String? = null) { ui = ui.copy(notice = message) }

    override fun onCleared() {
        discovery.stop()
        clearPairing()
        disconnect()
        commands.close()
    }

    private fun debug(message: String) { Log.d("DualRemote", message) }
    private data class Pending(val controller: RemoteController, val operation: suspend (RemoteController) -> Unit, val capability: Capability)
    private data class Endpoint(val host: String, val port: Int, val name: String)
    private data class Probe<T>(
        val controller: T? = null, val endpoint: Endpoint? = null, val auth: String? = null, val failed: Boolean = false
    )
}
