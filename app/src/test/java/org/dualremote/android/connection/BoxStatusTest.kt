package org.dualremote.android.connection

import org.dualremote.android.core.Device
import org.dualremote.android.core.SystemKind
import org.dualremote.android.tv.TvInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class BoxStatusTest {
    private val box = Device("box", "客厅")
    private val connected = RemoteState(listOf(box), box.id,
        status = Status(phase = Phase.CONNECTED, kind = SystemKind.TV))

    @Test
    fun androidTvShowsReportedPowerOnly() {
        assertEquals("Android TV · 电源状态未知", connected.boxStatusLabel)
        assertEquals("Android TV · 已唤醒", connected.copy(tv = TvInfo(poweredOn = true)).boxStatusLabel)
        assertEquals("Android TV · 待机", connected.copy(tv = TvInfo(poweredOn = false)).boxStatusLabel)
    }

    @Test
    fun stalePowerIsIgnoredAfterDisconnectOrSystemChange() {
        val awake = connected.copy(tv = TvInfo(poweredOn = true))
        val offline = awake.copy(status = awake.status.copy(phase = Phase.OFFLINE))
        assertEquals("状态未知", offline.boxStatusLabel)
        val kodi = awake.copy(status = awake.status.copy(kind = SystemKind.KODI))
        assertEquals("Kodi 在线", kodi.boxStatusLabel)
        assertEquals("状态未知", kodi.copy(status = kodi.status.copy(phase = Phase.CONNECTING)).boxStatusLabel)
        assertEquals("未选择盒子", kodi.copy(selectedId = null).boxStatusLabel)
    }
}
