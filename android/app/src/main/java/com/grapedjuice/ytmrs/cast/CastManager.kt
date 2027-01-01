package com.grapedjuice.ytmrs.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import java.nio.charset.StandardCharsets
import com.grapedjuice.ytmrs.highResArtworkUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.ytm_android_bindings.TrackItem

/**
 * Coordinates local LAN audio serving, dual-protocol discovery (Chromecast CastV2 + DLNA/UPnP),
 * active remote playback state, volume control, and automatic track-end advancement.
 */
class CastManager(
    context: Context,
    private val onRemoteTrackFinished: () -> Unit = {},
    private val onDisconnected: (lastPositionMs: Long) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mediaServer = LocalCastMediaServer(appContext)
    private val castV2 = CastV2Client()

    private val _state = MutableStateFlow(CastState())
    val state: StateFlow<CastState> = _state.asStateFlow()

    private var scanJob: Job? = null
    private var pollJob: Job? = null
    private var activeLoadJob: Job? = null
    private var sawPlayingForTrack = false
    private var loadStartedAtMs = 0L

    init {
        castV2.onStatusUpdate = { st ->
            var shouldAdvance = false
            _state.update { cur ->
                if (cur.connectedDevice?.protocol != CastProtocol.CHROMECAST) return@update cur
                if (st.isPlaying) sawPlayingForTrack = true
                val finished = sawPlayingForTrack &&
                    !st.isPlaying &&
                    !st.isBuffering &&
                    st.idleReason == "FINISHED" &&
                    System.currentTimeMillis() - loadStartedAtMs > 2_500L
                if (finished) {
                    sawPlayingForTrack = false
                    shouldAdvance = true
                }
                cur.copy(
                    isRemotePlaying = st.isPlaying,
                    isRemoteBuffering = st.isBuffering,
                    remotePositionMs = st.positionMs,
                    remoteDurationMs = if (st.durationMs > 0L) st.durationMs else cur.remoteDurationMs,
                    volume = st.volume ?: cur.volume,
                )
            }
            if (shouldAdvance) {
                scope.launch(Dispatchers.Main) { onRemoteTrackFinished() }
            }
        }
        castV2.onDisconnected = { reason ->
            val lastPos = _state.value.remotePositionMs
            pollJob?.cancel()
            pollJob = null
            mediaServer.stop()
            _state.update {
                it.copy(
                    connectedDevice = null,
                    isConnecting = false,
                    isRemotePlaying = false,
                    isRemoteBuffering = false,
                    activeTrackId = null,
                    error = reason,
                )
            }
            scope.launch(Dispatchers.Main) { onDisconnected(lastPos) }
        }
    }

    fun openSheet() {
        _state.update { it.copy(showSheet = true, error = null) }
        startDiscovery()
    }

    fun dismissSheet() {
        _state.update { it.copy(showSheet = false) }
        scanJob?.cancel()
        scanJob = null
    }

    fun startDiscovery() {
        scanJob?.cancel()
        val existingDevices = _state.value.devices.toMutableList()
        val seenIds = existingDevices.map { it.id }.toMutableSet()

        scanJob = scope.launch {
            _state.update { it.copy(isScanning = true, error = null) }
            val multicastLock = acquireMulticastLock()
            try {
                val lanIp = CastNetworkUtils.getLocalLanIpv4(appContext)
                if (lanIp == null) {
                    _state.update {
                        it.copy(
                            isScanning = false,
                            error = "Connect to the same Wi-Fi network as your TV to cast.",
                        )
                    }
                    return@launch
                }

                val addDevice: (CastDevice) -> Unit = { dev ->
                    synchronized(seenIds) {
                        if (seenIds.add(dev.id)) {
                            existingDevices.add(dev)
                            _state.update {
                                it.copy(
                                    devices = existingDevices.sortedWith(
                                        compareBy<CastDevice> { d -> d.protocol.ordinal }.thenBy { d -> d.name.lowercase() }
                                    )
                                )
                            }
                        }
                    }
                }

                coroutineScope {
                    launch {
                        discoverViaNsd(timeoutMs = 4_200L, onFound = addDevice)
                    }
                    launch {
                        CastV2Client.discover(timeoutMs = 4_200L, onFound = addDevice)
                    }
                    launch {
                        DlnaClient.discover(timeoutMs = 4_200L, onFound = addDevice)
                    }
                }
            } finally {
                runCatching {
                    if (multicastLock?.isHeld == true) multicastLock.release()
                }
                _state.update { it.copy(isScanning = false) }
            }
        }
    }

    fun connectAndCast(
        device: CastDevice,
        track: TrackItem?,
        positionMs: Long,
        autoPlay: Boolean = true,
    ) {
        scope.launch {
            _state.update { it.copy(isConnecting = true, error = null) }
            try {
                // Stop previous session if switching TVs.
                stopActiveProtocolOnly()
                mediaServer.start()

                when (device.protocol) {
                    CastProtocol.CHROMECAST -> {
                        castV2.connect(device)
                    }
                    CastProtocol.DLNA -> {
                        // DLNA is stateless HTTP/SOAP; loading a track verifies reachability.
                    }
                }

                _state.update {
                    it.copy(
                        connectedDevice = device,
                        isConnecting = false,
                        isRemotePlaying = false,
                        remotePositionMs = positionMs.coerceAtLeast(0L),
                        error = null,
                    )
                }
                startStatusPolling()
                if (track != null) {
                    loadTrackInternal(device, track, positionMs, autoPlay)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to connect to ${device.name}: ${t.message}", t)
                mediaServer.stop()
                _state.update {
                    it.copy(
                        connectedDevice = null,
                        isConnecting = false,
                        isRemotePlaying = false,
                        error = "Could not connect to ${device.name}: ${t.message ?: t.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    fun loadTrack(track: TrackItem, startPositionMs: Long = 0L, autoPlay: Boolean = true) {
        val device = _state.value.connectedDevice ?: return
        activeLoadJob?.cancel()
        activeLoadJob = scope.launch {
            loadTrackInternal(device, track, startPositionMs, autoPlay)
        }
    }

    private suspend fun loadTrackInternal(
        device: CastDevice,
        track: TrackItem,
        startPositionMs: Long,
        autoPlay: Boolean,
    ) {
        withContext(Dispatchers.IO) {
            sawPlayingForTrack = false
            loadStartedAtMs = System.currentTimeMillis()
            _state.update {
                it.copy(
                    isRemoteBuffering = true,
                    activeTrackId = track.id,
                    remotePositionMs = startPositionMs.coerceAtLeast(0L),
                    remoteDurationMs = (track.durationSecs?.toLong() ?: 0L) * 1000L,
                    error = null,
                )
            }
            try {
                val url = mediaServer.buildTrackUrl(track.id)
                    ?: throw IllegalStateException("Phone is not connected to a local Wi-Fi network")
                val mime = mediaServer.resolveMimeType(track.id)
                val artwork = highResArtworkUrl(track.thumbnailUrl, 1200) ?: track.thumbnailUrl
                val durSecs = track.durationSecs?.toLong()?.takeIf { it > 0L }

                when (device.protocol) {
                    CastProtocol.CHROMECAST -> {
                        castV2.loadMedia(
                            streamUrl = url,
                            contentType = mime,
                            title = track.title,
                            artist = track.artists,
                            album = track.album,
                            artworkUrl = artwork,
                            durationSecs = durSecs,
                            startPositionMs = startPositionMs,
                            autoPlay = autoPlay,
                        )
                    }
                    CastProtocol.DLNA -> {
                        DlnaClient.loadAndPlay(
                            device = device,
                            streamUrl = url,
                            contentType = mime,
                            title = track.title,
                            artist = track.artists,
                            album = track.album,
                            artworkUrl = artwork,
                            durationSecs = durSecs,
                        )
                        if (startPositionMs > 1_500L) {
                            delay(500L)
                            runCatching { DlnaClient.seekTo(device, startPositionMs) }
                        }
                    }
                }
                _state.update {
                    it.copy(
                        isRemotePlaying = autoPlay,
                        isRemoteBuffering = false,
                    )
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to load track on ${device.name}: ${t.message}", t)
                _state.update {
                    it.copy(
                        isRemoteBuffering = false,
                        error = "Cast failed: ${t.message ?: t.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    fun togglePlayPause() {
        val cur = _state.value
        val device = cur.connectedDevice ?: return
        val shouldPlay = !cur.isRemotePlaying
        scope.launch {
            runCatching {
                when (device.protocol) {
                    CastProtocol.CHROMECAST -> if (shouldPlay) castV2.play() else castV2.pause()
                    CastProtocol.DLNA -> if (shouldPlay) DlnaClient.play(device) else DlnaClient.pause(device)
                }
            }
            _state.update { it.copy(isRemotePlaying = shouldPlay) }
        }
    }

    fun seekTo(positionMs: Long) {
        val device = _state.value.connectedDevice ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        _state.update { it.copy(remotePositionMs = clamped) }
        scope.launch {
            runCatching {
                when (device.protocol) {
                    CastProtocol.CHROMECAST -> castV2.seekTo(clamped)
                    CastProtocol.DLNA -> DlnaClient.seekTo(device, clamped)
                }
            }
        }
    }

    fun setVolume(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        _state.update { it.copy(volume = clamped) }
        val device = _state.value.connectedDevice ?: return
        scope.launch {
            runCatching {
                when (device.protocol) {
                    CastProtocol.CHROMECAST -> castV2.setVolume(clamped)
                    CastProtocol.DLNA -> DlnaClient.setVolume(device, clamped)
                }
            }
        }
    }

    fun disconnect(notifyResume: Boolean = true) {
        val lastPos = _state.value.remotePositionMs
        pollJob?.cancel()
        pollJob = null
        activeLoadJob?.cancel()
        activeLoadJob = null
        scope.launch {
            stopActiveProtocolOnly()
            mediaServer.stop()
            _state.update {
                it.copy(
                    connectedDevice = null,
                    isConnecting = false,
                    isRemotePlaying = false,
                    isRemoteBuffering = false,
                    activeTrackId = null,
                    error = null,
                )
            }
            if (notifyResume) {
                withContext(Dispatchers.Main) { onDisconnected(lastPos) }
            }
        }
    }

    fun release() {
        scanJob?.cancel()
        pollJob?.cancel()
        activeLoadJob?.cancel()
        castV2.onDisconnected = null
        castV2.onStatusUpdate = null
        stopActiveProtocolOnly()
        mediaServer.stop()
        scope.cancel()
    }

    private fun stopActiveProtocolOnly() {
        val dev = _state.value.connectedDevice
        if (dev?.protocol == CastProtocol.DLNA) {
            DlnaClient.stop(dev)
        }
        castV2.stopAppAndDisconnect()
    }

    private fun startStatusPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                delay(1_000L)
                val device = _state.value.connectedDevice ?: break
                when (device.protocol) {
                    CastProtocol.CHROMECAST -> {
                        castV2.requestMediaStatus()
                    }
                    CastProtocol.DLNA -> {
                        val status = DlnaClient.queryStatus(device) ?: continue
                        var shouldAdvance = false
                        _state.update { cur ->
                            if (status.isPlaying) sawPlayingForTrack = true
                            val finished = sawPlayingForTrack &&
                                status.transportState == "STOPPED" &&
                                System.currentTimeMillis() - loadStartedAtMs > 4_000L
                            if (finished) {
                                sawPlayingForTrack = false
                                shouldAdvance = true
                            }
                            cur.copy(
                                isRemotePlaying = status.isPlaying,
                                isRemoteBuffering = status.isBuffering,
                                remotePositionMs = if (status.positionMs > 0L) status.positionMs else cur.remotePositionMs,
                                remoteDurationMs = if (status.durationMs > 0L) status.durationMs else cur.remoteDurationMs,
                            )
                        }
                        if (shouldAdvance) {
                            withContext(Dispatchers.Main) { onRemoteTrackFinished() }
                        }
                    }
                }
            }
        }
    }

    private suspend fun discoverViaNsd(timeoutMs: Long, onFound: (CastDevice) -> Unit) {
        val nsd = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val resolveQueue = java.util.concurrent.ConcurrentLinkedQueue<NsdServiceInfo>()
        val resolving = java.util.concurrent.atomic.AtomicBoolean(false)

        fun drainNext() {
            if (!resolving.compareAndSet(false, true)) return
            val info = resolveQueue.poll()
            if (info == null) {
                resolving.set(false)
                return
            }
            @Suppress("DEPRECATION")
            runCatching {
                nsd.resolveService(
                    info,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            resolving.set(false)
                            drainNext()
                        }

                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            runCatching {
                                @Suppress("DEPRECATION")
                                val host = resolved.host?.hostAddress ?: return@runCatching
                                val port = if (resolved.port > 0) resolved.port else 8009
                                val attrs = resolved.attributes
                                fun attr(key: String): String? =
                                    attrs[key]?.let { String(it, StandardCharsets.UTF_8) }?.takeIf { it.isNotBlank() }
                                val id = attr("id") ?: "$host:$port"
                                val name = attr("fn") ?: resolved.serviceName
                                val model = attr("md")
                                onFound(
                                    CastDevice(
                                        id = "cast:$id",
                                        name = name,
                                        model = model,
                                        host = host,
                                        port = port,
                                        protocol = CastProtocol.CHROMECAST,
                                    )
                                )
                            }
                            resolving.set(false)
                            drainNext()
                        }
                    },
                )
            }.onFailure {
                resolving.set(false)
                drainNext()
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.contains("_googlecast._tcp", ignoreCase = true)) {
                    resolveQueue.offer(serviceInfo)
                    drainNext()
                }
            }
        }

        runCatching {
            nsd.discoverServices("_googlecast._tcp.", NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            try {
                delay(timeoutMs)
            } finally {
                runCatching { nsd.stopServiceDiscovery(discoveryListener) }
            }
        }.onFailure {
            Log.w(TAG, "NsdManager discovery error: ${it.message}")
        }
    }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? {
        return runCatching {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
            wm.createMulticastLock("ytmrs_cast_discovery").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "ytm-rs-cast"
    }
}
