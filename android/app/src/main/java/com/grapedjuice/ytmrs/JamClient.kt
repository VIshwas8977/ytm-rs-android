package com.grapedjuice.ytmrs

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Immutable
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.TrackItem
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class JamMember(
    val id: String,
    val name: String,
)

data class JamRoomState(
    val queue: List<TrackItem>,
    val index: Int,
    val vid: String,
    val posMs: Long,
    val playing: Boolean,
    val by: Map<String, String> = emptyMap(),
)

data class JamTick(
    val vid: String,
    val posMs: Long,
    val playing: Boolean,
)

sealed interface JamCmd {
    data class Add(val track: TrackItem) : JamCmd
    data class Next(val track: TrackItem, val now: Boolean = false) : JamCmd
    data object Toggle : JamCmd
    data object Skip : JamCmd
    data object Prev : JamCmd
    data class Seek(val posMs: Long) : JamCmd
    data class Jump(val index: Int) : JamCmd
    data class Move(val fromIndex: Int, val toIndex: Int) : JamCmd
    data class Remove(val index: Int) : JamCmd
}

@Immutable
data class JamUiState(
    val showSheet: Boolean = false,
    val status: JamConnectionStatus = JamConnectionStatus.IDLE,
    val code: String? = null,
    val youId: String? = null,
    val hostId: String? = null,
    val chatClientId: String = "",
    val guestControl: Boolean = false,
    val guestQueue: Boolean = true,
    val members: List<JamMember> = emptyList(),
    val displayName: String = "Guest",
    val error: String? = null,
    val notice: String? = null,
    val activeTab: Int = 0, // 0 = Room, 1 = Chat
    val chatMessages: List<JamChatMessage> = emptyList(),
    val unreadChatCount: Int = 0,
    val typingUsers: List<String> = emptyList(),
) {
    val isActive: Boolean
        get() = status == JamConnectionStatus.CONNECTED ||
            status == JamConnectionStatus.CONNECTING ||
            status == JamConnectionStatus.RECONNECTING

    val isHost: Boolean
        get() = youId != null && hostId != null && youId == hostId
}

enum class JamConnectionStatus {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
}

sealed interface JamEvent {
    data class Welcome(
        val you: String,
        val host: String,
        val control: Boolean,
        val queue: Boolean,
        val members: List<JamMember>,
    ) : JamEvent

    data class Members(val host: String, val members: List<JamMember>) : JamEvent
    data class Control(val on: Boolean, val queue: Boolean) : JamEvent
    data class State(val state: JamRoomState, val receivedAtMs: Long, val serverTsMs: Long) : JamEvent
    data class Tick(val tick: JamTick, val receivedAtMs: Long, val serverTsMs: Long) : JamEvent
    data class Req(val from: String, val name: String, val cmd: JamCmd) : JamEvent
    data class Notice(val message: String) : JamEvent
    data object Reconnecting : JamEvent
    data class Closed(val message: String?) : JamEvent
}

/**
 * Pure-Kotlin client for the stateless Jam relay (wss://ytm-rs-jam.grapedjuice.workers.dev).
 *
 * Privacy:
 * - No audio goes through the relay; every listener streams directly from YouTube Music.
 * - No cookies, auth tokens, or Google account IDs are ever transmitted.
 * - Incoming track IDs and thumbnail URLs from peers are strictly validated.
 */
object JamProtocol {
    const val DEFAULT_SERVER = "wss://ytm-rs-jam.grapedjuice.workers.dev"
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val CODE_LEN = 6

    private const val PREFS = "ytm_jam"
    private const val KEY_DISPLAY_NAME = "display_name"
    private val secureRandom = SecureRandom()

    fun loadDisplayName(context: Context, fallback: String?): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DISPLAY_NAME, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return saved ?: fallback?.trim()?.takeIf { it.isNotEmpty() } ?: "Guest"
    }

    fun saveDisplayName(context: Context, name: String) {
        val clean = name.trim().take(24)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISPLAY_NAME, clean)
            .apply()
    }

    fun generateCode(): String = buildString(CODE_LEN) {
        repeat(CODE_LEN) {
            append(ALPHABET[secureRandom.nextInt(ALPHABET.length)])
        }
    }

    fun shareLink(code: String): String =
        "ytmrs://jam?c=$code"

    /**
     * Accepts a raw 6-character code (with optional spaces/dashes), a Morphe `JM`-prefixed
     * 8-character code, or a full invite URL containing `?c=<code>` / `&c=<code>`.
     */
    fun normalizeCode(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val extracted = if (trimmed.contains("c=") || trimmed.contains("://")) {
            val match = Regex("[?&]c=([A-Za-z0-9-]+)").find(trimmed)
            match?.groupValues?.getOrNull(1) ?: trimmed
        } else {
            trimmed
        }

        val clean = extracted
            .filterNot { it.isWhitespace() || it == '-' }
            .uppercase()

        val key = when {
            clean.length == CODE_LEN + 2 && clean.startsWith("JM") -> clean.removePrefix("JM")
            else -> clean
        }

        return if (key.length == CODE_LEN && key.all { it in ALPHABET }) key else null
    }

    fun isValidVideoId(id: String): Boolean =
        id.length == 11 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private fun isSafeYouTubeImageUrl(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.isEmpty() || !host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) return false
        fun matchesDomain(domain: String): Boolean = host == domain || host.endsWith(".$domain")
        return matchesDomain("ytimg.com") || matchesDomain("googleusercontent.com") || matchesDomain("ggpht.com")
    }

    fun trackToJson(track: TrackItem): JSONObject = JSONObject().apply {
        put("id", track.id)
        put("title", track.title)
        val artistsArr = JSONArray()
        val artistNames = track.artists.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (artistNames.isEmpty()) {
            // keep empty array
        } else {
            artistNames.forEachIndexed { idx, name ->
                artistsArr.put(
                    JSONObject().apply {
                        put("name", name)
                        if (idx == 0 && !track.artistId.isNullOrBlank()) {
                            put("id", track.artistId)
                        } else {
                            put("id", JSONObject.NULL)
                        }
                    }
                )
            }
        }
        put("artists", artistsArr)
        if (!track.album.isNullOrBlank()) {
            put(
                "album",
                JSONObject().apply {
                    put("name", track.album)
                    put("id", track.albumId ?: JSONObject.NULL)
                }
            )
        } else {
            put("album", JSONObject.NULL)
        }
        if (track.durationSecs != null) {
            put("duration", track.durationSecs!!.toLong())
        } else {
            put("duration", JSONObject.NULL)
        }
        val thumbsArr = JSONArray()
        val thumb = track.thumbnailUrl?.takeIf { it.isNotBlank() && isSafeYouTubeImageUrl(it) }
        if (thumb != null) {
            thumbsArr.put(
                JSONObject().apply {
                    put("url", thumb)
                    put("width", 544)
                    put("height", 544)
                }
            )
        }
        put("thumbs", thumbsArr)
        put("track_nr", JSONObject.NULL)
        if (track.plays != null) {
            put("plays", track.plays!!.toLong())
        } else {
            put("plays", JSONObject.NULL)
        }
        if (track.isExplicit) put("explicit", true)
        if (track.isVideo) put("video", true)
    }

    fun jsonToTrack(obj: JSONObject?): TrackItem? {
        if (obj == null) return null
        val id = obj.optString("id", "")
        if (!isValidVideoId(id)) return null
        val standsFor = obj.optString("stands_for", "")
        if (standsFor.isNotEmpty() && standsFor != "null" && !isValidVideoId(standsFor)) return null

        val title = obj.optString("title", "Unknown title")
        val artistsArr = obj.optJSONArray("artists")
        val artistNames = mutableListOf<String>()
        var firstArtistId: String? = null
        if (artistsArr != null) {
            for (i in 0 until artistsArr.length()) {
                val a = artistsArr.optJSONObject(i) ?: continue
                val n = a.optString("name", "").trim()
                if (n.isNotEmpty()) artistNames.add(n)
                if (firstArtistId == null && !a.isNull("id")) {
                    firstArtistId = a.optString("id").takeIf { it.isNotBlank() }
                }
            }
        }
        val albumObj = obj.optJSONObject("album")
        val albumName = albumObj?.optString("name")?.takeIf { it.isNotBlank() }
        val albumId = albumObj?.takeIf { !it.isNull("id") }?.optString("id")?.takeIf { it.isNotBlank() }

        val durationSecs = if (!obj.isNull("duration") && obj.has("duration")) {
            obj.optLong("duration", -1L).takeIf { it >= 0L }?.toUInt()
        } else null
        val plays = if (!obj.isNull("plays") && obj.has("plays")) {
            obj.optLong("plays", -1L).takeIf { it >= 0L }?.toULong()
        } else null

        var bestThumb: String? = null
        val thumbsArr = obj.optJSONArray("thumbs")
        if (thumbsArr != null) {
            var bestWidth = -1
            for (i in 0 until thumbsArr.length()) {
                val th = thumbsArr.optJSONObject(i) ?: continue
                val u = th.optString("url", "")
                if (!isSafeYouTubeImageUrl(u)) continue
                val w = th.optInt("width", 0)
                if (w >= bestWidth) {
                    bestWidth = w
                    bestThumb = u
                }
            }
        }

        return TrackItem(
            id = id,
            title = title,
            artists = artistNames.joinToString(", "),
            artistId = firstArtistId,
            album = albumName,
            albumId = albumId,
            durationSecs = durationSecs,
            plays = plays,
            thumbnailUrl = bestThumb,
            isExplicit = obj.optBoolean("explicit", false),
            isVideo = obj.optBoolean("video", false),
        )
    }

    fun cmdToJson(cmd: JamCmd): JSONObject = JSONObject().apply {
        when (cmd) {
            is JamCmd.Add -> {
                put("k", "add")
                put("track", trackToJson(cmd.track))
            }
            is JamCmd.Next -> {
                put("k", "next")
                put("track", trackToJson(cmd.track))
                if (cmd.now) put("now", true)
            }
            JamCmd.Toggle -> put("k", "toggle")
            JamCmd.Skip -> put("k", "skip")
            JamCmd.Prev -> put("k", "prev")
            is JamCmd.Seek -> {
                put("k", "seek")
                put("pos", cmd.posMs.coerceAtLeast(0L))
            }
            is JamCmd.Jump -> {
                put("k", "jump")
                put("index", cmd.index.coerceAtLeast(0))
            }
            is JamCmd.Move -> {
                put("k", "move")
                put("from", cmd.fromIndex.coerceAtLeast(0))
                put("to", cmd.toIndex.coerceAtLeast(0))
            }
            is JamCmd.Remove -> {
                put("k", "remove")
                put("index", cmd.index.coerceAtLeast(0))
            }
        }
    }

    fun jsonToCmd(obj: JSONObject?): JamCmd? {
        if (obj == null) return null
        return when (obj.optString("k", "")) {
            "add" -> jsonToTrack(obj.optJSONObject("track"))?.let { JamCmd.Add(it) }
            "next" -> jsonToTrack(obj.optJSONObject("track"))?.let {
                JamCmd.Next(it, obj.optBoolean("now", false))
            }
            "toggle" -> JamCmd.Toggle
            "skip" -> JamCmd.Skip
            "prev" -> JamCmd.Prev
            "seek" -> JamCmd.Seek(obj.optLong("pos", 0L).coerceAtLeast(0L))
            "jump" -> JamCmd.Jump(obj.optInt("index", 0).coerceAtLeast(0))
            "move" -> JamCmd.Move(
                obj.optInt("from", 0).coerceAtLeast(0),
                obj.optInt("to", 0).coerceAtLeast(0),
            )
            "remove" -> JamCmd.Remove(obj.optInt("index", 0).coerceAtLeast(0))
            else -> null
        }
    }
}

class JamClient(
    val code: String,
    initialCreate: Boolean,
    private val displayName: String,
    private val onEvent: (JamEvent) -> Unit,
) {
    private val tag = "JamClient"
    private val client = YtmApplication.sharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val closedByClient = AtomicBoolean(false)
    private val clockOffsetMs = AtomicLong(0L)

    @Volatile
    private var createFlag = initialCreate

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var retries = 0

    @Volatile
    private var connectedAtMs = 0L

    @Volatile
    private var bestRttMs = Long.MAX_VALUE

    private var syncPingsLeft = 0
    private val syncRunnable = object : Runnable {
        override fun run() {
            if (closedByClient.get() || syncPingsLeft <= 0) return
            syncPingsLeft -= 1
            sendRaw("""{"t":"ping","c":${System.currentTimeMillis()}}""")
            if (syncPingsLeft > 0) {
                mainHandler.postDelayed(this, 200L)
            }
        }
    }

    private val keepaliveRunnable = object : Runnable {
        override fun run() {
            if (closedByClient.get()) return
            sendRaw("ping")
            mainHandler.postDelayed(this, 25_000L)
        }
    }

    fun start() {
        connect()
    }

    private fun connect() {
        if (closedByClient.get()) return
        val encodedName = URLEncoder.encode(displayName.trim().ifBlank { "Guest" }.take(24), "UTF-8")
        val createVal = if (createFlag) "1" else "0"
        val url = "${JamProtocol.DEFAULT_SERVER}/jam/$code?create=$createVal&name=$encodedName&v=1"
        val req = Request.Builder().url(url).build()
        connectedAtMs = System.currentTimeMillis()
        bestRttMs = Long.MAX_VALUE

        webSocket = client.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(ws: WebSocket, response: Response) {
                    mainHandler.removeCallbacks(keepaliveRunnable)
                    mainHandler.postDelayed(keepaliveRunnable, 25_000L)
                }

                override fun onMessage(ws: WebSocket, text: String) {
                    if (text == "pong") return
                    handleIncoming(text)
                }

                override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                    Log.w(tag, "Jam socket failure: ${t.message}")
                    if (closedByClient.get()) return
                    scheduleReconnect()
                }

                override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                    if (closedByClient.get()) return
                    if (code != 1000) {
                        scheduleReconnect()
                    }
                }
            },
        )
    }

    private fun scheduleReconnect() {
        mainHandler.removeCallbacks(syncRunnable)
        mainHandler.removeCallbacks(keepaliveRunnable)
        if (System.currentTimeMillis() - connectedAtMs > 120_000L) {
            retries = 0
        }
        createFlag = false
        retries += 1
        if (retries > 6) {
            emit(JamEvent.Closed("Lost the connection to the jam"))
            shutdown()
            return
        }
        emit(JamEvent.Reconnecting)
        mainHandler.postDelayed({ connect() }, (retries * 2000L).coerceAtMost(12_000L))
    }

    private fun handleIncoming(text: String) {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
        val type = obj.optString("t", "")
        when (type) {
            "welcome" -> {
                val you = obj.optString("you", "")
                val host = obj.optString("host", "")
                val control = obj.optBoolean("control", false)
                val queue = obj.optBoolean("queue", true)
                val members = parseMembers(obj.optJSONArray("members"))
                val serverNow = obj.optLong("now", System.currentTimeMillis())
                clockOffsetMs.set(serverNow - System.currentTimeMillis())
                createFlag = false
                retries = 0
                emit(JamEvent.Welcome(you, host, control, queue, members))

                obj.optJSONObject("state")?.let { parseState(it) }?.let { (st, ts) ->
                    emit(JamEvent.State(st, localTimeForServerTs(ts), ts))
                }
                obj.optJSONObject("tick")?.let { parseTick(it) }?.let { (tk, ts) ->
                    emit(JamEvent.Tick(tk, localTimeForServerTs(ts), ts))
                }

                syncPingsLeft = 5
                mainHandler.removeCallbacks(syncRunnable)
                mainHandler.post(syncRunnable)
            }

            "members" -> {
                val host = obj.optString("host", "")
                val members = parseMembers(obj.optJSONArray("members"))
                emit(JamEvent.Members(host, members))
            }

            "control" -> {
                emit(JamEvent.Control(obj.optBoolean("on", false), obj.optBoolean("queue", true)))
            }

            "state" -> {
                parseState(obj)?.let { (st, ts) ->
                    emit(JamEvent.State(st, localTimeForServerTs(ts), ts))
                }
            }

            "tick" -> {
                parseTick(obj)?.let { (tk, ts) ->
                    emit(JamEvent.Tick(tk, localTimeForServerTs(ts), ts))
                }
            }

            "req" -> {
                val from = obj.optString("from", "")
                val name = obj.optString("name", "Guest")
                val cmd = JamProtocol.jsonToCmd(obj.optJSONObject("cmd")) ?: return
                emit(JamEvent.Req(from, name, cmd))
            }

            "pong" -> {
                val c = obj.optLong("c", 0L)
                val s = obj.optLong("s", 0L)
                val rtt = System.currentTimeMillis() - c
                if (rtt in 0L until bestRttMs) {
                    bestRttMs = rtt
                    clockOffsetMs.set(s - (c + rtt / 2L))
                }
            }

            "error" -> {
                val errCode = obj.optString("code", "error")
                val msg = obj.optString("msg", "").takeIf { it.isNotBlank() }
                val friendly = when (errCode) {
                    "not_found" -> "No jam with that code. Check it and try again."
                    "taken" -> "That jam code is taken — please try again."
                    "full" -> "That jam room is full."
                    "denied" -> msg ?: "Only the host can do that."
                    "rate" -> "Slow down a little."
                    else -> msg ?: errCode
                }
                if (errCode == "denied" || errCode == "rate") {
                    emit(JamEvent.Notice(friendly))
                } else {
                    closedByClient.set(true)
                    emit(JamEvent.Closed(friendly))
                    shutdown()
                }
            }

            "ended" -> {
                closedByClient.set(true)
                emit(JamEvent.Closed("The host ended the jam"))
                shutdown()
            }
        }
    }

    private fun localTimeForServerTs(serverTs: Long): Long {
        val age = (System.currentTimeMillis() + clockOffsetMs.get() - serverTs).coerceIn(0L, 60_000L)
        return System.currentTimeMillis() - age
    }

    private fun parseMembers(arr: JSONArray?): List<JamMember> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val id = m.optString("id", "").takeIf { it.isNotBlank() } ?: continue
                val name = m.optString("name", "Guest").ifBlank { "Guest" }
                add(JamMember(id, name))
            }
        }
    }

    private fun parseState(obj: JSONObject): Pair<JamRoomState, Long>? {
        val vid = obj.optString("vid", "")
        if (vid.isNotEmpty() && !JamProtocol.isValidVideoId(vid)) return null
        val qArr = obj.optJSONArray("queue") ?: JSONArray()
        val queue = mutableListOf<TrackItem>()
        for (i in 0 until qArr.length()) {
            val t = JamProtocol.jsonToTrack(qArr.optJSONObject(i)) ?: return null
            queue.add(t)
        }
        val byObj = obj.optJSONObject("by")
        val byMap = mutableMapOf<String, String>()
        if (byObj != null) {
            val keys = byObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                byMap[k] = byObj.optString(k, "")
            }
        }
        val index = obj.optInt("index", 0).coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        val pos = obj.optLong("pos", 0L).coerceAtLeast(0L)
        val playing = obj.optBoolean("playing", false)
        val ts = obj.optLong("ts", System.currentTimeMillis())
        return JamRoomState(queue = queue, index = index, vid = vid, posMs = pos, playing = playing, by = byMap) to ts
    }

    private fun parseTick(obj: JSONObject): Pair<JamTick, Long>? {
        val vid = obj.optString("vid", "")
        if (vid.isNotEmpty() && !JamProtocol.isValidVideoId(vid)) return null
        val pos = obj.optLong("pos", 0L).coerceAtLeast(0L)
        val playing = obj.optBoolean("playing", false)
        val ts = obj.optLong("ts", System.currentTimeMillis())
        return JamTick(vid = vid, posMs = pos, playing = playing) to ts
    }

    private fun emit(event: JamEvent) {
        mainHandler.post { onEvent(event) }
    }

    private fun sendRaw(text: String) {
        webSocket?.send(text)
    }

    fun sendState(state: JamRoomState) {
        val validQueue = state.queue.filter { JamProtocol.isValidVideoId(it.id) }
        val safeIndex = if (validQueue.isEmpty()) 0 else state.index.coerceIn(0, validQueue.lastIndex)
        val safeVid = if (JamProtocol.isValidVideoId(state.vid)) state.vid else validQueue.getOrNull(safeIndex)?.id.orEmpty()
        val obj = JSONObject().apply {
            put("t", "state")
            val qArr = JSONArray()
            validQueue.forEach { qArr.put(JamProtocol.trackToJson(it)) }
            put("queue", qArr)
            put("index", safeIndex)
            put("vid", safeVid)
            put("pos", state.posMs.coerceAtLeast(0L))
            put("playing", state.playing)
            // Relay server requires "by" to ALWAYS be a JSON object (even when empty).
            val byObj = JSONObject()
            state.by.forEach { (k, v) -> byObj.put(k, v) }
            put("by", byObj)
            put("owner", JSONObject())
        }
        sendRaw(obj.toString())
    }

    fun sendTick(tick: JamTick) {
        val obj = JSONObject().apply {
            put("t", "tick")
            put("vid", tick.vid)
            put("pos", tick.posMs.coerceAtLeast(0L))
            put("playing", tick.playing)
        }
        sendRaw(obj.toString())
    }

    fun setControl(control: Boolean, queue: Boolean) {
        val obj = JSONObject().apply {
            put("t", "control")
            put("on", control)
            put("queue", queue)
        }
        sendRaw(obj.toString())
    }

    fun request(cmd: JamCmd) {
        val obj = JSONObject().apply {
            put("t", "req")
            put("cmd", JamProtocol.cmdToJson(cmd))
        }
        sendRaw(obj.toString())
    }

    fun endRoom() {
        closedByClient.set(true)
        sendRaw("""{"t":"end"}""")
        shutdown()
    }

    fun leaveRoom() {
        if (closedByClient.getAndSet(true)) return
        sendRaw("""{"t":"bye"}""")
        shutdown()
    }

    private fun shutdown() {
        mainHandler.removeCallbacks(syncRunnable)
        mainHandler.removeCallbacks(keepaliveRunnable)
        runCatching { webSocket?.close(1000, "bye") }
        webSocket = null
    }
}
