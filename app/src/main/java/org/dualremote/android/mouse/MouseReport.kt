package org.dualremote.android.mouse

internal object MouseReport {
    const val ID = 2
    // Mouse report ID 2: three buttons, relative X/Y, and a vertical wheel.
    val descriptor = byteArrayOf(
        0x05, 0x01, 0x09, 0x02, 0xa1.toByte(), 0x01,
        0x09, 0x01, 0xa1.toByte(), 0x00, 0x85.toByte(), ID.toByte(),
        0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01,
        0x95.toByte(), 0x03, 0x75, 0x01, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x05, 0x81.toByte(), 0x03,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
        0x15, 0x81.toByte(), 0x25, 0x7f, 0x75, 0x08, 0x95.toByte(), 0x03, 0x81.toByte(), 0x06,
        0xc0.toByte(), 0xc0.toByte()
    )

    fun encode(buttons: Int, x: Int, y: Int, wheel: Int, boot: Boolean): ByteArray {
        val report = byteArrayOf(buttons.toByte(), x.toByte(), y.toByte(), wheel.toByte())
        return if (boot) report.copyOf(3) else report
    }

    fun move(dx: Int, dy: Int, scroll: Int, send: (Int, Int, Int) -> Boolean) {
        var x = dx
        var y = dy
        var wheel = scroll
        while (x != 0 || y != 0 || wheel != 0) {
            val stepX = x.coerceIn(-127, 127)
            val stepY = y.coerceIn(-127, 127)
            val stepWheel = wheel.coerceIn(-127, 127)
            if (!send(stepX, stepY, stepWheel)) return
            x -= stepX
            y -= stepY
            wheel -= stepWheel
        }
    }
}
