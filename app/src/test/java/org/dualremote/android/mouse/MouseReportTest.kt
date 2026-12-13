package org.dualremote.android.mouse

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MouseReportTest {
    @Test
    fun encodesSignedMotionAndButtons() {
        assertArrayEquals(byteArrayOf(2, 31, -32, -1), MouseReport.encode(2, 31, -32, -1, false))
        assertArrayEquals(byteArrayOf(1, -127, 127), MouseReport.encode(1, -127, 127, 1, true))
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), MouseReport.encode(0, 0, 0, 0, false))
    }

    @Test
    fun splitsMotionWithoutWrappingOrLosingTravel() {
        val reports = mutableListOf<Triple<Int, Int, Int>>()
        MouseReport.move(300, -170, -2) { x, y, wheel -> reports.add(Triple(x, y, wheel)) }
        assertEquals(listOf(Triple(127, -127, -2), Triple(127, -43, 0), Triple(46, 0, 0)), reports)
    }
}
