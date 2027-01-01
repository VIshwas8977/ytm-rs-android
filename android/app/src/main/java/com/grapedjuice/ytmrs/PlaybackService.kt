package com.grapedjuice.ytmrs

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.os.bundleOf
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.google.common.util.concurrent.ListenableFuture
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import uniffi.ytm_android_bindings.TrackItem
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class StreamRequestHeaders(
    val userAgent: String,
    val headers: Map<String, String>,
)

/**
 * In-process lookup so PlaybackService's OkHttpDataSource attaches the exact per-stream
 * User-Agent and HTTP headers resolved by ytm-core without serializing sensitive values.
 */
internal object StreamHeaderRegistry {
    private const val MAX_ENTRIES = 64
    private val lock = Any()
    private val map = object : LinkedHashMap<String, StreamRequestHeaders>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StreamRequestHeaders>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    fun put(url: String, userAgent: String, headers: Map<String, String>) {
        synchronized(lock) {
            map[url] = StreamRequestHeaders(userAgent = userAgent, headers = headers.toMap())
        }
    }

    fun get(url: String): StreamRequestHeaders? {
        synchronized(lock) {
            return map[url]
        }
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
        }
    }
}

/**
 * Optional skip hook supplied by the active ViewModel before a full multi-track Queue (Task C)
 * exists, allowing notification/lock-screen Next and Previous buttons to cycle search results.
 */
internal object PlaybackSkipBridge {
    @Volatile
    var onSkipRequested: ((Int) -> Unit)? = null
}

internal object TrackMediaMapper {
    const val EXTRA_MIME_TYPE = "com.grapedjuice.ytmrs.MIME_TYPE"
    private const val EXTRA_TRACK_ID = "com.grapedjuice.ytmrs.TRACK_ID"
    private const val EXTRA_ARTIST_ID = "com.grapedjuice.ytmrs.ARTIST_ID"
    private const val EXTRA_ALBUM = "com.grapedjuice.ytmrs.ALBUM"
    private const val EXTRA_ALBUM_ID = "com.grapedjuice.ytmrs.ALBUM_ID"
    private const val EXTRA_DURATION_SECS = "com.grapedjuice.ytmrs.DURATION_SECS"
    private const val EXTRA_THUMB_URL = "com.grapedjuice.ytmrs.THUMB_URL"
    private const val EXTRA_IS_EXPLICIT = "com.grapedjuice.ytmrs.IS_EXPLICIT"
    private const val EXTRA_IS_VIDEO = "com.grapedjuice.ytmrs.IS_VIDEO"
    const val YTMRS_SCHEME = "ytmrs"
    const val YTMRS_TRACK_HOST = "track"

    private fun buildMetadata(track: TrackItem): MediaMetadata {
        val highResThumb = highResArtworkUrl(track.thumbnailUrl, 544) ?: track.thumbnailUrl
        val metaExtras = bundleOf(
            EXTRA_TRACK_ID to track.id,
            EXTRA_ARTIST_ID to track.artistId,
            EXTRA_ALBUM to track.album,
            EXTRA_ALBUM_ID to track.albumId,
            EXTRA_DURATION_SECS to (track.durationSecs?.toInt() ?: -1),
            EXTRA_THUMB_URL to track.thumbnailUrl,
            EXTRA_IS_EXPLICIT to track.isExplicit,
            EXTRA_IS_VIDEO to track.isVideo,
        )
        return MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artists)
            .setAlbumTitle(track.album)
            .setArtworkUri(highResThumb?.let(android.net.Uri::parse))
            .setExtras(metaExtras)
            .build()
    }

    fun buildQueuedMediaItem(track: TrackItem): MediaItem {
        val placeholderUri = android.net.Uri.Builder()
            .scheme(YTMRS_SCHEME)
            .authority(YTMRS_TRACK_HOST)
            .appendPath(track.id)
            .build()
        val requestMetadata = MediaItem.RequestMetadata.Builder()
            .setMediaUri(placeholderUri)
            .build()
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(placeholderUri)
            .setMediaMetadata(buildMetadata(track))
            .setRequestMetadata(requestMetadata)
            .build()
    }

    fun buildMediaItem(
        track: TrackItem,
        streamUrl: String,
        mimeType: String,
    ): MediaItem {
        val reqExtras = bundleOf(EXTRA_MIME_TYPE to mimeType)
        val requestMetadata = MediaItem.RequestMetadata.Builder()
            .setMediaUri(android.net.Uri.parse(streamUrl))
            .setExtras(reqExtras)
            .build()
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(streamUrl)
            .setMimeType(mimeType)
            .setMediaMetadata(buildMetadata(track))
            .setRequestMetadata(requestMetadata)
            .build()
    }

    fun toTrackItem(mediaItem: MediaItem?): TrackItem? {
        if (mediaItem == null || mediaItem.mediaId.isBlank()) return null
        val meta = mediaItem.mediaMetadata
        val extras: Bundle? = meta.extras
        val durationRaw = extras?.getInt(EXTRA_DURATION_SECS, -1) ?: -1
        return TrackItem(
            id = extras?.getString(EXTRA_TRACK_ID) ?: mediaItem.mediaId,
            title = meta.title?.toString().orEmpty(),
            artists = meta.artist?.toString().orEmpty(),
            artistId = extras?.getString(EXTRA_ARTIST_ID),
            album = extras?.getString(EXTRA_ALBUM) ?: meta.albumTitle?.toString(),
            albumId = extras?.getString(EXTRA_ALBUM_ID),
            durationSecs = if (durationRaw >= 0) durationRaw.toUInt() else null,
            plays = null,
            thumbnailUrl = extras?.getString(EXTRA_THUMB_URL) ?: meta.artworkUri?.toString(),
            isExplicit = extras?.getBoolean(EXTRA_IS_EXPLICIT, false) ?: false,
            isVideo = extras?.getBoolean(EXTRA_IS_VIDEO, false) ?: false,
        )
    }
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private val prefetchExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastPrefetchedId: String? = null

    @Volatile
    private var lastHlsRecoveredId: String? = null

    @Volatile
    private var consecutiveUnplayableSkips: Int = 0

    override fun onCreate() {
        super.onCreate()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(PLAYBACK_CHANNEL_ID)
            .setChannelName(R.string.playback_channel_name)
            .build()
        notificationProvider.setSmallIcon(R.drawable.ic_music_note)
        setMediaNotificationProvider(notificationProvider)

        val okHttpClient = YtmApplication.sharedHttpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val rangedNetworkFactory = GooglevideoRangedDataSource.Factory(okHttpClient)
        val appContext = applicationContext
        DownloadsStore.ensureLoaded(appContext)
        val upstreamDataSourceFactory = DefaultDataSource.Factory(appContext, rangedNetworkFactory)
        val resolvingDataSourceFactory = ResolvingDataSource.Factory(upstreamDataSourceFactory) { dataSpec ->
            if (dataSpec.uri.scheme == TrackMediaMapper.YTMRS_SCHEME &&
                dataSpec.uri.host == TrackMediaMapper.YTMRS_TRACK_HOST
            ) {
                val videoId = dataSpec.uri.lastPathSegment
                    ?: throw java.io.IOException("Missing track id in URI")
                val localUri = DownloadsStore.findPlayableLocalUri(appContext, videoId)
                if (localUri != null) {
                    return@Factory dataSpec.buildUpon()
                        .setUri(localUri)
                        .build()
                }
                val cachedFile = StreamFileCache.get(appContext, videoId)
                    ?: runCatching { StreamFileCache.downloadOrGet(appContext, videoId) }.getOrNull()
                if (cachedFile != null && cachedFile.isFile && cachedFile.length() > 0L) {
                    return@Factory dataSpec.buildUpon()
                        .setUri(android.net.Uri.fromFile(cachedFile))
                        .build()
                }
                val resolved = ResolvedStreamCache.getValid(videoId)
                    ?: try {
                        AppBridge.get(appContext).resolveStream(videoId).also { info ->
                            ResolvedStreamCache.put(videoId, info)
                            StreamHeaderRegistry.put(info.url, info.userAgent, info.headers)
                        }
                    } catch (t: Throwable) {
                        throw java.io.IOException("Failed to resolve stream for $videoId: ${t.message}", t)
                    }
                applyStreamHeaders(dataSpec, android.net.Uri.parse(resolved.url), resolved.userAgent, resolved.headers)
            } else {
                val resolvedHeaders = StreamHeaderRegistry.get(dataSpec.uri.toString())
                if (resolvedHeaders == null) {
                    dataSpec
                } else {
                    applyStreamHeaders(dataSpec, dataSpec.uri, resolvedHeaders.userAgent, resolvedHeaders.headers)
                }
            }
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 45_000,
                /* bufferForPlaybackMs = */ 350,
                /* bufferForPlaybackAfterRebufferMs = */ 900,
            )
            .setBackBuffer(
                /* backBufferDurationMs = */ 30_000,
                /* retainBackBufferFromKeyframe = */ false,
            )
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val mediaSourceFactory = DefaultMediaSourceFactory(resolvingDataSourceFactory)

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        fun trackBaseVolume(videoId: String?): Float {
            val id = videoId?.takeIf { it.isNotBlank() }
            val loudnessDb = id?.let {
                StreamFileCache.loudnessDb(it) ?: ResolvedStreamCache.getValid(it)?.loudnessDb
            }
            return PlaybackSettingsBus.computeSoundCheckVolume(loudnessDb)
        }

        fun currentSleepFade(): Float {
            val endAt = PlaybackSleepTimer.endAtEpochMs ?: return 1.0f
            val remaining = endAt - System.currentTimeMillis()
            return if (remaining in 1L..10_000L && exoPlayer.isPlaying) {
                (remaining.toFloat() / 10_000f).coerceIn(0.05f, 1.0f)
            } else 1.0f
        }

        fun scheduleNextTrackPrefetch(player: ExoPlayer) {
            val nextIdx = player.nextMediaItemIndex
            if (nextIdx == C.INDEX_UNSET) return
            val nextId = player.getMediaItemAt(nextIdx).mediaId.takeIf { it.isNotBlank() } ?: return
            if (nextId == lastPrefetchedId) return
            lastPrefetchedId = nextId

            prefetchExecutor.execute {
                if (DownloadsStore.findPlayableLocalUri(appContext, nextId) != null) return@execute
                if (StreamFileCache.get(appContext, nextId) != null) return@execute
                runCatching { StreamFileCache.downloadOrGet(appContext, nextId) }
            }
        }

        fun pushWidgetUpdate() {
            val item = exoPlayer.currentMediaItem
            val meta = item?.mediaMetadata
            NowPlayingWidgetProvider.updateState(
                context = appContext,
                title = meta?.title?.toString().orEmpty(),
                artist = meta?.artist?.toString().orEmpty(),
                artworkUrl = meta?.artworkUri?.toString(),
                isPlaying = exoPlayer.isPlaying,
            )
        }

        fun applyAudioSettings(player: ExoPlayer) {
            player.skipSilenceEnabled = PlaybackSettingsBus.skipSilenceEnabled
            player.setPlaybackSpeed(PlaybackSettingsBus.playbackSpeed)
            player.volume = trackBaseVolume(player.currentMediaItem?.mediaId) * currentSleepFade()
        }

        val sleepTicker = object : Runnable {
            override fun run() {
                val endAt = PlaybackSleepTimer.endAtEpochMs
                if (endAt != null) {
                    val remaining = endAt - System.currentTimeMillis()
                    if (remaining <= 0L) {
                        PlaybackSleepTimer.cancel()
                        exoPlayer.pause()
                        applyAudioSettings(exoPlayer)
                    } else if (remaining in 1L..10_000L && exoPlayer.isPlaying) {
                        applyAudioSettings(exoPlayer)
                    }
                }
                mainHandler.postDelayed(this, 1_000L)
            }
        }
        mainHandler.postDelayed(sleepTicker, 1_000L)
        PlaybackSleepTimer.onVolumeReset = { mainHandler.post { applyAudioSettings(exoPlayer) } }

        PlaybackSettingsBus.onAudioSettingsChanged = {
            mainHandler.post { applyAudioSettings(exoPlayer) }
        }
        applyAudioSettings(exoPlayer)
        PlaybackAudioFx.attach(appContext, exoPlayer.audioSessionId)

        exoPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                PlaybackAudioFx.attach(appContext, audioSessionId)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                pushWidgetUpdate()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (PlaybackSleepTimer.endOfTrackActive &&
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                ) {
                    PlaybackSleepTimer.cancel()
                    exoPlayer.pause()
                    exoPlayer.seekTo(0L)
                    applyAudioSettings(exoPlayer)
                    return
                }
                val id = mediaItem?.mediaId?.takeIf { it.isNotBlank() }
                if (id != null && id != lastHlsRecoveredId) {
                    lastHlsRecoveredId = null
                }
                applyAudioSettings(exoPlayer)
                scheduleNextTrackPrefetch(exoPlayer)
                pushWidgetUpdate()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    consecutiveUnplayableSkips = 0
                    applyAudioSettings(exoPlayer)
                    scheduleNextTrackPrefetch(exoPlayer)
                }
                pushWidgetUpdate()
            }

            override fun onPlayerError(error: PlaybackException) {
                val curItem = exoPlayer.currentMediaItem ?: return
                val videoId = curItem.mediaId.takeIf { it.isNotBlank() } ?: return
                val curTrack = TrackMediaMapper.toTrackItem(curItem)
                val resumePosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val curIdx = exoPlayer.currentMediaItemIndex
                val wasHls = curItem.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8

                android.util.Log.e(
                    "ytm-rs",
                    "PlaybackService error for $videoId (hls=$wasHls pos=$resumePosMs): ${error.errorCodeName} cause=${error.cause?.javaClass?.simpleName}: ${error.cause?.message}",
                    error,
                )

                ResolvedStreamCache.getValid(videoId)?.let { cached ->
                    GooglevideoRangedDataSource.evictTrack(cached.url)
                }
                ResolvedStreamCache.invalidate(videoId)

                val recoverable = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED

                if (!recoverable || wasHls || lastHlsRecoveredId == videoId || curTrack == null) {
                    if (exoPlayer.repeatMode == Player.REPEAT_MODE_ONE) {
                        mainHandler.post {
                            exoPlayer.seekTo(curIdx, 0L)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        }
                    } else if (exoPlayer.hasNextMediaItem() && consecutiveUnplayableSkips < 3) {
                        consecutiveUnplayableSkips += 1
                        mainHandler.post {
                            exoPlayer.seekToNextMediaItem()
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        }
                    }
                    return
                }
                if (DownloadsStore.findPlayableLocalUri(appContext, videoId) != null) {
                    return
                }

                lastHlsRecoveredId = videoId
                prefetchExecutor.execute {
                    val hlsInfo = runCatching {
                        AppBridge.get(appContext).resolveHlsStream(videoId)
                    }.getOrNull()

                    if (hlsInfo == null) {
                        mainHandler.post {
                            if (exoPlayer.currentMediaItem?.mediaId == videoId &&
                                exoPlayer.hasNextMediaItem() &&
                                consecutiveUnplayableSkips < 3
                            ) {
                                consecutiveUnplayableSkips += 1
                                exoPlayer.seekToNextMediaItem()
                                exoPlayer.prepare()
                                exoPlayer.playWhenReady = true
                            }
                        }
                        return@execute
                    }

                    StreamHeaderRegistry.put(hlsInfo.url, hlsInfo.userAgent, hlsInfo.headers)
                    val hlsItem = TrackMediaMapper.buildMediaItem(
                        track = curTrack,
                        streamUrl = hlsInfo.url,
                        mimeType = MimeTypes.APPLICATION_M3U8,
                    )
                    mainHandler.post {
                        val activeId = exoPlayer.currentMediaItem?.mediaId
                        if (activeId == videoId && curIdx in 0 until exoPlayer.mediaItemCount) {
                            exoPlayer.replaceMediaItem(curIdx, hlsItem)
                            exoPlayer.seekTo(curIdx, resumePosMs)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        }
                    }
                }
            }
        })

        val sessionPlayer = object : ForwardingPlayer(exoPlayer) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .add(COMMAND_SEEK_TO_NEXT)
                    .add(COMMAND_SEEK_TO_PREVIOUS)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return command == COMMAND_SEEK_TO_NEXT ||
                    command == COMMAND_SEEK_TO_PREVIOUS ||
                    super.isCommandAvailable(command)
            }

            override fun seekToNext() {
                if (super.hasNextMediaItem()) {
                    super.seekToNext()
                } else {
                    PlaybackSkipBridge.onSkipRequested?.invoke(+1)
                }
            }

            override fun seekToNextMediaItem() {
                seekToNext()
            }

            override fun seekToPrevious() {
                if (currentPosition > RESTART_THRESHOLD_MS) {
                    seekTo(0L)
                } else if (super.hasPreviousMediaItem()) {
                    super.seekToPrevious()
                } else {
                    val skipHandler = PlaybackSkipBridge.onSkipRequested
                    if (skipHandler != null) {
                        skipHandler.invoke(-1)
                    } else {
                        seekTo(0L)
                    }
                }
            }

            override fun seekToPreviousMediaItem() {
                seekToPrevious()
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val callback = object : MediaSession.Callback {
            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: MutableList<MediaItem>,
            ): ListenableFuture<MutableList<MediaItem>> {
                val resolved = mediaItems.map { item ->
                    val uri = item.requestMetadata.mediaUri ?: item.localConfiguration?.uri
                    val mime = item.requestMetadata.extras?.getString(TrackMediaMapper.EXTRA_MIME_TYPE)
                        ?: item.localConfiguration?.mimeType
                    item.buildUpon()
                        .apply {
                            if (uri != null) setUri(uri)
                            if (mime != null) setMimeType(mime)
                        }
                        .build()
                }.toMutableList()
                return Futures.immediateFuture(resolved)
            }
        }

        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(sessionActivity)
            .setCallback(callback)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val player = mediaSession?.player
        when (intent?.action) {
            NowPlayingWidgetProvider.ACTION_WIDGET_PREV -> player?.seekToPrevious()
            NowPlayingWidgetProvider.ACTION_WIDGET_TOGGLE -> {
                if (player != null) {
                    if (player.isPlaying) player.pause() else player.play()
                }
            }
            NowPlayingWidgetProvider.ACTION_WIDGET_NEXT -> player?.seekToNext()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        mediaSession?.player?.run {
            playWhenReady = false
            stop()
            clearMediaItems()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        PlaybackSettingsBus.onAudioSettingsChanged = null
        PlaybackAudioFx.release()
        prefetchExecutor.shutdownNow()
        mediaSession?.run {
            player.stop()
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    companion object {
        private const val PLAYBACK_CHANNEL_ID = "ytm_rs_playback"
        private const val RESTART_THRESHOLD_MS = 3_000L

        private fun applyStreamHeaders(
            dataSpec: androidx.media3.datasource.DataSpec,
            uri: android.net.Uri,
            userAgent: String,
            headers: Map<String, String>,
        ): androidx.media3.datasource.DataSpec {
            val merged = LinkedHashMap<String, String>(dataSpec.httpRequestHeaders)
            if (userAgent.isNotBlank()) {
                merged["User-Agent"] = userAgent
            }
            for ((key, value) in headers) {
                merged[key] = value
            }
            return dataSpec.buildUpon()
                .setUri(uri)
                .setHttpRequestHeaders(merged)
                .build()
        }
    }
}

/**
 * Local, on-device Sleep Timer supporting fixed countdowns (with a smooth 10-second fade-out)
 * or stopping cleanly at the end of the current track.
 */
object PlaybackSleepTimer {
    private val _label = MutableStateFlow<String?>(null)
    val label: StateFlow<String?> = _label.asStateFlow()

    @Volatile
    var endAtEpochMs: Long? = null
        private set

    @Volatile
    var endOfTrackActive: Boolean = false
        private set

    @Volatile
    var onVolumeReset: (() -> Unit)? = null

    fun setMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancel()
            return
        }
        endOfTrackActive = false
        endAtEpochMs = System.currentTimeMillis() + minutes * 60_000L
        _label.value = "${minutes}m"
        onVolumeReset?.invoke()
    }

    fun setEndOfTrack() {
        endAtEpochMs = null
        endOfTrackActive = true
        _label.value = "End of song"
        onVolumeReset?.invoke()
    }

    fun cancel() {
        endAtEpochMs = null
        endOfTrackActive = false
        _label.value = null
        onVolumeReset?.invoke()
    }
}

/**
 * Fast local file cache for regular playback powered by ytm-core's parallel downloadAudioFile,
 * avoiding slow per-chunk HTTP round-trips and mid-song rebuffering.
 */
internal object StreamFileCache {
    private const val DIR_NAME = "stream_cache"
    private const val MAX_BYTES = 150L * 1024L * 1024L
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<java.io.File>>()
    private val loudnessMap = java.util.concurrent.ConcurrentHashMap<String, Float>()

    fun cacheDir(context: android.content.Context): java.io.File {
        return java.io.File(context.applicationContext.cacheDir, DIR_NAME).apply { mkdirs() }
    }

    fun loudnessDb(videoId: String): Float? = loudnessMap[videoId]

    fun get(context: android.content.Context, videoId: String): java.io.File? {
        val f = java.io.File(cacheDir(context), "${sanitizeKey(videoId)}.audio")
        if (!f.isFile || f.length() == 0L) return null
        f.setLastModified(System.currentTimeMillis())
        return f
    }

    fun downloadOrGet(context: android.content.Context, videoId: String): java.io.File {
        get(context, videoId)?.let { return it }
        inFlight[videoId]?.let { existing ->
            return existing.get(45, TimeUnit.SECONDS)
        }
        val created = java.util.concurrent.CompletableFuture<java.io.File>()
        val race = inFlight.putIfAbsent(videoId, created)
        if (race != null) {
            return race.get(45, TimeUnit.SECONDS)
        }
        try {
            val dir = cacheDir(context)
            val safe = sanitizeKey(videoId)
            val tmp = java.io.File(dir, "$safe.part")
            val target = java.io.File(dir, "$safe.audio")
            val info = AppBridge.get(context).downloadAudioFile(
                videoId,
                PlaybackSettingsBus.audioPreference,
                tmp.absolutePath,
            )
            info.loudnessDb?.let { loudnessMap[videoId] = it }
            if (!tmp.isFile || tmp.length() == 0L) {
                tmp.delete()
                throw java.io.IOException("Downloaded stream file was empty")
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target.setLastModified(System.currentTimeMillis())
            trimIfNeeded(dir)
            created.complete(target)
            return target
        } catch (t: Throwable) {
            created.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(videoId, created)
        }
    }

    fun clear(context: android.content.Context) {
        loudnessMap.clear()
        runCatching {
            cacheDir(context).listFiles()?.forEach { it.delete() }
        }
    }

    private fun trimIfNeeded(dir: java.io.File) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".audio") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_BYTES) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= (MAX_BYTES * 8L) / 10L) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    private fun sanitizeKey(id: String): String = id.replace(Regex("[^A-Za-z0-9._-]"), "_")
}
