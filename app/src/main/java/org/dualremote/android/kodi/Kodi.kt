package org.dualremote.android.kodi

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.dualremote.android.core.AuthFailure
import org.dualremote.android.core.Capability
import org.dualremote.android.core.CommandFailure
import org.dualremote.android.core.KeyPress
import org.dualremote.android.core.Playback
import org.dualremote.android.core.RemoteController
import org.dualremote.android.core.RemoteKey
import org.dualremote.android.core.SystemKind
import org.dualremote.android.core.Track
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

internal enum class LibraryKind(
    val title: String, val method: String, val list: String, val idKey: String
) {
    MOVIES("电影", "VideoLibrary.GetMovies", "movies", "movieid"),
    SHOWS("剧集", "VideoLibrary.GetTVShows", "tvshows", "tvshowid"),
    EPISODES("分集", "VideoLibrary.GetEpisodes", "episodes", "episodeid"),
    MUSIC("音乐", "AudioLibrary.GetSongs", "songs", "songid")
}

internal data class LibraryItem(val id: Int, val name: String)
internal data class LibraryPage(val items: List<LibraryItem>, val next: Int?)

internal class Kodi private constructor(
    private val rpc: KodiHttp,
    private val methods: Set<String>,
    val api: String,
    private val canSuspend: Boolean
) : RemoteController {
    override val kind = SystemKind.KODI
    val libraryKinds = listOf(LibraryKind.MOVIES, LibraryKind.SHOWS, LibraryKind.MUSIC)
        .filter { it.method in methods && (it != LibraryKind.SHOWS || LibraryKind.EPISODES.method in methods) }
    override val capabilities = buildSet {
        if ("Input.ExecuteAction" in methods) {
            add(Capability.KEYS)
            add(Capability.VOLUME)
        }
        if ("Input.SendText" in methods) add(Capability.TEXT)
        if ("System.Suspend" in methods && canSuspend) add(Capability.POWER)
        if (methods.containsAll(listOf("Player.GetActivePlayers", "Player.GetProperties", "Player.GetItem"))) {
            add(Capability.PLAYBACK)
            if ("Player.Seek" in methods) add(Capability.SEEK)
            if ("Player.SetSubtitle" in methods) add(Capability.SUBTITLE)
            if ("Player.SetAudioStream" in methods) add(Capability.AUDIO)
        }
        if ("Player.Open" in methods && libraryKinds.isNotEmpty()) add(Capability.LIBRARY)
    }

    override fun sendKey(key: RemoteKey, press: KeyPress) {
        if (press == KeyPress.RELEASE) return
        when {
            // Send the button so Kodi can use the active window's keymap.
            key == RemoteKey.OK && "Input.ButtonEvent" in methods ->
                rpc.call("Input.ButtonEvent", obj("button" to "select", "keymap" to "R1"))
            key == RemoteKey.HOME -> when {
                "Input.Home" in methods -> rpc.call("Input.Home")
                "GUI.ActivateWindow" in methods -> rpc.call("GUI.ActivateWindow", obj("window" to "home"))
                else -> throw CommandFailure("此 Kodi 不提供主页指令")
            }
            key == RemoteKey.POWER -> rpc.call("System.Suspend")
            else -> rpc.call("Input.ExecuteAction", obj("action" to key.kodiAction))
        }
    }

    override fun sendText(text: String) {
        rpc.call("Input.SendText", obj("text" to text, "done" to false))
    }

    fun ping() {
        if (rpc.call("JSONRPC.Ping") != "pong") throw IOException("Kodi 未返回 pong")
    }

    fun playback(): Playback? {
        val players = rpc.call("Player.GetActivePlayers") as JSONArray
        val player = players.objects().minByOrNull { if (it.optString("type") == "video") 0 else 1 }
            ?: return null
        val id = player.getInt("playerid")
        val props = rpc.call("Player.GetProperties", obj("playerid" to id, "properties" to array(
            "time", "totaltime", "speed", "canseek", "currentaudiostream", "audiostreams",
            "currentsubtitle", "subtitles", "subtitleenabled"
        ))) as JSONObject
        val result = rpc.call("Player.GetItem", obj("playerid" to id, "properties" to array(
            "title", "showtitle", "thumbnail", "art", "season", "episode"
        ))) as JSONObject
        val item = result.getJSONObject("item")
        val art = item.optJSONObject("art")
        val show = item.optString("showtitle")
        val detail = if (show.isBlank()) "" else "${show} · S${item.optInt("season")}E${item.optInt("episode")}"
        return Playback(
            id, item.optString("title").ifBlank { item.optString("label", "正在播放") },
            detail, art?.optString("poster").orEmpty().ifBlank { item.optString("thumbnail") },
            props.optJSONObject("time").seconds(), props.optJSONObject("totaltime").seconds(),
            props.optInt("speed") != 0, props.optBoolean("canseek"),
            props.optJSONArray("audiostreams").tracks(), props.optJSONArray("subtitles").tracks(),
            props.optJSONObject("currentaudiostream")?.optInt("index", -1) ?: -1,
            props.optJSONObject("currentsubtitle")?.optInt("index", -1) ?: -1,
            props.optBoolean("subtitleenabled")
        )
    }

    fun seek(id: Int, percentage: Float) {
        val value = percentage.coerceIn(0f, 100f).toDouble()
        try {
            rpc.call("Player.Seek", obj("playerid" to id, "value" to obj("percentage" to value)))
        } catch (e: KodiError) {
            if (e.code != -32602) throw e
            rpc.call("Player.Seek", obj("playerid" to id, "value" to value))
        }
    }

    fun subtitle(id: Int, value: Any) {
        rpc.call("Player.SetSubtitle", obj("playerid" to id, "subtitle" to value, "enable" to (value is Int)))
    }

    fun audio(id: Int, index: Int) {
        rpc.call("Player.SetAudioStream", obj("playerid" to id, "stream" to index))
    }

    fun library(kind: LibraryKind, start: Int, show: Int?): LibraryPage {
        val params = obj("limits" to obj("start" to start, "end" to start + 35),
            "sort" to obj("method" to if (kind == LibraryKind.EPISODES) "episode" else "label"))
        if (show != null) params.put("tvshowid", show)
        val result = rpc.call(kind.method, params) as JSONObject
        val entries = result.optJSONArray(kind.list).objects()
            .map { LibraryItem(it.getInt(kind.idKey), it.optString("label")) }
        val limits = result.optJSONObject("limits")
        val end = limits?.optInt("end") ?: start + entries.size
        return LibraryPage(entries, end.takeIf { it > start && it < (limits?.optInt("total") ?: end) })
    }

    fun play(kind: LibraryKind, id: Int) {
        rpc.call("Player.Open", obj("item" to obj(kind.idKey to id)))
    }

    fun artwork(reference: String): Bitmap? {
        val path = URLEncoder.encode(reference, "UTF-8").replace("+", "%20")
        return rpc.withResponse("/image/$path") { response ->
            response.inputStream.use { stream ->
                // Download a bounded thumbnail payload from the configured Kodi only.
                val bytes = ByteArray(3 * 1024 * 1024)
                var offset = 0
                while (offset < bytes.size) {
                    val size = stream.read(bytes, offset, bytes.size - offset)
                    if (size < 0) break
                    offset += size
                }
                if (offset == bytes.size) return@use null
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, offset, options)
                if (options.outWidth <= 0 || options.outHeight <= 0) return@use null
                options.inJustDecodeBounds = false
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 640) {
                    options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                }
                BitmapFactory.decodeByteArray(bytes, 0, offset, options)
            }
        }
    }

    override fun close() = Unit

    companion object {
        fun connect(host: String, port: Int, username: String, password: String): Kodi {
            val rpc = KodiHttp(host, port, username, password)
            if (rpc.call("JSONRPC.Ping") != "pong") throw IOException("此地址未返回 Kodi 协议响应")
            val version = (rpc.call("JSONRPC.Version") as JSONObject).opt("version")
            val versionName = when (version) {
                is JSONObject -> listOf("major", "minor", "patch").joinToString(".") { version.optInt(it).toString() }
                is Number -> version.toString()
                else -> throw IOException("Kodi 没有返回 API 版本")
            }
            val introspection = rpc.call("JSONRPC.Introspect", obj("getdescriptions" to false,
                "getmetadata" to false, "filterbytransport" to true)) as JSONObject
            val methods = introspection.optJSONObject("methods")?.keys()?.asSequence()?.toSet()
                ?: throw IOException("Kodi 没有返回可用指令")
            val canSuspend = if ("System.GetProperties" in methods && "System.Suspend" in methods) {
                try {
                    (rpc.call("System.GetProperties", obj("properties" to array("cansuspend"))) as JSONObject)
                        .optBoolean("cansuspend")
                } catch (_: KodiError) { false }
            } else false
            return Kodi(rpc, methods, versionName, canSuspend)
        }
    }
}

internal class KodiError(val code: Int) : IOException("Kodi 拒绝了该指令（$code）")

internal class KodiHttp(host: String, port: Int, username: String, password: String) {
    private val endpoint = URI("http", null, host, port, null, null, null).toASCIIString()
    private val ids = AtomicInteger()
    private val auth = if (username.isEmpty() && password.isEmpty()) "" else
        "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

    fun call(method: String, params: JSONObject? = null): Any {
        val id = ids.incrementAndGet()
        val request = obj("jsonrpc" to "2.0", "id" to id, "method" to method)
        if (params != null) request.put("params", params)
        val bytes = request.toString().toByteArray(Charsets.UTF_8)
        return withResponse("/jsonrpc", bytes) { connection ->
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                val body = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (body.length + count > 2_000_000) throw IOException("Kodi 返回的数据过大")
                    body.append(buffer, 0, count)
                }
                JSONObject(body.toString())
            }
            if (response.optString("jsonrpc") != "2.0" || response.optInt("id", Int.MIN_VALUE) != id) {
                throw IOException("Kodi 返回了无效的 JSON-RPC 响应")
            }
            response.optJSONObject("error")?.let { throw KodiError(it.optInt("code")) }
            response.get("result")
        }
    }

    fun <T> withResponse(path: String, bytes: ByteArray? = null, receive: (HttpURLConnection) -> T): T {
        val connection = URI.create(endpoint + path).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 2000
            connection.readTimeout = 2500
            if (auth.isNotEmpty()) connection.setRequestProperty("Authorization", auth)
            if (bytes != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(bytes) }
            }
            when (val code = connection.responseCode) {
                401, 403 -> throw AuthFailure("Kodi 地址要求认证，请检查用户名与密码")
                in 200..299 -> return receive(connection)
                else -> throw IOException("Kodi HTTP 请求失败（$code）")
            }
        } finally {
            connection.disconnect()
        }
    }
}

private fun obj(vararg fields: Pair<String, Any>) = JSONObject(mapOf(*fields))
private fun array(vararg values: String) = JSONArray(values.toList())
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray?.tracks() = objects().mapNotNull { track ->
    track.optInt("index", -1).takeIf { it >= 0 }?.let { index ->
        val label = listOf(track.optString("language"), track.optString("name"))
            .filter(String::isNotBlank).distinct().joinToString(" · ")
        Track(index, label.ifBlank { "轨道 ${index + 1}" })
    }
}
private fun JSONObject?.seconds(): Int = if (this == null) 0 else
    optInt("hours") * 3600 + optInt("minutes") * 60 + optInt("seconds")
