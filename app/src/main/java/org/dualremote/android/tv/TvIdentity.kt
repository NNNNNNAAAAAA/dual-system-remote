package org.dualremote.android.tv

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAKeyGenParameterSpec
import java.util.Date
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

internal object TvIdentity {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "android_tv_remote_tls"

    @Synchronized
    fun load(): KeyStore.PrivateKeyEntry {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            val now = System.currentTimeMillis()
            val spec = KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY or
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setAlgorithmParameterSpec(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA256,
                    KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                // Conscrypt can use a raw RSA private-key operation for TLS client authentication.
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE, KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
                .setRandomizedEncryptionRequired(false)
                .setCertificateSubject(X500Principal("CN=Dual System Remote"))
                .setCertificateSerialNumber(BigInteger.valueOf(now))
                .setCertificateNotBefore(Date(now - 86_400_000L))
                .setCertificateNotAfter(Date(now + 630_720_000_000L))
                .build()
            KeyPairGenerator.getInstance("RSA", STORE).apply { initialize(spec) }.generateKeyPair()
        }
        return store.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
    }

    fun open(
        host: String,
        port: Int,
        readTimeout: Int,
        identity: KeyStore.PrivateKeyEntry,
        expectedFingerprint: String? = null
    ): SSLSocket {
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException()
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull() ?: throw CertificateException("Missing TV certificate")
                if (expectedFingerprint != null && fingerprint(leaf) != expectedFingerprint) {
                    throw CertificateException("TV certificate does not match the paired device")
                }
                // The first pairing authenticates the peer with the on-screen PIN.
            }
        }
        val context = SSLContext.getInstance("TLS").apply {
            init(arrayOf(ClientKey(identity)), arrayOf(trust), null)
        }
        val raw = Socket()
        try {
            raw.connect(InetSocketAddress(host, port), 2500)
            raw.soTimeout = readTimeout
            raw.tcpNoDelay = true
            return (context.socketFactory.createSocket(raw, host, port, true) as SSLSocket).apply {
                soTimeout = readTimeout
                startHandshake()
            }
        } catch (e: Exception) {
            runCatching { raw.close() }
            throw e
        }
    }

    fun catalogServer(identity: KeyStore.PrivateKeyEntry): SSLServerSocketFactory =
        SSLContext.getInstance("TLS").apply {
            init(arrayOf(ClientKey(identity, serve = true)), null, null)
        }.serverSocketFactory

    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }

    private class ClientKey(private val entry: KeyStore.PrivateKeyEntry, private val serve: Boolean = false) : X509ExtendedKeyManager() {
        override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun getCertificateChain(alias: String?): Array<X509Certificate> =
            arrayOf(entry.certificate as X509Certificate)
        override fun getPrivateKey(alias: String?): PrivateKey = entry.privateKey
        override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = if (serve && type == "RSA") arrayOf(ALIAS) else null
        override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) =
            if (serve && type == "RSA") ALIAS else null
        override fun chooseEngineServerAlias(type: String?, issuers: Array<out Principal>?, engine: SSLEngine?) =
            if (serve && type == "RSA") ALIAS else null
    }
}

internal object PairingSecret {
    fun calculate(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray? {
        if (!code.matches(Regex("[0-9a-fA-F]{6}"))) return null
        val digest = MessageDigest.getInstance("SHA-256")
        for (number in listOf(client.modulus, client.publicExponent, server.modulus, server.publicExponent)) {
            val signed = number.toByteArray()
            digest.update(signed, if (signed[0] == 0.toByte()) 1 else 0,
                if (signed[0] == 0.toByte()) signed.size - 1 else signed.size)
        }
        digest.update(code.substring(2, 4).toInt(16).toByte())
        digest.update(code.substring(4, 6).toInt(16).toByte())
        return digest.digest().takeIf { it[0] == code.take(2).toInt(16).toByte() }
    }
}
