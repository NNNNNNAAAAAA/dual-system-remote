package org.dualremote.android.yamaha

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException

internal object YamahaVolume {
    fun set(host: String, db: Double) {
        val endpoint = try {
            URI("http", null, host.trim(), -1, "/YamahaExtendedControl/v1/", null, null)
        } catch (e: URISyntaxException) {
            throw IllegalArgumentException("雅马哈功放地址无效", e)
        }
        require(endpoint.host != null && endpoint.port == -1) { "请填写雅马哈功放的主机地址" }
        set(db) { path -> request(endpoint.resolve(path)) }
    }

    internal data class Reply(
        val code: Int,
        val model: String? = null,
        val power: String? = null,
        val volume: Int? = null,
        val maxVolume: Int? = null
    )

    internal fun set(db: Double, request: (String) -> Reply) {
        require(db in -80.5..16.5 && (db * 2) % 1 == 0.0) {
            "功放音量须在 −80.5 至 +16.5 dB 之间，以 0.5 dB 为单位"
        }
        fun call(path: String): Reply = request(path).also {
            check(it.code == 0) { "雅马哈功放拒绝了请求（错误码 ${it.code}）" }
        }

        val info = call("system/getDeviceInfo")
        check(info.model.equals("RX-V681", ignoreCase = true)) { "此地址的设备未确认为雅马哈 RX-V681" }

        // RX-V681 uses raw step 0 for −80.5 dB and increments by 0.5 dB.
        val target = ((db + 80.5) * 2).toInt()
        val status = call("main/getStatus")
        check(status.power == "on") { "请先打开功放主区" }
        val current = checkNotNull(status.volume) { "功放未返回当前音量" }
        val maximum = checkNotNull(status.maxVolume) { "功放未返回音量上限" }
        check(target <= maximum) { "此档位超过功放当前的音量上限（${maximum / 2.0 - 80.5} dB）" }
        if (current == target) return

        call("main/setVolume?volume=$target")
        if (call("main/getStatus").volume != target) {
            // Some receivers publish their updated status shortly after accepting a command.
            Thread.sleep(150)
            check(call("main/getStatus").volume == target) { "功放未确认音量已设为 $db dB" }
        }
    }

    private fun request(uri: URI): Reply {
        val connection = uri.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 2000
            connection.readTimeout = 2500
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            val http = connection.responseCode
            check(http in 200..299) { "功放 HTTP 请求失败（$http）" }
            val json = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val body = StringBuilder()
                val buffer = CharArray(2048)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    check(body.length + count <= 64 * 1024) { "功放返回的数据过大" }
                    body.append(buffer, 0, count)
                }
                JSONObject(body.toString())
            }
            return Reply(
                json.getInt("response_code"), json.optString("model_name"), json.optString("power"),
                json.optInt("volume", -1).takeIf { it >= 0 },
                json.optInt("max_volume", -1).takeIf { it >= 0 }
            )
        } catch (e: SocketTimeoutException) {
            throw IOException("雅马哈功放响应超时，请检查网络和功放状态", e)
        } catch (e: IOException) {
            throw IOException("无法与雅马哈功放通信，请检查功放地址和网络", e)
        } catch (e: JSONException) {
            throw IOException("功放返回了无效的 MusicCast 响应", e)
        } finally {
            connection.disconnect()
        }
    }
}
