package org.dualremote.android.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.dualremote.android.mouse.BluetoothMouse

@Composable
internal fun BluetoothMousePad() {
    if (Build.VERSION.SDK_INT < 28) {
        Text("蓝牙鼠标需要 Android 9 或更高版本。", modifier = Modifier.padding(vertical = 14.dp))
    } else {
        BluetoothMouseControls()
    }
}

private fun hasNearbyPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(
        context, Manifest.permission.BLUETOOTH_CONNECT
    ) == PackageManager.PERMISSION_GRANTED

@RequiresApi(28)
@SuppressLint("MissingPermission")
@Composable
private fun BluetoothMouseControls() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    val mouse = remember(context) { BluetoothMouse(context) }
    val state by mouse.status.collectAsState()
    val haptics = rememberRemoteHaptics()
    var showDevices by remember { mutableStateOf(false) }
    var setupError by remember { mutableStateOf<String?>(null) }
    var pairingHelp by remember { mutableStateOf(false) }
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (mouse.bluetoothEnabled) mouse.open() else setupError = "请打开手机蓝牙。"
    }
    fun enableMouse() {
        setupError = null
        if (mouse.bluetoothEnabled) mouse.open()
        else if (runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }.isFailure) {
            setupError = "请在手机设置中打开蓝牙。"
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (hasNearbyPermission(context)) enableMouse() else setupError = "请允许「附近的设备」权限。"
    }
    val discover = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode > 0) {
            mouse.open()
            pairingHelp = true
        }
    }
    fun makeDiscoverable() {
        setupError = null
        if (runCatching { discover.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
        }) }.isFailure) {
            setupError = "请在手机设置中检查蓝牙和「附近的设备」权限。"
        }
    }
    val advertise = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) makeDiscoverable() else setupError = "请允许「附近的设备」权限后再配对。"
    }
    DisposableEffect(mouse, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (hasNearbyPermission(context)) mouse.open()
                Lifecycle.Event.ON_STOP -> {
                    showDevices = false
                    mouse.close()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mouse.close()
        }
    }

    val keepScreenOn = state.busy || state.ready
    DisposableEffect(view, keepScreenOn) {
        val previous = view.keepScreenOn
        if (keepScreenOn) view.keepScreenOn = true
        onDispose { if (keepScreenOn) view.keepScreenOn = previous }
    }

    val connected = state.connectedName
    if (connected != null) {
        Text("蓝牙 · $connected", style = MaterialTheme.typography.titleSmall)
        MouseSurface(mouse) {
            haptics.play(RemoteHaptic.CONFIRM)
            mouse.click()
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(modifier = Modifier.weight(1f), onClick = {
                haptics.play(RemoteHaptic.PRESS)
                mouse.click()
            }) { Text("左键") }
            FilledTonalButton(modifier = Modifier.weight(1f), onClick = {
                haptics.play(RemoteHaptic.PRESS)
                mouse.click(right = true)
            }) { Text("右键") }
            TextButton(onClick = { mouse.close() }) { Text("断开") }
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (mouse.available) setupError ?: state.message else "这台手机没有可用的蓝牙适配器。",
                style = MaterialTheme.typography.bodyMedium)
            if (pairingHelp && state.ready && !state.busy) {
                Text("请在电视或盒子的蓝牙设置中搜索这台手机并配对。",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (mouse.available) {
                if (state.retryName != null && !state.busy) {
                    FilledTonalButton(onClick = {
                        setupError = null
                        pairingHelp = false
                        mouse.retry()
                    }) { Text("重连 " + state.retryName) }
                }
                FilledTonalButton(enabled = !state.busy, onClick = {
                    setupError = null
                    when {
                        state.ready -> showDevices = true
                        hasNearbyPermission(context) -> enableMouse()
                        Build.VERSION.SDK_INT >= 31 -> permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    }
                }) { Text(if (state.ready) "连接设备" else "启用蓝牙鼠标") }
                if (state.ready && !state.busy) TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(
                            context, Manifest.permission.BLUETOOTH_ADVERTISE
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        advertise.launch(Manifest.permission.BLUETOOTH_ADVERTISE)
                    } else {
                        makeDiscoverable()
                    }
                }) { Text("配对新设备") }
            }
        }
    }

    if (showDevices && state.ready && connected == null) {
        val devices = remember(mouse) { mouse.pairedDevices() }
        AlertDialog(
            onDismissRequest = { showDevices = false },
            title = { Text("连接蓝牙鼠标") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    if (devices.isEmpty()) Text("请先点「配对新设备」，再在电视上搜索这台手机。")
                    devices.forEach { device ->
                        TextButton(onClick = {
                            showDevices = false
                            setupError = null
                            pairingHelp = false
                            mouse.connect(device)
                        }) { Text(mouse.name(device)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDevices = false }) { Text("关闭") } }
        )
    }
}

@RequiresApi(28)
@Composable
private fun MouseSurface(mouse: BluetoothMouse, click: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val currentClick by rememberUpdatedState(click)
    Box(
        Modifier.fillMaxWidth().height(232.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .pointerInput(mouse) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var total = Offset.Zero
                    var motion = Offset.Zero
                    var scroll = 0f
                    var moved = false
                    var multiTouch = false
                    val speed = 1.8f / density
                    val wheelStep = 28.dp.toPx()
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.isConsumed }) break
                        val fingers = event.changes.filter { it.pressed }
                        if (fingers.isEmpty()) {
                            if (!moved && !multiTouch) currentClick()
                            break
                        }
                        if (fingers.size >= 2) {
                            multiTouch = true
                            val first = fingers[0]
                            val second = fingers[1]
                            if (first.previousPressed && second.previousPressed) {
                                scroll -= (first.positionChange().y + second.positionChange().y) / 2
                                val steps = (scroll / wheelStep).toInt()
                                if (steps != 0) {
                                    mouse.move(0, 0, steps)
                                    scroll -= steps * wheelStep
                                }
                            }
                        } else if (!multiTouch) {
                            val delta = fingers[0].positionChange()
                            total += delta
                            if (moved || total.getDistance() >= viewConfiguration.touchSlop) {
                                motion += (if (moved) delta else total) * speed
                                moved = true
                                val x = motion.x.toInt()
                                val y = motion.y.toInt()
                                if (x != 0 || y != 0) {
                                    mouse.move(x, y, 0)
                                    motion -= Offset(x.toFloat(), y.toFloat())
                                }
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("滑动移动指针 · 轻点左键", style = MaterialTheme.typography.bodyMedium)
            Text("双指滑动滚动", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
