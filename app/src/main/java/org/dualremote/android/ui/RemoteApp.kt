package org.dualremote.android.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import org.dualremote.android.R
import org.dualremote.android.connection.Phase
import org.dualremote.android.connection.RemoteModel
import org.dualremote.android.connection.RemoteState
import org.dualremote.android.core.Capability
import org.dualremote.android.core.ConnectionMode
import org.dualremote.android.core.FoundService
import org.dualremote.android.core.Playback
import org.dualremote.android.core.RemoteKey as K
import org.dualremote.android.core.SystemKind
import org.dualremote.android.data.IrDevice
import org.dualremote.bridge.update.LanUpdater
import kotlin.math.abs

private enum class ControlMode(val title: String) {
    DIRECTION("方向键"), TOUCHPAD("触控板"), MOUSE("鼠标")
}

private val dark = darkColorScheme(
    primary = Color(0xFF8EF0C8), onPrimary = Color(0xFF08382C), primaryContainer = Color(0xFF1F4A3F),
    onPrimaryContainer = Color(0xFFACF8DB), secondaryContainer = Color(0xFF2B3A37),
    onSecondaryContainer = Color(0xFFD9E6E1), background = Color(0xFF121719), onBackground = Color(0xFFEAF1EF),
    surface = Color(0xFF171E20), onSurface = Color(0xFFEAF1EF), surfaceVariant = Color(0xFF253031),
    onSurfaceVariant = Color(0xFFB6C7C3), outline = Color(0xFF81908C), outlineVariant = Color(0xFF384644)
)
private val light = lightColorScheme(
    primary = Color(0xFF176A54), onPrimary = Color.White, primaryContainer = Color(0xFFCBF4E5),
    onPrimaryContainer = Color(0xFF093C2E), secondaryContainer = Color(0xFFDAECE6),
    onSecondaryContainer = Color(0xFF183631), background = Color(0xFFF4F7F6), onBackground = Color(0xFF172320),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF172320), surfaceVariant = Color(0xFFE5EEEB),
    onSurfaceVariant = Color(0xFF465B56), outline = Color(0xFF627671), outlineVariant = Color(0xFFCBD9D5)
)

@Composable
internal fun RemoteApp(model: RemoteModel, updater: LanUpdater) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light) {
        val state by model.state.collectAsState()
        val powerHaptics = rememberRemoteHaptics()
        LaunchedEffect(model, powerHaptics) {
            model.powerFailures.collect { powerHaptics.play(RemoteHaptic.FAILURE) }
        }
        val context = LocalContext.current
        val update by updater.state.collectAsState()
        val snackbar = remember { SnackbarHostState() }
        var dialog by rememberSaveable { mutableStateOf("") }
        var editorId by rememberSaveable { mutableStateOf<String?>(null) }
        var editorService by remember { mutableStateOf<FoundService?>(null) }
        var irDevice by rememberSaveable { mutableStateOf(IrDevice.BOX) }
        var controlMode by rememberSaveable { mutableStateOf(ControlMode.DIRECTION) }
        var handledKeyboardRequest by remember { mutableIntStateOf(state.keyboardRequest) }
        val capabilities = state.status.capabilities
        val hasPower = Capability.POWER in capabilities
        val paired = state.device?.tvFingerprint?.isNotBlank() == true

        LaunchedEffect(state.notice) {
            val message = state.notice ?: return@LaunchedEffect
            snackbar.showSnackbar(message)
            model.notice()
        }
        LaunchedEffect(state.keyboardRequest) {
            if (state.keyboardRequest != handledKeyboardRequest) {
                handledKeyboardRequest = state.keyboardRequest
                if (dialog.isEmpty() && state.pairing == null && Capability.TEXT in capabilities) dialog = "keyboard"
            }
        }

        LaunchedEffect(state.screenshot) {
            val file = state.screenshot ?: return@LaunchedEffect
            model.screenshotShared()
            val opened = runCatching {
                val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = if (file.extension == "jpg") "image/jpeg" else "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newUri(context.contentResolver, "电视截图", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, "分享电视截图"))
            }.isSuccess
            if (!opened) model.notice("无法打开手机系统分享菜单")
        }

        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
            Column(
                Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = state.device?.name?.takeIf { it.isNotBlank() } ?: "未选择设备",
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FilledTonalButton(onClick = { dialog = "devices" }) { Text("设备") }
                    }

                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                val indicator = when (state.status.phase) {
                                    Phase.CONNECTED -> MaterialTheme.colorScheme.primary
                                    Phase.AUTH -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.outline
                                }
                                Box(Modifier.size(8.dp).background(indicator, CircleShape))
                                Text(state.status.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                if (state.device != null) {
                                    val pair = state.device?.let { it.tvHost.isNotEmpty() || it.kodiHost.isNotEmpty() } == true
                                    if (pair && state.status.kind != SystemKind.TV && (!paired || state.status.phase == Phase.AUTH)
                                        && state.device?.mode != ConnectionMode.KODI) {
                                        TextButton(onClick = model::startPair, contentPadding = PaddingValues(horizontal = 7.dp)) {
                                            Text("配对")
                                        }
                                    }
                                    TextButton(onClick = model::refresh, contentPadding = PaddingValues(horizontal = 7.dp)) {
                                        Text("重连")
                                    }
                                } else {
                                    TextButton(onClick = { dialog = "devices" }) { Text("添加") }
                                }
                            }
                            Text(state.status.details, modifier = Modifier.padding(start = 17.dp, bottom = 3.dp),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    val keys = Capability.KEYS in capabilities
                    val volume = Capability.VOLUME in capabilities
                    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ControlMode.entries.forEach { mode ->
                                    FilterChip(selected = controlMode == mode, onClick = { controlMode = mode },
                                        label = { Text(mode.title, maxLines = 1) })
                                }
                            }
                            when (controlMode) {
                                ControlMode.DIRECTION -> DirectionPad(keys, model)
                                ControlMode.TOUCHPAD -> Touchpad(keys, model)
                                ControlMode.MOUSE -> BluetoothMousePad()
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LabeledKey("↶", "返回", keys, Modifier.weight(1f)) { model.key(K.BACK) }
                                LabeledKey("⌂", "主页", keys, Modifier.weight(1f)) { model.key(K.HOME) }
                                LabeledKey("≡", "菜单", keys, Modifier.weight(1f)) { model.key(K.MENU) }
                                LabeledKey("⌨", "键盘", Capability.TEXT in capabilities, Modifier.weight(1f)) { dialog = "keyboard" }
                            }
                        }
                    }

                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("播放与音量", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                if (state.status.kind == SystemKind.TV) {
                                    val level = state.tv.volume
                                    if (level != null && (state.tv.volumeMax ?: 0) > 0) {
                                        Text(if (state.tv.muted) "已静音" else "$level / ${state.tv.volumeMax}",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                TextButton(onClick = { dialog = "volumePresets" }, enabled = state.device != null) {
                                    Text("功放设置")
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    Triple("Ⅰ◀", "上一项", K.PREVIOUS), Triple("◀◀", "快退", K.REWIND),
                                    Triple("▶Ⅱ", "播放 / 暂停", K.PLAY_PAUSE), Triple("▶▶", "快进", K.FORWARD),
                                    Triple("▶Ⅰ", "下一项", K.NEXT), Triple("■", "停止", K.STOP)
                                ).forEach { (symbol, label, code) ->
                                    Control(symbol, label, keys, Modifier.weight(1f).height(46.dp), accent = code == K.PLAY_PAUSE) {
                                        model.key(code)
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                VolumeKey(false, state, model, Modifier.weight(1f)) { dialog = "volumePresets" }
                                LabeledKey("×", "静音", volume, Modifier.weight(1f)) { model.key(K.MUTE) }
                                VolumeKey(true, state, model, Modifier.weight(1f)) { dialog = "volumePresets" }
                            }
                        }
                    }

                    state.playback?.let { playback ->
                        NowPlaying(playback, state, model, onTrack = { dialog = it })
                    }

                    if (state.tv.app.isNotBlank()) {
                        Text("前台应用  ${state.tv.app}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (Capability.LIBRARY in capabilities) {
                            FilledTonalButton(onClick = { state.libraryKinds.firstOrNull()?.let { model.library(it) } }) {
                                Text("媒体库")
                            }
                        }
                        if (state.status.kind == SystemKind.TV) {
                            FilledTonalButton(onClick = model::requestScreenshot, enabled = !state.capturing) {
                                Text("截屏分享")
                            }
                        }
                        FilledTonalButton(onClick = { dialog = "apps" }) { Text("应用快捷方式") }
                        OutlinedButton(onClick = {
                            powerHaptics.play(RemoteHaptic.STEP)
                            dialog = "ir"
                        }) { Text("红外电源") }
                    }
                    if (hasPower) {
                        OutlinedButton(onClick = {
                            powerHaptics.play(RemoteHaptic.STEP)
                            dialog = if (state.status.kind == SystemKind.KODI) "sleep" else "tvPower"
                        }) {
                            Icon(painterResource(R.drawable.ic_power), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (state.status.kind == SystemKind.KODI) "盒子休眠" else "盒子开关机")
                        }
                    }
                    TextButton(onClick = { dialog = "updates" }) {
                        Text(if (update.ready) "安装新版 ${update.version}" else "应用更新")
                    }
                    Spacer(Modifier.height(5.dp))
                }
            }
        }

        if (state.capturing) {
            AlertDialog(
                onDismissRequest = model::cancelScreenshot,
                title = { Text("正在获取电视截图") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("首次使用请在电视上确认截屏授权。")
                        state.screenshotCode?.let { Text("确认码  " + it) }
                    }
                },
                confirmButton = { TextButton(onClick = model::cancelScreenshot) { Text("取消") } }
            )
        }

        when (dialog) {
            "updates" -> UpdateDialog(update, updater) { dialog = "" }
            "volumePresets" -> state.device?.let { device ->
                key(device.id) {
                    VolumePresetDialog(device.name, device.volumePresets,
                        save = { model.saveVolumePresets(it); dialog = "" },
                        close = { dialog = "" })
                }
            }
            "devices" -> DeviceList(
                state, model, close = { dialog = "" },
                edit = { id ->
                    editorId = id
                    editorService = null
                    dialog = "editor"
                },
                addFound = { service ->
                    editorId = state.devices.firstOrNull { device ->
                        when (service.kind) {
                            SystemKind.TV -> device.tvService == service.name || device.tvHost == service.host
                            SystemKind.KODI -> device.kodiService == service.name ||
                                (device.kodiHost == service.host && device.kodiPort == service.port)
                        }
                    }?.id
                    editorService = service
                    dialog = "editor"
                }
            )
            "editor" -> DeviceEditor(
                state.devices.firstOrNull { it.id == editorId }, editorService, state.found, model,
                close = { dialog = "devices" }, saved = { dialog = "" }
            )
            "keyboard" -> KeyboardDialog(state.status.kind, { dialog = "" }, model)
            "sleep", "tvPower" -> {
                val kodi = dialog == "sleep"
                val expectedKind = if (kodi) SystemKind.KODI else SystemKind.TV
                AlertDialog(
                    onDismissRequest = { dialog = "" },
                    icon = { Icon(painterResource(R.drawable.ic_power), contentDescription = null) },
                    title = { Text(if (kodi) "让盒子进入休眠？" else "切换盒子电源？") },
                    text = { Text(if (kodi) "休眠后 Kodi 的局域网连接会断开。" else "将向当前连接的盒子发送开关机指令。") },
                    confirmButton = {
                        Button(
                            onClick = {
                                powerHaptics.play(RemoteHaptic.POWER)
                                dialog = ""
                                model.key(K.POWER)
                            },
                            enabled = hasPower && state.status.kind == expectedKind,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError)
                        ) { Text(if (kodi) "休眠" else "确认开关机") }
                    },
                    dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } }
                )
            }
            "apps" -> AppsDialog(state, model) { dialog = "" }
            "ir" -> IrDialog(state, model, { dialog = "" }) { irDevice = it; dialog = "irEditor" }
            "irEditor" -> IrEditor(irDevice, state.irCodes[irDevice].orEmpty(), model) { dialog = "ir" }
            "subtitle", "audio" -> {
                val playback = state.playback
                if (playback != null) TrackDialog(playback, subtitle = dialog == "subtitle", model = model) { dialog = "" }
                else LaunchedEffect(Unit) { dialog = "" }
            }
        }
        state.library?.let { LibraryDialog(it, state.libraryKinds, model) }
        if (state.pairing != null) PairDialog(state, model)
    }
}

@Composable
private fun DirectionPad(enabled: Boolean, model: RemoteModel) {
    Box(
        Modifier.size(232.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape).padding(5.dp)
    ) {
        Control("▲", "上", enabled, Modifier.align(Alignment.TopCenter).size(66.dp),
            transparent = true, long = { model.longKey(K.UP) }) { model.key(K.UP) }
        Control("▼", "下", enabled, Modifier.align(Alignment.BottomCenter).size(66.dp),
            transparent = true, long = { model.longKey(K.DOWN) }) { model.key(K.DOWN) }
        Control("◀", "左", enabled, Modifier.align(Alignment.CenterStart).size(66.dp),
            transparent = true, long = { model.longKey(K.LEFT) }) { model.key(K.LEFT) }
        Control("▶", "右", enabled, Modifier.align(Alignment.CenterEnd).size(66.dp),
            transparent = true, long = { model.longKey(K.RIGHT) }) { model.key(K.RIGHT) }
        Control("OK", "确定", enabled, Modifier.align(Alignment.Center).size(78.dp),
            accent = true, long = { model.longKey(K.OK) }, feedback = RemoteHaptic.CONFIRM) { model.key(K.OK) }
    }
}

@Composable
private fun Touchpad(enabled: Boolean, model: RemoteModel) {
    val haptics = rememberRemoteHaptics()
    Box(
        Modifier.fillMaxWidth().height(232.dp).clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp))
            .pointerInput(enabled, haptics, model) {
                if (!enabled) return@pointerInput
                detectTapGestures(onTap = {
                    haptics.play(RemoteHaptic.CONFIRM)
                    model.key(K.OK)
                }, onLongPress = {
                    haptics.play(RemoteHaptic.HOLD)
                    model.longKey(K.OK)
                })
            }.pointerInput(enabled, haptics, model) {
                if (!enabled) return@pointerInput
                var dx = 0f
                var dy = 0f
                val threshold = 36.dp.toPx()
                detectDragGestures(onDragStart = { dx = 0f; dy = 0f }) { change, movement ->
                    change.consume()
                    dx += movement.x
                    dy += movement.y
                    if (maxOf(abs(dx), abs(dy)) >= threshold) {
                        val key = if (abs(dx) >= abs(dy)) {
                            if (dx > 0) K.RIGHT else K.LEFT
                        } else if (dy > 0) K.DOWN else K.UP
                        haptics.play(RemoteHaptic.STEP)
                        model.key(key)
                        dx = 0f
                        dy = 0f
                    }
                }
            }, contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("‹  ↑  ↓  ›", fontSize = 23.sp, color = MaterialTheme.colorScheme.primary)
            Text("滑动移动焦点 · 点按确认", style = MaterialTheme.typography.bodyMedium)
            Text("方向键模拟", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Control(
    glyph: String, label: String, enabled: Boolean, modifier: Modifier = Modifier,
    accent: Boolean = false, transparent: Boolean = false, long: (() -> Unit)? = null,
    feedback: RemoteHaptic = RemoteHaptic.PRESS, action: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberRemoteHaptics()
    val bg = when {
        transparent -> Color.Transparent
        accent && enabled -> colors.primary
        else -> colors.surfaceVariant
    }
    val fg = when {
        !enabled -> colors.onSurface.copy(alpha = 0.48f)
        accent -> colors.onPrimary
        else -> colors.onSurface
    }
    Box(modifier.clip(CircleShape).background(bg)
        .semantics { contentDescription = label }
        .combinedClickable(
            enabled = enabled,
            role = Role.Button,
            hapticFeedbackEnabled = false,
            onLongClick = long?.let { onHold ->
                {
                    haptics.play(RemoteHaptic.HOLD)
                    onHold()
                }
            }
        ) {
            haptics.play(feedback)
            action()
        }, contentAlignment = Alignment.Center) {
        Text(glyph, color = fg, fontSize = if (glyph.length > 1) 15.sp else 21.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1)
    }
}

@Composable
private fun VolumeKey(high: Boolean, state: RemoteState, model: RemoteModel, modifier: Modifier, settings: () -> Unit) {
    val haptics = rememberRemoteHaptics()
    val device = state.device
    val configured = device?.volumePresets?.receiverHost?.isNotBlank() == true
    val label = if (high) "音量升高" else "音量降低"
    val holdLabel = if (!configured) "设置功放音量预设" else if (high) "应用功放高档音量" else "应用功放低档音量"
    val enabled = device != null
    val colors = ButtonDefaults.filledTonalButtonColors()

    Surface(modifier = modifier.height(48.dp), shape = ButtonDefaults.filledTonalShape,
        color = if (enabled) colors.containerColor else colors.disabledContainerColor,
        contentColor = if (enabled) colors.contentColor else colors.disabledContentColor) {
        Box(Modifier.fillMaxSize().combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onClickLabel = "调节盒子音量",
            onLongClickLabel = holdLabel,
            hapticFeedbackEnabled = false,
            onLongClick = {
                haptics.play(RemoteHaptic.HOLD)
                if (configured) model.applyVolumePreset(high) else settings()
            },
            onClick = {
                if (Capability.VOLUME in state.status.capabilities) {
                    haptics.play(RemoteHaptic.PRESS)
                    model.key(if (high) K.VOL_UP else K.VOL_DOWN)
                } else {
                    model.notice("当前无法调节盒子音量")
                }
            }
        ), contentAlignment = Alignment.Center) {
            Text((if (high) "+ " else "− ") + label, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun LabeledKey(glyph: String, label: String, enabled: Boolean, modifier: Modifier, action: () -> Unit) {
    val haptics = rememberRemoteHaptics()
    FilledTonalButton(modifier = modifier.height(48.dp), contentPadding = PaddingValues(horizontal = 2.dp),
        enabled = enabled, onClick = {
            haptics.play(RemoteHaptic.PRESS)
            action()
        }) {
        Text("$glyph $label", fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun NowPlaying(playback: Playback, state: RemoteState, model: RemoteModel, onTrack: (String) -> Unit) {
    val art by produceState<Bitmap?>(null, playback.artwork, state.selectedId, state.status.details) {
        value = null
        if (playback.artwork.isNotBlank()) value = model.artwork(playback.artwork)
    }
    var slider by remember(playback.id, playback.title) { mutableStateOf<Float?>(null) }
    val capable = state.status.capabilities
    val progress = if (playback.duration > 0) playback.elapsed.toFloat() / playback.duration else 0f
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                art?.let {
                    Image(it.asImageBitmap(), null, Modifier.size(52.dp, 68.dp).clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop)
                }
                Column {
                    Text(if (playback.playing) "正在播放" else "已暂停", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text(playback.title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    if (playback.detail.isNotBlank()) Text(playback.detail, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (playback.duration > 0) {
                Slider(value = slider ?: progress.coerceIn(0f, 1f), onValueChange = { slider = it },
                    enabled = Capability.SEEK in capable && playback.seekable,
                    onValueChangeFinished = { slider?.let { model.seek(playback.id, it * 100) }; slider = null },
                    modifier = Modifier.semantics { contentDescription = "播放进度" })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val position = slider?.let { (it * playback.duration).toInt() } ?: playback.elapsed
                    Text(stamp(position), style = MaterialTheme.typography.bodySmall)
                    Text("剩余 ${stamp((playback.duration - position).coerceAtLeast(0))}", style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Capability.SUBTITLE in capable && (playback.subtitles.isNotEmpty() || playback.subtitleEnabled))
                    OutlinedButton(onClick = { onTrack("subtitle") }) { Text("字幕") }
                if (Capability.AUDIO in capable && playback.audio.isNotEmpty())
                    OutlinedButton(onClick = { onTrack("audio") }) { Text("音轨") }
            }
        }
    }
}

private fun stamp(seconds: Int): String {
    val minutes = seconds / 60
    val tail = (seconds % 60).toString().padStart(2, '0')
    return if (minutes < 60) "$minutes:$tail" else
        "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$tail"
}
