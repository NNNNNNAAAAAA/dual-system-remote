package org.dualremote.android.mouse

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class MouseStatus(
    val message: String = "启用蓝牙后连接电视或盒子。",
    val ready: Boolean = false,
    val busy: Boolean = false,
    val connectedName: String? = null,
    val retryName: String? = null
)

// All calls and profile callbacks run on the main thread.
@RequiresApi(28)
@SuppressLint("MissingPermission")
internal class BluetoothMouse(context: Context) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private var listener: BluetoothProfile.ServiceListener? = null
    private var profile: BluetoothHidDevice? = null
    private var connected: BluetoothDevice? = null
    private var requested: BluetoothDevice? = null
    private var lastAttempt: BluetoothDevice? = null
    private var bondDeadline = 0L
    private var boot = false
    private val mutableStatus = MutableStateFlow(MouseStatus())
    val status = mutableStatus.asStateFlow()
    val bluetoothEnabled get() = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
    val available get() = adapter != null

    private val startupTimeout = Runnable { close("手机未能启用蓝牙鼠标，请重试。") }
    private val connectTimeout = Runnable {
        val device = requested
        disconnected("鼠标连接超时。请在电视蓝牙设置中点选手机。")
        if (device != null) runCatching { profile?.disconnect(device) }
    }
    private val bondCheck = Runnable { checkBond() }

    private val appContext = context.applicationContext

    fun open() {
        if (listener != null) return
        val bluetooth = adapter ?: return
        if (!bluetoothEnabled) return
        mutableStatus.value = MouseStatus("正在启用蓝牙鼠标…", busy = true)
        val session = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(id: Int, proxy: BluetoothProfile) {
                if (listener !== this) {
                    bluetooth.closeProfileProxy(id, proxy)
                    return
                }
                val hid = proxy as BluetoothHidDevice
                profile = hid
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "DualRemote Mouse", "Wireless mouse", "DualRemote",
                    BluetoothHidDevice.SUBCLASS1_MOUSE, MouseReport.descriptor
                )
                val accepted = runCatching {
                    hid.registerApp(sdp, null, null, appContext.mainExecutor, callback(hid))
                }.getOrDefault(false)
                if (!accepted) close("无法注册蓝牙鼠标，请重试。")
            }

            override fun onServiceDisconnected(id: Int) {
                if (listener === this) close("蓝牙鼠标服务已断开。")
            }
        }
        listener = session
        val started = runCatching {
            bluetooth.getProfileProxy(appContext, session, BluetoothProfile.HID_DEVICE)
        }.getOrDefault(false)
        if (started) handler.postDelayed(startupTimeout, 8_000)
        else close("这台手机无法提供蓝牙鼠标功能。")
    }

    fun pairedDevices(): List<BluetoothDevice> = runCatching {
        adapter?.bondedDevices.orEmpty().sortedBy(::name)
    }.getOrDefault(emptyList())

    fun name(device: BluetoothDevice): String =
        runCatching { device.name }.getOrNull()?.takeIf(String::isNotBlank) ?: device.address

    fun retry() {
        lastAttempt?.let(::connect)
    }

    fun connect(device: BluetoothDevice) {
        if (!mutableStatus.value.ready || requested != null || connected != null) return
        lastAttempt = device
        if (!isBonded(device)) {
            disconnected("配对已失效。请在电视蓝牙设置中重新配对手机。")
            return
        }
        requested = device
        mutableStatus.value = MouseStatus("正在连接 ${name(device)}…", ready = true, busy = true)
        if (runCatching { profile?.connect(device) == true }.getOrDefault(false)) {
            handler.postDelayed(connectTimeout, 10_000)
        } else {
            disconnected("手机未能发起鼠标连接。请在电视蓝牙设置中点选手机。")
        }
    }

    private fun isBonded(device: BluetoothDevice) =
        runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)

    private fun checkBond() {
        val device = connected ?: return
        if (isBonded(device)) {
            lastAttempt = device
            mutableStatus.value = MouseStatus("", ready = true, connectedName = name(device))
        } else if (SystemClock.elapsedRealtime() < bondDeadline) {
            mutableStatus.value = MouseStatus("正在等待系统完成蓝牙配对…", ready = true, busy = true)
            handler.postDelayed(bondCheck, 250)
        } else {
            disconnected("电视已发起鼠标连接，配对还未完成。请在两端确认配对。")
            runCatching { profile?.disconnect(device) }
        }
    }

    private fun disconnected(message: String) {
        handler.removeCallbacks(connectTimeout)
        handler.removeCallbacks(bondCheck)
        connected = null
        requested = null
        boot = false
        mutableStatus.value = MouseStatus(message, ready = true, retryName = lastAttempt?.takeIf(::isBonded)?.let(::name))
    }

    fun move(dx: Int, dy: Int, wheel: Int) =
        MouseReport.move(dx, dy, wheel) { x, y, scroll -> send(x = x, y = y, wheel = scroll) }

    fun click(right: Boolean = false) {
        send(buttons = if (right) 2 else 1)
        send()
    }

    private fun send(buttons: Int = 0, x: Int = 0, y: Int = 0, wheel: Int = 0): Boolean {
        val device = connected ?: return false
        if (mutableStatus.value.connectedName == null) return false
        return runCatching {
            profile?.sendReport(device, MouseReport.ID, MouseReport.encode(buttons, x, y, wheel, boot)) == true
        }.getOrDefault(false)
    }

    private fun callback(hid: BluetoothHidDevice) = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (profile !== hid) return
            handler.removeCallbacks(startupTimeout)
            Log.d(TAG, "Registered: " + registered)
            if (!registered) {
                close("手机系统已停用蓝牙鼠标，请重新启用。")
                return
            }
            if (connected != null) return
            if (pluggedDevice != null && runCatching {
                    hid.getConnectionState(pluggedDevice) == BluetoothProfile.STATE_CONNECTED
                }.getOrDefault(false)) {
                onConnectionStateChanged(pluggedDevice, BluetoothProfile.STATE_CONNECTED)
            } else {
                mutableStatus.value = MouseStatus("请从电视发起配对，或连接已配对的电视。", ready = true,
                    retryName = lastAttempt?.takeIf(::isBonded)?.let(::name))
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (profile !== hid) return
            Log.d(TAG, "HID state: " + state)
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    if (device == connected) return
                    if ((requested != null && device != requested) || connected != null) {
                        runCatching { hid.disconnect(device) }
                        return
                    }
                    handler.removeCallbacks(connectTimeout)
                    requested = null
                    connected = device
                    boot = false
                    // The HID channels can come up before Android publishes BOND_BONDED.
                    bondDeadline = SystemClock.elapsedRealtime() + 8_000
                    checkBond()
                }
                BluetoothProfile.STATE_DISCONNECTED -> if (device == connected || device == requested) {
                    val message = when {
                        mutableStatus.value.connectedName != null -> "蓝牙鼠标连接已中断。"
                        connected != null -> "配对过程中连接中断。请在两端检查配对结果。"
                        else -> "电视未建立鼠标连接。请在电视蓝牙设置中点选手机。"
                    }
                    disconnected(message)
                }
            }
        }

        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {
            if (profile === hid && connected == device) boot = protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            if (profile !== hid || connected != device) return
            runCatching {
                if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && id.toInt() == MouseReport.ID) {
                    val report = MouseReport.encode(0, 0, 0, 0, boot)
                    val data = if (bufferSize in 1 until report.size) report.copyOf(bufferSize) else report
                    hid.replyReport(device, type, id, data)
                } else {
                    hid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
                }
            }
        }
    }

    fun close(message: String? = null) {
        handler.removeCallbacks(startupTimeout)
        handler.removeCallbacks(connectTimeout)
        handler.removeCallbacks(bondCheck)
        val hid = profile
        val device = connected
        if (device != null) send()
        profile = null
        listener = null
        connected = null
        requested = null
        boot = false
        if (hid != null) {
            runCatching { hid.unregisterApp() }
            runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid) }
        }
        mutableStatus.value = if (message == null) MouseStatus() else MouseStatus(message)
    }

    private companion object {
        const val TAG = "DualRemoteMouse"
    }
}
