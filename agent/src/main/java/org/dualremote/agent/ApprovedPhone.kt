package org.dualremote.agent

import org.dualremote.bridge.Bridge
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

internal fun openApprovedPhone(address: InetAddress, port: Int, pin: String): SSLSocket {
    val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException()
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException()
            if (Bridge.fingerprint(leaf) != pin) throw CertificateException()
        }
    }
    val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    val raw = Socket()
    try {
        raw.tcpNoDelay = true
        raw.sendBufferSize = 256 * 1024
        raw.connect(InetSocketAddress(address, port), 4_000)
        return (tls.socketFactory.createSocket(raw, address.hostAddress, port, true) as SSLSocket).apply {
            soTimeout = 8_000
            startHandshake()
        }
    } catch (e: Exception) {
        runCatching { raw.close() }
        throw e
    }
}
