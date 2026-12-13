package org.dualremote.android.ir

import org.dualremote.android.core.CommandFailure
import org.junit.Assert.*
import org.junit.Test

class ProntoTest {
    @Test
    fun convertsCarrierAndPulseTiming() {
        val signal = Pronto.parse("0000 006D 0001 0001\n000A 0014 001E 0028")
        assertEquals(38029, signal.carrier)
        assertArrayEquals(intArrayOf(263, 526, 789, 1052), signal.pulses)
    }

    @Test
    fun usesNearestSupportedCarrierForProntoRounding() {
        val carrier = Pronto.parse("0000 006D 0001 0000 000A 0014").carrier
        assertEquals(38000, selectCarrierFrequency(carrier, listOf(38100..38200, 38000..38000)))
        assertEquals(carrier, selectCarrierFrequency(carrier, listOf(36000..40000)))
        assertEquals(carrier, selectCarrierFrequency(carrier, emptyList()))
        assertNull(selectCarrierFrequency(carrier, listOf(36000..36000, 40000..40000)))
    }

    @Test
    fun rejectsMismatchedLengthAndUnsupportedFormat() {
        assertThrows(CommandFailure::class.java) { Pronto.parse("0000 006D 0002 0000 000A 0014") }
        assertThrows(CommandFailure::class.java) { Pronto.parse("5000 006D 0001 0000 000A 0014") }
        assertThrows(CommandFailure::class.java) { Pronto.parse("0000 006D 0001 0000 0000 0014") }
        assertThrows(CommandFailure::class.java) { Pronto.parse("0000 006D 0001 0000 FFFF FFFF") }
    }
}
