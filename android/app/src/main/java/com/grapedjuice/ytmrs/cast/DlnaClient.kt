package com.grapedjuice.ytmrs.cast

import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin DLNA / UPnP MediaRenderer discovery & SOAP control client.
 *
 * Uses raw HTTP/1.1 over [Socket] for local LAN SOAP requests so the app keeps its strict
 * `usesCleartextTraffic="false"` policy for all internet traffic.
 */
internal object DlnaClient {
    private const val TAG = "ytm-rs-cast"
    private const val SSDP_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900

    data class DlnaStatus(
        val isPlaying: Boolean,
        val isBuffering: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val transportState: String,
    )

    fun discover(timeoutMs: Long = 3_500L, onFound: (CastDevice) -> Unit): List<CastDevice> {
        val seenLocations = HashSet<String>()
        val devices = LinkedHashMap<String, CastDevice>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                soTimeout = 400
            }
            val targets = listOf(
                "urn:schemas-upnp-org:service:AVTransport:1",
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                "ssdp:all",
            )
            val group = InetAddress.getByName(SSDP_ADDR)
            for (st in targets) {
                val msg = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: $SSDP_ADDR:$SSDP_PORT\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: $st\r\n\r\n")
                }.toByteArray(StandardCharsets.US_ASCII)
                runCatching { socket.send(DatagramPacket(msg, msg.size, group, SSDP_PORT)) }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    socket.receive(pkt)
                    val text = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8)
                    val location = parseHeader(text, "LOCATION") ?: continue
                    if (!seenLocations.add(location)) continue
                    val device = runCatching { fetchDeviceDescription(location) }.getOrNull() ?: continue
                    if (!devices.containsKey(device.id)) {
                        devices[device.id] = device
                        onFound(device)
                    }
                } catch (_: SocketTimeoutException) {
                    // Keep listening until deadline.
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "SSDP discovery error: ${t.message}")
        } finally {
            runCatching { socket?.close() }
        }
        return devices.values.toList()
    }

    private fun fetchDeviceDescription(locationUrl: String): CastDevice? {
        val resp = rawHttpRequest(method = "GET", url = locationUrl, headers = emptyMap(), body = null, timeoutMs = 3_000)
        if (resp.code !in 200..299 || resp.body.isBlank()) return null
        val xml = resp.body
        val friendlyName = extractXmlTag(xml, "friendlyName")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val model = extractXmlTag(xml, "modelName")?.trim()?.takeIf { it.isNotBlank() }
        val udn = extractXmlTag(xml, "UDN")?.trim()?.takeIf { it.isNotBlank() }

        val avControl = findServiceControlUrl(xml, "AVTransport") ?: return null
        val avType = findServiceType(xml, "AVTransport") ?: "urn:schemas-upnp-org:service:AVTransport:1"
        val rcControl = findServiceControlUrl(xml, "RenderingControl")
        val rcType = findServiceType(xml, "RenderingControl") ?: "urn:schemas-upnp-org:service:RenderingControl:1"

        val baseUri = URI(locationUrl)
        val resolvedAvUrl = resolveUrl(baseUri, avControl)
        val resolvedRcUrl = rcControl?.let { resolveUrl(baseUri, it) }
        val host = baseUri.host ?: return null
        val port = if (baseUri.port > 0) baseUri.port else 80

        return CastDevice(
            id = "dlna:${udn ?: locationUrl}",
            name = friendlyName,
            model = model,
            host = host,
            port = port,
            protocol = CastProtocol.DLNA,
            controlUrl = resolvedAvUrl,
            renderingControlUrl = resolvedRcUrl,
            avTransportServiceType = avType,
            renderingControlServiceType = rcType,
        )
    }

    fun loadAndPlay(
        device: CastDevice,
        streamUrl: String,
        contentType: String,
        title: String,
        artist: String,
        album: String?,
        artworkUrl: String?,
        durationSecs: Long?,
    ) {
        val controlUrl = device.controlUrl ?: throw IOException("DLNA device missing AVTransport controlURL")
        val safeTitle = CastNetworkUtils.escapeXml(title)
        val safeArtist = CastNetworkUtils.escapeXml(artist)
        val safeAlbum = album?.let(CastNetworkUtils::escapeXml).orEmpty()
        val safeUrl = CastNetworkUtils.escapeXml(streamUrl)
        val safeArt = artworkUrl?.let(CastNetworkUtils::escapeXml)
        val durationAttr = durationSecs?.takeIf { it > 0L }?.let {
            " duration=\"${CastNetworkUtils.formatDlnaTime(it * 1000L)}\""
        }.orEmpty()

        val didl = buildString {
            append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" ")
            append("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
            append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">")
            append("<item id=\"0\" parentID=\"-1\" restricted=\"1\">")
            append("<dc:title>").append(safeTitle).append("</dc:title>")
            append("<dc:creator>").append(safeArtist).append("</dc:creator>")
            append("<upnp:artist>").append(safeArtist).append("</upnp:artist>")
            if (safeAlbum.isNotBlank()) {
                append("<upnp:album>").append(safeAlbum).append("</upnp:album>")
            }
            if (!safeArt.isNullOrBlank()) {
                append("<upnp:albumArtURI>").append(safeArt).append("</upnp:albumArtURI>")
            }
            append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
            append("<res protocolInfo=\"http-get:*:").append(contentType).append(":*\"").append(durationAttr).append(">")
            append(safeUrl)
            append("</res>")
            append("</item></DIDL-Lite>")
        }

        val setUriBody = buildString {
            append("<InstanceID>0</InstanceID>")
            append("<CurrentURI>").append(safeUrl).append("</CurrentURI>")
            append("<CurrentURIMetaData>").append(CastNetworkUtils.escapeXml(didl)).append("</CurrentURIMetaData>")
        }
        sendSoap(controlUrl, device.avTransportServiceType, "SetAVTransportURI", setUriBody)
        play(device)
    }

    fun play(device: CastDevice) {
        val controlUrl = device.controlUrl ?: return
        sendSoap(
            controlUrl,
            device.avTransportServiceType,
            "Play",
            "<InstanceID>0</InstanceID><Speed>1</Speed>",
        )
    }

    fun pause(device: CastDevice) {
        val controlUrl = device.controlUrl ?: return
        sendSoap(
            controlUrl,
            device.avTransportServiceType,
            "Pause",
            "<InstanceID>0</InstanceID>",
        )
    }

    fun stop(device: CastDevice) {
        val controlUrl = device.controlUrl ?: return
        runCatching {
            sendSoap(
                controlUrl,
                device.avTransportServiceType,
                "Stop",
                "<InstanceID>0</InstanceID>",
            )
        }
    }

    fun seekTo(device: CastDevice, positionMs: Long) {
        val controlUrl = device.controlUrl ?: return
        val target = CastNetworkUtils.formatDlnaTime(positionMs)
        sendSoap(
            controlUrl,
            device.avTransportServiceType,
            "Seek",
            "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$target</Target>",
        )
    }

    fun setVolume(device: CastDevice, level: Float) {
        val rcUrl = device.renderingControlUrl ?: return
        val volInt = (level.coerceIn(0f, 1f) * 100f).toInt().coerceIn(0, 100)
        runCatching {
            sendSoap(
                rcUrl,
                device.renderingControlServiceType,
                "SetVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$volInt</DesiredVolume>",
            )
        }
    }

    fun queryStatus(device: CastDevice): DlnaStatus? {
        val controlUrl = device.controlUrl ?: return null
        val transportResp = runCatching {
            sendSoap(
                controlUrl,
                device.avTransportServiceType,
                "GetTransportInfo",
                "<InstanceID>0</InstanceID>",
            )
        }.getOrNull() ?: return null
        val state = extractXmlTag(transportResp, "CurrentTransportState")?.uppercase().orEmpty()

        val posResp = runCatching {
            sendSoap(
                controlUrl,
                device.avTransportServiceType,
                "GetPositionInfo",
                "<InstanceID>0</InstanceID>",
            )
        }.getOrNull().orEmpty()
        val relTime = extractXmlTag(posResp, "RelTime")
        val trackDuration = extractXmlTag(posResp, "TrackDuration")

        return DlnaStatus(
            isPlaying = state == "PLAYING",
            isBuffering = state == "TRANSITIONING",
            positionMs = CastNetworkUtils.parseDlnaTimeMs(relTime),
            durationMs = CastNetworkUtils.parseDlnaTimeMs(trackDuration),
            transportState = state,
        )
    }

    private fun sendSoap(url: String, serviceType: String, action: String, innerXml: String): String {
        val envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
            "<s:Body><u:$action xmlns:u=\"$serviceType\">$innerXml</u:$action></s:Body>" +
            "</s:Envelope>"
        val resp = rawHttpRequest(
            method = "POST",
            url = url,
            headers = mapOf(
                "Content-Type" to "text/xml; charset=\"utf-8\"",
                "SOAPAction" to "\"$serviceType#$action\"",
            ),
            body = envelope.toByteArray(StandardCharsets.UTF_8),
            timeoutMs = 5_000,
        )
        if (resp.code !in 200..299) {
            throw IOException("DLNA SOAP $action failed: HTTP ${resp.code}")
        }
        return resp.body
    }

    private data class RawHttpResponse(val code: Int, val body: String)

    private fun rawHttpRequest(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        timeoutMs: Int,
    ): RawHttpResponse {
        val uri = URI(url)
        val host = uri.host ?: throw IOException("Missing host in $url")
        val port = if (uri.port > 0) uri.port else 80
        val path = buildString {
            append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
            if (!uri.rawQuery.isNullOrEmpty()) append('?').append(uri.rawQuery)
        }
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream()
            val req = buildString {
                append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(host).append(':').append(port).append("\r\n")
                append("Connection: close\r\n")
                headers.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
                if (body != null) {
                    append("Content-Length: ").append(body.size).append("\r\n")
                }
                append("\r\n")
            }
            out.write(req.toByteArray(StandardCharsets.US_ASCII))
            if (body != null) out.write(body)
            out.flush()

            val input = BufferedInputStream(s.getInputStream())
            val all = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                all.write(buf, 0, n)
                if (all.size() > 512 * 1024) break
            }
            val rawText = all.toString(StandardCharsets.UTF_8.name())
            val sep = rawText.indexOf("\r\n\r\n")
            val head = if (sep >= 0) rawText.substring(0, sep) else rawText
            val bodyText = if (sep >= 0) rawText.substring(sep + 4) else ""
            val firstLine = head.lineSequence().firstOrNull().orEmpty()
            val code = firstLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            return RawHttpResponse(code, bodyText)
        }
    }

    private fun parseHeader(raw: String, name: String): String? {
        for (line in raw.lineSequence()) {
            val idx = line.indexOf(':')
            if (idx > 0 && line.substring(0, idx).trim().equals(name, ignoreCase = true)) {
                return line.substring(idx + 1).trim()
            }
        }
        return null
    }

    private fun resolveUrl(base: URI, relative: String): String {
        val trimmed = relative.trim()
        return runCatching { base.resolve(trimmed).toString() }.getOrDefault(trimmed)
    }

    internal fun findServiceControlUrl(xml: String, serviceKeyword: String): String? {
        val serviceRegex = Regex("<service\\b[^>]*>([\\s\\S]*?)</service>", RegexOption.IGNORE_CASE)
        for (match in serviceRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val type = extractXmlTag(block, "serviceType") ?: continue
            if (type.contains(serviceKeyword, ignoreCase = true)) {
                return extractXmlTag(block, "controlURL")?.trim()?.takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private fun findServiceType(xml: String, serviceKeyword: String): String? {
        val serviceRegex = Regex("<service\\b[^>]*>([\\s\\S]*?)</service>", RegexOption.IGNORE_CASE)
        for (match in serviceRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val type = extractXmlTag(block, "serviceType")?.trim() ?: continue
            if (type.contains(serviceKeyword, ignoreCase = true)) {
                return type
            }
        }
        return null
    }

    internal fun extractXmlTag(xml: String, tag: String): String? {
        val regex = Regex("<(?:[a-zA-Z0-9_-]+:)?$tag\\b[^>]*>([\\s\\S]*?)</(?:[a-zA-Z0-9_-]+:)?$tag>", RegexOption.IGNORE_CASE)
        return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
    }
}
