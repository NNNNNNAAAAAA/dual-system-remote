package org.dualremote.android.yamaha

import org.dualremote.android.yamaha.YamahaVolume.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class YamahaVolumeTest {
    private val info = Reply(0, model = "RX-V681")
    private val active = Reply(0, power = "on", volume = 95, maxVolume = 161)

    @Test
    fun presetsSendOneAbsoluteMainZoneCommandAndConfirmVolume() {
        for ((db, raw) in listOf(-29.5 to 102, -50.0 to 61)) {
            val requests = mutableListOf<String>()
            val replies = listOf(info, active, Reply(0), active.copy(volume = raw)).iterator()
            YamahaVolume.set(db) { requests.add(it); replies.next() }
            assertEquals(listOf("system/getDeviceInfo", "main/getStatus", "main/setVolume?volume=$raw", "main/getStatus"), requests)
        }
    }

    @Test
    fun repeatedPresetAtCurrentVolumeOnlyReadsStatus() {
        val replies = listOf(info, active).iterator()
        YamahaVolume.set(-33.0) { replies.next() }
    }

    @Test
    fun anotherModelStandbyAndReceiverLimitAreCheckedBeforeWriting() {
        for (answers in listOf(
            listOf(info.copy(model = "other")),
            listOf(info, active.copy(power = "standby")),
            listOf(info, active.copy(maxVolume = 100))
        )) {
            val replies = answers.iterator()
            assertThrows(IllegalStateException::class.java) {
                YamahaVolume.set(-29.5) { replies.next() }
            }
        }
    }

    @Test
    fun receiverRejectionAndUnconfirmedWriteAreReported() {
        for (answers in listOf(
            listOf(info, active, Reply(3)),
            listOf(info, active, Reply(0), active, active)
        )) {
            val replies = answers.iterator()
            assertThrows(IllegalStateException::class.java) {
                YamahaVolume.set(-29.5) { replies.next() }
            }
        }
    }

    @Test
    fun invalidVolumeDoesNotContactReceiver() {
        for (db in listOf(Double.NaN, -80.6, 17.0, -29.25)) {
            assertThrows(IllegalArgumentException::class.java) {
                YamahaVolume.set(db) { error("不应发起请求") }
            }
        }
    }
}
