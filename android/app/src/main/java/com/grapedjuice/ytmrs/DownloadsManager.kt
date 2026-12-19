package com.grapedjuice.ytmrs

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.AudioPreferenceValue
import uniffi.ytm_android_bindings.CollectionDetailInfo
import uniffi.ytm_android_bindings.CollectionTrackItem
import uniffi.ytm_android_bindings.TrackItem
import uniffi.ytm_android_bindings.YtmBridge
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class DownloadedTrackEntry(
    val track: TrackItem,
    val fileUri: String,
    val folderType: String, // "artist" | "playlist"
    val folderName: String,
    val artistKey: String,
    val playlistIds: List<String>,
    val formatLabel: String, // "FLAC" | "AAC" | "OPUS"
    val mimeType: String,
    val sizeBytes: Long,
    val downloadedAtMs: Long,
)

data class DownloadedPlaylistEntry(
    val id: String,
    val isAlbum: Boolean,
    val title: String,
    val subtitle: String,
    val artists: String,
    val thumbnailUrl: String?,
    val trackIds: List<String>,
    val folderName: String,
    val downloadedAtMs: Long,
)

data class DownloadedArtistGroup(
    val artistName: String,
    val artistId: String?,
    val thumbnailUrl: String?,
    val tracks: List<DownloadedTrackEntry>,
    val totalSizeBytes: Long,
)

data class ActiveDownloadProgress(
    val label: String,
    val currentTrackId: String,
    val currentTrackTitle: String,
    val completedCount: Int,
    val totalCount: Int,
    val bytesRead: Long,
    val totalBytes: Long,
)

data class DownloadsSnapshot(
    val tracks: List<DownloadedTrackEntry> = emptyList(),
    val playlists: List<DownloadedPlaylistEntry> = emptyList(),
    val artists: List<DownloadedArtistGroup> = emptyList(),
    val downloadedTrackIds: Set<String> = emptySet(),
    val downloadedPlaylistIds: Set<String> = emptySet(),
    val trackFormatById: Map<String, String> = emptyMap(),
    val totalSizeBytes: Long = 0L,
    val activeJob: ActiveDownloadProgress? = null,
    val downloadingTrackIds: Set<String> = emptySet(),
)

/**
 * Shared singleton managing offline track/playlist downloads, dedicated Artist & Playlist folders,
 * JSON index persistence, and local URI lookup for PlaybackService offline playback.
 */
object DownloadsStore {
    private const val INDEX_FILE_NAME = "downloads_index.json"
    private const val PENDING_PLAYLIST_FILE = "pending_playlist_download.json"
    private const val DEFAULT_SUBDIR = "ytm-rs"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val indexLock = Any()
    private val downloadMutex = Mutex()
    private var loaded = false

    private val trackMap = LinkedHashMap<String, DownloadedTrackEntry>()
    private val playlistMap = LinkedHashMap<String, DownloadedPlaylistEntry>()

    private val _snapshot = MutableStateFlow(DownloadsSnapshot())
    val snapshot: StateFlow<DownloadsSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var currentActiveJob: Job? = null

    private const val PLAYLIST_PARALLEL_TRACKS = 4

    fun ensureLoaded(context: Context) {
        synchronized(indexLock) {
            if (loaded) return
            loadFromDiskLocked(context.applicationContext)
            loaded = true
            publishSnapshotLocked()
        }
    }

    fun findPlayableLocalUri(context: Context, videoId: String): Uri? {
        ensureLoaded(context)
        val entry = synchronized(indexLock) { trackMap[videoId] } ?: return null
        val uri = runCatching { Uri.parse(entry.fileUri) }.getOrNull() ?: return null
        return if (isUriReadable(context.applicationContext, uri)) uri else null
    }

    fun getDownloadedTrack(context: Context, videoId: String): DownloadedTrackEntry? {
        ensureLoaded(context)
        return synchronized(indexLock) { trackMap[videoId] }
    }

    fun buildOfflinePlaylistDetail(context: Context, playlistId: String): CollectionDetailInfo? {
        ensureLoaded(context)
        val (pl, items) = synchronized(indexLock) {
            val p = playlistMap[playlistId] ?: return null
            val list = p.trackIds.mapNotNull { vid ->
                trackMap[vid]?.takeIf { isUriReadable(context.applicationContext, Uri.parse(it.fileUri)) }?.track
            }
            p to list
        }
        if (items.isEmpty()) return null
        return CollectionDetailInfo(
            id = pl.id,
            isAlbum = pl.isAlbum,
            saveId = null,
            mixId = null,
            title = pl.title,
            subtitle = pl.subtitle.ifBlank { "${items.size} downloaded tracks" },
            artists = pl.artists,
            description = "Playing offline from Downloads / ${pl.folderName}",
            thumbnailUrl = pl.thumbnailUrl ?: items.firstOrNull()?.thumbnailUrl,
            count = items.size.toULong(),
            owned = false,
            sorts = emptyList(),
            tracks = items.map { CollectionTrackItem(track = it, setId = null) },
            continuation = null,
        )
    }

    fun buildOfflineCollectionTracks(context: Context, playlistId: String): List<TrackItem> {
        ensureLoaded(context)
        return synchronized(indexLock) {
            val p = playlistMap[playlistId] ?: return emptyList()
            p.trackIds.mapNotNull { vid ->
                trackMap[vid]?.takeIf { isUriReadable(context.applicationContext, Uri.parse(it.fileUri)) }?.track
            }
        }
    }

    fun defaultFolderDisplayPath(context: Context): String {
        val dir = defaultRootDir(context.applicationContext)
        return dir.absolutePath
    }

    fun cancelActiveDownload() {
        currentActiveJob?.cancel()
        currentActiveJob = null
        synchronized(indexLock) {
            publishSnapshotLocked(activeJob = null, downloadingIds = emptySet())
        }
    }

    fun hasPendingPlaylistDownload(context: Context): Boolean {
        return File(context.applicationContext.filesDir, PENDING_PLAYLIST_FILE).isFile
    }

    fun getPendingPlaylistTitle(context: Context): String? {
        val file = File(context.applicationContext.filesDir, PENDING_PLAYLIST_FILE)
        if (!file.isFile) return null
        return runCatching { JSONObject(file.readText()).optString("title").takeIf { it.isNotBlank() } }.getOrNull()
    }

    fun resumePendingPlaylistDownload(
        context: Context,
        bridge: YtmBridge,
        settings: AppSettings,
        onStatus: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val pending = loadPendingPlaylist(context.applicationContext) ?: return
        enqueuePlaylistDownload(context, bridge, pending, settings, onStatus, onError)
    }

    fun clearPendingPlaylist(context: Context) {
        runCatching {
            File(context.applicationContext.filesDir, PENDING_PLAYLIST_FILE).delete()
        }
    }

    fun enqueueSingleTrackDownload(
        context: Context,
        bridge: YtmBridge,
        track: TrackItem,
        settings: AppSettings,
        onStatus: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val app = context.applicationContext
        ensureLoaded(app)
        if (settings.downloadWifiOnly && !isWifiConnected(app)) {
            onError("Wi-Fi only downloads enabled in Settings")
            return
        }
        scope.launch {
            downloadMutex.withLock {
                currentActiveJob = coroutineContext[Job]
                try {
                    val artistDir = primaryArtistFolder(track.artists)
                    onStatus("Downloading \"${track.title}\"...")
                    synchronized(indexLock) {
                        publishSnapshotLocked(
                            activeJob = ActiveDownloadProgress(
                                label = "Downloading song",
                                currentTrackId = track.id,
                                currentTrackTitle = track.title,
                                completedCount = 0,
                                totalCount = 1,
                                bytesRead = 0L,
                                totalBytes = 0L,
                            ),
                            downloadingIds = setOf(track.id),
                        )
                    }
                    val entry = downloadTrackInternal(
                        context = app,
                        bridge = bridge,
                        track = track,
                        folderType = "artist",
                        folderName = artistDir,
                        playlistId = null,
                        formatPref = settings.downloadFormat,
                        treeUriString = settings.downloadTreeUri,
                        cachedSafFolder = null,
                    )
                    synchronized(indexLock) {
                        trackMap[track.id] = entry
                        saveToDiskLocked(app)
                        publishSnapshotLocked(activeJob = null, downloadingIds = emptySet())
                    }
                    onStatus("Saved \"${track.title}\" (${entry.formatLabel}) to $artistDir/")
                } catch (_: CancellationException) {
                    onStatus("Download cancelled")
                } catch (t: Throwable) {
                    android.util.Log.e("ytm-rs", "Single download failed for ${track.id}: ${t.message}", t)
                    synchronized(indexLock) {
                        publishSnapshotLocked(activeJob = null, downloadingIds = emptySet())
                    }
                    val detailMsg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                    onError(if (isNetworkErrorMessage(detailMsg)) NO_INTERNET_MESSAGE else "Download failed: $detailMsg")
                } finally {
                    currentActiveJob = null
                }
            }
        }
    }

    fun enqueuePlaylistDownload(
        context: Context,
        bridge: YtmBridge,
        detail: CollectionDetailInfo,
        settings: AppSettings,
        onStatus: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val app = context.applicationContext
        ensureLoaded(app)
        if (settings.downloadWifiOnly && !isWifiConnected(app)) {
            onError("Wi-Fi only downloads enabled in Settings")
            return
        }
        scope.launch {
            downloadMutex.withLock {
                currentActiveJob = coroutineContext[Job]
                try {
                    val playlistTitle = detail.title.ifBlank { if (detail.isAlbum) "Album" else "Playlist" }
                    val playlistFolder = sanitizeName(playlistTitle, fallback = "playlist_${sanitizeId(detail.id)}")
                    onStatus("Preparing \"$playlistTitle\"...")

                    // Load any remaining continuation pages so the full playlist is downloaded.
                    val fullTracks = mutableListOf<TrackItem>()
                    fullTracks.addAll(detail.tracks.map { it.track })
                    var cont = detail.continuation
                    var pages = 0
                    while (!cont.isNullOrBlank() && pages < 20 && isActive) {
                        val page = runCatching { bridge.playlistMore(cont!!) }
                            .onFailure { e -> android.util.Log.w("ytm-rs", "playlistMore failed during download: ${e.message}") }
                            .getOrNull() ?: break
                        fullTracks.addAll(page.tracks.map { it.track })
                        cont = page.continuation
                        pages += 1
                    }

                    val distinctTracks = fullTracks.distinctBy { it.id }
                    if (distinctTracks.isEmpty()) {
                        onError("No tracks found in \"$playlistTitle\"")
                        return@withLock
                    }

                    val dlIds = distinctTracks.map { it.id }.toSet()
                    val savedSet = java.util.Collections.synchronizedSet(HashSet<String>())
                    val completedCounter = AtomicInteger(0)
                    val failedCounter = AtomicInteger(0)
                    val firstError = AtomicReference<Throwable?>(null)
                    val cachedSafFolder = resolveSafFolderOnce(app, settings.downloadTreeUri, playlistFolder)
                    val safWriteLock = Any()
                    savePendingPlaylist(app, detail, distinctTracks)
                    // Download & convert playlist cover once (WebP -> JPEG) for all tracks in this batch.
                    val cachedCoverFile = fetchAndNormalizeCoverJpeg(app, detail.thumbnailUrl, "pl_${sanitizeId(detail.id)}")

                    synchronized(indexLock) {
                        publishSnapshotLocked(
                            activeJob = ActiveDownloadProgress(
                                label = playlistTitle,
                                currentTrackId = distinctTracks.first().id,
                                currentTrackTitle = "Downloading 4 tracks in parallel...",
                                completedCount = 0,
                                totalCount = distinctTracks.size,
                                bytesRead = 0L,
                                totalBytes = 0L,
                            ),
                            downloadingIds = dlIds,
                        )
                    }

                    val semaphore = Semaphore(PLAYLIST_PARALLEL_TRACKS)
                    coroutineScope {
                        distinctTracks.map { track ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    if (!isActive) throw CancellationException()

                                    val existing = synchronized(indexLock) { trackMap[track.id] }
                                    if (existing != null && isUriReadable(app, Uri.parse(existing.fileUri))) {
                                        val updatedPlaylists = (existing.playlistIds + detail.id).distinct()
                                        val updated = existing.copy(playlistIds = updatedPlaylists)
                                        synchronized(indexLock) {
                                            trackMap[track.id] = updated
                                        }
                                        savedSet.add(track.id)
                                        val doneNow = completedCounter.incrementAndGet()
                                        synchronized(indexLock) {
                                            publishSnapshotLocked(
                                                activeJob = ActiveDownloadProgress(
                                                    label = playlistTitle,
                                                    currentTrackId = track.id,
                                                    currentTrackTitle = track.title,
                                                    completedCount = doneNow.coerceAtMost(distinctTracks.size),
                                                    totalCount = distinctTracks.size,
                                                    bytesRead = 0L,
                                                    totalBytes = 0L,
                                                ),
                                                downloadingIds = dlIds,
                                            )
                                        }
                                        return@withPermit
                                    }

                                    val res = runCatching {
                                        downloadTrackInternal(
                                            context = app,
                                            bridge = bridge,
                                            track = track,
                                            folderType = "playlist",
                                            folderName = playlistFolder,
                                            playlistId = detail.id,
                                            formatPref = settings.downloadFormat,
                                            treeUriString = settings.downloadTreeUri,
                                            cachedSafFolder = cachedSafFolder,
                                            safWriteLock = safWriteLock,
                                            sharedCoverFile = cachedCoverFile,
                                        )
                                    }

                                    res.onSuccess { entry ->
                                        savedSet.add(track.id)
                                        val doneNow = completedCounter.incrementAndGet()
                                        val orderedSavedIds = distinctTracks.map { it.id }.filter { it in savedSet }
                                        synchronized(indexLock) {
                                            trackMap[track.id] = entry
                                            playlistMap[detail.id] = DownloadedPlaylistEntry(
                                                id = detail.id,
                                                isAlbum = detail.isAlbum,
                                                title = playlistTitle,
                                                subtitle = detail.subtitle,
                                                artists = detail.artists,
                                                thumbnailUrl = detail.thumbnailUrl,
                                                trackIds = orderedSavedIds,
                                                folderName = playlistFolder,
                                                downloadedAtMs = System.currentTimeMillis(),
                                            )
                                            saveToDiskLocked(app)
                                            publishSnapshotLocked(
                                                activeJob = ActiveDownloadProgress(
                                                    label = playlistTitle,
                                                    currentTrackId = track.id,
                                                    currentTrackTitle = track.title,
                                                    completedCount = doneNow.coerceAtMost(distinctTracks.size),
                                                    totalCount = distinctTracks.size,
                                                    bytesRead = 0L,
                                                    totalBytes = 0L,
                                                ),
                                                downloadingIds = dlIds,
                                            )
                                        }
                                    }.onFailure { err ->
                                        firstError.compareAndSet(null, err)
                                        android.util.Log.e("ytm-rs", "Playlist track download failed (${track.id}): ${err.message}", err)
                                        failedCounter.incrementAndGet()
                                        val doneNow = completedCounter.incrementAndGet()
                                        synchronized(indexLock) {
                                            publishSnapshotLocked(
                                                activeJob = ActiveDownloadProgress(
                                                    label = playlistTitle,
                                                    currentTrackId = track.id,
                                                    currentTrackTitle = track.title,
                                                    completedCount = doneNow.coerceAtMost(distinctTracks.size),
                                                    totalCount = distinctTracks.size,
                                                    bytesRead = 0L,
                                                    totalBytes = 0L,
                                                ),
                                                downloadingIds = dlIds,
                                            )
                                        }
                                    }
                                }
                            }
                        }.awaitAll()
                    }

                    val savedIds = distinctTracks.map { it.id }.filter { it in savedSet }
                    cachedCoverFile?.delete()
                    val failedCount = failedCounter.get()

                    synchronized(indexLock) {
                        if (savedIds.isNotEmpty()) {
                            playlistMap[detail.id] = DownloadedPlaylistEntry(
                                id = detail.id,
                                isAlbum = detail.isAlbum,
                                title = playlistTitle,
                                subtitle = detail.subtitle,
                                artists = detail.artists,
                                thumbnailUrl = detail.thumbnailUrl,
                                trackIds = savedIds,
                                folderName = playlistFolder,
                                downloadedAtMs = System.currentTimeMillis(),
                            )
                            saveToDiskLocked(app)
                        }
                        publishSnapshotLocked(activeJob = null, downloadingIds = emptySet())
                    }

                    if (failedCount == 0) {
                        clearPendingPlaylist(app)
                        onStatus("Downloaded \"$playlistTitle\" (${savedIds.size} tracks)")
                    } else if (savedIds.isNotEmpty()) {
                        clearPendingPlaylist(app)
                        onStatus("Downloaded ${savedIds.size}/${distinctTracks.size} tracks ($failedCount failed)")
                    } else {
                        val reason = firstError.get()?.let { e -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName }
                        if (reason != null && isNetworkErrorMessage(reason)) {
                            onError(NO_INTERNET_MESSAGE)
                        } else if (reason != null) {
                            onError("Failed to download \"$playlistTitle\": $reason")
                        } else {
                            onError("Failed to download \"$playlistTitle\"")
                        }
                    }
                } catch (_: CancellationException) {
                    synchronized(indexLock) {
                        saveToDiskLocked(app)
                        publishSnapshotLocked(activeJob = null, downloadingIds = emptySet())
                    }
                    onStatus("Playlist download paused")
                } catch (t: Throwable) {
                    synchronized(indexLock) {
                        publishSnapshotLocked(activeJob = null, downloadingIds = emptySet())
                    }
                    onError("Playlist download failed: ${t.message ?: t.javaClass.simpleName}")
                } finally {
                    currentActiveJob = null
                }
            }
        }
    }

    fun removeDownloadedTrack(context: Context, videoId: String) {
        val app = context.applicationContext
        ensureLoaded(app)
        scope.launch {
            val entry = synchronized(indexLock) {
                val removed = trackMap.remove(videoId)
                if (removed != null) {
                    // Remove this track id from any playlist entries; drop empty ones.
                    val updatedPlaylists = LinkedHashMap<String, DownloadedPlaylistEntry>()
                    playlistMap.forEach { (pid, pl) ->
                        val nextIds = pl.trackIds.filterNot { it == videoId }
                        if (nextIds.isNotEmpty()) {
                            updatedPlaylists[pid] = pl.copy(trackIds = nextIds)
                        }
                    }
                    playlistMap.clear()
                    playlistMap.putAll(updatedPlaylists)
                    saveToDiskLocked(app)
                    publishSnapshotLocked()
                }
                removed
            }
            if (entry != null) {
                deleteUriFile(app, entry.fileUri)
            }
        }
    }

    fun removeDownloadedPlaylist(context: Context, playlistId: String) {
        val app = context.applicationContext
        ensureLoaded(app)
        scope.launch {
            val filesToDelete = mutableListOf<String>()
            synchronized(indexLock) {
                val pl = playlistMap.remove(playlistId)
                if (pl != null) {
                    val toRemoveIds = mutableListOf<String>()
                    trackMap.forEach { (vid, t) ->
                        if (playlistId in t.playlistIds) {
                            val remaining = t.playlistIds.filterNot { it == playlistId }
                            if (remaining.isEmpty() && t.folderType == "playlist") {
                                toRemoveIds += vid
                                filesToDelete += t.fileUri
                            } else {
                                trackMap[vid] = t.copy(playlistIds = remaining)
                            }
                        }
                    }
                    toRemoveIds.forEach { trackMap.remove(it) }
                    saveToDiskLocked(app)
                    publishSnapshotLocked()
                }
            }
            filesToDelete.forEach { deleteUriFile(app, it) }
        }
    }

    fun clearAllDownloads(context: Context) {
        val app = context.applicationContext
        ensureLoaded(app)
        scope.launch {
            val uris = synchronized(indexLock) {
                val list = trackMap.values.map { it.fileUri }
                trackMap.clear()
                playlistMap.clear()
                saveToDiskLocked(app)
                publishSnapshotLocked()
                list
            }
            uris.forEach { deleteUriFile(app, it) }
        }
    }

    private fun downloadTrackInternal(
        context: Context,
        bridge: YtmBridge,
        track: TrackItem,
        folderType: String,
        folderName: String,
        playlistId: String?,
        formatPref: DownloadAudioFormat,
        treeUriString: String?,
        cachedSafFolder: DocumentFile?,
        safWriteLock: Any? = null,
        sharedCoverFile: File? = null,
    ): DownloadedTrackEntry {
        val audioPref = when (formatPref) {
            DownloadAudioFormat.FLAC_OR_AAC -> AudioPreferenceValue.AAC
            DownloadAudioFormat.AAC -> AudioPreferenceValue.AAC
            DownloadAudioFormat.OPUS -> AudioPreferenceValue.OPUS
        }

        val safeId = sanitizeName(track.id)
        val rawPart = File(context.cacheDir, "dl_$safeId.raw")
        val finalTemp = File(context.cacheDir, "dl_$safeId.mux")
        try {
            val stream = bridge.downloadAudioFile(track.id, audioPref, rawPart.absolutePath)
            val isFlac = stream.mimeType.contains("flac", ignoreCase = true)
            val isRawAac = stream.mimeType.equals("audio/aac", ignoreCase = true) ||
                stream.mimeType.contains("adts", ignoreCase = true)
            val isOpus = stream.mimeType.contains("opus", ignoreCase = true) ||
                stream.mimeType.contains("webm", ignoreCase = true) ||
                stream.mimeType.contains("ogg", ignoreCase = true)

            if (rawPart.length() == 0L) {
                throw IllegalStateException("Downloaded audio file is empty")
            }

            val formatLabel: String
            val ext: String
            val outMime: String
            val sourceFileForCopy: File
            when {
                isFlac -> {
                    formatLabel = "FLAC"
                    ext = "flac"
                    outMime = "audio/flac"
                    sourceFileForCopy = rawPart
                }
                isOpus && formatPref == DownloadAudioFormat.OPUS -> {
                    formatLabel = "OPUS"
                    ext = "opus"
                    outMime = "audio/ogg"
                    sourceFileForCopy = rawPart
                }
                isRawAac -> {
                    formatLabel = "AAC"
                    if (remuxMp4Audio(rawPart, finalTemp)) {
                        ext = "m4a"
                        outMime = "audio/mp4"
                        sourceFileForCopy = finalTemp
                    } else {
                        ext = "aac"
                        outMime = "audio/aac"
                        sourceFileForCopy = rawPart
                    }
                }
                else -> {
                    formatLabel = "AAC"
                    ext = "m4a"
                    outMime = "audio/mp4"
                    sourceFileForCopy = if (remuxMp4Audio(rawPart, finalTemp)) finalTemp else rawPart
                }
            }

            val fallbackBase = "track_${sanitizeId(track.id)}"
            val fileBaseName = sanitizeName(track.title.ifBlank { track.id }, fallback = fallbackBase)
            val fileName = "$fileBaseName.$ext"
            runCatching {
                val trackCover = sharedCoverFile?.takeIf { it.isFile }
                    ?: fetchAndNormalizeCoverJpeg(context, track.thumbnailUrl, "tr_${sanitizeId(track.id)}")
                val isTempTrackCover = trackCover != null && trackCover !== sharedCoverFile
                try {
                    val coverArg = trackCover?.absolutePath
                        ?: (highResArtworkUrl(track.thumbnailUrl, 600) ?: track.thumbnailUrl)
                    bridge.tagAudioFile(
                        sourceFileForCopy.absolutePath,
                        track.title,
                        track.artists,
                        track.album,
                        coverArg,
                    )
                } finally {
                    if (isTempTrackCover) trackCover?.delete()
                }
            }.onFailure { e ->
                android.util.Log.w("ytm-rs", "Tagging skipped for ${track.id}: ${e.message}")
            }
            val writtenUri = writeToDestination(
                context = context,
                sourceFile = sourceFileForCopy,
                subFolder = folderName,
                fileName = fileName,
                fallbackFileName = "$fallbackBase.$ext",
                mimeType = outMime,
                treeUriString = treeUriString,
                cachedSafFolder = cachedSafFolder,
                safWriteLock = safWriteLock,
            )

            val artistKey = primaryArtistFolder(track.artists)
            val existing = synchronized(indexLock) { trackMap[track.id] }
            val mergedPlaylists = buildList {
                existing?.playlistIds?.forEach { add(it) }
                if (playlistId != null) add(playlistId)
            }.distinct()

            return DownloadedTrackEntry(
                track = track,
                fileUri = writtenUri.toString(),
                folderType = folderType,
                folderName = folderName,
                artistKey = artistKey,
                playlistIds = mergedPlaylists,
                formatLabel = formatLabel,
                mimeType = outMime,
                sizeBytes = sourceFileForCopy.length(),
                downloadedAtMs = System.currentTimeMillis(),
            )
        } finally {
            rawPart.delete()
            finalTemp.delete()
        }
    }

    /**
     * Remuxes YouTube's fragmented MP4/AAC into a standard clean seekable `.m4a` container
     * without re-encoding audio samples (equivalent to `ffmpeg -c copy`).
     */
    private fun remuxMp4Audio(inputFile: File, outputFile: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(inputFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return false

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val bufferSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(64 * 1024, 1024 * 1024)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                val sampleFlags = extractor.sampleFlags
                info.flags = if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(muxTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            outputFile.exists() && outputFile.length() > 0L
        } catch (_: Throwable) {
            outputFile.delete()
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resolveSafFolderOnce(
        context: Context,
        treeUriString: String?,
        subFolder: String,
    ): DocumentFile? {
        if (treeUriString.isNullOrBlank()) return null
        return runCatching {
            val treeUri = Uri.parse(treeUriString)
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return@runCatching null
            if (!rootDoc.canWrite()) return@runCatching null
            rootDoc.findFile(subFolder)?.takeIf { it.isDirectory }
                ?: rootDoc.createDirectory(subFolder)
        }.onFailure { e ->
            android.util.Log.w("ytm-rs", "SAF folder creation failed for '$subFolder': ${e.message}")
        }.getOrNull()
    }

    private fun writeToDestination(
        context: Context,
        sourceFile: File,
        subFolder: String,
        fileName: String,
        fallbackFileName: String,
        mimeType: String,
        treeUriString: String?,
        cachedSafFolder: DocumentFile?,
        safWriteLock: Any?,
    ): Uri {
        val subDoc = cachedSafFolder ?: resolveSafFolderOnce(context, treeUriString, subFolder)
        if (subDoc != null && subDoc.canWrite()) {
            val safUri = runCatching {
                val targetDoc = if (safWriteLock != null) {
                    synchronized(safWriteLock) {
                        subDoc.findFile(fileName)?.delete()
                        subDoc.createFile(mimeType, fileName)
                            ?: subDoc.createFile(mimeType, fallbackFileName)
                    }
                } else {
                    subDoc.findFile(fileName)?.delete()
                    subDoc.createFile(mimeType, fileName)
                        ?: subDoc.createFile(mimeType, fallbackFileName)
                } ?: throw IllegalStateException("Could not create \"$fileName\" at destination")

                context.contentResolver.openOutputStream(targetDoc.uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IllegalStateException("Could not open output stream for \"$fileName\"")
                targetDoc.uri
            }.onFailure { e ->
                android.util.Log.w("ytm-rs", "SAF write failed for '$fileName', falling back to app Music folder: ${e.message}")
            }.getOrNull()
            if (safUri != null) return safUri
        }

        val rootDir = defaultRootDir(context)
        val dir = File(rootDir, subFolder).also { if (!it.exists()) it.mkdirs() }
        val safeDir = if (dir.isDirectory && dir.canWrite()) {
            dir
        } else {
            File(rootDir, "downloads").also { if (!it.exists()) it.mkdirs() }
        }
        val destFile = runCatching {
            val candidate = File(safeDir, fileName)
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(candidate).use { out -> input.copyTo(out) }
            }
            candidate
        }.getOrElse {
            val candidate = File(safeDir, fallbackFileName)
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(candidate).use { out -> input.copyTo(out) }
            }
            candidate
        }
        return Uri.fromFile(destFile)
    }

    private fun defaultRootDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        return File(base, DEFAULT_SUBDIR).apply { if (!exists()) mkdirs() }
    }

    private fun deleteUriFile(context: Context, rawUri: String) {
        runCatching {
            val uri = Uri.parse(rawUri)
            if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            } else {
                DocumentFile.fromSingleUri(context, uri)?.delete()
            }
        }
    }

    private fun isUriReadable(context: Context, uri: Uri): Boolean {
        return try {
            if (uri.scheme == "file") {
                val f = uri.path?.let { File(it) }
                f != null && f.isFile && f.length() > 0L
            } else {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
                    fd.length != 0L
                } ?: false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun isWifiConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun primaryArtistFolder(artists: String): String {
        val primary = artists
            .split(",", "&", "•", "·")
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            ?.ifBlank { "Unknown Artist" }
            ?: "Unknown Artist"
        return sanitizeName(primary)
    }

    private fun sanitizeId(raw: String): String {
        return raw.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(32).ifBlank { "item" }
    }

    private fun sanitizeName(raw: String, fallback: String = "Unknown"): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val charCount = Character.charCount(cp)
            val type = Character.getType(cp)
            val skip = cp in 0xFE00..0xFE0F || // variation selectors
                cp == 0x200D || // zero-width joiner
                cp == 0x200B || // zero-width space
                cp == 0x20E3 || // combining enclosing keycap
                cp >= 0x10000 || // supplementary-plane emojis/symbols that break some SAF providers
                type == Character.CONTROL.toInt() ||
                type == Character.FORMAT.toInt() ||
                type == Character.SURROGATE.toInt() ||
                type == Character.OTHER_SYMBOL.toInt() // BMP dingbats/hearts like ❤
            if (!skip) {
                val ch = cp.toChar()
                if (ch == '\\' || ch == '/' || ch == ':' || ch == '*' || ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|') {
                    sb.append('_')
                } else {
                    sb.append(ch)
                }
            }
            i += charCount
        }
        val cleaned = sb.toString()
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .trimEnd(' ')
        return cleaned.take(80).trimEnd('.', ' ').ifBlank { fallback }
    }

    private fun publishSnapshotLocked(
        activeJob: ActiveDownloadProgress? = _snapshot.value.activeJob,
        downloadingIds: Set<String> = _snapshot.value.downloadingTrackIds,
    ) {
        val tracks = trackMap.values.sortedByDescending { it.downloadedAtMs }
        val playlists = playlistMap.values.sortedByDescending { it.downloadedAtMs }

        val grouped = tracks.groupBy { it.artistKey }
        val artists = grouped.entries.map { (artistName, list) ->
            DownloadedArtistGroup(
                artistName = artistName,
                artistId = list.firstNotNullOfOrNull { it.track.artistId },
                thumbnailUrl = list.firstNotNullOfOrNull { it.track.thumbnailUrl },
                tracks = list,
                totalSizeBytes = list.sumOf { it.sizeBytes },
            )
        }.sortedBy { it.artistName.lowercase() }

        _snapshot.value = DownloadsSnapshot(
            tracks = tracks,
            playlists = playlists,
            artists = artists,
            downloadedTrackIds = trackMap.keys.toSet(),
            downloadedPlaylistIds = playlistMap.keys.toSet(),
            trackFormatById = trackMap.mapValues { it.value.formatLabel },
            totalSizeBytes = tracks.sumOf { it.sizeBytes },
            activeJob = activeJob,
            downloadingTrackIds = downloadingIds,
        )
    }

    private fun loadFromDiskLocked(context: Context) {
        val file = File(context.filesDir, INDEX_FILE_NAME)
        if (!file.isFile) return
        runCatching {
            val root = JSONObject(file.readText())
            val tracksArr = root.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until tracksArr.length()) {
                val obj = tracksArr.optJSONObject(i) ?: continue
                val tObj = obj.optJSONObject("track") ?: continue
                val track = TrackItem(
                    id = tObj.getString("id"),
                    title = tObj.optString("title"),
                    artists = tObj.optString("artists"),
                    artistId = tObj.optString("artistId").takeIf { it.isNotBlank() },
                    album = tObj.optString("album").takeIf { it.isNotBlank() },
                    albumId = tObj.optString("albumId").takeIf { it.isNotBlank() },
                    durationSecs = if (tObj.has("durationSecs") && !tObj.isNull("durationSecs")) {
                        tObj.optInt("durationSecs").takeIf { it >= 0 }?.toUInt()
                    } else null,
                    plays = null,
                    thumbnailUrl = tObj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                    isExplicit = tObj.optBoolean("isExplicit", false),
                    isVideo = tObj.optBoolean("isVideo", false),
                )
                val plIds = mutableListOf<String>()
                val plArr = obj.optJSONArray("playlistIds") ?: JSONArray()
                for (j in 0 until plArr.length()) {
                    plArr.optString(j).takeIf { it.isNotBlank() }?.let { plIds += it }
                }
                val entry = DownloadedTrackEntry(
                    track = track,
                    fileUri = obj.getString("fileUri"),
                    folderType = obj.optString("folderType", "artist"),
                    folderName = obj.optString("folderName", "Unknown"),
                    artistKey = obj.optString("artistKey", primaryArtistFolder(track.artists)),
                    playlistIds = plIds,
                    formatLabel = obj.optString("formatLabel", "AAC"),
                    mimeType = obj.optString("mimeType", "audio/mp4"),
                    sizeBytes = obj.optLong("sizeBytes", 0L),
                    downloadedAtMs = obj.optLong("downloadedAtMs", 0L),
                )
                trackMap[track.id] = entry
            }

            val playlistsArr = root.optJSONArray("playlists") ?: JSONArray()
            for (i in 0 until playlistsArr.length()) {
                val obj = playlistsArr.optJSONObject(i) ?: continue
                val tIds = mutableListOf<String>()
                val idsArr = obj.optJSONArray("trackIds") ?: JSONArray()
                for (j in 0 until idsArr.length()) {
                    idsArr.optString(j).takeIf { it.isNotBlank() }?.let { tIds += it }
                }
                val pl = DownloadedPlaylistEntry(
                    id = obj.getString("id"),
                    isAlbum = obj.optBoolean("isAlbum", false),
                    title = obj.optString("title"),
                    subtitle = obj.optString("subtitle"),
                    artists = obj.optString("artists"),
                    thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                    trackIds = tIds,
                    folderName = obj.optString("folderName"),
                    downloadedAtMs = obj.optLong("downloadedAtMs", 0L),
                )
                playlistMap[pl.id] = pl
            }
        }
    }

    private fun saveToDiskLocked(context: Context) {
        val root = JSONObject()
        val tracksArr = JSONArray()
        trackMap.values.forEach { e ->
            val tObj = JSONObject().apply {
                put("id", e.track.id)
                put("title", e.track.title)
                put("artists", e.track.artists)
                put("artistId", e.track.artistId ?: "")
                put("album", e.track.album ?: "")
                put("albumId", e.track.albumId ?: "")
                if (e.track.durationSecs != null) put("durationSecs", e.track.durationSecs!!.toInt())
                put("thumbnailUrl", e.track.thumbnailUrl ?: "")
                put("isExplicit", e.track.isExplicit)
                put("isVideo", e.track.isVideo)
            }
            val obj = JSONObject().apply {
                put("track", tObj)
                put("fileUri", e.fileUri)
                put("folderType", e.folderType)
                put("folderName", e.folderName)
                put("artistKey", e.artistKey)
                put("playlistIds", JSONArray(e.playlistIds))
                put("formatLabel", e.formatLabel)
                put("mimeType", e.mimeType)
                put("sizeBytes", e.sizeBytes)
                put("downloadedAtMs", e.downloadedAtMs)
            }
            tracksArr.put(obj)
        }
        val playlistsArr = JSONArray()
        playlistMap.values.forEach { pl ->
            val obj = JSONObject().apply {
                put("id", pl.id)
                put("isAlbum", pl.isAlbum)
                put("title", pl.title)
                put("subtitle", pl.subtitle)
                put("artists", pl.artists)
                put("thumbnailUrl", pl.thumbnailUrl ?: "")
                put("trackIds", JSONArray(pl.trackIds))
                put("folderName", pl.folderName)
                put("downloadedAtMs", pl.downloadedAtMs)
            }
            playlistsArr.put(obj)
        }
        root.put("tracks", tracksArr)
        root.put("playlists", playlistsArr)
        File(context.filesDir, INDEX_FILE_NAME).writeText(root.toString())
    }

    /**
     * Downloads cover artwork once and normalizes WebP/PNG/JPEG into a clean JPEG file
     * so `lofty` embeds artwork reliably for all external Android music players.
     */
    private fun fetchAndNormalizeCoverJpeg(
        context: Context,
        rawUrl: String?,
        cacheKey: String,
    ): File? {
        val url = highResArtworkUrl(rawUrl, 600) ?: rawUrl
        if (url.isNullOrBlank()) return null
        return runCatching {
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.instanceFollowRedirects = true
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val rawBytes = conn.inputStream.use { it.readBytes() }
                if (rawBytes.isEmpty()) return@runCatching null
                val outFile = File(context.cacheDir, "cover_${cacheKey}.jpg")
                val bmp = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                if (bmp != null) {
                    try {
                        FileOutputStream(outFile).use { out ->
                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
                        }
                    } finally {
                        bmp.recycle()
                    }
                    outFile.takeIf { it.isFile && it.length() > 0L }
                } else {
                    outFile.writeBytes(rawBytes)
                    outFile.takeIf { it.isFile && it.length() > 0L }
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun savePendingPlaylist(
        context: Context,
        detail: CollectionDetailInfo,
        tracks: List<TrackItem>,
    ) {
        runCatching {
            val arr = JSONArray()
            tracks.forEach { t ->
                arr.put(
                    JSONObject().apply {
                        put("id", t.id)
                        put("title", t.title)
                        put("artists", t.artists)
                        put("artistId", t.artistId ?: "")
                        put("album", t.album ?: "")
                        put("albumId", t.albumId ?: "")
                        if (t.durationSecs != null) put("durationSecs", t.durationSecs!!.toInt())
                        put("thumbnailUrl", t.thumbnailUrl ?: "")
                        put("isExplicit", t.isExplicit)
                        put("isVideo", t.isVideo)
                    }
                )
            }
            val root = JSONObject().apply {
                put("id", detail.id)
                put("isAlbum", detail.isAlbum)
                put("title", detail.title)
                put("subtitle", detail.subtitle)
                put("artists", detail.artists)
                put("thumbnailUrl", detail.thumbnailUrl ?: "")
                put("tracks", arr)
            }
            File(context.filesDir, PENDING_PLAYLIST_FILE).writeText(root.toString())
        }
    }

    private fun loadPendingPlaylist(context: Context): CollectionDetailInfo? {
        val file = File(context.filesDir, PENDING_PLAYLIST_FILE)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText())
            val arr = root.optJSONArray("tracks") ?: JSONArray()
            val tracks = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                    add(
                        CollectionTrackItem(
                            track = TrackItem(
                                id = id,
                                title = o.optString("title"),
                                artists = o.optString("artists"),
                                artistId = o.optString("artistId").takeIf { it.isNotBlank() },
                                album = o.optString("album").takeIf { it.isNotBlank() },
                                albumId = o.optString("albumId").takeIf { it.isNotBlank() },
                                durationSecs = if (o.has("durationSecs") && !o.isNull("durationSecs")) {
                                    o.optInt("durationSecs").takeIf { it >= 0 }?.toUInt()
                                } else null,
                                plays = null,
                                thumbnailUrl = o.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                                isExplicit = o.optBoolean("isExplicit", false),
                                isVideo = o.optBoolean("isVideo", false),
                            ),
                            setId = null,
                        )
                    )
                }
            }
            if (tracks.isEmpty()) return@runCatching null
            CollectionDetailInfo(
                id = root.getString("id"),
                isAlbum = root.optBoolean("isAlbum", false),
                saveId = null,
                mixId = null,
                title = root.optString("title", "Playlist"),
                subtitle = root.optString("subtitle"),
                artists = root.optString("artists"),
                description = null,
                thumbnailUrl = root.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                count = tracks.size.toULong(),
                owned = false,
                sorts = emptyList(),
                tracks = tracks,
                continuation = null,
            )
        }.getOrNull()
    }
}
