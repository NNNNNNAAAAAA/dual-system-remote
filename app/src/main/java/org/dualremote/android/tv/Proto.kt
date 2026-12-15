package org.dualremote.android.tv

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException

/** The Android TV schemas use varints and length-delimited submessages. */
internal class Proto {
    private val bytes = ByteArrayOutputStream()

    fun number(field: Int, value: Int) {
        bytes.writeVarint((field shl 3).toLong())
        bytes.writeVarint(value.toLong())
    }

    fun text(field: Int, value: String) = blob(field, value.toByteArray(Charsets.UTF_8))

    fun blob(field: Int, value: ByteArray) {
        bytes.writeVarint(((field shl 3) or 2).toLong())
        bytes.writeVarint(value.size.toLong())
        bytes.write(value)
    }

    fun message(field: Int, block: Proto.() -> Unit) = blob(field, encode(block))

    companion object {
        fun encode(block: Proto.() -> Unit) = Proto().apply(block).bytes.toByteArray()
    }
}

internal class ProtoFields(payload: ByteArray) {
    private val numbers = mutableMapOf<Int, Int>()
    private val blobs = mutableMapOf<Int, ByteArray>()

    init {
        val input = payload.inputStream()
        while (input.available() > 0) {
            val tag = input.readVarint()
            val field = (tag ushr 3).toInt()
            if (field <= 0 || tag > 0xffffffffL) throw IOException("无效的 Android TV 报文")
            when ((tag and 7L).toInt()) {
                0 -> numbers[field] = input.readVarint().toInt()
                1 -> input.readBytesExactly(8)
                2 -> {
                    val count = input.readVarint()
                    if (count !in 0L..input.available().toLong()) throw IOException("无效的字段长度")
                    blobs[field] = input.readBytesExactly(count.toInt())
                }
                5 -> input.readBytesExactly(4)
                else -> throw IOException("未知的 Android TV 报文字段类型")
            }
        }
    }

    fun number(field: Int) = numbers[field] ?: 0
    fun message(field: Int) = blobs[field]?.let(::ProtoFields)
    fun text(field: Int) = blobs[field]?.toString(Charsets.UTF_8).orEmpty()
    fun has(field: Int) = blobs.containsKey(field)
}

internal object Frames {
    const val MAX_SIZE = 1024 * 1024

    fun read(input: InputStream): ProtoFields = readFrame(input, input.read())

    // Retry only before a frame starts. A timeout inside a varint or payload loses framing.
    fun readEvent(input: InputStream, recentlySent: () -> Boolean): ProtoFields {
        while (true) {
            val first = try {
                input.read()
            } catch (timeout: SocketTimeoutException) {
                if (!recentlySent()) throw timeout
                continue
            }
            return readFrame(input, first)
        }
    }

    private fun readFrame(input: InputStream, first: Int): ProtoFields {
        val length = input.readVarint(first)
        if (length !in 1L..MAX_SIZE.toLong()) throw IOException("无效的 Android TV 报文长度")
        return ProtoFields(input.readBytesExactly(length.toInt()))
    }

    fun write(output: OutputStream, block: Proto.() -> Unit) {
        val payload = Proto.encode(block)
        output.writeVarint(payload.size.toLong())
        output.write(payload)
        output.flush()
    }
}

private fun InputStream.readBytesExactly(size: Int): ByteArray {
    val bytes = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val count = read(bytes, offset, size - offset)
        if (count < 0) throw EOFException()
        offset += count
    }
    return bytes
}

private fun InputStream.readVarint(first: Int = read()): Long {
    var value = 0L
    for (shift in 0..63 step 7) {
        val byte = if (shift == 0) first else read()
        if (byte < 0) throw EOFException()
        if (shift == 63 && byte > 1) throw IOException("无效的 varint")
        value = value or ((byte and 127).toLong() shl shift)
        if (byte and 128 == 0) return value
    }
    throw IOException("无效的 varint")
}

private fun OutputStream.writeVarint(number: Long) {
    var value = number
    while (value and 127L.inv() != 0L) {
        write((value.toInt() and 127) or 128)
        value = value ushr 7
    }
    write(value.toInt())
}
