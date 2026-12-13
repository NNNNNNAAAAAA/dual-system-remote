package org.dualremote.android.tv

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec

class ProtocolTest {
    @Test
    fun encodesPairingRequestWithLengthPrefixAndExpectedFields() {
        val output = ByteArrayOutputStream()
        Frames.write(output) {
            number(1, 2)
            number(2, 200)
            message(10) { text(1, "atvremote"); text(2, "Phone") }
        }
        assertArrayEquals(hex("19080210c80152120a0961747672656d6f7465120550686f6e65"), output.toByteArray())
        val decoded = Frames.read(output.toByteArray().inputStream())
        assertEquals(200, decoded.number(2))
        assertEquals("Phone", decoded.message(10)?.text(2))
    }

    @Test
    fun readsMultiByteLengthAndKeepsAdjacentFramesSeparate() {
        val output = ByteArrayOutputStream()
        Frames.write(output) { text(1, "遥".repeat(100)); number(7, -1) }
        Frames.write(output) { message(9) { number(1, 300) } }
        val input = output.toByteArray().inputStream()
        val first = Frames.read(input)
        assertEquals("遥".repeat(100), first.text(1))
        assertEquals(-1, first.number(7))
        assertEquals(300, Frames.read(input).message(9)?.number(1))
        assertEquals(0, input.available())
    }

    @Test
    fun rejectsTruncatedFrameAndExcessiveLength() {
        assertThrows(EOFException::class.java) { Frames.read(hex("030800").inputStream()) }
        assertThrows(IOException::class.java) { Frames.read(hex("818040").inputStream()) }
        assertThrows(IOException::class.java) { Frames.read(hex("03120501").inputStream()) }
    }

    @Test
    fun matchesIndependentlyCalculatedPairingSecretAndRejectsWrongPin() {
        val client = rsa("8f" + "12".repeat(126) + "13")
        val server = rsa("a3" + "ab".repeat(126) + "ad")
        assertArrayEquals(hex("18304fd94b6152085370528dfb8fe3c28b45c4aeb7879b648cfa466c7daa3543"),
            PairingSecret.calculate(client, server, "18BEEF"))
        assertNull(PairingSecret.calculate(client, server, "00BEEF"))
        assertNull(PairingSecret.calculate(client, server, "invalid"))
    }

    private fun rsa(modulus: String) = KeyFactory.getInstance("RSA").generatePublic(
        RSAPublicKeySpec(BigInteger(modulus, 16), BigInteger.valueOf(65537))
    ) as RSAPublicKey

    private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
