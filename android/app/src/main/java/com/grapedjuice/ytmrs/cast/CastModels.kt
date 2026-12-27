package com.grapedjuice.ytmrs.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

enum class CastProtocol(val label: String) {
    CHROMECAST("Chromecast"),
    DLNA("DLNA"),
}

data class CastDevice(
    val id: String,
    val name: String,
    val model: String? = null,
    val host: String,
    val port: Int,
    val protocol: CastProtocol,
    val controlUrl: String? = null,
    val renderingControlUrl: String? = null,
    val avTransportServiceType: String = "urn:schemas-upnp-org:service:AVTransport:1",
    val renderingControlServiceType: String = "urn:schemas-upnp-org:service:RenderingControl:1",
)

data class CastState(
    val showSheet: Boolean = false,
    val isScanning: Boolean = false,
    val devices: List<CastDevice> = emptyList(),
    val connectedDevice: CastDevice? = null,
    val isConnecting: Boolean = false,
    val isRemotePlaying: Boolean = false,
    val isRemoteBuffering: Boolean = false,
    val remotePositionMs: Long = 0L,
    val remoteDurationMs: Long = 0L,
    val volume: Float = 1.0f,
    val error: String? = null,
    val activeTrackId: String? = null,
) {
    val isCasting: Boolean get() = connectedDevice != null
}

internal object CastNetworkUtils {
    /**
     * Returns the phone's best non-loopback IPv4 address on the local Wi-Fi / LAN interface
     * so smart TVs on the same network can reach [LocalCastMediaServer].
     */
    fun getLocalLanIpv4(context: Context): String? {
        // First try active network LinkProperties (most reliable on modern Android).
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = network?.let { cm.getNetworkCapabilities(it) }
            if (caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            ) {
                val props = cm.getLinkProperties(network)
                val v4 = props?.linkAddresses
                    ?.mapNotNull { it.address as? Inet4Address }
                    ?.firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                if (v4 != null) return v4.hostAddress
            }
        }
        // Fallback: enumerate network interfaces preferring wlan / eth.
        return runCatching {
            val candidates = mutableListOf<Pair<Int, String>>()
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val n = iface.name.lowercase()
                val score = when {
                    n.startsWith("wlan") -> 100
                    n.startsWith("eth") -> 90
                    n.startsWith("ap") -> 80
                    n.startsWith("en") -> 70
                    n.contains("rmnet") || n.contains("ccmni") || n.contains("tun") || n.contains("p2p") -> -10
                    else -> 10
                }
                if (score < 0) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        candidates += score to (addr.hostAddress ?: continue)
                    }
                }
            }
            candidates.maxByOrNull { it.first }?.second
        }.getOrNull()
    }

    fun formatDlnaTime(ms: Long): String {
        val totalSecs = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSecs / 3600L
        val mins = (totalSecs % 3600L) / 60L
        val secs = totalSecs % 60L
        return "%02d:%02d:%02d".format(hours, mins, secs)
    }

    fun parseDlnaTimeMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val clean = raw.trim().substringBefore('.')
        val parts = clean.split(':')
        if (parts.size != 3) return 0L
        val h = parts[0].toLongOrNull() ?: return 0L
        val m = parts[1].toLongOrNull() ?: return 0L
        val s = parts[2].toLongOrNull() ?: return 0L
        return (h * 3600L + m * 60L + s) * 1000L
    }

    fun escapeXml(text: String): String {
        return buildString(text.length + 16) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(ch)
                }
            }
        }
    }
}
