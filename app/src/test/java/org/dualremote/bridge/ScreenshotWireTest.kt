package org.dualremote.bridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.Base64

class ScreenshotWireTest {
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aA9sAAAAASUVORK5CYII="
    )

    @Test
    fun screenshotRoundTripsExactly() {
        val message = receive {
            ScreenshotWire.writeResponse(it, "token", ScreenshotWire.OK)
            it.writeInt(png.size)
            it.write(png)
        }
        assertEquals(ScreenshotWire.OK, ScreenshotWire.readResponse(message, "token"))
        assertArrayEquals(png, ByteArrayOutputStream().also { ScreenshotWire.readImage(message, it) }.toByteArray())
    }

    @Test
    fun jpegIsAcceptedOnlyWithTheJpegStatus() {
        val jpeg = byteArrayOf(-1, -40, -1, -32, 0, 0, -1, -39)
        val message = receive {
            ScreenshotWire.writeResponse(it, "token", ScreenshotWire.JPEG)
            it.writeInt(jpeg.size)
            it.write(jpeg)
        }
        assertEquals(ScreenshotWire.JPEG, ScreenshotWire.readResponse(message, "token"))
        assertArrayEquals(jpeg, ByteArrayOutputStream().also { ScreenshotWire.readImage(message, it, jpeg = true) }.toByteArray())
        assertThrows(IOException::class.java) {
            ScreenshotWire.readImage(receive { it.writeInt(jpeg.size); it.write(jpeg) }, ByteArrayOutputStream())
        }
    }

    @Test
    fun rejectsCaptureFromAnotherRequest() {
        val message = receive { ScreenshotWire.writeResponse(it, "old", ScreenshotWire.OK) }
        assertThrows(IOException::class.java) { ScreenshotWire.readResponse(message, "new") }
    }

    @Test
    fun rejectsOversizeTruncatedAndNonPngImages() {
        listOf(
            receive { it.writeInt(ScreenshotWire.LIMIT + 1) },
            receive { it.writeInt(png.size); it.write(png.copyOf(10)) },
            receive { it.writeInt(12); it.write(ByteArray(12)) }
        ).forEach { input ->
            assertThrows(IOException::class.java) { ScreenshotWire.readImage(input, ByteArrayOutputStream()) }
        }
    }

    private fun receive(write: (DataOutputStream) -> Unit): DataInputStream {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use(write)
        return DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
    }
}
