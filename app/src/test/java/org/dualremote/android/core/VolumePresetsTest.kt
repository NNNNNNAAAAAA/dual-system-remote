package org.dualremote.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VolumePresetsTest {
    @Test
    fun defaultsSupportAnUnboundReceiver() {
        val presets = VolumePresets()
        assertEquals("", presets.receiverHost)
        assertEquals(-29.5, presets.highDb, 0.0)
        assertEquals(-50.0, presets.lowDb, 0.0)
        assertNull(presets.validationError())
    }

    @Test
    fun acceptsLimitsAndEqualLevels() {
        assertNull(VolumePresets("192.0.2.26", highDb = 16.5, lowDb = -80.0).validationError())
        assertNull(VolumePresets("192.0.2.26", highDb = -45.5, lowDb = -45.5).validationError())
    }

    @Test
    fun rejectsOutOfRangeOffStepAndInvertedLevels() {
        val invalid = listOf(
            17.0 to -50.0,
            -29.5 to -80.5,
            -29.25 to -50.0,
            -29.5 to -50.25,
            -50.0 to -29.5,
            Double.NaN to -50.0,
            -29.5 to Double.NEGATIVE_INFINITY
        )
        for ((high, low) in invalid) {
            assertNotNull("high=$high low=$low",
                VolumePresets("192.0.2.26", highDb = high, lowDb = low).validationError())
        }
    }
}
