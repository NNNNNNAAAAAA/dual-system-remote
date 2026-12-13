package org.dualremote.android.tv

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.dualremote.android.core.CommandFailure
import org.dualremote.bridge.BoxApp
import org.dualremote.bridge.Bridge
import org.dualremote.bridge.ScreenshotWire
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

internal object BoxAssistant {
    fun pin(identity: KeyStore.PrivateKeyEntry): String = Bridge.fingerprint(identity.certificate as X509Certificate)

    suspend fun catalog(tv: AndroidTv, identity: KeyStore.PrivateKeyEntry): List<BoxApp> {
        val local = tv.localAddress
        if (local !is Inet4Address || !local.isSiteLocalAddress) {
            throw CommandFailure("请让手机与盒子连接到同一 IPv4 局域网")
        }
        val context = currentCoroutineContext()
        val token = Bridge.token()
        val server = TvIdentity.catalogServer(identity).createServerSocket() as SSLServerSocket
        server.use {
            server.bind(InetSocketAddress(local, 0))
            server.soTimeout = 900
            val link = Bridge.uri("catalog").appendQueryParameter("host", local.hostAddress)
                .appendQueryParameter("port", server.localPort.toString())
                .appendQueryParameter("pin", pin(identity))
                .appendQueryParameter("token", token).appendQueryParameter("format", Bridge.CATALOG_LINKS)
                .build().toString()
            tv.launch(link)
            val deadline = SystemClock.elapsedRealtime() + 60_000
            while (SystemClock.elapsedRealtime() < deadline) {
                context.ensureActive()
                val socket = try { server.accept() as SSLSocket } catch (_: SocketTimeoutException) { continue }
                socket.use {
                    try {
                        socket.soTimeout = 6_000
                        socket.startHandshake()
                        val apps = Bridge.readApps(DataInputStream(socket.inputStream.buffered()), token)
                        socket.outputStream.write(1)
                        socket.outputStream.flush()
                        return apps
                    } catch (_: IOException) {
                        // Keep listening for the one-time response from the selected TV.
                    }
                }
            }
        }
        throw CommandFailure("盒子没有回应。请确认已安装助手，首次同步需在电视上点允许")
    }

    suspend fun screenshot(tv: AndroidTv, identity: KeyStore.PrivateKeyEntry, image: File): Boolean {
        val local = tv.localAddress
        if (local !is Inet4Address || !local.isSiteLocalAddress) {
            throw CommandFailure("请让手机与盒子连接到同一 IPv4 局域网")
        }
        val host = local.hostAddress ?: throw CommandFailure("无法识别手机的局域网地址")
        val context = currentCoroutineContext()
        val token = Bridge.token()
        val phonePin = pin(identity)
        val server = TvIdentity.catalogServer(identity).createServerSocket() as SSLServerSocket
        server.use {
            server.bind(InetSocketAddress(local, 0))
            server.soTimeout = 700
            val port = server.localPort
            val timestamp = System.currentTimeMillis()
            val signature = sign(identity, ScreenshotWire.message(phonePin, host, port, token, timestamp))
            val link = Bridge.uri(ScreenshotWire.ACTION)
                .appendQueryParameter("host", host).appendQueryParameter("port", port.toString())
                .appendQueryParameter("pin", phonePin).appendQueryParameter("token", token)
                .appendQueryParameter("time", timestamp.toString()).appendQueryParameter("sig", signature)
                .appendQueryParameter("format", "jpeg")
                .build().toString()
            val launched = SystemClock.elapsedRealtime()
            val fast = sendScreenshotRequest(tv, link, token)
            if (!fast) tv.launch(link)
            val deadline = SystemClock.elapsedRealtime() + 72_000
            while (SystemClock.elapsedRealtime() < deadline) {
                context.ensureActive()
                val socket = try { server.accept() as SSLSocket } catch (_: SocketTimeoutException) { continue }
                socket.use connection@{
                    if (socket.inetAddress != tv.remoteAddress) return@connection
                    socket.receiveBufferSize = 256 * 1024
                    socket.soTimeout = 7_000
                    val input = DataInputStream(socket.inputStream.buffered(64 * 1024))
                    var handshake = 0L
                    val status = try {
                        socket.startHandshake()
                        handshake = SystemClock.elapsedRealtime()
                        socket.soTimeout = 36_000
                        ScreenshotWire.readResponse(input, token)
                    } catch (_: IOException) {
                        return@connection
                    }
                    when (status) {
                        ScreenshotWire.DENIED -> throw CommandFailure("电视端取消了截屏")
                        ScreenshotWire.SHIZUKU -> throw CommandFailure("请在盒子上启动 Shizuku，并为遥控助手授权")
                        ScreenshotWire.FAILED -> throw CommandFailure("电视截屏失败，请确认画面支持截屏")
                    }
                    val reading = SystemClock.elapsedRealtime()
                    try {
                        image.outputStream().use { ScreenshotWire.readImage(input, it, jpeg = status == ScreenshotWire.JPEG) }
                    } catch (_: IOException) {
                        throw CommandFailure("截图传输中断，请重试")
                    }
                    Log.d("DualRemoteShot", "Request " + (handshake - launched) + " ms, ready header " +
                        (reading - handshake) + " ms, read " + (SystemClock.elapsedRealtime() - reading) +
                        " ms, fast=" + fast)
                    return status == ScreenshotWire.JPEG
                }
            }
        }
        throw CommandFailure("盒子没有回应。请更新盒子助手，配对后在电视上确认截屏")
    }

    private fun sendScreenshotRequest(tv: AndroidTv, link: String, token: String): Boolean = runCatching {
        if (!tv.remoteAddress.isSiteLocalAddress) return false
        DatagramSocket(InetSocketAddress(tv.localAddress, 0)).use { socket ->
            socket.connect(tv.remoteAddress, ScreenshotWire.CONTROL_PORT)
            val request = link.toByteArray(Charsets.UTF_8)
            if (request.size > ScreenshotWire.MAX_REQUEST_BYTES) return false
            socket.soTimeout = 1_200
            socket.send(DatagramPacket(request, request.size))
            val ack = DatagramPacket(ByteArray(64), 64)
            socket.receive(ack)
            String(ack.data, ack.offset, ack.length, Charsets.UTF_8) == token
        }
    }.getOrDefault(false)

    private fun sign(identity: KeyStore.PrivateKeyEntry, message: ByteArray): String {
        val data = Signature.getInstance("SHA256withRSA").run {
            initSign(identity.privateKey)
            update(message)
            sign()
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    }

    fun launchLink(target: String): String {
        val identity = TvIdentity.load()
        val pin = pin(identity)
        val timestamp = System.currentTimeMillis()
        val signed = sign(identity, Bridge.launchMessage(pin, target, timestamp))
        return Bridge.uri("launch").appendQueryParameter("app", target)
            .appendQueryParameter("pin", pin).appendQueryParameter("time", timestamp.toString())
            .appendQueryParameter("sig", signed)
            .build().toString()
    }
}
