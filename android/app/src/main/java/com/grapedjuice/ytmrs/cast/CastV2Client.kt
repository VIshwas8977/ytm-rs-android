package com.grapedjuice.ytmrs.cast

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Pure-Kotlin Google Cast (CastV2) discovery & control client.
 *
 * Uses zero Google Play Services and zero telemetry:
 * - mDNS multicast query for `_googlecast._tcp.local` on 224.0.0.251:5353
 * - TLS socket to port 8009 (or advertised SRV port) with 4-byte BE length-prefixed protobuf frames
 * - Minimal inline protobuf encoder/decoder for `CastMessage`
 * - Launches Google's built-in Default Media Receiver (`CC1AD845`) for universal audio playback
 */
internal class CastV2Client {
    data class RemoteMediaStatus(
        val isPlaying: Boolean,
        val isBuffering: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val idleReason: String? = null,
        val volume: Float? = null,
    )

    var onStatusUpdate: ((RemoteMediaStatus) -> Unit)? = null
    var onDisconnected: ((String?) -> Unit)? = null

    private val connected = AtomicBoolean(false)
    private val requestId = AtomicInteger(1)
    private val writeLock = Any()

    private var socket: SSLSocket? = null
    private var output: DataOutputStream? = null
    private var readerThread: Thread? = null
    private var heartbeatExec: ScheduledExecutorService? = null

    @Volatile
    private var transportId: String? = null

    @Volatile
    private var mediaSessionId: Int? = null

    @Volatile
    private var appSessionId: String? = null

    @Volatile
    private var lastKnownVolume: Float = 1.0f

    @Volatile
    private var lastKnownState: String = "IDLE"

    @Volatile
    private var lastPositionMs: Long = 0L

    @Volatile
    private var lastDurationMs: Long = 0L

    private val launchLock = Object()
    private val loadLock = Object()

    fun connect(device: CastDevice, timeoutMs: Int = 8_000) {
        disconnect()

        val trustAll = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, trustAll, SecureRandom())

        val s = sslContext.socketFactory.createSocket() as SSLSocket
        s.connect(InetSocketAddress(device.host, device.port), timeoutMs)
        s.soTimeout = 0
        s.startHandshake()

        socket = s
        output = DataOutputStream(s.getOutputStream())
        connected.set(true)
        transportId = null
        mediaSessionId = null
        appSessionId = null

        readerThread = Thread({ readLoop(s) }, "ytmrs-castv2-reader").apply {
            isDaemon = true
            start()
        }

        // Open virtual connection to the receiver platform.
        sendJson(NS_CONNECTION, RECEIVER_ID, JSONObject().put("type", "CONNECT"))

        // Start 5s heartbeat pings.
        heartbeatExec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "ytmrs-castv2-ping").apply { isDaemon = true }
        }.also { exec ->
            exec.scheduleAtFixedRate(
                {
                    if (connected.get()) {
                        runCatching { sendJson(NS_HEARTBEAT, RECEIVER_ID, JSONObject().put("type", "PING")) }
                    }
                },
                5,
                5,
                TimeUnit.SECONDS,
            )
        }

        // Request receiver status to grab current volume & check if Default Media Receiver is already running.
        sendJson(
            NS_RECEIVER,
            RECEIVER_ID,
            JSONObject().put("type", "GET_STATUS").put("requestId", requestId.getAndIncrement()),
        )

        // Launch Default Media Receiver (CC1AD845).
        launchDefaultReceiver(timeoutMs = 10_000L)
    }

    private fun launchDefaultReceiver(timeoutMs: Long) {
        val reqId = requestId.getAndIncrement()
        synchronized(launchLock) {
            transportId = null
            sendJson(
                NS_RECEIVER,
                RECEIVER_ID,
                JSONObject()
                    .put("type", "LAUNCH")
                    .put("appId", DEFAULT_MEDIA_RECEIVER_APP_ID)
                    .put("requestId", reqId),
            )
            val deadline = System.currentTimeMillis() + timeoutMs
            while (transportId == null && connected.get()) {
                val waitMs = deadline - System.currentTimeMillis()
                if (waitMs <= 0L) break
                launchLock.wait(waitMs)
            }
        }
        val tid = transportId
            ?: throw IOException("TV did not launch media receiver (app $DEFAULT_MEDIA_RECEIVER_APP_ID)")
        sendJson(NS_CONNECTION, tid, JSONObject().put("type", "CONNECT"))
    }

    fun loadMedia(
        streamUrl: String,
        contentType: String,
        title: String,
        artist: String,
        album: String?,
        artworkUrl: String?,
        durationSecs: Long?,
        startPositionMs: Long,
        autoPlay: Boolean = true,
    ) {
        if (!connected.get()) throw IOException("Not connected to Chromecast")
        val tid = transportId ?: run {
            launchDefaultReceiver(10_000L)
            transportId ?: throw IOException("No receiver transportId")
        }

        val metadata = JSONObject()
            .put("metadataType", 3) // MusicTrackMediaMetadata
            .put("title", title)
            .put("artist", artist)
        if (!album.isNullOrBlank()) metadata.put("albumName", album)
        if (!artworkUrl.isNullOrBlank()) {
            metadata.put("images", JSONArray().put(JSONObject().put("url", artworkUrl)))
        }

        val media = JSONObject()
            .put("contentId", streamUrl)
            .put("streamType", "BUFFERED")
            .put("contentType", contentType)
            .put("metadata", metadata)
        if (durationSecs != null && durationSecs > 0L) {
            media.put("duration", durationSecs.toDouble())
        }

        val loadPayload = JSONObject()
            .put("type", "LOAD")
            .put("requestId", requestId.getAndIncrement())
            .put("media", media)
            .put("autoplay", autoPlay)
            .put("currentTime", (startPositionMs.coerceAtLeast(0L) / 1000.0))

        synchronized(loadLock) {
            mediaSessionId = null
            sendJson(NS_MEDIA, tid, loadPayload)
            val deadline = System.currentTimeMillis() + 6_000L
            while (mediaSessionId == null && connected.get()) {
                val waitMs = deadline - System.currentTimeMillis()
                if (waitMs <= 0L) break
                loadLock.wait(waitMs)
            }
        }
    }

    fun play() {
        val tid = transportId ?: return
        val sid = mediaSessionId ?: return
        sendJson(
            NS_MEDIA,
            tid,
            JSONObject()
                .put("type", "PLAY")
                .put("mediaSessionId", sid)
                .put("requestId", requestId.getAndIncrement()),
        )
    }

    fun pause() {
        val tid = transportId ?: return
        val sid = mediaSessionId ?: return
        sendJson(
            NS_MEDIA,
            tid,
            JSONObject()
                .put("type", "PAUSE")
                .put("mediaSessionId", sid)
                .put("requestId", requestId.getAndIncrement()),
        )
    }

    fun seekTo(positionMs: Long) {
        val tid = transportId ?: return
        val sid = mediaSessionId ?: return
        sendJson(
            NS_MEDIA,
            tid,
            JSONObject()
                .put("type", "SEEK")
                .put("mediaSessionId", sid)
                .put("currentTime", positionMs.coerceAtLeast(0L) / 1000.0)
                .put("requestId", requestId.getAndIncrement()),
        )
    }

    fun setVolume(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        lastKnownVolume = clamped
        sendJson(
            NS_RECEIVER,
            RECEIVER_ID,
            JSONObject()
                .put("type", "SET_VOLUME")
                .put("volume", JSONObject().put("level", clamped.toDouble()))
                .put("requestId", requestId.getAndIncrement()),
        )
    }

    fun requestMediaStatus() {
        val tid = transportId ?: return
        if (!connected.get()) return
        runCatching {
            sendJson(
                NS_MEDIA,
                tid,
                JSONObject()
                    .put("type", "GET_STATUS")
                    .put("requestId", requestId.getAndIncrement()),
            )
        }
    }

    fun stopAppAndDisconnect() {
        val sid = appSessionId
        if (connected.get() && !sid.isNullOrBlank()) {
            runCatching {
                sendJson(
                    NS_RECEIVER,
                    RECEIVER_ID,
                    JSONObject()
                        .put("type", "STOP")
                        .put("sessionId", sid)
                        .put("requestId", requestId.getAndIncrement()),
                )
            }
        }
        disconnect()
    }

    fun disconnect() {
        val wasConnected = connected.getAndSet(false)
        heartbeatExec?.shutdownNow()
        heartbeatExec = null
        synchronized(writeLock) {
            runCatching { output?.close() }
            output = null
            runCatching { socket?.close() }
            socket = null
        }
        readerThread = null
        synchronized(launchLock) { launchLock.notifyAll() }
        synchronized(loadLock) { loadLock.notifyAll() }
        if (wasConnected) {
            transportId = null
            mediaSessionId = null
            appSessionId = null
        }
    }

    private fun readLoop(s: SSLSocket) {
        try {
            val input = DataInputStream(s.getInputStream())
            while (connected.get() && !s.isClosed) {
                val frameLen = try {
                    input.readInt()
                } catch (_: EOFException) {
                    break
                }
                if (frameLen <= 0 || frameLen > 1024 * 1024) break
                val frame = ByteArray(frameLen)
                input.readFully(frame)
                val msg = decodeCastMessage(frame) ?: continue
                handleIncoming(msg)
            }
        } catch (t: Throwable) {
            if (connected.get()) {
                Log.w(TAG, "CastV2 read loop ended: ${t.message}")
            }
        } finally {
            val unexpected = connected.getAndSet(false)
            synchronized(launchLock) { launchLock.notifyAll() }
            synchronized(loadLock) { loadLock.notifyAll() }
            if (unexpected) {
                onDisconnected?.invoke("Disconnected from Chromecast")
            }
        }
    }

    private fun handleIncoming(msg: DecodedCastMessage) {
        val payload = msg.payloadUtf8 ?: return
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return
        val type = json.optString("type")

        when (msg.namespace) {
            NS_HEARTBEAT -> {
                if (type == "PING") {
                    runCatching { sendJson(NS_HEARTBEAT, msg.sourceId, JSONObject().put("type", "PONG")) }
                }
            }
            NS_CONNECTION -> {
                if (type == "CLOSE" && msg.sourceId == transportId) {
                    transportId = null
                    mediaSessionId = null
                    onDisconnected?.invoke("TV closed the cast session")
                }
            }
            NS_RECEIVER -> {
                if (type == "RECEIVER_STATUS") {
                    val status = json.optJSONObject("status") ?: return
                    status.optJSONObject("volume")?.let { vol ->
                        if (vol.has("level")) {
                            lastKnownVolume = vol.optDouble("level", 1.0).toFloat().coerceIn(0f, 1f)
                            onStatusUpdate?.invoke(
                                RemoteMediaStatus(
                                    isPlaying = lastKnownState == "PLAYING",
                                    isBuffering = lastKnownState == "BUFFERING" || lastKnownState == "LOADING",
                                    positionMs = lastPositionMs,
                                    durationMs = lastDurationMs,
                                    volume = lastKnownVolume,
                                )
                            )
                        }
                    }
                    val apps = status.optJSONArray("applications")
                    if (apps != null) {
                        for (i in 0 until apps.length()) {
                            val app = apps.optJSONObject(i) ?: continue
                            if (app.optString("appId") == DEFAULT_MEDIA_RECEIVER_APP_ID) {
                                val tid = app.optString("transportId").takeIf { it.isNotBlank() }
                                val sid = app.optString("sessionId").takeIf { it.isNotBlank() }
                                if (tid != null) {
                                    transportId = tid
                                    appSessionId = sid
                                    synchronized(launchLock) { launchLock.notifyAll() }
                                }
                            }
                        }
                    }
                }
            }
            NS_MEDIA -> {
                if (type == "MEDIA_STATUS") {
                    val statuses = json.optJSONArray("status") ?: return
                    if (statuses.length() == 0) return
                    val st = statuses.optJSONObject(0) ?: return
                    val sid = st.optInt("mediaSessionId", -1)
                    if (sid > 0) {
                        mediaSessionId = sid
                        synchronized(loadLock) { loadLock.notifyAll() }
                    }
                    val playerState = st.optString("playerState", "IDLE")
                    lastKnownState = playerState
                    val idleReason = st.optString("idleReason").takeIf { it.isNotBlank() }
                    val posMs = (st.optDouble("currentTime", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                    val durMs = st.optJSONObject("media")?.optDouble("duration", 0.0)
                        ?.takeIf { it > 0.0 }
                        ?.let { (it * 1000.0).toLong() }
                        ?: lastDurationMs
                    lastPositionMs = posMs
                    lastDurationMs = durMs
                    onStatusUpdate?.invoke(
                        RemoteMediaStatus(
                            isPlaying = playerState == "PLAYING",
                            isBuffering = playerState == "BUFFERING" || playerState == "LOADING",
                            positionMs = posMs,
                            durationMs = durMs,
                            idleReason = idleReason,
                            volume = lastKnownVolume,
                        )
                    )
                }
            }
        }
    }

    private fun sendJson(namespace: String, destinationId: String, payload: JSONObject) {
        val frame = encodeCastMessage(
            sourceId = SENDER_ID,
            destinationId = destinationId,
            namespace = namespace,
            payloadUtf8 = payload.toString(),
        )
        synchronized(writeLock) {
            val out = output ?: throw IOException("CastV2 socket closed")
            out.writeInt(frame.size)
            out.write(frame)
            out.flush()
        }
    }

    companion object {
        private const val TAG = "ytm-rs-cast"
        const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
        private const val SENDER_ID = "sender-0"
        private const val RECEIVER_ID = "receiver-0"

        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"

        private const val MDNS_GROUP = "224.0.0.251"
        private const val MDNS_PORT = 5353
        private const val CAST_SERVICE = "_googlecast._tcp.local"

        internal data class DecodedCastMessage(
            val sourceId: String,
            val destinationId: String,
            val namespace: String,
            val payloadUtf8: String?,
        )

        internal fun encodeCastMessage(
            sourceId: String,
            destinationId: String,
            namespace: String,
            payloadUtf8: String,
        ): ByteArray {
            val out = ByteArrayOutputStream(payloadUtf8.length + 128)
            // field 1: protocol_version = CASTV2_1_0 (0), varint
            writeVarintTag(out, 1, 0)
            writeVarint(out, 0L)
            // field 2: source_id (string)
            writeStringField(out, 2, sourceId)
            // field 3: destination_id (string)
            writeStringField(out, 3, destinationId)
            // field 4: namespace (string)
            writeStringField(out, 4, namespace)
            // field 5: payload_type = STRING (0), varint
            writeVarintTag(out, 5, 0)
            writeVarint(out, 0L)
            // field 6: payload_utf8 (string)
            writeStringField(out, 6, payloadUtf8)
            return out.toByteArray()
        }

        internal fun decodeCastMessage(bytes: ByteArray): DecodedCastMessage? {
            var pos = 0
            var sourceId = ""
            var destinationId = ""
            var namespace = ""
            var payloadUtf8: String? = null
            while (pos < bytes.size) {
                val (tag, nextPos) = readVarint(bytes, pos) ?: return null
                pos = nextPos
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07).toInt()
                when (wireType) {
                    0 -> { // varint
                        val (_, p2) = readVarint(bytes, pos) ?: return null
                        pos = p2
                    }
                    2 -> { // length-delimited
                        val (len, p2) = readVarint(bytes, pos) ?: return null
                        pos = p2
                        val end = pos + len.toInt()
                        if (end > bytes.size) return null
                        val str = String(bytes, pos, len.toInt(), StandardCharsets.UTF_8)
                        when (fieldNum) {
                            2 -> sourceId = str
                            3 -> destinationId = str
                            4 -> namespace = str
                            6 -> payloadUtf8 = str
                        }
                        pos = end
                    }
                    else -> return null
                }
            }
            if (namespace.isEmpty()) return null
            return DecodedCastMessage(sourceId, destinationId, namespace, payloadUtf8)
        }

        private fun writeVarintTag(out: ByteArrayOutputStream, fieldNumber: Int, wireType: Int) {
            writeVarint(out, ((fieldNumber shl 3) or wireType).toLong())
        }

        private fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, value: String) {
            val data = value.toByteArray(StandardCharsets.UTF_8)
            writeVarintTag(out, fieldNumber, 2)
            writeVarint(out, data.size.toLong())
            out.write(data)
        }

        private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while ((v and 0x7FL.inv()) != 0L) {
                out.write(((v.toInt() and 0x7F) or 0x80))
                v = v ushr 7
            }
            out.write(v.toInt() and 0x7F)
        }

        private fun readVarint(bytes: ByteArray, start: Int): Pair<Long, Int>? {
            var result = 0L
            var shift = 0
            var pos = start
            while (pos < bytes.size && shift < 64) {
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result to pos
                shift += 7
            }
            return null
        }

        /**
         * Discovers Chromecast / Google TV / Android TV Cast receivers on the local LAN via mDNS.
         */
        fun discover(timeoutMs: Long = 4_000L, onFound: (CastDevice) -> Unit): List<CastDevice> {
            val devicesById = LinkedHashMap<String, CastDevice>()
            val hostByName = HashMap<String, String>()
            val portByInstance = HashMap<String, Int>()
            val targetByInstance = HashMap<String, String>()
            val txtByInstance = HashMap<String, Map<String, String>>()
            val senderIpByInstance = HashMap<String, String>()

            val group = InetAddress.getByName(MDNS_GROUP)
            val query = buildMdnsPtrQuery(CAST_SERVICE)
            var socket: MulticastSocket? = null
            try {
                socket = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(0))
                    soTimeout = 400
                    timeToLive = 255
                }
                runCatching {
                    @Suppress("DEPRECATION")
                    socket.joinGroup(group)
                }
                val packet = DatagramPacket(query, query.size, group, MDNS_PORT)
                socket.send(packet)
                val secondSendAt = System.currentTimeMillis() + 900L
                val thirdSendAt = System.currentTimeMillis() + 2_000L
                var sentSecond = false
                var sentThird = false
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(8192)

                while (System.currentTimeMillis() < deadline) {
                    val now = System.currentTimeMillis()
                    if (!sentSecond && now >= secondSendAt) {
                        runCatching { socket.send(packet) }
                        sentSecond = true
                    } else if (!sentThird && now >= thirdSendAt) {
                        runCatching { socket.send(packet) }
                        sentThird = true
                    }
                    try {
                        val resp = DatagramPacket(buf, buf.size)
                        socket.receive(resp)
                        val pktSender = resp.address.hostAddress
                        val prevCount = txtByInstance.size + portByInstance.size
                        parseMdnsPacket(
                            data = resp.data,
                            length = resp.length,
                            senderIp = pktSender,
                            hostByName = hostByName,
                            portByInstance = portByInstance,
                            targetByInstance = targetByInstance,
                            txtByInstance = txtByInstance,
                        )
                        if (!pktSender.isNullOrBlank() && (txtByInstance.size + portByInstance.size) > prevCount) {
                            for (inst in txtByInstance.keys) {
                                senderIpByInstance.putIfAbsent(inst, pktSender)
                            }
                            for (inst in portByInstance.keys) {
                                senderIpByInstance.putIfAbsent(inst, pktSender)
                            }
                        }
                        // Emit any newly complete devices (fall back to sender IP when A record arrives late).
                        val allInstances = (txtByInstance.keys + portByInstance.keys).distinct()
                        for (instance in allInstances) {
                            val txt = txtByInstance[instance].orEmpty()
                            val target = targetByInstance[instance]?.lowercase()
                            val ip = target?.let { hostByName[it] } ?: senderIpByInstance[instance] ?: continue
                            val port = portByInstance[instance] ?: 8009
                            val id = txt["id"]?.takeIf { it.isNotBlank() } ?: "$ip:$port"
                            val friendly = txt["fn"]?.takeIf { it.isNotBlank() }
                                ?: instance.substringBefore("._googlecast")
                            val model = txt["md"]?.takeIf { it.isNotBlank() }
                            if (!devicesById.containsKey(id)) {
                                val dev = CastDevice(
                                    id = "cast:$id",
                                    name = friendly,
                                    model = model,
                                    host = ip,
                                    port = port,
                                    protocol = CastProtocol.CHROMECAST,
                                )
                                devicesById[id] = dev
                                onFound(dev)
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Continue polling until deadline.
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "mDNS discovery error: ${t.message}")
            } finally {
                runCatching {
                    @Suppress("DEPRECATION")
                    socket?.leaveGroup(group)
                }
                runCatching { socket?.close() }
            }
            return devicesById.values.toList()
        }

        private fun buildMdnsPtrQuery(service: String): ByteArray {
            val out = ByteArrayOutputStream(64)
            // Header: ID=0, Flags=0, QDCOUNT=1, AN/NS/AR=0
            out.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            for (label in service.split('.')) {
                val bytes = label.toByteArray(StandardCharsets.UTF_8)
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0)
            // QTYPE = PTR (12)
            out.write(byteArrayOf(0, 12))
            // QCLASS = IN (1) | unicast response requested (0x8000)
            out.write(byteArrayOf(0x80.toByte(), 0x01))
            return out.toByteArray()
        }

        private fun parseMdnsPacket(
            data: ByteArray,
            length: Int,
            senderIp: String?,
            hostByName: MutableMap<String, String>,
            portByInstance: MutableMap<String, Int>,
            targetByInstance: MutableMap<String, String>,
            txtByInstance: MutableMap<String, Map<String, String>>,
        ) {
            if (length < 12) return
            val qdCount = readU16(data, 4)
            val anCount = readU16(data, 6)
            val nsCount = readU16(data, 8)
            val arCount = readU16(data, 10)
            var pos = 12

            repeat(qdCount) {
                val (_, next) = readDnsName(data, length, pos) ?: return
                pos = next + 4
                if (pos > length) return
            }

            val totalRecords = anCount + nsCount + arCount
            repeat(totalRecords) {
                val (name, next) = readDnsName(data, length, pos) ?: return
                if (next + 10 > length) return
                val type = readU16(data, next)
                val rdLength = readU16(data, next + 8)
                val rdStart = next + 10
                val rdEnd = rdStart + rdLength
                if (rdEnd > length) return

                when (type) {
                    1 -> { // A record (IPv4)
                        if (rdLength == 4) {
                            val ip = "${data[rdStart].toInt() and 0xFF}.${data[rdStart + 1].toInt() and 0xFF}." +
                                "${data[rdStart + 2].toInt() and 0xFF}.${data[rdStart + 3].toInt() and 0xFF}"
                            hostByName[name.lowercase()] = ip
                        }
                    }
                    16 -> { // TXT record
                        if (name.contains("_googlecast._tcp", ignoreCase = true)) {
                            val map = HashMap<String, String>()
                            var p = rdStart
                            while (p < rdEnd) {
                                val len = data[p++].toInt() and 0xFF
                                if (p + len > rdEnd) break
                                val entry = String(data, p, len, StandardCharsets.UTF_8)
                                p += len
                                val eq = entry.indexOf('=')
                                if (eq > 0) {
                                    map[entry.substring(0, eq)] = entry.substring(eq + 1)
                                }
                            }
                            if (map.isNotEmpty()) {
                                txtByInstance[name] = map
                                if (!senderIp.isNullOrBlank()) {
                                    val t = targetByInstance[name]?.lowercase()
                                    if (t != null && !hostByName.containsKey(t)) {
                                        hostByName[t] = senderIp
                                    }
                                }
                            }
                        }
                    }
                    33 -> { // SRV record
                        if (rdLength >= 6 && name.contains("_googlecast._tcp", ignoreCase = true)) {
                            val port = readU16(data, rdStart + 4)
                            val (target, _) = readDnsName(data, length, rdStart + 6) ?: return
                            portByInstance[name] = port
                            targetByInstance[name] = target
                        }
                    }
                }
                pos = rdEnd
            }
        }

        private fun readU16(data: ByteArray, offset: Int): Int {
            return ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
        }

        private fun readDnsName(data: ByteArray, length: Int, start: Int): Pair<String, Int>? {
            val labels = mutableListOf<String>()
            var pos = start
            var jumped = false
            var endPos = start
            var jumps = 0

            while (pos < length && jumps < 16) {
                val len = data[pos].toInt() and 0xFF
                if (len == 0) {
                    if (!jumped) endPos = pos + 1
                    break
                }
                if ((len and 0xC0) == 0xC0) {
                    if (pos + 1 >= length) return null
                    val ptr = ((len and 0x3F) shl 8) or (data[pos + 1].toInt() and 0xFF)
                    if (!jumped) endPos = pos + 2
                    pos = ptr
                    jumped = true
                    jumps++
                } else {
                    pos++
                    if (pos + len > length) return null
                    labels += String(data, pos, len, StandardCharsets.UTF_8)
                    pos += len
                    if (!jumped) endPos = pos
                }
            }
            return labels.joinToString(".") to endPos
        }
    }
}
