package org.dualremote.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.dualremote.android.core.AppShortcut
import org.dualremote.android.core.ConnectionMode
import org.dualremote.android.core.Device
import org.dualremote.android.core.VolumePresets
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class IrDevice(val title: String) { BOX("电视盒子"), PROJECTOR("投影仪"), RECEIVER("功放") }

internal val defaultShortcuts = listOf(
    AppShortcut("default:youtube", "YouTube", "https://www.youtube.com/tv"),
    AppShortcut("default:netflix", "Netflix", "https://www.netflix.com/browse"),
    AppShortcut("default:spotify", "Spotify", "https://open.spotify.com/")
)

internal class DeviceStore(context: Context) {
    private val prefs = context.getSharedPreferences("devices", Context.MODE_PRIVATE)

    fun devices(): List<Device> {
        val data = JSONArray(prefs.getString("devices", "[]"))
        return (0 until data.length()).map { index ->
            val item = data.getJSONObject(index)
            val tv = item.optString("tv")
            val kodi = item.optString("kodi")
            val presets = item.optJSONObject("volumePresets")?.let {
                VolumePresets(it.getString("host"), it.getDouble("highDb"), it.getDouble("lowDb"))
            } ?: VolumePresets()
            Device(item.getString("id"), item.getString("name"), tv, kodi,
                item.optInt("port", 8080), item.optString("user"), item.optString("tvService"),
                item.optString("kodiService"), item.optString("fingerprint"),
                ConnectionMode.entries.firstOrNull { it.name == item.optString("mode") } ?: ConnectionMode.AUTO,
                presets)
        }
    }

    fun selected(): String? = prefs.getString("selected", null)
    fun select(id: String?) = prefs.edit().putString("selected", id).apply()

    fun save(devices: List<Device>) = prefs.edit().putString("devices", serialize(devices)).apply()

    fun save(devices: List<Device>, id: String, password: String?) {
        val editor = prefs.edit().putString("devices", serialize(devices)).putString("selected", id)
        if (password != null) {
            if (password.isEmpty()) editor.remove("kodi.$id")
            else editor.putString("kodi.$id", encrypt(id, password))
        }
        editor.apply()
    }

    fun delete(devices: List<Device>, removed: String, selected: String?) {
        prefs.edit().putString("devices", serialize(devices)).putString("selected", selected)
            .remove("kodi.$removed").remove("assistant." + removed).apply()
    }

    fun password(id: String): String {
        val value = prefs.getString("kodi.$id", null) ?: return ""
        val bytes = Base64.getDecoder().decode(value)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
    }

    fun shortcuts(): List<AppShortcut> {
        val data = JSONArray(prefs.getString("shortcuts", "[]"))
        val saved = (0 until data.length()).map { index ->
            val item = data.getJSONObject(index)
            AppShortcut(item.getString("id"), item.getString("name"), item.getString("target"),
                item.optString("icon"), item.optString("boxIcon"), item.optString("boxLink"), item.optString("boxLinkDevice"))
        }
        // Older versions saved only custom shortcuts. The complete list can be intentionally empty.
        return if (prefs.getBoolean("shortcuts_initialized", false)) saved else saved + defaultShortcuts
    }

    fun saveShortcuts(shortcuts: List<AppShortcut>) {
        val data = JSONArray(shortcuts.map { shortcut ->
            JSONObject(mapOf("id" to shortcut.id, "name" to shortcut.name, "target" to shortcut.target,
                "icon" to shortcut.icon, "boxIcon" to shortcut.boxIcon, "boxLink" to shortcut.boxLink,
                "boxLinkDevice" to shortcut.boxLinkDevice))
        })
        prefs.edit().putString("shortcuts", data.toString()).putBoolean("shortcuts_initialized", true).apply()
    }

    fun hasAssistant(id: String) = prefs.getBoolean("assistant." + id, false)
    fun rememberAssistant(id: String) = prefs.edit().putBoolean("assistant." + id, true).apply()

    fun irCodes(): Map<IrDevice, String> = IrDevice.entries.mapNotNull { device ->
        prefs.getString("ir.${device.name}", null)?.let { device to it }
    }.toMap()

    fun saveIr(device: IrDevice, code: String) {
        val key = "ir.${device.name}"
        val editor = prefs.edit()
        if (code.isBlank()) editor.remove(key) else editor.putString(key, code)
        editor.apply()
    }

    private fun serialize(devices: List<Device>) = JSONArray(devices.map { device ->
        JSONObject(mapOf("id" to device.id, "name" to device.name, "tv" to device.tvHost, "kodi" to device.kodiHost,
            "port" to device.kodiPort, "user" to device.kodiUser, "tvService" to device.tvService,
            "kodiService" to device.kodiService, "fingerprint" to device.tvFingerprint, "mode" to device.mode.name,
            "volumePresets" to JSONObject(mapOf("host" to device.volumePresets.receiverHost,
                "highDb" to device.volumePresets.highDb, "lowDb" to device.volumePresets.lowDb))))
    }).toString()

    private fun encrypt(id: String, password: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(password.toByteArray(Charsets.UTF_8)))
    }

    @Synchronized
    private fun key(): SecretKey {
        val name = "kodi_password_aes"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(name, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
}
