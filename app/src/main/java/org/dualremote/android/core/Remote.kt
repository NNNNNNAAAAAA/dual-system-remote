package org.dualremote.android.core

import android.view.KeyEvent
import java.io.Closeable
import java.io.IOException

enum class SystemKind(val title: String) {
    TV("Android TV"), KODI("CoreELEC / Kodi")
}

enum class ConnectionMode(val title: String) {
    AUTO("自动"), TV("Android TV"), KODI("Kodi");

    fun permits(kind: SystemKind) = this == AUTO || name == kind.name
}

data class Device(
    val id: String,
    val name: String,
    val tvHost: String = "",
    val kodiHost: String = "",
    val kodiPort: Int = 8080,
    val kodiUser: String = "",
    val tvService: String = "",
    val kodiService: String = "",
    val tvFingerprint: String = "",
    val mode: ConnectionMode = ConnectionMode.AUTO,
    val volumePresets: VolumePresets = VolumePresets()
)

data class FoundService(val kind: SystemKind, val name: String, val host: String, val port: Int)

enum class RemoteKey(val tvCode: Int, val kodiAction: String) {
    UP(KeyEvent.KEYCODE_DPAD_UP, "up"),
    DOWN(KeyEvent.KEYCODE_DPAD_DOWN, "down"),
    LEFT(KeyEvent.KEYCODE_DPAD_LEFT, "left"),
    RIGHT(KeyEvent.KEYCODE_DPAD_RIGHT, "right"),
    OK(KeyEvent.KEYCODE_DPAD_CENTER, "select"),
    BACK(KeyEvent.KEYCODE_BACK, "back"),
    HOME(KeyEvent.KEYCODE_HOME, ""),
    MENU(KeyEvent.KEYCODE_MENU, "contextmenu"),
    PLAY_PAUSE(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "playpause"),
    STOP(KeyEvent.KEYCODE_MEDIA_STOP, "stop"),
    REWIND(KeyEvent.KEYCODE_MEDIA_REWIND, "rewind"),
    FORWARD(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, "fastforward"),
    PREVIOUS(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "skipprevious"),
    NEXT(KeyEvent.KEYCODE_MEDIA_NEXT, "skipnext"),
    VOL_UP(KeyEvent.KEYCODE_VOLUME_UP, "volumeup"),
    VOL_DOWN(KeyEvent.KEYCODE_VOLUME_DOWN, "volumedown"),
    MUTE(KeyEvent.KEYCODE_VOLUME_MUTE, "mute"),
    POWER(KeyEvent.KEYCODE_POWER, ""),
    DELETE(KeyEvent.KEYCODE_DEL, "backspace")
}

enum class KeyPress(val wireValue: Int) { HOLD(1), RELEASE(2), TAP(3) }
enum class Capability { KEYS, VOLUME, POWER, TEXT, APP_LINK, PLAYBACK, SEEK, SUBTITLE, AUDIO, LIBRARY }

data class Track(val index: Int, val title: String)

data class Playback(
    val id: Int,
    val title: String,
    val detail: String,
    val artwork: String,
    val elapsed: Int,
    val duration: Int,
    val playing: Boolean,
    val seekable: Boolean,
    val audio: List<Track>,
    val subtitles: List<Track>,
    val audioIndex: Int,
    val subtitleIndex: Int,
    val subtitleEnabled: Boolean
)

interface RemoteController : Closeable {
    val kind: SystemKind
    val capabilities: Set<Capability>
    fun sendKey(key: RemoteKey, press: KeyPress = KeyPress.TAP)
    fun sendText(text: String)
    override fun close()
}

class AuthFailure(message: String) : IOException(message)
class CommandFailure(message: String) : IOException(message)
