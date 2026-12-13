package org.dualremote.agent

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.system.Os
import android.util.Log
import android.system.OsConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.dualremote.bridge.Bridge
import org.dualremote.bridge.ScreenshotWire
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

internal data class ScreenshotRequest(val address: InetAddress, val port: Int, val token: String, val pin: String, val preferJpeg: Boolean)

internal object TvScreenshotTransfer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listening = false

    // Requests are signed by a known phone. The only payload on UDP is the request and its acknowledgement.
    fun startListener(context: Context) {
        if (listening) return
        listening = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    DatagramSocket(ScreenshotWire.CONTROL_PORT).use { server ->
                        val buffer = ByteArray(ScreenshotWire.MAX_REQUEST_BYTES + 1)
                        while (true) {
                            val packet = DatagramPacket(buffer, buffer.size)
                            server.receive(packet)
                            val sender = packet.address
                            if (!sender.isSiteLocalAddress || packet.length > ScreenshotWire.MAX_REQUEST_BYTES) continue
                            val link = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                            val request = withContext(Dispatchers.Main) {
                                if (canLaunchWithShizuku()) runCatching { authorize(context, Uri.parse(link), sender) }.getOrNull()
                                else null
                            } ?: continue
                            runCatching {
                                val ack = request.token.toByteArray(Charsets.UTF_8)
                                server.send(DatagramPacket(ack, ack.size, sender, packet.port))
                            }
                            send(context, request, ScreenshotWire.OK)
                        }
                    }
                }
            } catch (_: Exception) {
                // Older setups and unavailable listeners use the activity route.
            } finally {
                listening = false
            }
        }
    }

    fun send(
        context: Context, request: ScreenshotRequest, status: Int,
        waitForWindow: Boolean = false
    ) {
        scope.launch {
            val started = SystemClock.elapsedRealtime()
            val capture = async {
                if (waitForWindow && status == ScreenshotWire.OK) delay(350)
                if (status == ScreenshotWire.OK) runCatching { TvScreenshot.capture(context, request.preferJpeg) }.getOrNull()
                else null
            }
            try {
                withContext(Dispatchers.IO) {
                    openApprovedPhone(request.address, request.port, request.pin).use { socket ->
                        val connected = SystemClock.elapsedRealtime()
                        val image = capture.await()
                        val output = DataOutputStream(socket.outputStream.buffered(64 * 1024))
                        val result = when {
                            status != ScreenshotWire.OK -> status
                            image == null -> ScreenshotWire.FAILED
                            image.inputStream().use { stream ->
                                val header = ByteArray(3)
                                java.io.DataInputStream(stream).readFully(header)
                                ScreenshotWire.isJpeg(header)
                            } -> ScreenshotWire.JPEG
                            else -> ScreenshotWire.OK
                        }
                        val writeStart = SystemClock.elapsedRealtime()
                        ScreenshotWire.writeResponse(output, request.token, result)
                        if (image != null) {
                            output.writeInt(image.length().toInt())
                            image.inputStream().use { it.copyTo(output, 64 * 1024) }
                        }
                        output.flush()
                        Log.d("DualRemoteShot", "Connect " + (connected - started) + " ms, send " +
                            (SystemClock.elapsedRealtime() - writeStart) + " ms")
                    }
                }
            } catch (_: Exception) {
                // A dismissed phone request closes the callback listener.
            } finally {
                capture.await()?.delete()
            }
        }
    }

    fun authorize(context: Context, uri: Uri, sender: InetAddress? = null): ScreenshotRequest? {
        if (uri.scheme != Bridge.SCHEME || uri.host != ScreenshotWire.ACTION) return null
        val peers = context.getSharedPreferences("phones", Context.MODE_PRIVATE)
        val host = uri.getQueryParameter("host")?.takeIf { it.length in 7..15 } ?: return null
        val address = Os.inet_pton(OsConstants.AF_INET, host)?.takeIf { it.isSiteLocalAddress } ?: return null
        if (sender != null && (address != sender || address.isLoopbackAddress)) return null
        val port = uri.getQueryParameter("port")?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: return null
        val pin = uri.getQueryParameter("pin")?.takeIf(Bridge.fingerprintFormat::matches) ?: return null
        val token = uri.getQueryParameter("token")?.takeIf(Bridge.tokenFormat::matches) ?: return null
        val timestamp = uri.getQueryParameter("time")?.toLongOrNull() ?: return null
        val now = System.currentTimeMillis()
        val used = "screenshot.used." + pin
        if (timestamp !in (now - 90_000)..(now + 90_000) || timestamp <= peers.getLong(used, 0)) return null
        if (sender != null && !peers.getBoolean("screenshot.allowed." + pin, false)) return null
        val approved = peers.getString(pin, null) ?: return null
        val signed = uri.getQueryParameter("sig")?.takeIf { it.length in 1..700 } ?: return null
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(
            Base64.getDecoder().decode(approved).inputStream()
        ) as X509Certificate
        val valid = Signature.getInstance("SHA256withRSA").run {
            initVerify(certificate)
            update(ScreenshotWire.message(pin, host, port, token, timestamp))
            verify(Base64.getUrlDecoder().decode(signed))
        }
        if (!valid) return null
        peers.edit().putLong(used, timestamp).apply()
        return ScreenshotRequest(address, port, token, pin, uri.getQueryParameter("format") == "jpeg")
    }

}
