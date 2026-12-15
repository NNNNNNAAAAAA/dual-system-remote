package org.dualremote.android.tv

import org.dualremote.android.core.AuthFailure
import org.dualremote.android.core.Capability
import org.dualremote.android.core.CommandFailure
import org.dualremote.android.core.KeyPress
import org.dualremote.android.core.RemoteController
import org.dualremote.android.core.RemoteKey
import org.dualremote.android.core.SystemKind
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.security.interfaces.RSAPublicKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

internal class TvPairing private constructor(
    private val socket: SSLSocket,
    private val client: RSAPublicKey
) : Closeable {
    private val input = socket.inputStream.buffered()
    private val peer = socket.session.peerCertificates.first() as X509Certificate

    private fun exchange(request: Int, reply: Int, body: Proto.() -> Unit) {
        Frames.write(socket.outputStream) {
            number(1, 2)
            number(2, 200)
            message(request, body)
        }
        val response = Frames.read(input)
        if (response.number(2) == 402) throw AuthFailure("电视拒绝了配对码，请重新获取")
        if (response.number(2) != 200 || !response.has(reply)) throw IOException("电视未确认配对步骤")
    }

    fun finish(code: String): String {
        val server = peer.publicKey as? RSAPublicKey ?: throw IOException("电视证书格式无法配对")
        val secret = PairingSecret.calculate(client, server, code)
            ?: throw CommandFailure("配对码不匹配，请核对电视上的 6 位字符")
        exchange(40, 41) { blob(1, secret) }
        return TvIdentity.fingerprint(peer)
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        fun start(host: String): TvPairing {
            val identity = TvIdentity.load()
            val socket = TvIdentity.open(host, 6467, 6000, identity)
            try {
                val session = TvPairing(socket, identity.certificate.publicKey as RSAPublicKey)
                val hexEncoding: Proto.() -> Unit = {
                    number(1, 3)
                    number(2, 6)
                }
                session.exchange(10, 11) {
                    text(1, "atvremote")
                    text(2, "Dual System Remote")
                }
                session.exchange(20, 20) {
                    message(1, hexEncoding)
                    number(3, 1)
                }
                session.exchange(30, 31) {
                    message(1, hexEncoding)
                    number(2, 1)
                }
                return session
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }
    }
}

internal data class TvInfo(
    val poweredOn: Boolean? = null,
    val volume: Int? = null,
    val volumeMax: Int? = null,
    val muted: Boolean = false,
    val app: String = "",
    val keyboardRequest: Int = 0
)

internal class AndroidTv private constructor(private val socket: SSLSocket) : RemoteController {
    override val kind = SystemKind.TV
    private val input = socket.inputStream.buffered()
    private val output = socket.outputStream
    private var features = 0
    private var configured = false
    private var ready = false
    @Volatile private var lastWriteNanos = 0L
    @Volatile private var counters = ImeCounters()
    var info = TvInfo()
        private set

    override val capabilities: Set<Capability>
        get() = buildSet {
            if (features and KEYS != 0) add(Capability.KEYS)
            if (features and IME != 0) add(Capability.TEXT)
            if (features and POWER != 0) add(Capability.POWER)
            if (features and VOLUME != 0) add(Capability.VOLUME)
            if (features and APP_LINK != 0) add(Capability.APP_LINK)
        }

    override fun sendKey(key: RemoteKey, press: KeyPress) = send(10) {
        number(1, key.tvCode)
        number(2, press.wireValue)
    }

    override fun sendText(text: String) {
        if (Capability.TEXT !in capabilities) throw CommandFailure("此电视未启用远程文字输入")
        val ime = counters
        send(21) {
            number(1, ime.session)
            number(2, ime.field)
            message(3) {
                number(1, 1)
                message(2) {
                    number(1, text.length)
                    number(2, text.length)
                    text(3, text)
                }
            }
        }
    }

    val localAddress get() = socket.localAddress
    val remoteAddress get() = socket.inetAddress

    fun launch(link: String) = send(90) { text(1, link) }

    fun readEvents(update: (TvInfo) -> Unit) {
        while (true) {
            val previous = info
            // The TV may delay its next ping while receiving remote commands.
            val frame = Frames.readEvent(input) {
                System.nanoTime() - lastWriteNanos < IDLE_TIMEOUT_MS * 1_000_000L
            }
            handle(frame)
            if (info != previous) update(info)
        }
    }

    private fun handle(frame: ProtoFields) {
        frame.message(1)?.let { configure ->
            if (!configured) features = configure.number(1) and (PING or KEYS or IME or POWER or VOLUME or APP_LINK)
            configured = true
            send(1) {
                number(1, features)
                message(2) {
                    number(3, 1)
                    text(4, "1")
                    text(5, "atvremote")
                    text(6, "1.0.0")
                }
            }
        }
        if (frame.has(2) && configured) {
            send(2) { number(1, features) }
            ready = true
        }
        frame.message(8)?.let { ping -> send(9) { number(1, ping.number(1)) } }
        frame.message(40)?.let { start ->
            info = info.copy(poweredOn = start.number(1) != 0)
            if (configured) ready = true
        }
        frame.message(50)?.let {
            info = info.copy(volume = it.number(7), volumeMax = it.number(6), muted = it.number(8) != 0)
        }
        frame.message(20)?.let { ime ->
            ime.message(1)?.let { app ->
                counters = counters.copy(session = app.number(1), sessionKnown = true)
                app.text(12).takeIf(String::isNotBlank)?.let { info = info.copy(app = it) }
            }
            ime.message(2)?.let { counters = counters.copy(field = it.number(1), fieldKnown = true) }
        }
        frame.message(21)?.let {
            counters = counters.copy(
                session = if (counters.sessionKnown) counters.session else it.number(1),
                field = if (counters.fieldKnown) counters.field else it.number(2)
            )
        }
        frame.message(22)?.let { show ->
            show.message(2)?.let { counters = counters.copy(field = it.number(1), fieldKnown = true) }
            info = info.copy(keyboardRequest = info.keyboardRequest + 1)
        }
    }

    @Synchronized
    private fun send(field: Int, body: Proto.() -> Unit) {
        Frames.write(output) { message(field, body) }
        lastWriteNanos = System.nanoTime()
    }

    override fun close() {
        runCatching { socket.close() }
    }

    private data class ImeCounters(
        val session: Int = 0,
        val field: Int = 0,
        val sessionKnown: Boolean = false,
        val fieldKnown: Boolean = false
    )

    companion object {
        private const val IDLE_TIMEOUT_MS = 20_000
        private const val PING = 1
        private const val KEYS = 2
        private const val IME = 4
        private const val POWER = 32
        private const val VOLUME = 64
        private const val APP_LINK = 512

        fun connect(host: String, fingerprint: String): AndroidTv {
            val client = try {
                AndroidTv(TvIdentity.open(host, 6466, 4500, TvIdentity.load(), fingerprint))
            } catch (_: SSLException) {
                throw AuthFailure("Android TV 未接受已保存的凭据，请重新配对")
            }
            try {
                val deadline = System.nanoTime() + 6_000_000_000L
                while (!client.ready) {
                    if (System.nanoTime() >= deadline) throw IOException("Android TV 握手超时")
                    client.handle(Frames.read(client.input))
                }
                client.socket.soTimeout = IDLE_TIMEOUT_MS
                return client
            } catch (e: Exception) {
                client.close()
                if (e is SSLException || e is EOFException || e is SocketException) {
                    throw AuthFailure("Android TV 未接受已保存的凭据，请重新配对")
                }
                throw e
            }
        }
    }
}
