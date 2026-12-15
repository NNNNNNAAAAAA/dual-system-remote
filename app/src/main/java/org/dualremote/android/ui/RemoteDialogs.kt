package org.dualremote.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import org.dualremote.android.R
import org.dualremote.android.connection.LibraryState
import org.dualremote.android.connection.PairStep
import org.dualremote.android.connection.RemoteModel
import org.dualremote.android.connection.RemoteState
import org.dualremote.android.core.AppShortcut
import org.dualremote.android.core.Capability
import org.dualremote.android.core.ConnectionMode
import org.dualremote.android.core.Device
import org.dualremote.android.core.FoundService
import org.dualremote.android.core.Playback
import org.dualremote.android.core.RemoteKey
import org.dualremote.android.core.SystemKind
import org.dualremote.android.data.IrDevice
import org.dualremote.android.data.defaultShortcuts
import org.dualremote.android.data.shortcutIconBitmap
import org.dualremote.android.kodi.LibraryKind
import java.net.URI
import java.util.UUID

@Composable
internal fun DeviceList(
    state: RemoteState,
    model: RemoteModel,
    close: () -> Unit,
    edit: (String?) -> Unit,
    addFound: (FoundService) -> Unit
) {
    var remove by remember { mutableStateOf<Device?>(null) }
    Panel("设备", close) {
        if (state.devices.isEmpty()) {
            Text("保存同一台盒子的 Android TV 和 Kodi 地址。", style = MaterialTheme.typography.bodyMedium)
        }
        for (device in state.devices) {
            ListItem(
                headlineContent = { Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(if (device.id == state.selectedId) "当前设备 · ${device.mode.title}" else device.mode.title) },
                trailingContent = { TextButton(onClick = { edit(device.id) }) { Text("编辑") } },
                modifier = Modifier.clickable { model.select(device.id); close() }
            )
            if (device.id == state.selectedId) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (device.tvHost.isNotEmpty() || device.kodiHost.isNotEmpty()) {
                        TextButton(onClick = { close(); model.startPair() }) {
                            Text(if (device.tvFingerprint.isEmpty()) "配对 Android TV" else "重新配对 Android TV")
                        }
                    }
                    TextButton(onClick = { remove = device }) { Text("移除", color = MaterialTheme.colorScheme.error) }
                }
                Text("连接方式", style = MaterialTheme.typography.labelMedium)
                ModeSelector(device.mode, model::mode)
            }
            HorizontalDivider()
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("附近设备", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = model::rescan) { Text("重新搜索") }
        }
        if (state.found.isEmpty()) {
            Text("暂未发现广播。已知 IP 时可以直接添加。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            for (service in state.found) {
                ListItem(
                    headlineContent = { Text(service.name) },
                    supportingContent = { Text("${service.kind.title} · ${service.host}:${service.port}") },
                    trailingContent = { Text("添加", color = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { addFound(service) }
                )
            }
        }
        Button(onClick = { edit(null) }, modifier = Modifier.fillMaxWidth()) { Text("添加设备") }
    }
    remove?.let { device ->
        AlertDialog(
            onDismissRequest = { remove = null }, title = { Text("移除${device.name}？") },
            text = { Text("手机上的这台设备配置和连接凭据将被移除。") },
            confirmButton = { Button(onClick = { remove = null; model.delete(device.id) }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } }
        )
    }
}

@Composable
internal fun DeviceEditor(
    device: Device?,
    initialService: FoundService?,
    found: List<FoundService>,
    model: RemoteModel,
    close: () -> Unit,
    saved: () -> Unit
) {
    val discoveredTv = initialService?.takeIf { it.kind == SystemKind.TV }
    val discoveredKodi = initialService?.takeIf { it.kind == SystemKind.KODI }
    val id = rememberSaveable { device?.id ?: UUID.randomUUID().toString() }
    var name by rememberSaveable { mutableStateOf(device?.name ?: initialService?.name.orEmpty()) }
    var tv by rememberSaveable { mutableStateOf(discoveredTv?.host ?: device?.tvHost.orEmpty()) }
    var kodi by rememberSaveable { mutableStateOf(discoveredKodi?.host ?: device?.kodiHost.orEmpty()) }
    var port by rememberSaveable { mutableStateOf((discoveredKodi?.port ?: device?.kodiPort ?: 8080).toString()) }
    var username by rememberSaveable { mutableStateOf(device?.kodiUser.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var clearPassword by rememberSaveable { mutableStateOf(false) }
    var tvService by rememberSaveable { mutableStateOf(discoveredTv?.name ?: device?.tvService.orEmpty()) }
    var kodiService by rememberSaveable { mutableStateOf(discoveredKodi?.name ?: device?.kodiService.orEmpty()) }
    var mode by rememberSaveable { mutableStateOf(device?.mode ?: ConnectionMode.AUTO) }
    var error by rememberSaveable { mutableStateOf("") }
    var picker by rememberSaveable { mutableStateOf<SystemKind?>(null) }

    fun save() {
        val tvAddress = tv.trim().removeSurrounding("[", "]")
        val kodiAddress = kodi.trim().removeSurrounding("[", "]")
        val number = port.toIntOrNull()
        error = when {
            tvAddress.isEmpty() && kodiAddress.isEmpty() -> "请至少填写一个设备地址"
            !validHost(tvAddress) || !validHost(kodiAddress) -> "请填写 IP 或主机名，端口单独填写"
            number == null || number !in 1..65535 -> "Kodi HTTP 端口须在 1 到 65535 之间"
            ':' in username -> "Kodi 用户名不能包含冒号"
            else -> ""
        }
        if (error.isEmpty() && number != null) {
            val success = model.save(Device(id, name.trim().ifBlank { "客厅盒子" }, tvAddress, kodiAddress,
                number, username.trim(), tvService, kodiService, mode = mode),
                if (clearPassword) "" else password.takeIf(String::isNotEmpty))
            if (success) saved() else error = "无法保存设备凭据"
        }
    }

    Panel(if (device == null) "添加设备" else "编辑设备", close, footer = {
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Button(modifier = Modifier.fillMaxWidth(), onClick = ::save) { Text("保存并连接") }
    }) {
        Text("如果两个系统共用 IP，可只填写一个地址。若 IP 不同，请在这里关联两个地址。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(name, { name = it.take(60) }, label = { Text("设备名称") },
            placeholder = { Text("例如 客厅盒子") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(tv, { tv = it.take(255); tvService = "" }, label = { Text("Android TV 地址") },
            placeholder = { Text("例如 192.168.1.20") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        if (found.any { it.kind == SystemKind.TV }) {
            TextButton(onClick = { picker = SystemKind.TV }) { Text("选择发现的 Android TV") }
        }
        OutlinedTextField(kodi, { kodi = it.take(255); kodiService = "" }, label = { Text("Kodi 地址") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        if (found.any { it.kind == SystemKind.KODI }) {
            TextButton(onClick = { picker = SystemKind.KODI }) { Text("选择发现的 Kodi") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5); kodiService = "" },
                label = { Text("Kodi HTTP 端口") }, modifier = Modifier.weight(0.9f), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(username, { username = it.take(128) }, label = { Text("Kodi 用户名") },
                modifier = Modifier.weight(1.1f), singleLine = true)
        }
        OutlinedTextField(password, { password = it.take(256); clearPassword = false }, label = { Text("Kodi 密码") },
            placeholder = { Text(if (device == null) "按盒子现有设置填写" else "留空保留原密码") },
            modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        if (device != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(clearPassword, { clearPassword = it; if (it) password = "" })
                Text("清除已保存的 Kodi 密码", style = MaterialTheme.typography.bodySmall)
            }
        }
        ModeSelector(mode) { mode = it }
    }

    picker?.let { kind ->
        Panel("选择${if (kind == SystemKind.TV) " Android TV" else " Kodi"}", { picker = null }) {
            found.filter { it.kind == kind }.forEach { service ->
                ListItem(headlineContent = { Text(service.name) }, supportingContent = { Text("${service.host}:${service.port}") },
                    modifier = Modifier.clickable {
                        if (kind == SystemKind.TV) {
                            tv = service.host
                            tvService = service.name
                        } else {
                            kodi = service.host
                            kodiService = service.name
                            port = service.port.toString()
                        }
                        if (name.isBlank()) name = service.name
                        picker = null
                    })
            }
        }
    }
}

private fun validHost(host: String): Boolean = host.isEmpty() || runCatching {
    URI("http", null, host, -1, null, null, null).host != null
}.getOrDefault(false)

@Composable
private fun ModeSelector(mode: ConnectionMode, select: (ConnectionMode) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        ConnectionMode.entries.forEach {
            FilterChip(selected = mode == it, onClick = { select(it) }, label = { Text(it.title, maxLines = 1) })
        }
    }
}

@Composable
internal fun PairDialog(state: RemoteState, model: RemoteModel) {
    // The one-time code stays in memory and isn't retained across process recreation.
    var pin by remember { mutableStateOf("") }
    val enabled = state.pairing == PairStep.CODE
    AlertDialog(
        onDismissRequest = model::cancelPair,
        title = { Text("配对 Android TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (state.pairing) {
                    PairStep.STARTING -> Text("正在让电视显示配对码…")
                    else -> {
                        Text("输入电视屏幕上显示的 6 位字符，包含 0–9 和 A–F。")
                        OutlinedTextField(pin, { pin = it.uppercase().filter { ch -> ch in "0123456789ABCDEF" }.take(6) },
                            label = { Text("电视配对码") }, singleLine = true, enabled = enabled,
                            isError = state.pairError != null,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters,
                                keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth())
                        state.pairError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { model.finishPair(pin) }, enabled = enabled && pin.length == 6) { Text("确认配对") } },
        dismissButton = { TextButton(onClick = model::cancelPair) { Text("取消") } }
    )
}

@Composable
internal fun KeyboardDialog(kind: SystemKind?, close: () -> Unit, model: RemoteModel) {
    var value by remember { mutableStateOf("") }
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    AlertDialog(
        onDismissRequest = close, title = { Text("发送文字") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("请先在电视端聚焦输入框。", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value, { value = it.take(2000) }, label = { Text("输入文字") },
                    modifier = Modifier.fillMaxWidth().focusRequester(requester), minLines = 2, maxLines = 4)
                if (kind == SystemKind.TV) TextButton(onClick = { model.key(RemoteKey.DELETE) }) { Text("电视端退格") }
            }
        },
        confirmButton = {
            Button(onClick = { model.text(value); close() }, enabled = value.isNotEmpty() && kind != null) { Text("发送") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
    LaunchedEffect(Unit) {
        requester.requestFocus()
        keyboard?.show()
    }
}

@Composable
internal fun AppsDialog(state: RemoteState, model: RemoteModel, close: () -> Unit) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingBoxApp by rememberSaveable { mutableStateOf(false) }
    if (choosingBoxApp) {
        BoxAppsDialog(state, model) {
            model.closeBoxApps()
            choosingBoxApp = false
        }
        return
    }
    val editor = editingId
    if (editor != null) {
        ShortcutEditor(state.shortcuts.firstOrNull { it.id == editor }, model) { editingId = null }
        return
    }
    val canLaunch = Capability.APP_LINK in state.status.capabilities
    Panel("应用快捷方式", close, footer = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canLaunch) {
                FilledTonalButton(onClick = { choosingBoxApp = true; model.loadBoxApps() },
                    modifier = Modifier.weight(1f)) { Text("从盒子选择") }
            }
            Button(onClick = { editingId = "" }, modifier = Modifier.weight(1f)) { Text("新增快捷方式") }
        }
    }) {
        if (!canLaunch) {
            Text("连接支持应用启动的 Android TV 后即可打开快捷方式。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.shortcuts.isEmpty()) Text("还没有快捷方式。", style = MaterialTheme.typography.bodyMedium)
        for (shortcut in state.shortcuts) {
            ListItem(
                headlineContent = { Text(shortcut.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingContent = { ShortcutAvatar(shortcut.name, shortcut.target, shortcut.icon.ifEmpty { shortcut.boxIcon }) },
                trailingContent = { TextButton(onClick = { editingId = shortcut.id }) { Text("编辑") } },
                modifier = Modifier.fillMaxWidth().clickable(enabled = canLaunch, role = Role.Button) {
                    model.app(shortcut)
                    close()
                }
            )
        }
    }
}

@Composable
private fun BoxAppsDialog(state: RemoteState, model: RemoteModel, close: () -> Unit) {
    Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().heightIn(max = 580.dp).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("盒子里的应用", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = close) { Text("返回") }
                }
                when {
                    state.loadingBoxApps -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        Text("首次同步请核对电视上的确认码，再点允许。")
                        state.boxCode?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
                    }
                    state.boxError != null -> {
                        Text(state.boxError, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = model::loadBoxApps) { Text("重试") }
                    }
                    state.boxApps.isNullOrEmpty() -> Text("暂无可添加的应用。", Modifier.padding(vertical = 12.dp))
                    else -> LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(state.boxApps, key = { it.packageName }) { app ->
                            val saved = model.hasBoxShortcut(app)
                            ListItem(
                                headlineContent = { Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { ShortcutAvatar(app.name, app.packageName, app.icon) },
                                trailingContent = {
                                    TextButton(enabled = !saved, onClick = { model.addBoxShortcut(app) }) {
                                        Text(if (saved) "已添加" else "添加")
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutEditor(shortcut: AppShortcut?, model: RemoteModel, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(shortcut?.name.orEmpty()) }
    var target by rememberSaveable { mutableStateOf(shortcut?.target.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(shortcut?.icon.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var loadingIcon by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val iconPicker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) {
            loadingIcon = true
            scope.launch {
                try {
                    val selectedIcon = model.readShortcutIcon(uri)
                    if (selectedIcon != null) {
                        icon = selectedIcon
                        error = null
                    } else error = "无法读取所选图片"
                } finally {
                    loadingIcon = false
                }
            }
        }
    }
    Panel(if (shortcut == null) "新增快捷方式" else "编辑快捷方式", close, footer = {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shortcut != null) {
                OutlinedButton(onClick = { confirmDelete = true }) { Text("删除") }
            }
            Button(onClick = {
                error = model.saveShortcut(shortcut?.id, name, target, icon)
                if (error == null) close()
            }, enabled = !loadingIcon, modifier = Modifier.weight(1f)) { Text("保存") }
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val importedIcon = shortcut?.takeIf { it.target == target.trim() }?.boxIcon.orEmpty()
            ShortcutAvatar(name, target, icon.ifEmpty { importedIcon })
            OutlinedButton(enabled = !loadingIcon, onClick = {
                iconPicker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            }) { Text(if (loadingIcon) "读取中…" else if (icon.isEmpty()) "选择图标" else "更换图标") }
            if (icon.isNotEmpty()) TextButton(enabled = !loadingIcon, onClick = { icon = "" }) { Text("移除图片") }
        }
        OutlinedTextField(name, { name = it.take(60); error = null }, label = { Text("显示名称") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(target, { target = it; error = null }, label = { Text("应用包名或启动链接") },
            placeholder = { Text("org.jellyfin.androidtv") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        Text("可填应用包名或深层链接，例如 plex://。打开方式取决于电视端的支持。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (shortcut != null && confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false }, title = { Text("删除快捷方式？") },
            text = { Text(shortcut.name) },
            confirmButton = {
                Button(onClick = { model.deleteShortcut(shortcut.id); close() }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun ShortcutAvatar(name: String, target: String, image: String) {
    val thumbnail = remember(image) { shortcutIconBitmap(image)?.asImageBitmap() }
    val preset = when (defaultShortcuts.firstOrNull { it.target == target.trim() }?.id) {
        "default:youtube" -> R.drawable.ic_shortcut_youtube
        "default:netflix" -> R.drawable.ic_shortcut_netflix
        "default:spotify" -> R.drawable.ic_shortcut_spotify
        else -> null
    }
    Box(
        Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(
            if (preset == null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        ),
        contentAlignment = Alignment.Center
    ) {
        when {
            thumbnail != null -> Image(thumbnail, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            preset != null -> Image(painterResource(preset), contentDescription = null, Modifier.size(24.dp))
            else -> {
                val title = name.trim()
                val initial = if (title.isEmpty()) "+" else title.substring(0, title.offsetByCodePoints(0, 1)).uppercase()
                Text(initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@Composable
internal fun TrackDialog(playback: Playback, subtitle: Boolean, model: RemoteModel, close: () -> Unit) {
    Panel(if (subtitle) "字幕" else "音轨", close) {
        if (subtitle) {
            ListItem(headlineContent = { Text(if (playback.subtitleEnabled) "关闭字幕" else "字幕已关闭") },
                modifier = Modifier.clickable { model.subtitle(playback.id, "off"); close() })
        }
        val selected = if (subtitle && !playback.subtitleEnabled) -1 else
            if (subtitle) playback.subtitleIndex else playback.audioIndex
        for (track in if (subtitle) playback.subtitles else playback.audio) {
            ListItem(
                headlineContent = { Text(track.title) },
                trailingContent = { if (selected == track.index) Text("当前") },
                modifier = Modifier.clickable {
                    if (subtitle) model.subtitle(playback.id, track.index) else model.audio(playback.id, track.index)
                    close()
                }
            )
        }
    }
}

@Composable
internal fun LibraryDialog(library: LibraryState, kinds: List<LibraryKind>, model: RemoteModel) {
    Dialog(onDismissRequest = model::closeLibrary) {
        Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(library.show?.name ?: "Kodi 媒体库", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = model::closeLibrary) { Text("关闭") }
                }
                if (library.show != null) TextButton(onClick = { model.library(LibraryKind.SHOWS) }) { Text("返回剧集") }
                else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kinds.forEach { kind ->
                        FilterChip(selected = kind == library.kind, onClick = { model.library(kind) }, label = { Text(kind.title) })
                    }
                }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(library.items, key = { "${library.kind.name}:${it.id}" }) { item ->
                        ListItem(
                            headlineContent = { Text(item.name.ifBlank { "#${item.id}" }) },
                            trailingContent = { Text(if (library.kind == LibraryKind.SHOWS) "›" else "▶") },
                            modifier = Modifier.clickable {
                                if (library.kind == LibraryKind.SHOWS) model.library(LibraryKind.EPISODES, item)
                                else { model.play(library.kind, item.id); model.closeLibrary() }
                            }
                        )
                    }
                }
                when {
                    library.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    library.error != null -> {
                        Text(library.error, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { model.library(library.kind, library.show, append = library.next != null) }) {
                            Text("重试")
                        }
                    }
                    library.next != null -> TextButton(onClick = { model.library(library.kind, library.show, append = true) }) {
                        Text("加载更多")
                    }
                    library.items.isEmpty() -> Text("这里还没有条目。", Modifier.padding(vertical = 12.dp))
                }
            }
        }
    }
}

@Composable
internal fun IrDialog(state: RemoteState, model: RemoteModel, close: () -> Unit, edit: (IrDevice) -> Unit) {
    Panel("红外电源", close) {
        val haptics = rememberRemoteHaptics()
        Text(if (model.hasInfrared) "将手机顶部对准设备。导入对应型号的电源切换码后即可发射。"
        else "当前手机系统未提供可用的红外发射器。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IrDevice.entries.forEach { device ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(device.title)
                    if (device == IrDevice.BOX) {
                        Text(state.boxStatusLabel, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(if (device in state.irCodes) "已保存电源信号" else "尚未配置",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { edit(device) }) { Text("编辑") }
                FilledTonalButton(onClick = {
                    haptics.play(RemoteHaptic.POWER)
                    model.irSend(device)
                },
                    enabled = device in state.irCodes && model.hasInfrared) { Text("电源") }
            }
        }
    }
}

@Composable
internal fun IrEditor(device: IrDevice, current: String, model: RemoteModel, close: () -> Unit) {
    var code by rememberSaveable { mutableStateOf(current) }
    var error by remember { mutableStateOf(false) }
    Panel("${device.title}红外码", close) {
        val haptics = rememberRemoteHaptics()
        Text("粘贴该型号的电源切换码，支持以 0000 开头的 Pronto Hex。留空保存可移除码表。",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(code, { code = it.take(24_000); error = false }, label = { Text("Pronto Hex") },
            modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 7, isError = error)
        if (error) Text("无法识别该 Pronto Hex 码", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                haptics.play(RemoteHaptic.POWER)
                model.irSend(device, code)
            }, enabled = model.hasInfrared && code.isNotBlank()) { Text("试发") }
            Button(onClick = { if (model.irSave(device, code)) close() else error = true }) { Text("保存") }
        }
    }
}

@Composable
private fun Panel(
    title: String, close: () -> Unit, footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = close) { Text("关闭") }
                }
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                if (footer != null) {
                    Spacer(Modifier.height(8.dp))
                    footer()
                }
            }
        }
    }
}
