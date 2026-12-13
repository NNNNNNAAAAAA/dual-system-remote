package org.dualremote.bridge

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

object ScreenshotWire {
    const val ACTION = "screenshot"
    const val CONTROL_PORT = 30994
    const val MAX_REQUEST_BYTES = 1100
    const val LIMIT = 36 * 1024 * 1024
    const val OK = 0
    const val DENIED = 1
    const val SHIZUKU = 2
    const val FAILED = 3
    const val JPEG = 4
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    fun message(pin: String, host: String, port: Int, token: String, timestamp: Long): ByteArray =
        listOf("dualremote-screenshot-1", pin, host, port, token, timestamp).joinToString("\n").toByteArray(Charsets.UTF_8)

    fun writeResponse(output: DataOutputStream, token: String, status: Int) {
        output.writeUTF(token)
        output.writeByte(status)
    }

    fun readResponse(input: DataInputStream, token: String): Int {
        val received = input.readUTF()
        if (!MessageDigest.isEqual(received.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))) {
            throw IOException("Unexpected screenshot token")
        }
        return input.readUnsignedByte().also {
            if (it !in OK..JPEG) throw IOException("Invalid screenshot status")
        }
    }

    fun readImage(input: DataInputStream, output: OutputStream, jpeg: Boolean = false) {
        val length = input.readInt()
        if (length !in pngHeader.size..LIMIT) throw IOException("Invalid screenshot size")
        val prefix = ByteArray(pngHeader.size)
        input.readFully(prefix)
        if (!(if (jpeg) isJpeg(prefix) else prefix.contentEquals(pngHeader))) {
            throw IOException("Invalid screenshot image")
        }
        output.write(prefix)
        val buffer = ByteArray(32 * 1024)
        var remaining = length - prefix.size
        while (remaining > 0) {
            val chunk = minOf(remaining, buffer.size)
            input.readFully(buffer, 0, chunk)
            output.write(buffer, 0, chunk)
            remaining -= chunk
        }
    }

    fun isJpeg(prefix: ByteArray): Boolean =
        prefix.size >= 3 && prefix[0] == 0xff.toByte() && prefix[1] == 0xd8.toByte() && prefix[2] == 0xff.toByte()

    fun copyCapture(input: InputStream, output: OutputStream): Boolean {
        val header = ByteArray(pngHeader.size)
        DataInputStream(input).readFully(header)
        if (!header.contentEquals(pngHeader)) return false
        output.write(header)
        val buffer = ByteArray(32 * 1024)
        var total = header.size
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total > pngHeader.size
            total += count
            if (total > LIMIT) return false
            output.write(buffer, 0, count)
        }
    }
}
