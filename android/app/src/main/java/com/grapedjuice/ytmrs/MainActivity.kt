package com.grapedjuice.ytmrs

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import coil.imageLoader
import com.google.common.util.concurrent.ListenableFuture
import com.grapedjuice.ytmrs.cast.CastBottomSheet
import com.grapedjuice.ytmrs.cast.CastDevice
import com.grapedjuice.ytmrs.cast.CastManager
import com.grapedjuice.ytmrs.cast.CastState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.ytm_android_bindings.AccountInfo
import uniffi.ytm_android_bindings.CardItem
import uniffi.ytm_android_bindings.CardKind
import uniffi.ytm_android_bindings.CollectionDetailInfo
import uniffi.ytm_android_bindings.CollectionTrackItem
import uniffi.ytm_android_bindings.CreditSectionItem
import uniffi.ytm_android_bindings.HomeChipItem
import uniffi.ytm_android_bindings.PlaylistSortItem
import uniffi.ytm_android_bindings.ResolvedStreamInfo
import uniffi.ytm_android_bindings.SearchFilterValue
import uniffi.ytm_android_bindings.SearchResponseInfo
import uniffi.ytm_android_bindings.SearchSuggestionItem
import uniffi.ytm_android_bindings.SearchSuggestionsInfo
import uniffi.ytm_android_bindings.TrackItem
import uniffi.ytm_android_bindings.TrackRatingValue
import uniffi.ytm_android_bindings.YtmBridge
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

private const val GOOGLE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
private const val YTM_HOME_URL = "https://music.youtube.com/"
private const val YT_HOME_URL = "https://www.youtube.com/"

data class SongMenuTarget(
    val track: TrackItem,
    val removeFromPlaylist: (() -> Unit)? = null,
)

data class CreditsDialogState(
    val trackTitle: String,
    val isLoading: Boolean = false,
    val error: String? = null,
    val credits: List<CreditSectionItem>? = null,
)

data class PlayerUiState(
    val query: String = "",
    val searchFilter: SearchFilterValue = SearchFilterValue.EVERYTHING,
    val isSearching: Boolean = false,
    val isResolvingStream: Boolean = false,
    val results: List<TrackItem> = emptyList(),
    val searchResponse: SearchResponseInfo? = null,
    val searchSuggestions: SearchSuggestionsInfo? = null,
    val showSuggestions: Boolean = false,
    val currentTrack: TrackItem? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val error: String? = null,
    val statusNote: String? = null,
    val account: AccountInfo? = null,
    val isSigningIn: Boolean = false,
    val showLoginWebView: Boolean = false,
    val showAccountDialog: Boolean = false,
    val notificationPermissionGranted: Boolean = true,
    val notificationBannerDismissed: Boolean = false,
    val currentTab: AppTab = AppTab.HOME,
    val showNowPlaying: Boolean = false,
    val libraryTab: LibrarySubTab = LibrarySubTab.PLAYLISTS,
    val playlistsState: LibrarySectionState<List<CardItem>> = LibrarySectionState(),
    val likedState: LibrarySectionState<CollectionDetailInfo> = LibrarySectionState(),
    val albumsState: LibrarySectionState<List<CardItem>> = LibrarySectionState(),
    val artistsState: LibrarySectionState<List<CardItem>> = LibrarySectionState(),
    val detailStack: List<DetailPage> = emptyList(),
    val detailLoading: Boolean = false,
    val detailError: String? = null,
    val isLoadingMorePlaylist: Boolean = false,
    val isLoadingMoreLiked: Boolean = false,
    val currentTrackRating: TrackRatingValue = TrackRatingValue.UNKNOWN,
    val showCreatePlaylistDialog: Boolean = false,
    val createPlaylistSeedTrack: TrackItem? = null,
    val editingPlaylist: CollectionDetailInfo? = null,
    val deletingPlaylist: CollectionDetailInfo? = null,
    val addToPlaylistTrack: TrackItem? = null,
    val queue: List<QueueEntry> = emptyList(),
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val shuffleEnabled: Boolean = false,
    val showQueueSheet: Boolean = false,
    val homeState: HomeUiState = HomeUiState(),
    val homeCdDeck: List<HomeCdPlaylist> = emptyList(),
    val playingDeckPlaylistId: String? = null,
    val pinnedSpeedDialIds: Set<String> = emptySet(),
    val activeSongMenu: SongMenuTarget? = null,
    val activeSongMenuLiked: Boolean = false,
    val creditsDialog: CreditsDialogState? = null,
    val activePlaylistMenu: CollectionDetailInfo? = null,
    val sortPickerPlaylist: CollectionDetailInfo? = null,
    val addTracksToPlaylistTarget: Pair<String, List<TrackItem>>? = null,
    val playlistFindVisible: Boolean = false,
    val playlistFindQuery: String = "",
    val savedCollectionOverrides: Map<String, Boolean> = emptyMap(),
    val savingCollectionIds: Set<String> = emptySet(),
    val showLyricsSheet: Boolean = false,
    val lyricsState: LyricsUiState = LyricsUiState(),
    val settings: AppSettings = AppSettings(),
    val showSettings: Boolean = false,
    val updateState: AppUpdateState = AppUpdateState(),
    val showUpdatePrompt: Boolean = false,
    val pendingPlaylistTitle: String? = null,
    val jamState: JamUiState = JamUiState(),
)

class MainViewModel(
    private val application: Application,
    private val dataDir: File,
) : ViewModel() {

    private val settingsStore = AppSettingsStore(application)
    private val homeCollectionsStore = HomeCollectionsStore(application)
    private val initialSettings = settingsStore.load()

    private val _state = MutableStateFlow(
        PlayerUiState(
            notificationPermissionGranted = hasNotificationPermission(application),
            settings = initialSettings,
            homeCdDeck = homeCollectionsStore.loadCdDeck(),
            pinnedSpeedDialIds = homeCollectionsStore.loadPinnedIds(),
        )
    )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMsFlow: StateFlow<Long> = _positionMs.asStateFlow()

    val downloadsSnapshot: StateFlow<DownloadsSnapshot> = DownloadsStore.snapshot

    val castManager: CastManager = CastManager(
        context = application,
        onRemoteTrackFinished = {
            when (_state.value.repeatMode) {
                Player.REPEAT_MODE_ONE -> {
                    _state.value.currentTrack?.let { cur ->
                        castManager.loadTrack(cur, 0L, autoPlay = true)
                    }
                }
                Player.REPEAT_MODE_ALL -> skipNext()
                else -> {
                    val mc = controller
                    if (mc != null && mc.hasNextMediaItem()) {
                        skipNext()
                    }
                }
            }
        },
        onDisconnected = { lastPosMs ->
            val mc = controller
            if (mc != null && _state.value.currentTrack != null) {
                mc.seekTo(lastPosMs.coerceAtLeast(0L))
                mc.play()
            }
        },
    )
    val castState: StateFlow<CastState> = castManager.state

    private val bridge: YtmBridge by lazy {
        AppBridge.get(application).also {
            it.applySettings(initialSettings.toClientSettingsInput())
        }
    }

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var connectingDeferred: CompletableDeferred<MediaController>? = null
    private var activeTrackList: List<TrackItem> = emptyList()
    private var suggestJob: kotlinx.coroutines.Job? = null
    private val suggestionCache = object : LinkedHashMap<String, Pair<Long, SearchSuggestionsInfo>>(40, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, SearchSuggestionsInfo>>?): Boolean =
            size > 40
    }
    private val searchCache = object : LinkedHashMap<String, Pair<Long, SearchResponseInfo>>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, SearchResponseInfo>>?): Boolean =
            size > 20
    }
    private var autoRadioJob: kotlinx.coroutines.Job? = null
    private var scrobbleJob: kotlinx.coroutines.Job? = null
    private var jamClient: JamClient? = null
    private var jamChatClient: JamChatClient? = null
    private var jamChatPruneJob: kotlinx.coroutines.Job? = null
    private val jamTypingDeadlines = mutableMapOf<String, Pair<String, Long>>() // senderId -> (name, expiresAt)
    private var jamTickJob: kotlinx.coroutines.Job? = null
    private val jamAddedBy = mutableMapOf<String, String>()
    @Volatile
    private var isApplyingJamState: Boolean = false
    @Volatile
    private var isUiForeground: Boolean = true

    fun setUiForeground(foreground: Boolean) {
        isUiForeground = foreground
        if (foreground) {
            controller?.let { mc -> _positionMs.value = mc.currentPosition.coerceAtLeast(0L) }
        }
    }

    private val skipCallback: (Int) -> Unit = { delta ->
        skipInActiveList(delta)
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update {
                if (isPlaying) it.copy(isPlaying = true, error = null) else it.copy(isPlaying = false)
            }
            if (!isApplyingJamState) {
                broadcastJamStateIfHost()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val mc = controller
            _state.update {
                it.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    durationMs = mc?.duration?.takeIf { d -> d > 0L } ?: it.durationMs,
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            controller?.let { syncQueueFromController(it) }
            val currentSettings = _state.value.settings
            val transitionedTrack = TrackMediaMapper.toTrackItem(mediaItem)
            if (!currentSettings.privateMode) {
                transitionedTrack?.let { track ->
                    ListeningHistoryStore.recordPlay(application, track)
                    scheduleListenBrainzScrobble(track, currentSettings)
                }
            }
            if (castManager.state.value.isCasting && transitionedTrack != null &&
                castManager.state.value.activeTrackId != transitionedTrack.id
            ) {
                controller?.pause()
                castManager.loadTrack(transitionedTrack, 0L, autoPlay = true)
            }
            if (!isApplyingJamState) {
                broadcastJamStateIfHost()
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            controller?.let { syncQueueFromController(it) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _state.update { it.copy(repeatMode = repeatMode) }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
        }

        override fun onPlayerError(error: PlaybackException) {
            val cause = error.cause
            android.util.Log.e(
                "ytm-rs",
                "Player error: ${error.errorCodeName} msg=${error.message} cause=${cause?.javaClass?.simpleName}: ${cause?.message}",
                error,
            )
            val raw = "${error.errorCodeName} ${error.message.orEmpty()} ${cause?.message.orEmpty()}"
            val friendly = if (isNetworkErrorMessage(raw)) {
                NO_INTERNET_MESSAGE
            } else {
                val detail = cause?.message?.takeIf { it.isNotBlank() }
                    ?: error.message?.takeIf { it.isNotBlank() && !it.equals("Source error", ignoreCase = true) }
                    ?: error.errorCodeName
                friendlyErrorMessage(detail)
            }
            _state.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    error = friendly,
                )
            }
        }
    }

    init {
        DownloadsStore.ensureLoaded(application)
        PlaybackSettingsBus.publish(initialSettings)
        PlaybackSkipBridge.onSkipRequested = skipCallback

        viewModelScope.launch {
            castManager.state.collect { cs ->
                if (cs.isCasting) {
                    _positionMs.value = cs.remotePositionMs
                    _state.update {
                        it.copy(
                            isPlaying = cs.isRemotePlaying,
                            isBuffering = cs.isRemoteBuffering,
                            durationMs = if (cs.remoteDurationMs > 0L) cs.remoteDurationMs else it.durationMs,
                        )
                    }
                }
            }
        }

        val bannerDismissed = application
            .getSharedPreferences("ytm_rs_prefs", Context.MODE_PRIVATE)
            .getBoolean("notif_banner_dismissed", false)
        val initialJamName = JamProtocol.loadDisplayName(application, null)
        _state.update {
            it.copy(
                notificationBannerDismissed = bannerDismissed,
                jamState = it.jamState.copy(displayName = initialJamName),
            )
        }

        DownloadsStore.getPendingPlaylistTitle(application)?.let { pendingTitle ->
            _state.update { it.copy(pendingPlaylistTitle = pendingTitle) }
        }

        // Show cached Library playlists, albums, and artists immediately (including offline / before refresh).
        val cachedPlaylists = LocalPersistence.loadCachedPlaylists(application)
        val cachedAlbums = LocalPersistence.loadCachedAlbums(application)
        val cachedArtists = LocalPersistence.loadCachedArtists(application)
        if (cachedPlaylists.isNotEmpty() || cachedAlbums.isNotEmpty() || cachedArtists.isNotEmpty()) {
            _state.update {
                it.copy(
                    playlistsState = if (cachedPlaylists.isNotEmpty()) {
                        LibrarySectionState(loaded = false, data = cachedPlaylists)
                    } else it.playlistsState,
                    albumsState = if (cachedAlbums.isNotEmpty()) {
                        LibrarySectionState(loaded = false, data = cachedAlbums)
                    } else it.albumsState,
                    artistsState = if (cachedArtists.isNotEmpty()) {
                        LibrarySectionState(loaded = false, data = cachedArtists)
                    } else it.artistsState,
                )
            }
        }

        // Opt-in last-track restore (off by default so closing stops playback cleanly).
        if (initialSettings.restoreLastTrackOnLaunch) {
            val savedPlayback = LocalPersistence.loadLastTrack(application)
            if (savedPlayback != null) {
                _positionMs.value = savedPlayback.positionMs
                _state.update {
                    it.copy(
                        currentTrack = savedPlayback.track,
                        durationMs = (savedPlayback.track.durationSecs?.toLong() ?: 0L) * 1000L,
                    )
                }
            }
        }

        viewModelScope.launch(Dispatchers.Main) {
            runCatching { awaitController() }
        }

        viewModelScope.launch {
            val savedAccount = withContext(Dispatchers.IO) {
                if (bridge.isSignedIn()) {
                    runCatching { bridge.accountInfo() }.getOrNull()
                } else {
                    null
                }
            }
            if (savedAccount != null) {
                _state.update { it.copy(account = savedAccount) }
                if (_state.value.homeCdDeck.isNotEmpty()) {
                    ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = false)
                }
            }
        }

        viewModelScope.launch {
            val currentVersion = AppUpdater.installedVersionName(application)
            val release = runCatching {
                withContext(Dispatchers.IO) { AppUpdater.checkForUpdate(currentVersion) }
            }.getOrNull()
            if (release != null) {
                _state.update {
                    it.copy(
                        updateState = AppUpdateState(
                            isChecking = false,
                            checkedOnce = true,
                            availableUpdate = release,
                        ),
                        showUpdatePrompt = true,
                    )
                }
            }
        }

        viewModelScope.launch {
            var tick = 0
            while (true) {
                delay(350)
                if (!isUiForeground) continue
                val mc = controller
                if (mc != null && mc.isPlaying) {
                    val pos = mc.currentPosition.coerceAtLeast(0L)
                    _positionMs.value = pos
                    val dur = mc.duration
                    if (dur > _state.value.durationMs) {
                        _state.update { it.copy(durationMs = dur) }
                    }
                    tick += 1
                    if (_state.value.settings.restoreLastTrackOnLaunch && tick % 14 == 0) {
                        _state.value.currentTrack?.let { t ->
                            LocalPersistence.saveLastTrack(application, t, pos)
                        }
                    }
                }
            }
        }
    }

    private suspend fun awaitController(): MediaController = withContext(Dispatchers.Main) {
        controller?.let { existing ->
            if (existing.isConnected) return@withContext existing
        }
        connectingDeferred?.let { pending ->
            if (!pending.isCompleted) return@withContext pending.await()
        }

        val deferred = CompletableDeferred<MediaController>()
        connectingDeferred = deferred
        val token = SessionToken(application, ComponentName(application, PlaybackService::class.java))
        val future = MediaController.Builder(application, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                try {
                    val mc = future.get()
                    mc.addListener(playerListener)
                    controller = mc
                    syncFromController(mc)
                    deferred.complete(mc)
                } catch (t: Throwable) {
                    deferred.completeExceptionally(t)
                }
            },
            ContextCompat.getMainExecutor(application),
        )
        deferred.await()
    }

    private fun syncFromController(mc: MediaController) {
        val restored = TrackMediaMapper.toTrackItem(mc.currentMediaItem)
        _positionMs.value = mc.currentPosition.coerceAtLeast(0L)
        _state.update {
            it.copy(
                currentTrack = restored ?: it.currentTrack,
                isPlaying = mc.isPlaying,
                isBuffering = mc.playbackState == Player.STATE_BUFFERING,
                durationMs = mc.duration.takeIf { d -> d > 0L } ?: it.durationMs,
                repeatMode = mc.repeatMode,
                shuffleEnabled = mc.shuffleModeEnabled,
            )
        }
        syncQueueFromController(mc)
    }

    private fun syncQueueFromController(mc: MediaController) {
        val count = mc.mediaItemCount
        val currentIdx = mc.currentMediaItemIndex
        val entries = buildList(count) {
            for (i in 0 until count) {
                val track = TrackMediaMapper.toTrackItem(mc.getMediaItemAt(i)) ?: continue
                add(QueueEntry(index = i, track = track, isCurrent = i == currentIdx))
            }
        }
        val activeTrack = entries.firstOrNull { it.isCurrent }?.track
            ?: TrackMediaMapper.toTrackItem(mc.currentMediaItem)
        val prevId = _state.value.currentTrack?.id
        _state.update {
            it.copy(
                queue = entries,
                currentTrack = activeTrack ?: it.currentTrack,
                repeatMode = mc.repeatMode,
                shuffleEnabled = mc.shuffleModeEnabled,
            )
        }
        if (activeTrack != null && activeTrack.id != prevId) {
            refreshCurrentTrackRating(activeTrack.id)
            if (_state.value.showLyricsSheet) {
                loadLyricsForTrack(activeTrack, force = true)
            }
        }
    }

    fun setNotificationPermissionGranted(granted: Boolean) {
        _state.update { it.copy(notificationPermissionGranted = granted) }
    }

    fun updateQuery(query: String) {
        _state.update {
            it.copy(
                query = query,
                showSuggestions = query.isNotBlank(),
                searchSuggestions = if (query.isBlank()) null else it.searchSuggestions,
            )
        }
        suggestJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val cacheKey = trimmed.lowercase()
        val cachedEntry = synchronized(suggestionCache) { suggestionCache[cacheKey] }
        if (cachedEntry != null && System.currentTimeMillis() - cachedEntry.first < 120_000L) {
            _state.update { it.copy(searchSuggestions = cachedEntry.second) }
            return
        }
        suggestJob = viewModelScope.launch {
            kotlinx.coroutines.delay(180L)
            val res = runCatching {
                withContext(Dispatchers.IO) { bridge.searchSuggestions(trimmed) }
            }.getOrNull() ?: return@launch
            synchronized(suggestionCache) {
                suggestionCache[cacheKey] = System.currentTimeMillis() to res
            }
            if (_state.value.query.trim() == trimmed && _state.value.showSuggestions) {
                _state.update { it.copy(searchSuggestions = res) }
            }
        }
    }

    fun selectSuggestionQuery(text: String) {
        suggestJob?.cancel()
        _state.update { it.copy(query = text, showSuggestions = false) }
        search()
    }

    fun openLogin() {
        _state.update { it.copy(showLoginWebView = true, error = null) }
    }

    fun dismissLogin() {
        _state.update { it.copy(showLoginWebView = false) }
    }

    fun openAccountDialog() {
        _state.update { it.copy(showAccountDialog = true) }
    }

    fun dismissAccountDialog() {
        _state.update { it.copy(showAccountDialog = false) }
    }

    fun completeLogin(cookieString: String) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    showLoginWebView = false,
                    isSigningIn = true,
                    error = null,
                    statusNote = "Signing in..."
                )
            }
            try {
                val account = withContext(Dispatchers.IO) {
                    bridge.setAuthCookies(cookieString)
                }
                android.util.Log.i("ytm-rs", "signed in as ${account.name ?: "Google account"} (premium=${account.isPremium})")
                _state.update {
                    it.copy(
                        isSigningIn = false,
                        account = account,
                        statusNote = "Signed in${account.name?.let { n -> " as $n" } ?: ""}",
                        homeState = HomeUiState(),
                    )
                }
                if (_state.value.currentTab == AppTab.HOME) {
                    ensureHomeLoaded(force = true, params = null)
                }
            } catch (e: Throwable) {
                android.util.Log.e("ytm-rs", "sign-in failed", e)
                _state.update {
                    it.copy(
                        isSigningIn = false,
                        error = "Sign-in failed: ${e.message ?: e.javaClass.simpleName}",
                        statusNote = null
                    )
                }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                bridge.signOut()
            }
            clearWebViewCookies()
            _state.update {
                it.copy(
                    account = null,
                    showAccountDialog = false,
                    statusNote = "Signed out",
                    playlistsState = LibrarySectionState(),
                    likedState = LibrarySectionState(),
                    albumsState = LibrarySectionState(),
                    artistsState = LibrarySectionState(),
                    detailStack = emptyList(),
                    currentTrackRating = TrackRatingValue.UNKNOWN,
                    homeState = HomeUiState(),
                )
            }
            if (_state.value.currentTab == AppTab.HOME) {
                ensureHomeLoaded(force = true, params = null)
            }
        }
    }

    fun selectTab(tab: AppTab) {
        val leavingSearch = _state.value.currentTab == AppTab.SEARCH && tab != AppTab.SEARCH
        if (leavingSearch) {
            suggestJob?.cancel()
        }
        _state.update {
            it.copy(
                currentTab = tab,
                showSettings = false,
                detailStack = emptyList(),
                detailError = null,
                error = null,
                query = if (leavingSearch) "" else it.query,
                searchResponse = if (leavingSearch) null else it.searchResponse,
                searchSuggestions = if (leavingSearch) null else it.searchSuggestions,
                showSuggestions = if (leavingSearch) false else it.showSuggestions,
                results = if (leavingSearch) emptyList() else it.results,
                isSearching = if (leavingSearch) false else it.isSearching,
                statusNote = if (leavingSearch) null else it.statusNote,
            )
        }
        if (tab == AppTab.HOME && _state.value.settings.homeRecommendationsFeed) {
            ensureHomeLoaded(force = false)
        }
        if (tab == AppTab.LIBRARY && _state.value.account != null) {
            ensureLibraryTabLoaded(_state.value.libraryTab, force = false)
        }
    }

    fun openDownloadsInLibrary() {
        _state.update {
            it.copy(
                currentTab = AppTab.LIBRARY,
                libraryTab = LibrarySubTab.DOWNLOADS,
                showSettings = false,
                showNowPlaying = false,
                showLyricsSheet = false,
                detailStack = emptyList(),
                detailError = null,
                error = null,
            )
        }
        DownloadsStore.ensureLoaded(application)
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    private fun ensureHomeLoaded(force: Boolean, params: String? = _state.value.homeState.selectedParams) {
        val cur = _state.value.homeState
        if (!force && (cur.isLoading || cur.loaded)) return
        _state.update {
            it.copy(
                homeState = cur.copy(
                    isLoading = true,
                    error = null,
                    selectedParams = params,
                )
            )
        }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.homeFeed(params) } }
                .onSuccess { feed ->
                    _state.update {
                        it.copy(
                            homeState = HomeUiState(
                                isLoading = false,
                                loaded = true,
                                selectedParams = params,
                                chips = feed.chips,
                                shelves = feed.shelves,
                                continuation = feed.continuation,
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            homeState = it.homeState.copy(
                                isLoading = false,
                                error = err.message ?: err.javaClass.simpleName,
                            )
                        )
                    }
                }
        }
    }

    fun refreshHome() {
        if (_state.value.settings.homeRecommendationsFeed) {
            ensureHomeLoaded(force = true)
        } else {
            ensureLibraryPlaylistsForPicker(force = true)
        }
    }

    fun ensureHomeFeedLoaded() {
        ensureHomeLoaded(force = false)
    }

    fun ensureLibraryPlaylistsForPicker(force: Boolean) {
        if (_state.value.account == null) return
        ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = force)
    }

    fun ensureLibraryAlbumsForPicker(force: Boolean) {
        if (_state.value.account == null) return
        ensureLibraryTabLoaded(LibrarySubTab.ALBUMS, force = force)
    }

    fun togglePlaylistInCdDeck(card: CardItem) {
        if (card.id.isBlank()) return
        val isAlbum = card.kind == CardKind.ALBUM ||
            card.id.startsWith("MPREb_") ||
            card.id.startsWith("OLAK")
        _state.update { cur ->
            val exists = cur.homeCdDeck.any { it.id == card.id }
            val nextDeck = if (exists) {
                cur.homeCdDeck.filterNot { it.id == card.id }
            } else {
                cur.homeCdDeck + HomeCdPlaylist(
                    id = card.id,
                    title = card.title,
                    subtitle = card.subtitle,
                    thumbnailUrl = card.thumbnailUrl,
                    isAlbum = isAlbum,
                )
            }.filter { it.id.isNotBlank() }.distinctBy { it.id }
            homeCollectionsStore.saveCdDeck(nextDeck)
            cur.copy(homeCdDeck = nextDeck)
        }
    }

    fun openDeckItem(item: HomeCdPlaylist) {
        if (item.isAlbum || item.id.startsWith("MPREb_") || item.id.startsWith("OLAK")) {
            openAlbum(item.id)
        } else {
            openPlaylist(item.id)
        }
    }

    fun removeFromCdDeck(playlistId: String) {
        _state.update { cur ->
            val nextDeck = cur.homeCdDeck.filterNot { it.id == playlistId }
            homeCollectionsStore.saveCdDeck(nextDeck)
            cur.copy(homeCdDeck = nextDeck)
        }
    }

    fun moveCdDeckItem(fromIndex: Int, toIndex: Int) {
        _state.update { cur ->
            val deck = cur.homeCdDeck.toMutableList()
            if (fromIndex !in deck.indices || toIndex !in deck.indices || fromIndex == toIndex) {
                return@update cur
            }
            val item = deck.removeAt(fromIndex)
            deck.add(toIndex, item)
            homeCollectionsStore.saveCdDeck(deck)
            cur.copy(homeCdDeck = deck)
        }
    }

    fun setPinnedToSpeedDial(id: String, pinned: Boolean) {
        _state.update { cur ->
            val next = if (pinned) cur.pinnedSpeedDialIds + id else cur.pinnedSpeedDialIds - id
            homeCollectionsStore.savePinnedIds(next)
            cur.copy(
                pinnedSpeedDialIds = next,
                statusNote = if (pinned) "Pinned to Speed dial" else "Unpinned from Speed dial",
            )
        }
    }

    fun openSongMenu(track: TrackItem, removeFromPlaylist: (() -> Unit)? = null) {
        val knownLiked = _state.value.currentTrack?.id == track.id &&
            _state.value.currentTrackRating == TrackRatingValue.LIKE
        _state.update {
            it.copy(
                activeSongMenu = SongMenuTarget(track, removeFromPlaylist),
                activeSongMenuLiked = knownLiked,
            )
        }
        if (_state.value.account != null) {
            viewModelScope.launch {
                val rating = runCatching {
                    withContext(Dispatchers.IO) { bridge.trackRating(track.id) }
                }.getOrDefault(TrackRatingValue.UNKNOWN)
                _state.update { cur ->
                    if (cur.activeSongMenu?.track?.id == track.id) {
                        cur.copy(activeSongMenuLiked = rating == TrackRatingValue.LIKE)
                    } else {
                        cur
                    }
                }
            }
        }
    }

    fun dismissSongMenu() {
        _state.update { it.copy(activeSongMenu = null) }
    }

    fun toggleSongMenuLike(track: TrackItem) {
        if (_state.value.account == null) {
            dismissSongMenu()
            openLogin()
            return
        }
        val nextLiked = !_state.value.activeSongMenuLiked
        _state.update { cur ->
            cur.copy(
                activeSongMenuLiked = nextLiked,
                currentTrackRating = if (cur.currentTrack?.id == track.id) {
                    if (nextLiked) TrackRatingValue.LIKE else TrackRatingValue.INDIFFERENT
                } else {
                    cur.currentTrackRating
                },
            )
        }
        setTrackLike(track, nextLiked)
    }

    fun saveTrackToLibrary(track: TrackItem) {
        if (_state.value.account == null) {
            openLogin()
            return
        }
        _state.update { it.copy(statusNote = "Saving \"${track.title}\" to library...") }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { bridge.saveTrack(track.id, true) }
            }.onSuccess {
                _state.update { it.copy(statusNote = "Saved \"${track.title}\" to library") }
            }.onFailure { err ->
                _state.update {
                    it.copy(error = "Save failed: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun startMix(videoId: String, mixId: String?, label: String) {
        _state.update { it.copy(statusNote = "Starting mix for $label...", error = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { bridge.startMix(videoId, mixId) }
            }.onSuccess { tracks ->
                if (tracks.isEmpty()) {
                    _state.update { it.copy(statusNote = "No mix tracks returned for \"$label\"") }
                } else {
                    playTrackList(tracks, 0)
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(error = "Mix failed: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun openSongCredits(track: TrackItem) {
        _state.update {
            it.copy(creditsDialog = CreditsDialogState(trackTitle = track.title, isLoading = true))
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { bridge.trackCredits(track.id) }
            }.onSuccess { items ->
                _state.update {
                    it.copy(
                        creditsDialog = CreditsDialogState(
                            trackTitle = track.title,
                            isLoading = false,
                            credits = items,
                        )
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        creditsDialog = CreditsDialogState(
                            trackTitle = track.title,
                            isLoading = false,
                            error = err.message ?: err.javaClass.simpleName,
                        )
                    )
                }
            }
        }
    }

    fun openPlaylistMenu(detail: CollectionDetailInfo) {
        _state.update { it.copy(activePlaylistMenu = detail) }
    }

    fun dismissPlaylistMenu() {
        _state.update { it.copy(activePlaylistMenu = null) }
    }

    fun openPlaylistSortPicker(detail: CollectionDetailInfo) {
        _state.update { it.copy(sortPickerPlaylist = detail) }
    }

    fun dismissPlaylistSortPicker() {
        _state.update { it.copy(sortPickerPlaylist = null) }
    }

    fun swapPlaylistTracks(playlistId: String, fromIndex: Int, toIndex: Int) {
        _state.update { cur ->
            val nextStack = cur.detailStack.map { page ->
                if (page is DetailPage.Collection && page.detail.id == playlistId) {
                    val list = page.detail.tracks.toMutableList()
                    if (fromIndex in list.indices && toIndex in list.indices && fromIndex != toIndex) {
                        val moved = list.removeAt(fromIndex)
                        list.add(toIndex, moved)
                        DetailPage.Collection(page.detail.copy(tracks = list))
                    } else page
                } else page
            }
            cur.copy(detailStack = nextStack)
        }
    }

    fun commitPlaylistTrackMove(detail: CollectionDetailInfo, fromIndex: Int, toIndex: Int) {
        val currentDetail = _state.value.detailStack
            .filterIsInstance<DetailPage.Collection>()
            .lastOrNull { it.detail.id == detail.id }
            ?.detail ?: detail
        val tracks = currentDetail.tracks
        if (toIndex !in tracks.indices) return
        val movedItem = tracks[toIndex]
        val setId = movedItem.setId ?: return
        val successorSetId = tracks.getOrNull(toIndex + 1)?.setId
        val action = org.json.JSONObject().apply {
            put("action", "ACTION_MOVE_VIDEO_BEFORE")
            put("setVideoId", setId)
            if (successorSetId != null) {
                put("movedSetVideoIdSuccessor", successorSetId)
            }
        }
        val actionsJson = org.json.JSONArray().put(action).toString()
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    bridge.sortPlaylist(detail.id, actionsJson)
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(detailError = "Reorder sync failed: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun applyPlaylistSort(detail: CollectionDetailInfo, sort: PlaylistSortItem) {
        _state.update { it.copy(detailLoading = true, detailError = null, statusNote = "Sorting \"${detail.title}\"...") }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    bridge.sortPlaylist(detail.id, sort.actionsJson)
                    bridge.playlist(detail.id, null)
                }
            }.onSuccess { reloaded ->
                _state.update { cur ->
                    val nextStack = cur.detailStack.map { page ->
                        if (page is DetailPage.Collection && page.detail.id == detail.id) {
                            DetailPage.Collection(reloaded)
                        } else page
                    }
                    cur.copy(
                        detailLoading = false,
                        detailStack = nextStack,
                        statusNote = "Sorted by ${sort.name}",
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        detailLoading = false,
                        detailError = "Sort failed: ${err.message ?: err.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    fun showPlaylistFindBar() {
        _state.update { it.copy(playlistFindVisible = true, playlistFindQuery = "") }
    }

    fun updatePlaylistFindQuery(q: String) {
        _state.update { it.copy(playlistFindQuery = q) }
    }

    fun closePlaylistFindBar() {
        _state.update { it.copy(playlistFindVisible = false, playlistFindQuery = "") }
    }

    fun openAddPlaylistTracksToPlaylist(detail: CollectionDetailInfo) {
        if (_state.value.account == null) {
            openLogin()
            return
        }
        val tracks = detail.tracks.map { it.track }
        if (tracks.isEmpty()) return
        _state.update { it.copy(addTracksToPlaylistTarget = detail.title to tracks) }
        ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = false)
    }

    fun dismissAddTracksToPlaylist() {
        _state.update { it.copy(addTracksToPlaylistTarget = null) }
    }

    fun saveTracksBatchToPlaylist(playlist: CardItem, tracks: List<TrackItem>) {
        _state.update {
            it.copy(
                addTracksToPlaylistTarget = null,
                statusNote = "Saving ${tracks.size} tracks to ${playlist.title}...",
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    bridge.addPlaylistTracks(playlist.id, tracks.map { t -> t.id }, true)
                }
            }.onSuccess {
                _state.update { it.copy(statusNote = "Saved to ${playlist.title}") }
            }.onFailure { err ->
                _state.update {
                    it.copy(error = "Save to playlist failed: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun playTracksNext(tracks: List<TrackItem>, label: String) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.Main) {
                    val mc = awaitController()
                    if (mc.mediaItemCount == 0) {
                        playTrackList(tracks, 0)
                    } else {
                        val insertIndex = (mc.currentMediaItemIndex + 1).coerceIn(0, mc.mediaItemCount)
                        mc.addMediaItems(insertIndex, tracks.map(TrackMediaMapper::buildQueuedMediaItem))
                        _state.update { it.copy(statusNote = "Playing \"$label\" next") }
                    }
                }
            }.onFailure { e ->
                _state.update { it.copy(error = "Queue failed: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    fun addTracksToQueue(tracks: List<TrackItem>, label: String) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.Main) {
                    val mc = awaitController()
                    if (mc.mediaItemCount == 0) {
                        playTrackList(tracks, 0)
                    } else {
                        mc.addMediaItems(tracks.map(TrackMediaMapper::buildQueuedMediaItem))
                        _state.update { it.copy(statusNote = "Added \"$label\" to queue") }
                    }
                }
            }.onFailure { e ->
                _state.update { it.copy(error = "Queue failed: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    fun dismissCreditsDialog() {
        _state.update { it.copy(creditsDialog = null) }
    }

    fun selectHomeChip(chip: HomeChipItem) {
        val nextParams = if (chip.selected) null else chip.params
        ensureHomeLoaded(force = true, params = nextParams)
    }

    fun loadMoreHome() {
        val cur = _state.value.homeState
        val token = cur.continuation ?: return
        if (cur.isLoadingMore || cur.isLoading) return
        _state.update { it.copy(homeState = cur.copy(isLoadingMore = true, error = null)) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.homeMore(token) } }
                .onSuccess { page ->
                    _state.update { state ->
                        val existing = state.homeState
                        state.copy(
                            homeState = existing.copy(
                                isLoadingMore = false,
                                shelves = existing.shelves + page.shelves,
                                continuation = page.continuation,
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            homeState = it.homeState.copy(
                                isLoadingMore = false,
                                error = err.message ?: err.javaClass.simpleName,
                            )
                        )
                    }
                }
        }
    }

    fun selectLibrarySubTab(tab: LibrarySubTab) {
        _state.update { it.copy(libraryTab = tab) }
        if (_state.value.account != null) {
            ensureLibraryTabLoaded(tab, force = false)
        }
    }

    fun refreshCurrentLibraryTab() {
        if (_state.value.account == null) return
        ensureLibraryTabLoaded(_state.value.libraryTab, force = true)
    }

    private fun ensureLibraryTabLoaded(tab: LibrarySubTab, force: Boolean) {
        when (tab) {
            LibrarySubTab.PLAYLISTS -> {
                val cur = _state.value.playlistsState
                if (!force && (cur.isLoading || cur.loaded)) return
                _state.update { it.copy(playlistsState = cur.copy(isLoading = true, error = null)) }
                viewModelScope.launch {
                    runCatching { withContext(Dispatchers.IO) { bridge.savedPlaylists() } }
                        .onSuccess { items ->
                            LocalPersistence.saveCachedPlaylists(application, items)
                            val byId = items.associateBy { it.id }
                            _state.update { cur ->
                                val syncedDeck = cur.homeCdDeck.map { cd ->
                                    val fresh = byId[cd.id]
                                    if (fresh != null) {
                                        cd.copy(
                                            title = fresh.title,
                                            subtitle = fresh.subtitle.ifBlank { cd.subtitle },
                                            thumbnailUrl = fresh.thumbnailUrl ?: cd.thumbnailUrl,
                                        )
                                    } else {
                                        cd
                                    }
                                }
                                if (syncedDeck != cur.homeCdDeck) {
                                    homeCollectionsStore.saveCdDeck(syncedDeck)
                                }
                                cur.copy(
                                    playlistsState = LibrarySectionState(loaded = true, data = items),
                                    homeCdDeck = syncedDeck,
                                )
                            }
                        }
                        .onFailure { err ->
                            _state.update {
                                it.copy(
                                    playlistsState = it.playlistsState.copy(
                                        isLoading = false,
                                        error = err.message ?: err.javaClass.simpleName
                                    )
                                )
                            }
                        }
                }
            }

            LibrarySubTab.LIKED -> {
                val cur = _state.value.likedState
                if (!force && (cur.isLoading || cur.loaded)) return
                _state.update { it.copy(likedState = cur.copy(isLoading = true, error = null)) }
                viewModelScope.launch {
                    runCatching { withContext(Dispatchers.IO) { bridge.likedSongs(null) } }
                        .onSuccess { detail ->
                            _state.update {
                                it.copy(likedState = LibrarySectionState(loaded = true, data = detail))
                            }
                        }
                        .onFailure { err ->
                            _state.update {
                                it.copy(
                                    likedState = it.likedState.copy(
                                        isLoading = false,
                                        error = err.message ?: err.javaClass.simpleName
                                    )
                                )
                            }
                        }
                }
            }

            LibrarySubTab.ALBUMS -> {
                val cur = _state.value.albumsState
                if (!force && (cur.isLoading || cur.loaded)) return
                _state.update { it.copy(albumsState = cur.copy(isLoading = true, error = null)) }
                viewModelScope.launch {
                    runCatching { withContext(Dispatchers.IO) { bridge.savedAlbums() } }
                        .onSuccess { items ->
                            LocalPersistence.saveCachedAlbums(application, items)
                            _state.update {
                                it.copy(albumsState = LibrarySectionState(loaded = true, data = items))
                            }
                        }
                        .onFailure { err ->
                            _state.update {
                                it.copy(
                                    albumsState = it.albumsState.copy(
                                        isLoading = false,
                                        error = err.message ?: err.javaClass.simpleName
                                    )
                                )
                            }
                        }
                }
            }

            LibrarySubTab.ARTISTS -> {
                val cur = _state.value.artistsState
                if (!force && (cur.isLoading || cur.loaded)) return
                _state.update { it.copy(artistsState = cur.copy(isLoading = true, error = null)) }
                viewModelScope.launch {
                    runCatching { withContext(Dispatchers.IO) { bridge.subscribedArtists() } }
                        .onSuccess { items ->
                            LocalPersistence.saveCachedArtists(application, items)
                            _state.update {
                                it.copy(artistsState = LibrarySectionState(loaded = true, data = items))
                            }
                        }
                        .onFailure { err ->
                            _state.update {
                                it.copy(
                                    artistsState = it.artistsState.copy(
                                        isLoading = false,
                                        error = err.message ?: err.javaClass.simpleName
                                    )
                                )
                            }
                        }
                }
            }

            LibrarySubTab.DOWNLOADS -> {
                DownloadsStore.ensureLoaded(application)
            }

            LibrarySubTab.HISTORY -> {
                ListeningHistoryStore.ensureLoaded(application)
            }
        }
    }

    fun downloadOrRemoveTrack(track: TrackItem) {
        val existing = DownloadsStore.getDownloadedTrack(application, track.id)
        if (existing != null) {
            DownloadsStore.removeDownloadedTrack(application, track.id)
            _state.update { it.copy(statusNote = "Removed \"${track.title}\" from Downloads") }
        } else {
            DownloadsStore.enqueueSingleTrackDownload(
                context = application,
                bridge = bridge,
                track = track,
                settings = _state.value.settings,
                onStatus = { msg -> _state.update { it.copy(statusNote = msg, error = null) } },
                onError = { err -> _state.update { it.copy(error = err) } },
            )
        }
    }

    fun downloadPlaylist(detail: CollectionDetailInfo) {
        DownloadsStore.enqueuePlaylistDownload(
            context = application,
            bridge = bridge,
            detail = detail,
            settings = _state.value.settings,
            onStatus = { msg -> _state.update { it.copy(statusNote = msg, error = null) } },
            onError = { err -> _state.update { it.copy(error = err) } },
        )
    }

    fun removeDownloadedPlaylist(playlistId: String) {
        DownloadsStore.removeDownloadedPlaylist(application, playlistId)
        _state.update { it.copy(statusNote = "Removed playlist downloads") }
    }

    fun removeDownloadedTrack(trackId: String) {
        DownloadsStore.removeDownloadedTrack(application, trackId)
        _state.update { it.copy(statusNote = "Removed track download") }
    }

    fun cancelActiveDownload() {
        DownloadsStore.cancelActiveDownload()
        DownloadsStore.clearPendingPlaylist(application)
        _state.update { it.copy(pendingPlaylistTitle = null, statusNote = "Download cancelled") }
    }

    fun resumePendingDownload() {
        _state.update { it.copy(pendingPlaylistTitle = null) }
        DownloadsStore.resumePendingPlaylistDownload(
            context = application,
            bridge = bridge,
            settings = _state.value.settings,
            onStatus = { msg -> _state.update { it.copy(statusNote = msg, error = null) } },
            onError = { err -> _state.update { it.copy(error = err) } },
        )
    }

    fun dismissPendingDownload() {
        DownloadsStore.clearPendingPlaylist(application)
        _state.update { it.copy(pendingPlaylistTitle = null) }
    }

    fun clearAllDownloads() {
        DownloadsStore.clearAllDownloads(application)
        _state.update { it.copy(statusNote = "All downloaded files removed") }
    }

    fun dismissUpdatePrompt() {
        _state.update { it.copy(showUpdatePrompt = false) }
    }

    fun checkForUpdates() {
        if (_state.value.updateState.isChecking || _state.value.updateState.isDownloading) return
        _state.update {
            it.copy(
                updateState = it.updateState.copy(
                    isChecking = true,
                    error = null,
                    needsInstallPermission = false,
                )
            )
        }
        viewModelScope.launch {
            val currentVersion = AppUpdater.installedVersionName(application)
            runCatching {
                withContext(Dispatchers.IO) { AppUpdater.checkForUpdate(currentVersion) }
            }.onSuccess { release ->
                _state.update {
                    it.copy(
                        updateState = AppUpdateState(
                            isChecking = false,
                            checkedOnce = true,
                            availableUpdate = release,
                        )
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isChecking = false,
                            checkedOnce = true,
                            error = friendlyErrorMessage(err.message ?: err.javaClass.simpleName),
                        )
                    )
                }
            }
        }
    }

    fun downloadAppUpdate() {
        val release = _state.value.updateState.availableUpdate ?: return
        if (_state.value.updateState.isDownloading) return
        _state.update {
            it.copy(
                updateState = it.updateState.copy(
                    isDownloading = true,
                    bytesRead = 0L,
                    totalBytes = release.apkSizeBytes,
                    downloadedApkPath = null,
                    needsInstallPermission = false,
                    error = null,
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    AppUpdater.downloadApk(application, release) { read, total ->
                        _state.update {
                            it.copy(
                                updateState = it.updateState.copy(
                                    bytesRead = read,
                                    totalBytes = total,
                                )
                            )
                        }
                    }
                }
            }.onSuccess { apkFile ->
                val launched = runCatching { AppUpdater.installApk(application, apkFile) }.getOrDefault(false)
                _state.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadedApkPath = apkFile.absolutePath,
                            needsInstallPermission = !launched,
                        )
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            error = friendlyErrorMessage(err.message ?: err.javaClass.simpleName),
                        )
                    )
                }
            }
        }
    }

    fun installDownloadedUpdate() {
        val path = _state.value.updateState.downloadedApkPath ?: return
        val file = File(path)
        if (!file.isFile) {
            _state.update {
                it.copy(
                    updateState = it.updateState.copy(
                        downloadedApkPath = null,
                        error = "Update APK not found. Please download again.",
                    )
                )
            }
            return
        }
        val launched = runCatching { AppUpdater.installApk(application, file) }.getOrDefault(false)
        _state.update {
            it.copy(
                updateState = it.updateState.copy(needsInstallPermission = !launched)
            )
        }
    }

    fun loadMoreLiked() {
        val current = _state.value.likedState.data ?: return
        val token = current.continuation ?: return
        if (_state.value.isLoadingMoreLiked) return
        _state.update { it.copy(isLoadingMoreLiked = true) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.playlistMore(token) } }
                .onSuccess { page ->
                    _state.update { state ->
                        val existing = state.likedState.data ?: return@update state.copy(isLoadingMoreLiked = false)
                        val updated = existing.copy(
                            tracks = existing.tracks + page.tracks,
                            continuation = page.continuation,
                        )
                        state.copy(
                            isLoadingMoreLiked = false,
                            likedState = state.likedState.copy(data = updated),
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            isLoadingMoreLiked = false,
                            error = err.message ?: err.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    fun openSharedSong(videoId: String) {
        viewModelScope.launch {
            _state.update { it.copy(statusNote = "Opening song...", error = null) }
            val mixTracks = runCatching {
                withContext(Dispatchers.IO) { bridge.startMix(videoId, null) }
            }.getOrDefault(emptyList())
            val primary = mixTracks.firstOrNull { it.id == videoId }
                ?: mixTracks.firstOrNull()
                ?: TrackItem(
                    id = videoId,
                    title = "YouTube Music Track",
                    artists = "",
                    artistId = null,
                    album = null,
                    albumId = null,
                    durationSecs = null,
                    plays = null,
                    thumbnailUrl = null,
                    isExplicit = false,
                    isVideo = false,
                )
            if (mixTracks.isNotEmpty()) {
                val idx = mixTracks.indexOfFirst { it.id == primary.id }.coerceAtLeast(0)
                playTrackList(mixTracks, idx)
            } else {
                playTrack(primary)
            }
            _state.update { it.copy(showNowPlaying = true, statusNote = null) }
        }
    }

    fun openCard(card: CardItem) {
        when (card.kind) {
            CardKind.PLAYLIST -> openPlaylist(card.id)
            CardKind.ALBUM -> openAlbum(card.id)
            CardKind.ARTIST -> openArtist(card.id)
            CardKind.SONG -> {
                val track = card.song ?: TrackItem(
                    id = card.id,
                    title = card.title,
                    artists = card.subtitle,
                    artistId = null,
                    album = null,
                    albumId = null,
                    durationSecs = null,
                    plays = null,
                    thumbnailUrl = card.thumbnailUrl,
                    isExplicit = false,
                    isVideo = false,
                )
                playTrackList(listOf(track), 0)
            }
        }
    }

    fun openPlaylist(id: String) {
        _state.update { it.copy(detailLoading = true, detailError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.playlist(id, null) } }
                .onSuccess { detail ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            detailError = null,
                            playlistFindVisible = false,
                            playlistFindQuery = "",
                            detailStack = it.detailStack + DetailPage.Collection(detail),
                        )
                    }
                }
                .onFailure { err ->
                    val offlineDetail = DownloadsStore.buildOfflinePlaylistDetail(application, id)
                    if (offlineDetail != null) {
                        _state.update {
                            it.copy(
                                detailLoading = false,
                                detailError = null,
                                playlistFindVisible = false,
                                playlistFindQuery = "",
                                detailStack = it.detailStack + DetailPage.Collection(offlineDetail),
                                statusNote = "Opened from Downloads (offline)",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                detailLoading = false,
                                error = err.message ?: err.javaClass.simpleName,
                            )
                        }
                    }
                }
        }
    }

    fun playDeckItem(item: HomeCdPlaylist) {
        val isAlbum = item.isAlbum || item.id.startsWith("MPREb_") || item.id.startsWith("OLAK")
        playDeckCollection(item.id, isAlbum = isAlbum)
    }

    fun playDeckPlaylist(id: String) {
        val isAlbum = id.startsWith("MPREb_") || id.startsWith("OLAK")
        playDeckCollection(id, isAlbum = isAlbum)
    }

    private fun playDeckCollection(id: String, isAlbum: Boolean) {
        if (_state.value.playingDeckPlaylistId != null) return
        val downloadedTracks = DownloadsStore.buildOfflineCollectionTracks(application, id)
        if (downloadedTracks.isNotEmpty()) {
            playTrackList(downloadedTracks, 0)
            return
        }
        _state.update { it.copy(playingDeckPlaylistId = id, error = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (isAlbum) bridge.album(id) else bridge.playlist(id, null)
                }
            }
                .onSuccess { detail ->
                    _state.update { it.copy(playingDeckPlaylistId = null) }
                    val tracks = detail.tracks.map { it.track }
                    if (tracks.isNotEmpty()) {
                        playTrackList(tracks, 0)
                    } else {
                        _state.update { it.copy(statusNote = "\"${detail.title}\" has no tracks to play") }
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            playingDeckPlaylistId = null,
                            error = err.message ?: err.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    fun openAlbum(id: String) {
        _state.update { it.copy(detailLoading = true, detailError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.album(id) } }
                .onSuccess { detail ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            detailError = null,
                            playlistFindVisible = false,
                            playlistFindQuery = "",
                            detailStack = it.detailStack + DetailPage.Collection(detail),
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            error = err.message ?: err.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    fun openTrackArtist(track: TrackItem) {
        val directId = track.artistId?.takeIf { it.isNotBlank() }
        dismissNowPlaying()
        if (directId != null) {
            openArtist(directId)
            return
        }
        val primaryName = track.artists
            .split(",", "&", "Ã¢â‚¬Â¢", "Ã‚Â·")
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            ?: return
        _state.update { it.copy(detailLoading = true, detailError = null, error = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val res = bridge.searchFiltered(primaryName, SearchFilterValue.ARTISTS)
                    (res.cards + res.artists).firstOrNull { it.id.isNotBlank() }?.id
                }
            }.onSuccess { artistId ->
                if (artistId != null) {
                    openArtist(artistId)
                } else {
                    _state.update {
                        it.copy(detailLoading = false, statusNote = "Artist page not found for \"$primaryName\"")
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        detailLoading = false,
                        error = err.message ?: err.javaClass.simpleName,
                    )
                }
            }
        }
    }

    fun openArtist(id: String) {
        _state.update { it.copy(detailLoading = true, detailError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.artist(id) } }
                .onSuccess { detail ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            detailError = null,
                            detailStack = it.detailStack + DetailPage.Artist(detail),
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            error = err.message ?: err.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    fun popDetail() {
        _state.update {
            it.copy(
                detailStack = if (it.detailStack.isNotEmpty()) it.detailStack.dropLast(1) else emptyList(),
                detailError = null,
                playlistFindVisible = false,
                playlistFindQuery = "",
            )
        }
    }

    fun loadMoreCollectionDetail() {
        val top = _state.value.detailStack.lastOrNull() as? DetailPage.Collection ?: return
        val token = top.detail.continuation ?: return
        if (_state.value.isLoadingMorePlaylist) return
        _state.update { it.copy(isLoadingMorePlaylist = true, detailError = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.playlistMore(token) } }
                .onSuccess { page ->
                    _state.update { state ->
                        val updatedStack = state.detailStack.mapIndexed { i, entry ->
                            if (i == state.detailStack.lastIndex && entry is DetailPage.Collection) {
                                DetailPage.Collection(
                                    entry.detail.copy(
                                        tracks = entry.detail.tracks + page.tracks,
                                        continuation = page.continuation,
                                    )
                                )
                            } else entry
                        }
                        state.copy(isLoadingMorePlaylist = false, detailStack = updatedStack)
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            isLoadingMorePlaylist = false,
                            detailError = err.message ?: err.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    fun openCreatePlaylistDialog(seedTrack: TrackItem? = null) {
        _state.update {
            it.copy(
                showCreatePlaylistDialog = true,
                createPlaylistSeedTrack = seedTrack,
                addToPlaylistTrack = null,
            )
        }
    }

    fun dismissCreatePlaylistDialog() {
        _state.update { it.copy(showCreatePlaylistDialog = false, createPlaylistSeedTrack = null) }
    }

    fun createPlaylist(title: String) {
        val seed = _state.value.createPlaylistSeedTrack
        _state.update { it.copy(showCreatePlaylistDialog = false, createPlaylistSeedTrack = null, detailLoading = true) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.createPlaylist(title, seed?.id) } }
                .onSuccess { newId ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            statusNote = "Created playlist \"$title\"",
                        )
                    }
                    ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = true)
                    openPlaylist(newId)
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            error = "Create playlist failed: ${err.message ?: err.javaClass.simpleName}",
                        )
                    }
                }
        }
    }

    fun openEditPlaylist(detail: CollectionDetailInfo) {
        _state.update { it.copy(editingPlaylist = detail) }
    }

    fun dismissEditPlaylist() {
        _state.update { it.copy(editingPlaylist = null) }
    }

    fun savePlaylistEdits(detail: CollectionDetailInfo, newTitle: String, newDesc: String) {
        _state.update { it.copy(editingPlaylist = null, detailLoading = true) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    bridge.editPlaylist(detail.id, newTitle, newDesc, null)
                }
            }.onSuccess {
                _state.update { state ->
                    val updatedStack = state.detailStack.map { page ->
                        if (page is DetailPage.Collection && page.detail.id == detail.id) {
                            DetailPage.Collection(page.detail.copy(title = newTitle, description = newDesc.ifBlank { null }))
                        } else page
                    }
                    state.copy(
                        detailLoading = false,
                        detailStack = updatedStack,
                        statusNote = "Updated \"$newTitle\"",
                    )
                }
                ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = true)
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        detailLoading = false,
                        detailError = "Edit failed: ${err.message ?: err.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    fun requestDeletePlaylist(detail: CollectionDetailInfo) {
        _state.update { it.copy(deletingPlaylist = detail) }
    }

    fun dismissDeletePlaylist() {
        _state.update { it.copy(deletingPlaylist = null) }
    }

    fun confirmDeletePlaylist(detail: CollectionDetailInfo) {
        _state.update { it.copy(deletingPlaylist = null, detailLoading = true) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.deletePlaylist(detail.id) } }
                .onSuccess {
                    _state.update {
                        val nextDeck = it.homeCdDeck.filterNot { cd -> cd.id == detail.id }
                        if (nextDeck != it.homeCdDeck) {
                            homeCollectionsStore.saveCdDeck(nextDeck)
                        }
                        it.copy(
                            detailLoading = false,
                            detailStack = it.detailStack.filterNot { p -> p is DetailPage.Collection && p.detail.id == detail.id },
                            homeCdDeck = nextDeck,
                            statusNote = "Deleted \"${detail.title}\"",
                        )
                    }
                    ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = true)
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            detailError = "Delete failed: ${err.message ?: err.javaClass.simpleName}",
                        )
                    }
                }
        }
    }

    fun openAddToPlaylist(track: TrackItem) {
        if (_state.value.account == null) {
            openLogin()
            return
        }
        _state.update { it.copy(addToPlaylistTrack = track) }
        ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = false)
    }

    fun dismissAddToPlaylist() {
        _state.update { it.copy(addToPlaylistTrack = null) }
    }

    fun addTrackToPlaylist(playlist: CardItem, track: TrackItem) {
        _state.update { it.copy(addToPlaylistTrack = null, statusNote = "Adding to ${playlist.title}...") }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    bridge.addPlaylistTracks(playlist.id, listOf(track.id), true)
                }
            }.onSuccess {
                _state.update { it.copy(statusNote = "Added to ${playlist.title}") }
            }.onFailure { err ->
                _state.update {
                    it.copy(error = "Add to playlist failed: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun removeTrackFromPlaylist(detail: CollectionDetailInfo, item: CollectionTrackItem) {
        _state.update { it.copy(detailLoading = true, detailError = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    bridge.removePlaylistTrack(detail.id, item.track.id, item.setId)
                }
            }.onSuccess {
                _state.update { state ->
                    val updatedStack = state.detailStack.map { page ->
                        if (page is DetailPage.Collection && page.detail.id == detail.id) {
                            val filtered = page.detail.tracks.filterNot {
                                it.track.id == item.track.id && it.setId == item.setId
                            }
                            DetailPage.Collection(page.detail.copy(tracks = filtered))
                        } else page
                    }
                    state.copy(
                        detailLoading = false,
                        detailStack = updatedStack,
                        statusNote = "Removed from playlist",
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        detailLoading = false,
                        detailError = "Remove failed: ${err.message ?: err.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    private fun normalizeCollectionId(id: String): String =
        id.trim().removePrefix("VL").removePrefix("MPSP")

    fun isCollectionSaved(detail: CollectionDetailInfo): Boolean {
        val state = _state.value
        val detailKey = normalizeCollectionId(detail.id)
        val saveKey = detail.saveId?.let(::normalizeCollectionId)
        if (saveKey != null && state.savedCollectionOverrides.containsKey(saveKey)) {
            return state.savedCollectionOverrides[saveKey] == true
        }
        if (state.savedCollectionOverrides.containsKey(detailKey)) {
            return state.savedCollectionOverrides[detailKey] == true
        }
        val libraryCards = if (detail.isAlbum) {
            state.albumsState.data.orEmpty()
        } else {
            state.playlistsState.data.orEmpty()
        }
        return libraryCards.any { card ->
            val cardKey = normalizeCollectionId(card.id)
            cardKey == detailKey || (saveKey != null && cardKey == saveKey)
        }
    }

    fun isCollectionSaving(detail: CollectionDetailInfo): Boolean {
        val saving = _state.value.savingCollectionIds
        val detailKey = normalizeCollectionId(detail.id)
        val saveKey = detail.saveId?.let(::normalizeCollectionId)
        return detailKey in saving || (saveKey != null && saveKey in saving)
    }

    fun toggleSaveCollection(detail: CollectionDetailInfo, save: Boolean) {
        if (_state.value.account == null) {
            openLogin()
            return
        }
        val rawTarget = detail.saveId?.takeIf { it.isNotBlank() }
            ?: detail.id.takeIf { !detail.isAlbum && it.isNotBlank() }
        if (rawTarget == null) {
            val msg = "Couldn't add this album to your library (missing album playlist ID)."
            _state.update { it.copy(detailError = msg) }
            android.widget.Toast.makeText(application, msg, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val cleanId = normalizeCollectionId(rawTarget)
        val detailKey = normalizeCollectionId(detail.id)
        _state.update {
            it.copy(
                savingCollectionIds = it.savingCollectionIds + cleanId + detailKey,
                detailError = null,
            )
        }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.saveCollection(cleanId, save) } }
                .onSuccess {
                    val label = if (save) {
                        "Added \"${detail.title.ifBlank { if (detail.isAlbum) "album" else "playlist" }}\" to your library"
                    } else {
                        "Removed from your library"
                    }
                    _state.update {
                        val overrides = it.savedCollectionOverrides.toMutableMap().apply {
                            put(cleanId, save)
                            put(detailKey, save)
                        }
                        it.copy(
                            statusNote = label,
                            savedCollectionOverrides = overrides,
                            savingCollectionIds = it.savingCollectionIds - cleanId - detailKey,
                            playlistsState = if (!detail.isAlbum) {
                                it.playlistsState.copy(loaded = false)
                            } else {
                                it.playlistsState
                            },
                            albumsState = if (detail.isAlbum) {
                                it.albumsState.copy(loaded = false)
                            } else {
                                it.albumsState
                            },
                        )
                    }
                    android.widget.Toast.makeText(application, label, android.widget.Toast.LENGTH_SHORT).show()
                    if (detail.isAlbum) {
                        ensureLibraryTabLoaded(LibrarySubTab.ALBUMS, force = true)
                    } else {
                        ensureLibraryTabLoaded(LibrarySubTab.PLAYLISTS, force = true)
                    }
                }
                .onFailure { err ->
                    val msg = "Couldn't save to library: ${friendlyErrorMessage(err.message ?: err.javaClass.simpleName)}"
                    _state.update {
                        it.copy(
                            detailError = msg,
                            savingCollectionIds = it.savingCollectionIds - cleanId - detailKey,
                        )
                    }
                    android.widget.Toast.makeText(application, msg, android.widget.Toast.LENGTH_LONG).show()
                }
        }
    }

    fun toggleSubscribeArtist(channelId: String, subscribe: Boolean) {
        if (_state.value.account == null) {
            openLogin()
            return
        }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.setArtistSubscribed(channelId, subscribe) } }
                .onSuccess {
                    _state.update { state ->
                        val updatedStack = state.detailStack.map { page ->
                            if (page is DetailPage.Artist && page.detail.channelId == channelId) {
                                DetailPage.Artist(page.detail.copy(subscribed = subscribe))
                            } else page
                        }
                        state.copy(
                            detailStack = updatedStack,
                            artistsState = state.artistsState.copy(loaded = false),
                            statusNote = if (subscribe) "Subscribed" else "Unsubscribed",
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(error = "Subscription failed: ${err.message ?: err.javaClass.simpleName}")
                    }
                }
        }
    }

    fun setTrackLike(track: TrackItem, liked: Boolean) {
        if (_state.value.account == null) {
            openLogin()
            return
        }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { bridge.setTrackLike(track.id, liked) } }
                .onSuccess {
                    _state.update { state ->
                        val rating = if (state.currentTrack?.id == track.id) {
                            if (liked) TrackRatingValue.LIKE else TrackRatingValue.INDIFFERENT
                        } else state.currentTrackRating
                        state.copy(
                            currentTrackRating = rating,
                            likedState = state.likedState.copy(loaded = false),
                            statusNote = if (liked) "Liked ${track.title}" else "Removed like",
                        )
                    }
                    if (_state.value.currentTab == AppTab.LIBRARY && _state.value.libraryTab == LibrarySubTab.LIKED) {
                        ensureLibraryTabLoaded(LibrarySubTab.LIKED, force = true)
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(error = "Rating failed: ${err.message ?: err.javaClass.simpleName}")
                    }
                }
        }
    }

    fun toggleCurrentTrackLike() {
        val track = _state.value.currentTrack ?: return
        val currentlyLiked = _state.value.currentTrackRating == TrackRatingValue.LIKE
        setTrackLike(track, !currentlyLiked)
    }

    private fun refreshCurrentTrackRating(videoId: String) {
        if (_state.value.account == null) {
            _state.update { it.copy(currentTrackRating = TrackRatingValue.UNKNOWN) }
            return
        }
        viewModelScope.launch {
            val rating = withContext(Dispatchers.IO) {
                runCatching { bridge.trackRating(videoId) }.getOrDefault(TrackRatingValue.UNKNOWN)
            }
            if (_state.value.currentTrack?.id == videoId) {
                _state.update { it.copy(currentTrackRating = rating) }
            }
        }
    }

    fun playTrackList(tracks: List<TrackItem>, index: Int, shuffled: Boolean = false) {
        if (tracks.isEmpty()) return
        autoRadioJob?.cancel()
        activeTrackList = tracks
        val safeIdx = if (shuffled) tracks.indices.random() else index.coerceIn(0, tracks.lastIndex)
        val targetTrack = tracks[safeIdx]
        val mediaItems = tracks.map { TrackMediaMapper.buildQueuedMediaItem(it) }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    currentTrack = targetTrack,
                    currentTrackRating = TrackRatingValue.UNKNOWN,
                    error = null,
                    statusNote = if (shuffled) "Shuffling ${tracks.size} tracks" else "${tracks.size} tracks queued",
                )
            }
            refreshCurrentTrackRating(targetTrack.id)
            runCatching {
                withContext(Dispatchers.Main) {
                    val mc = awaitController()
                    mc.shuffleModeEnabled = shuffled
                    mc.setMediaItems(mediaItems, safeIdx, 0L)
                    mc.prepare()
                    mc.play()
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(error = "Playback failed: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    fun shuffleTrackList(tracks: List<TrackItem>) {
        playTrackList(tracks, 0, shuffled = true)
    }

    fun playNext(track: TrackItem) {
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestQueue) {
                jamClient?.request(JamCmd.Next(track))
                android.widget.Toast.makeText(application, "Queued \"${track.title}\" next in Jam", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                android.widget.Toast.makeText(application, "The host turned off adding songs", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.Main) {
                    val mc = awaitController()
                    if (mc.mediaItemCount == 0) {
                        playTrack(track)
                    } else {
                        val insertIndex = (mc.currentMediaItemIndex + 1).coerceIn(0, mc.mediaItemCount)
                        mc.addMediaItem(insertIndex, TrackMediaMapper.buildQueuedMediaItem(track))
                        _state.update { it.copy(statusNote = "Playing \"${track.title}\" next") }
                        broadcastJamStateIfHost()
                    }
                }
            }.onFailure { e ->
                _state.update { it.copy(error = "Queue failed: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    fun addToQueue(track: TrackItem) {
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestQueue) {
                jamClient?.request(JamCmd.Add(track))
                android.widget.Toast.makeText(application, "Added \"${track.title}\" to Jam queue", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                android.widget.Toast.makeText(application, "The host turned off adding songs", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.Main) {
                    val mc = awaitController()
                    if (mc.mediaItemCount == 0) {
                        playTrack(track)
                    } else {
                        mc.addMediaItem(TrackMediaMapper.buildQueuedMediaItem(track))
                        _state.update { it.copy(statusNote = "Added \"${track.title}\" to queue") }
                        broadcastJamStateIfHost()
                    }
                }
            }.onFailure { e ->
                _state.update { it.copy(error = "Queue failed: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    fun currentPlaybackPositionMs(): Long {
        if (castManager.state.value.isCasting) {
            return castManager.state.value.remotePositionMs
        }
        return controller?.currentPosition?.coerceAtLeast(0L) ?: _positionMs.value
    }

    fun stopPlaybackAndClear() {
        jamTickJob?.cancel()
        jamTickJob = null
        stopJamChatAndWipe()
        jamClient?.leaveRoom()
        jamClient = null
        controller?.run {
            playWhenReady = false
            stop()
            clearMediaItems()
        }
        PlaybackSkipBridge.onSkipRequested = null
    }

    fun openQueueSheet() {
        _state.update { it.copy(showQueueSheet = true) }
    }

    fun dismissQueueSheet() {
        _state.update { it.copy(showQueueSheet = false) }
    }

    fun openLyricsSheet() {
        _state.update { it.copy(showLyricsSheet = true) }
        val track = _state.value.currentTrack ?: return
        loadLyricsForTrack(track, force = false)
    }

    fun dismissLyricsSheet() {
        _state.update { it.copy(showLyricsSheet = false) }
    }

    fun openNowPlaying() {
        if (_state.value.currentTrack != null) {
            _state.update { it.copy(showNowPlaying = true) }
        }
    }

    fun dismissNowPlaying() {
        _state.update { it.copy(showNowPlaying = false) }
    }

    fun openSettings() {
        _state.update { it.copy(showSettings = true, showAccountDialog = false) }
    }

    fun dismissSettings() {
        _state.update { it.copy(showSettings = false) }
    }

    fun updateSettings(newSettings: AppSettings) {
        val old = _state.value.settings
        settingsStore.save(newSettings)
        _state.update { it.copy(settings = newSettings) }
        PlaybackSettingsBus.publish(newSettings)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                bridge.applySettings(newSettings.toClientSettingsInput())
            }
            if (old.audioPreference != newSettings.audioPreference || old.privateMode != newSettings.privateMode) {
                ResolvedStreamCache.clear()
                StreamHeaderRegistry.clear()
            }
            if (old.externalLyrics != newSettings.externalLyrics) {
                _state.update { it.copy(lyricsState = LyricsUiState()) }
            }
            if (newSettings.homeRecommendationsFeed && !old.homeRecommendationsFeed) {
                ensureHomeLoaded(force = false)
            }
            if (old.includeVideos != newSettings.includeVideos || old.privateMode != newSettings.privateMode) {
                _state.update { it.copy(homeState = it.homeState.copy(loaded = false)) }
                if (_state.value.currentTab == AppTab.HOME) {
                    ensureHomeLoaded(force = true, params = _state.value.homeState.selectedParams)
                }
            }
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private fun scheduleListenBrainzScrobble(track: TrackItem, settings: AppSettings) {
        scrobbleJob?.cancel()
        if (!settings.listenBrainzEnabled || settings.privateMode) return
        val token = ListenBrainzTokenStore.loadToken(application)
        if (token.isBlank()) return
        val trackId = track.id
        val durationMs = (track.durationSecs?.toLong() ?: 180L) * 1000L
        val waitMs = minOf(30_000L, maxOf(5_000L, durationMs / 2L))
        scrobbleJob = viewModelScope.launch {
            ListenBrainzClient.submitPlayingNow(token, track)
            kotlinx.coroutines.delay(waitMs)
            val latestSettings = _state.value.settings
            if (!latestSettings.listenBrainzEnabled || latestSettings.privateMode) return@launch
            if (controller?.currentMediaItem?.mediaId == trackId && controller?.isPlaying == true) {
                ListenBrainzClient.submitListen(token, track, System.currentTimeMillis() / 1000L)
            }
        }
    }

    fun restoreBackup(payload: AppBackupPayload) {
        updateSettings(payload.settings)
        if (payload.cdDeck.isNotEmpty()) {
            homeCollectionsStore.saveCdDeck(payload.cdDeck)
            _state.update { it.copy(homeCdDeck = payload.cdDeck) }
        }
        if (payload.history.isNotEmpty()) {
            ListeningHistoryStore.replaceAll(application, payload.history)
        }
    }

    fun clearAllCaches() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                bridge.clearCaches()
                ResolvedStreamCache.clear()
                StreamHeaderRegistry.clear()
                GooglevideoRangedDataSource.clearAllCaches()
                StreamFileCache.clear(application)
                clearSongPaletteCache()
                LocalPersistence.clearAllLibraryCaches(application)
                LyricsTranslator.clearCache(application)
                synchronized(suggestionCache) { suggestionCache.clear() }
                runCatching {
                    val loader = application.imageLoader
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                }
            }
            _state.update {
                it.copy(
                    lyricsState = LyricsUiState(),
                    statusNote = "Local caches cleared",
                )
            }
        }
    }

    fun retryLyrics() {
        val track = _state.value.currentTrack ?: return
        loadLyricsForTrack(track, force = true)
    }

    private fun loadLyricsForTrack(track: TrackItem, force: Boolean) {
        val cur = _state.value.lyricsState
        if (!force && cur.trackId == track.id && (cur.isLoading || cur.data != null)) return
        _state.update {
            it.copy(
                lyricsState = LyricsUiState(
                    trackId = track.id,
                    isLoading = true,
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    bridge.getLyrics(
                        videoId = track.id,
                        title = track.title,
                        artist = track.artists,
                        album = track.album,
                        durationSecs = track.durationSecs,
                    )
                }
            }.onSuccess { info ->
                if (_state.value.currentTrack?.id == track.id) {
                    _state.update {
                        it.copy(
                            lyricsState = LyricsUiState(
                                trackId = track.id,
                                isLoading = false,
                                data = info,
                            )
                        )
                    }
                }
            }.onFailure { err ->
                if (_state.value.currentTrack?.id == track.id) {
                    _state.update {
                        it.copy(
                            lyricsState = LyricsUiState(
                                trackId = track.id,
                                isLoading = false,
                                error = err.message ?: err.javaClass.simpleName,
                            )
                        )
                    }
                }
            }
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestControl) {
                jamClient?.request(JamCmd.Jump(index))
            } else {
                android.widget.Toast.makeText(application, "Only the host can control playback", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val mc = controller ?: return
        if (index !in 0 until mc.mediaItemCount) return
        mc.seekTo(index, 0L)
        mc.prepare()
        mc.play()
        broadcastJamStateIfHost()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestControl || jam.guestQueue) {
                jamClient?.request(JamCmd.Move(fromIndex, toIndex))
            } else {
                android.widget.Toast.makeText(application, "Only the host can reorder the queue", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val mc = controller ?: return
        if (fromIndex !in 0 until mc.mediaItemCount || toIndex !in 0 until mc.mediaItemCount) return
        if (fromIndex != toIndex) {
            mc.moveMediaItem(fromIndex, toIndex)
            broadcastJamStateIfHost()
        }
    }

    fun removeQueueItem(index: Int) {
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestControl || jam.guestQueue) {
                jamClient?.request(JamCmd.Remove(index))
            } else {
                android.widget.Toast.makeText(application, "Only the host can edit the queue", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val mc = controller ?: return
        if (index !in 0 until mc.mediaItemCount) return
        mc.removeMediaItem(index)
        broadcastJamStateIfHost()
    }

    fun clearUpcomingQueue() {
        val mc = controller ?: return
        val cur = mc.currentMediaItemIndex
        if (mc.mediaItemCount <= 1) return
        if (cur in 0 until mc.mediaItemCount) {
            if (cur + 1 < mc.mediaItemCount) {
                mc.removeMediaItems(cur + 1, mc.mediaItemCount)
            }
            if (cur > 0) {
                mc.removeMediaItems(0, cur)
            }
        }
    }

    fun toggleRepeatMode() {
        val currentMode = controller?.repeatMode ?: _state.value.repeatMode
        // Cycle OFF -> ONE (loop current song immediately!) -> ALL (loop queue) -> OFF.
        val nextMode = when (currentMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        controller?.repeatMode = nextMode
        _state.update { it.copy(repeatMode = nextMode) }
        val toastMsg = when (nextMode) {
            Player.REPEAT_MODE_ONE -> "Looping this song"
            Player.REPEAT_MODE_ALL -> "Looping queue"
            else -> "Loop off"
        }
        android.widget.Toast.makeText(application, toastMsg, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun toggleShuffleMode() {
        val mc = controller ?: return
        mc.shuffleModeEnabled = !mc.shuffleModeEnabled
    }

    fun selectSearchFilter(filter: SearchFilterValue) {
        if (_state.value.searchFilter == filter) return
        _state.update { it.copy(searchFilter = filter) }
        if (_state.value.query.trim().isNotEmpty()) {
            search()
        }
    }

    fun search(autoplayFirst: Boolean = false) {
        val q = _state.value.query.trim()
        if (q.isEmpty()) return
        suggestJob?.cancel()
        val filter = if (autoplayFirst) SearchFilterValue.SONGS else _state.value.searchFilter
        val cacheKey = "${filter.name}:${q.lowercase()}"
        val cached = synchronized(searchCache) { searchCache[cacheKey] }
        if (cached != null && System.currentTimeMillis() - cached.first < 120_000L) {
            val res = cached.second
            _state.update {
                it.copy(
                    isSearching = false,
                    showSuggestions = false,
                    error = null,
                    results = res.tracks,
                    searchResponse = res,
                    statusNote = if (res.isEmptyFor(filter)) "No results found for \"$q\"" else null,
                )
            }
            if (autoplayFirst && res.tracks.isNotEmpty()) {
                playTrack(res.tracks.first())
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isSearching = true, showSuggestions = false, error = null) }
            try {
                val res = withContext(Dispatchers.IO) { bridge.searchFiltered(q, filter) }
                synchronized(searchCache) {
                    searchCache[cacheKey] = System.currentTimeMillis() to res
                }
                val empty = res.isEmptyFor(filter)
                android.util.Log.i(
                    "ytm-rs",
                    "search($filter) -> tracks=${res.tracks.size}, cards=${res.cards.size}"
                )
                _state.update {
                    it.copy(
                        isSearching = false,
                        results = res.tracks,
                        searchResponse = res,
                        statusNote = if (empty) "No results found for \"$q\"" else null,
                    )
                }
                if (autoplayFirst && res.tracks.isNotEmpty()) {
                    playTrack(res.tracks.first())
                }
            } catch (e: Throwable) {
                android.util.Log.e("ytm-rs", "search failed", e)
                _state.update {
                    it.copy(
                        isSearching = false,
                        error = "Search failed: ${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun dismissNotificationBanner() {
        application
            .getSharedPreferences("ytm_rs_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("notif_banner_dismissed", true)
            .apply()
        _state.update { it.copy(notificationBannerDismissed = true) }
    }

    fun playTrack(track: TrackItem, keepActiveList: Boolean = false) {
        autoRadioJob?.cancel()
        if (!keepActiveList) {
            val results = _state.value.results
            if (results.any { it.id == track.id }) {
                activeTrackList = results
            } else if (activeTrackList.none { it.id == track.id }) {
                activeTrackList = listOf(track)
            }
        }
        val mediaItem = TrackMediaMapper.buildQueuedMediaItem(track)
        val initialDurationMs = (track.durationSecs?.toLong() ?: 0L) * 1000L
        viewModelScope.launch {
            _state.update {
                it.copy(
                    currentTrack = track,
                    currentTrackRating = TrackRatingValue.UNKNOWN,
                    durationMs = initialDurationMs,
                    isResolvingStream = false,
                    error = null,
                    statusNote = null,
                )
            }
            refreshCurrentTrackRating(track.id)
            runCatching {
                withContext(Dispatchers.Main) {
                    val mc = awaitController()
                    mc.setMediaItems(listOf(mediaItem), 0, 0L)
                    mc.prepare()
                    if (castManager.state.value.isCasting) {
                        mc.pause()
                        castManager.loadTrack(track, 0L, autoPlay = true)
                    } else {
                        mc.play()
                    }
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isResolvingStream = false,
                        error = friendlyErrorMessage(e.message ?: e.javaClass.simpleName),
                        statusNote = null,
                    )
                }
                return@launch
            }

            // Populate "Up Next" automatically with similar songs (YTM Radio) when playing a single track.
            autoRadioJob = viewModelScope.launch {
                val similar = runCatching {
                    withContext(Dispatchers.IO) {
                        bridge.startMix(track.id, null)
                            .filter { it.id.isNotBlank() && it.id != track.id }
                            .distinctBy { it.id }
                    }
                }.getOrNull() ?: return@launch
                if (similar.isEmpty()) return@launch
                withContext(Dispatchers.Main) {
                    val mc = controller ?: return@withContext
                    // Only append if the same single track is still the sole item in queue.
                    if (mc.currentMediaItem?.mediaId == track.id && mc.mediaItemCount == 1) {
                        activeTrackList = listOf(track) + similar
                        mc.addMediaItems(similar.map(TrackMediaMapper::buildQueuedMediaItem))
                    }
                }
            }
        }
    }

    private fun skipInActiveList(delta: Int) {
        val list = activeTrackList.ifEmpty { _state.value.results }
        if (list.isEmpty()) {
            controller?.seekTo(0L)
            return
        }
        val currentId = _state.value.currentTrack?.id
        val idx = list.indexOfFirst { it.id == currentId }
        val nextIndex = when {
            idx < 0 -> 0
            delta > 0 -> (idx + 1) % list.size
            idx > 0 -> idx - 1
            else -> null
        }
        if (nextIndex == null) {
            controller?.seekTo(0L)
        } else {
            playTrack(list[nextIndex], keepActiveList = true)
        }
    }

    fun openCastSheet() {
        castManager.openSheet()
    }

    fun dismissCastSheet() {
        castManager.dismissSheet()
    }

    fun refreshCastDevices() {
        castManager.startDiscovery()
    }

    fun selectCastDevice(device: CastDevice) {
        val currentTrack = _state.value.currentTrack
        val posMs = controller?.currentPosition?.coerceAtLeast(0L) ?: _positionMs.value
        val wasPlaying = _state.value.isPlaying
        controller?.pause()
        castManager.connectAndCast(
            device = device,
            track = currentTrack,
            positionMs = posMs,
            autoPlay = wasPlaying || currentTrack != null,
        )
    }

    fun disconnectCast() {
        castManager.disconnect(notifyResume = true)
    }

    fun setCastVolume(level: Float) {
        castManager.setVolume(level)
    }

    fun togglePlayPause() {
        if (castManager.state.value.isCasting) {
            castManager.togglePlayPause()
            return
        }
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestControl) {
                jamClient?.request(JamCmd.Toggle)
            } else {
                android.widget.Toast.makeText(application, "Only the host can control playback", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val mc = controller ?: return
        if (mc.isPlaying) {
            mc.pause()
        } else {
            mc.play()
        }
    }

    fun skipNext() {
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestControl) {
                jamClient?.request(JamCmd.Skip)
            } else {
                android.widget.Toast.makeText(application, "Only the host can control playback", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        controller?.seekToNext()
    }

    fun skipPrevious() {
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestControl) {
                jamClient?.request(JamCmd.Prev)
            } else {
                android.widget.Toast.makeText(application, "Only the host can control playback", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        controller?.seekToPrevious()
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        if (castManager.state.value.isCasting) {
            castManager.seekTo(clamped)
            _positionMs.value = clamped
            return
        }
        val jam = _state.value.jamState
        if (jam.isActive && !jam.isHost) {
            if (jam.guestControl) {
                jamClient?.request(JamCmd.Seek(clamped))
            } else {
                android.widget.Toast.makeText(application, "Only the host can control playback", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        controller?.seekTo(clamped)
        _positionMs.value = clamped
        broadcastJamStateIfHost()
    }

    // ---- Jam (listen together) ----

    fun openJamSheet() {
        val currentName = _state.value.jamState.displayName
        val fallbackName = _state.value.account?.name
        val resolvedName = if (currentName == "Guest" && !fallbackName.isNullOrBlank()) {
            fallbackName.take(24)
        } else currentName
        _state.update {
            it.copy(
                jamState = it.jamState.copy(
                    showSheet = true,
                    displayName = resolvedName,
                    error = null,
                    notice = null,
                )
            )
        }
    }

    fun dismissJamSheet() {
        _state.update { it.copy(jamState = it.jamState.copy(showSheet = false)) }
    }

    fun updateJamDisplayName(name: String) {
        val clean = name.take(24)
        JamProtocol.saveDisplayName(application, clean)
        _state.update { it.copy(jamState = it.jamState.copy(displayName = clean)) }
    }

    fun hostJam() {
        val code = JamProtocol.generateCode()
        connectJam(code = code, create = true)
    }

    fun joinJam(rawCodeOrLink: String) {
        val normalized = JamProtocol.normalizeCode(rawCodeOrLink)
        if (normalized == null) {
            _state.update {
                it.copy(
                    jamState = it.jamState.copy(
                        showSheet = true,
                        error = "Codes are 6 letters and numbers (or paste a valid invite link).",
                    )
                )
            }
            return
        }
        // Guard against re-connecting to the room we're already inside (which would drop host role).
        val cur = _state.value.jamState
        if (cur.isActive && cur.code == normalized) {
            openJamSheet()
            return
        }
        connectJam(code = normalized, create = false)
    }

    fun selectJamTab(tab: Int) {
        _state.update {
            it.copy(
                jamState = it.jamState.copy(
                    activeTab = tab,
                    unreadChatCount = if (tab == 1) 0 else it.jamState.unreadChatCount,
                )
            )
        }
    }

    fun sendJamChatMessage(text: String, replyTo: JamChatMessage?) {
        val sent = jamChatClient?.sendMessage(text, replyTo) ?: return
        _state.update { cur ->
            val pruned = pruneExpiredMessages(cur.jamState.chatMessages + sent)
            cur.copy(jamState = cur.jamState.copy(chatMessages = pruned))
        }
    }

    fun reactJamChatMessage(messageId: String, emoji: String?) {
        val myChatId = _state.value.jamState.chatClientId.ifEmpty { _state.value.jamState.youId.orEmpty() }
        if (myChatId.isEmpty()) return
        jamChatClient?.sendReaction(messageId, emoji)
        applyJamChatReaction(messageId, myChatId, emoji)
    }

    fun notifyJamTyping() {
        jamChatClient?.sendTyping()
    }

    private fun startJamChat(code: String, chatClientId: String) {
        stopJamChatAndWipe()
        val chat = JamChatClient(
            roomCode = code,
            myIdProvider = { _state.value.jamState.chatClientId.ifEmpty { _state.value.jamState.youId.orEmpty() } },
            myNameProvider = { _state.value.jamState.displayName.ifBlank { "Guest" } },
            onEvent = ::handleJamChatEvent,
        )
        jamChatClient = chat
        chat.start()
        jamChatPruneJob = viewModelScope.launch(Dispatchers.Main) {
            while (jamChatClient != null) {
                kotlinx.coroutines.delay(15_000L)
                val now = System.currentTimeMillis()
                val activeTyping = synchronized(jamTypingDeadlines) {
                    jamTypingDeadlines.entries.removeAll { it.value.second <= now }
                    jamTypingDeadlines.values.map { it.first }.distinct()
                }
                _state.update { cur ->
                    val pruned = pruneExpiredMessages(cur.jamState.chatMessages, now)
                    if (pruned.size == cur.jamState.chatMessages.size && activeTyping == cur.jamState.typingUsers) {
                        cur
                    } else {
                        cur.copy(
                            jamState = cur.jamState.copy(
                                chatMessages = pruned,
                                typingUsers = activeTyping,
                            )
                        )
                    }
                }
            }
        }
    }

    private fun stopJamChatAndWipe() {
        jamChatPruneJob?.cancel()
        jamChatPruneJob = null
        jamChatClient?.close()
        jamChatClient = null
        synchronized(jamTypingDeadlines) { jamTypingDeadlines.clear() }
        _state.update {
            it.copy(
                jamState = it.jamState.copy(
                    chatMessages = emptyList(),
                    unreadChatCount = 0,
                    typingUsers = emptyList(),
                    activeTab = 0,
                )
            )
        }
    }

    private fun pruneExpiredMessages(
        list: List<JamChatMessage>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<JamChatMessage> = list.filter { nowMs - it.sentAtMs < JamChatClient.ONE_HOUR_MS }

    private fun applyJamChatReaction(messageId: String, senderId: String, emoji: String?) {
        _state.update { cur ->
            val updated = cur.jamState.chatMessages.map { msg ->
                if (msg.id != messageId) msg
                else {
                    val nextMap = msg.reactions.toMutableMap()
                    if (emoji.isNullOrBlank()) nextMap.remove(senderId) else nextMap[senderId] = emoji
                    msg.copy(reactions = nextMap)
                }
            }
            cur.copy(jamState = cur.jamState.copy(chatMessages = updated))
        }
    }

    private fun handleJamChatEvent(event: JamChatEvent) {
        when (event) {
            is JamChatEvent.MessageReceived -> {
                _state.update { cur ->
                    val myChatId = cur.jamState.chatClientId
                    val patched = event.message.copy(
                        isMine = event.message.isMine ||
                            (myChatId.isNotEmpty() && event.message.senderId == myChatId)
                    )
                    // Avoid duplicates if echoed back.
                    if (cur.jamState.chatMessages.any { it.id == patched.id }) {
                        return@update cur
                    }
                    val isViewingChat = cur.jamState.showSheet && cur.jamState.activeTab == 1
                    val nextUnread = if (isViewingChat || patched.isMine) 0 else cur.jamState.unreadChatCount + 1
                    val pruned = pruneExpiredMessages(cur.jamState.chatMessages + patched)
                    synchronized(jamTypingDeadlines) { jamTypingDeadlines.remove(patched.senderId) }
                    val activeTyping = synchronized(jamTypingDeadlines) {
                        jamTypingDeadlines.values.map { it.first }.distinct()
                    }
                    cur.copy(
                        jamState = cur.jamState.copy(
                            chatMessages = pruned,
                            unreadChatCount = nextUnread,
                            typingUsers = activeTyping,
                        )
                    )
                }
            }

            is JamChatEvent.ReactionReceived -> {
                applyJamChatReaction(event.messageId, event.senderId, event.emoji)
            }

            is JamChatEvent.TypingReceived -> {
                val now = System.currentTimeMillis()
                val activeTyping = synchronized(jamTypingDeadlines) {
                    jamTypingDeadlines[event.senderId] = event.senderName to (now + 4_000L)
                    jamTypingDeadlines.entries.removeAll { it.value.second <= now }
                    jamTypingDeadlines.values.map { it.first }.distinct()
                }
                _state.update { cur ->
                    cur.copy(jamState = cur.jamState.copy(typingUsers = activeTyping))
                }
            }

            is JamChatEvent.Error -> {
                android.widget.Toast.makeText(application, event.message, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun connectJam(code: String, create: Boolean) {
        jamTickJob?.cancel()
        jamTickJob = null
        stopJamChatAndWipe()
        jamClient?.leaveRoom()
        jamClient = null
        jamAddedBy.clear()

        val name = _state.value.jamState.displayName.trim().ifBlank {
            _state.value.account?.name?.trim()?.takeIf { it.isNotBlank() } ?: "Guest"
        }.take(24)
        JamProtocol.saveDisplayName(application, name)

        _state.update {
            it.copy(
                jamState = it.jamState.copy(
                    showSheet = true,
                    status = JamConnectionStatus.CONNECTING,
                    code = code,
                    displayName = name,
                    error = null,
                    notice = null,
                    members = emptyList(),
                    youId = null,
                    hostId = null,
                    chatClientId = java.util.UUID.randomUUID().toString(),
                    activeTab = 0,
                )
            )
        }

        val chatId = _state.value.jamState.chatClientId
        val client = JamClient(
            code = code,
            initialCreate = create,
            displayName = name,
            onEvent = ::handleJamEvent,
        )
        jamClient = client
        client.start()
        startJamChat(code, chatId)
    }

    fun leaveOrEndJam() {
        val isHost = _state.value.jamState.isHost
        jamTickJob?.cancel()
        jamTickJob = null
        stopJamChatAndWipe()
        val client = jamClient
        jamClient = null
        jamAddedBy.clear()
        if (isHost) {
            client?.endRoom()
        } else {
            client?.leaveRoom()
        }
        _state.update {
            it.copy(
                jamState = it.jamState.copy(
                    status = JamConnectionStatus.IDLE,
                    code = null,
                    youId = null,
                    hostId = null,
                    members = emptyList(),
                    error = null,
                    notice = null,
                )
            )
        }
    }

    fun setJamGuestControl(enabled: Boolean) {
        val cur = _state.value.jamState
        if (!cur.isActive || !cur.isHost) return
        _state.update { it.copy(jamState = it.jamState.copy(guestControl = enabled)) }
        jamClient?.setControl(control = enabled, queue = cur.guestQueue)
    }

    fun setJamGuestQueue(enabled: Boolean) {
        val cur = _state.value.jamState
        if (!cur.isActive || !cur.isHost) return
        _state.update { it.copy(jamState = it.jamState.copy(guestQueue = enabled)) }
        jamClient?.setControl(control = cur.guestControl, queue = enabled)
    }

    private fun handleJamEvent(event: JamEvent) {
        when (event) {
            is JamEvent.Welcome -> {
                val nowHost = event.you == event.host
                _state.update {
                    it.copy(
                        jamState = it.jamState.copy(
                            status = JamConnectionStatus.CONNECTED,
                            youId = event.you,
                            hostId = event.host,
                            guestControl = event.control,
                            guestQueue = event.queue,
                            members = event.members,
                            error = null,
                            notice = if (nowHost) "Jam started! Share the code or link." else "Joined jam room",
                        )
                    )
                }
                if (nowHost) {
                    broadcastJamStateIfHost()
                    startJamTickLoop()
                } else {
                    jamTickJob?.cancel()
                    jamTickJob = null
                }
            }

            is JamEvent.Members -> {
                val wasHost = _state.value.jamState.isHost
                val youId = _state.value.jamState.youId
                val nowHost = youId != null && youId == event.host
                _state.update {
                    it.copy(
                        jamState = it.jamState.copy(
                            hostId = event.host,
                            members = event.members,
                            notice = if (!wasHost && nowHost) "You're the host now" else it.jamState.notice,
                        )
                    )
                }
                if (!wasHost && nowHost) {
                    broadcastJamStateIfHost()
                    startJamTickLoop()
                }
            }

            is JamEvent.Control -> {
                _state.update {
                    it.copy(
                        jamState = it.jamState.copy(
                            guestControl = event.on,
                            guestQueue = event.queue,
                        )
                    )
                }
            }

            is JamEvent.State -> {
                if (!_state.value.jamState.isHost) {
                    applyIncomingJamState(event.state, event.receivedAtMs)
                }
            }

            is JamEvent.Tick -> {
                if (!_state.value.jamState.isHost) {
                    applyIncomingJamTick(event.tick, event.receivedAtMs)
                }
            }

            is JamEvent.Req -> {
                if (_state.value.jamState.isHost) {
                    handleHostJamReq(event.name, event.cmd)
                }
            }

            is JamEvent.Notice -> {
                _state.update { it.copy(jamState = it.jamState.copy(notice = event.message)) }
                android.widget.Toast.makeText(application, event.message, android.widget.Toast.LENGTH_SHORT).show()
            }

            JamEvent.Reconnecting -> {
                _state.update {
                    it.copy(jamState = it.jamState.copy(status = JamConnectionStatus.RECONNECTING))
                }
            }

            is JamEvent.Closed -> {
                jamTickJob?.cancel()
                jamTickJob = null
                stopJamChatAndWipe()
                jamClient = null
                _state.update {
                    it.copy(
                        jamState = it.jamState.copy(
                            status = JamConnectionStatus.IDLE,
                            code = null,
                            youId = null,
                            hostId = null,
                            members = emptyList(),
                            error = event.message,
                            notice = null,
                        )
                    )
                }
            }
        }
    }

    private fun startJamTickLoop() {
        jamTickJob?.cancel()
        jamTickJob = viewModelScope.launch(Dispatchers.Main) {
            while (_state.value.jamState.isActive && _state.value.jamState.isHost) {
                val isPlayingNow = controller?.isPlaying == true
                // Battery-friendly cadence: 4s while playing, slow 20s keepalive when paused.
                kotlinx.coroutines.delay(if (isPlayingNow) 4_000L else 20_000L)
                val mc = controller ?: continue
                val vid = _state.value.currentTrack?.id.orEmpty()
                if (vid.isNotEmpty()) {
                    jamClient?.sendTick(
                        JamTick(
                            vid = vid,
                            posMs = mc.currentPosition.coerceAtLeast(0L),
                            playing = mc.isPlaying,
                        )
                    )
                }
            }
        }
    }

    private fun broadcastJamStateIfHost() {
        val jam = _state.value.jamState
        if (!jam.isActive || !jam.isHost) return
        val client = jamClient ?: return
        val mc = controller ?: return
        val queueTracks = buildList {
            for (i in 0 until mc.mediaItemCount) {
                TrackMediaMapper.toTrackItem(mc.getMediaItemAt(i))?.let(::add)
            }
        }
        val currentIdx = mc.currentMediaItemIndex.coerceIn(0, (queueTracks.size - 1).coerceAtLeast(0))
        val vid = queueTracks.getOrNull(currentIdx)?.id ?: _state.value.currentTrack?.id.orEmpty()
        client.sendState(
            JamRoomState(
                queue = queueTracks,
                index = currentIdx,
                vid = vid,
                posMs = mc.currentPosition.coerceAtLeast(0L),
                playing = mc.isPlaying,
                by = jamAddedBy.toMap(),
            )
        )
    }

    private fun handleHostJamReq(guestName: String, cmd: JamCmd) {
        val mc = controller ?: return
        when (cmd) {
            is JamCmd.Add -> {
                jamAddedBy[cmd.track.id] = guestName
                if (mc.mediaItemCount == 0) {
                    playTrack(cmd.track)
                } else {
                    mc.addMediaItem(TrackMediaMapper.buildQueuedMediaItem(cmd.track))
                    broadcastJamStateIfHost()
                }
                android.widget.Toast.makeText(application, "$guestName added \"${cmd.track.title}\"", android.widget.Toast.LENGTH_SHORT).show()
            }

            is JamCmd.Next -> {
                jamAddedBy[cmd.track.id] = guestName
                if (mc.mediaItemCount == 0 || cmd.now) {
                    playTrack(cmd.track)
                } else {
                    val insertIdx = (mc.currentMediaItemIndex + 1).coerceIn(0, mc.mediaItemCount)
                    mc.addMediaItem(insertIdx, TrackMediaMapper.buildQueuedMediaItem(cmd.track))
                    broadcastJamStateIfHost()
                }
                android.widget.Toast.makeText(application, "$guestName queued \"${cmd.track.title}\" next", android.widget.Toast.LENGTH_SHORT).show()
            }

            JamCmd.Toggle -> {
                if (mc.isPlaying) mc.pause() else mc.play()
                broadcastJamStateIfHost()
            }

            JamCmd.Skip -> {
                mc.seekToNext()
                broadcastJamStateIfHost()
            }

            JamCmd.Prev -> {
                mc.seekToPrevious()
                broadcastJamStateIfHost()
            }

            is JamCmd.Seek -> {
                mc.seekTo(cmd.posMs.coerceAtLeast(0L))
                _positionMs.value = cmd.posMs.coerceAtLeast(0L)
                broadcastJamStateIfHost()
            }

            is JamCmd.Jump -> {
                if (cmd.index in 0 until mc.mediaItemCount) {
                    mc.seekTo(cmd.index, 0L)
                    mc.prepare()
                    broadcastJamStateIfHost()
                }
            }

            is JamCmd.Move -> {
                if (cmd.fromIndex in 0 until mc.mediaItemCount &&
                    cmd.toIndex in 0 until mc.mediaItemCount &&
                    cmd.fromIndex != cmd.toIndex
                ) {
                    mc.moveMediaItem(cmd.fromIndex, cmd.toIndex)
                    broadcastJamStateIfHost()
                }
            }

            is JamCmd.Remove -> {
                if (cmd.index in 0 until mc.mediaItemCount) {
                    mc.removeMediaItem(cmd.index)
                    broadcastJamStateIfHost()
                }
            }
        }
    }

    private fun applyIncomingJamState(room: JamRoomState, receivedAtMs: Long) {
        if (room.queue.isEmpty()) return
        val elapsed = if (room.playing) (System.currentTimeMillis() - receivedAtMs).coerceAtLeast(0L) else 0L
        val targetPos = (room.posMs + elapsed).coerceAtLeast(0L)
        val safeIdx = room.index.coerceIn(0, room.queue.lastIndex)
        val targetTrack = room.queue[safeIdx]

        viewModelScope.launch(Dispatchers.Main) {
            isApplyingJamState = true
            try {
                val mc = awaitController()
                val existingIds = buildList {
                    for (i in 0 until mc.mediaItemCount) {
                        TrackMediaMapper.toTrackItem(mc.getMediaItemAt(i))?.id?.let(::add)
                    }
                }
                val incomingIds = room.queue.map { it.id }
                if (existingIds != incomingIds) {
                    val items = room.queue.map { TrackMediaMapper.buildQueuedMediaItem(it) }
                    mc.setMediaItems(items, safeIdx, targetPos)
                    mc.prepare()
                    _state.update { it.copy(currentTrack = targetTrack) }
                } else {
                    if (mc.currentMediaItemIndex != safeIdx) {
                        mc.seekTo(safeIdx, targetPos)
                    } else if (kotlin.math.abs(mc.currentPosition - targetPos) > 2_500L) {
                        mc.seekTo(targetPos)
                    }
                }
                mc.playWhenReady = room.playing
                if (room.playing && !mc.isPlaying) {
                    mc.play()
                } else if (!room.playing && mc.isPlaying) {
                    mc.pause()
                }
                _positionMs.value = targetPos
            } finally {
                isApplyingJamState = false
            }
        }
    }

    private fun applyIncomingJamTick(tick: JamTick, receivedAtMs: Long) {
        val elapsed = if (tick.playing) (System.currentTimeMillis() - receivedAtMs).coerceAtLeast(0L) else 0L
        val targetPos = (tick.posMs + elapsed).coerceAtLeast(0L)
        val mc = controller ?: return
        isApplyingJamState = true
        try {
            if (tick.vid.isNotEmpty() && _state.value.currentTrack?.id == tick.vid) {
                if (kotlin.math.abs(mc.currentPosition - targetPos) > 2_500L) {
                    mc.seekTo(targetPos)
                    _positionMs.value = targetPos
                }
            }
            if (tick.playing && !mc.isPlaying) {
                mc.play()
            } else if (!tick.playing && mc.isPlaying) {
                mc.pause()
            }
        } finally {
            isApplyingJamState = false
        }
    }

    override fun onCleared() {
        castManager.release()
        jamTickJob?.cancel()
        stopJamChatAndWipe()
        jamClient?.leaveRoom()
        jamClient = null
        if (PlaybackSkipBridge.onSkipRequested === skipCallback) {
            PlaybackSkipBridge.onSkipRequested = null
        }
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        controllerFuture = null
        super.onCleared()
    }

    class Factory(
        private val application: Application,
        private val dataDir: File,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(application, dataDir) as T
        }
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var viewModel: MainViewModel
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val dataDir = File(filesDir, "ytm-rs").apply { mkdirs() }
        viewModel = ViewModelProvider(
            this,
            MainViewModel.Factory(application, dataDir)
        )[MainViewModel::class.java]

        notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            viewModel.setNotificationPermissionGranted(granted)
        }

        maybeRequestNotificationPermissionOnLaunch()
        handleIncomingIntent(intent)

        setContent {
            val rootState by viewModel.state.collectAsState()
            val scheme = rememberYtmColorScheme(
                themeMode = rootState.settings.themeMode,
                dynamicColorEnabled = rootState.settings.dynamicColorEnabled,
                amoledBlack = rootState.settings.amoledBlack,
            )
            MaterialTheme(colorScheme = scheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    YtmScreen(
                        viewModel = viewModel,
                        onRequestNotifications = ::requestOrOpenNotificationSettings,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setUiForeground(true)
    }

    override fun onStop() {
        viewModel.setUiForeground(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.setNotificationPermissionGranted(hasNotificationPermission(this))
    }

    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) {
            viewModel.stopPlaybackAndClear()
            stopService(Intent(this, PlaybackService::class.java))
        }
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val target = DeepLinkRouter.parseIntent(intent) ?: return
        DeepLinkRouter.dispatch(target, viewModel)
    }

    private fun maybeRequestNotificationPermissionOnLaunch() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (hasNotificationPermission(this)) return
        val prefs = getSharedPreferences("ytm_rs_prefs", MODE_PRIVATE)
        if (!prefs.getBoolean("asked_post_notifications", false)) {
            prefs.edit().putBoolean("asked_post_notifications", true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestOrOpenNotificationSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (hasNotificationPermission(this)) {
            viewModel.setNotificationPermissionGranted(true)
            return
        }
        val prefs = getSharedPreferences("ytm_rs_prefs", MODE_PRIVATE)
        val askedBefore = prefs.getBoolean("asked_post_notifications", false)
        if (!askedBefore || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            prefs.edit().putBoolean("asked_post_notifications", true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            val settingsIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(settingsIntent)
        }
    }
}

private fun hasNotificationPermission(context: Context): Boolean {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
}

@Composable
fun YtmScreen(
    viewModel: MainViewModel,
    onRequestNotifications: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val castState by viewModel.castState.collectAsState()
    val downloadsSnapshot by viewModel.downloadsSnapshot.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val appContext = androidx.compose.ui.platform.LocalContext.current

    BackHandler(
        enabled = state.showLyricsSheet || state.showNowPlaying || state.showSettings || state.detailStack.isNotEmpty()
    ) {
        when {
            state.showLyricsSheet -> viewModel.dismissLyricsSheet()
            state.showNowPlaying -> viewModel.dismissNowPlaying()
            state.showSettings -> viewModel.dismissSettings()
            state.detailStack.isNotEmpty() -> viewModel.popDetail()
        }
    }

    if (state.showUpdatePrompt) {
        state.updateState.availableUpdate?.let { release ->
            UpdatePromptDialog(
                release = release,
                updateState = state.updateState,
                onDismiss = viewModel::dismissUpdatePrompt,
                onDownload = viewModel::downloadAppUpdate,
                onInstall = viewModel::installDownloadedUpdate,
            )
        }
    }

    if (state.showLoginWebView) {
        GoogleLoginDialog(
            onDismiss = viewModel::dismissLogin,
            onCookiesCaptured = viewModel::completeLogin,
        )
    }

    if (state.showCreatePlaylistDialog) {
        CreatePlaylistDialog(
            initialTrack = state.createPlaylistSeedTrack,
            onDismiss = viewModel::dismissCreatePlaylistDialog,
            onConfirm = viewModel::createPlaylist,
        )
    }

    state.editingPlaylist?.let { detail ->
        EditPlaylistDialog(
            detail = detail,
            onDismiss = viewModel::dismissEditPlaylist,
            onConfirm = { title, desc -> viewModel.savePlaylistEdits(detail, title, desc) },
        )
    }

    state.deletingPlaylist?.let { detail ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDeletePlaylist,
            title = { Text("Delete playlist?") },
            text = { Text("Delete \"${detail.title}\" from your YouTube Music library?") },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmDeletePlaylist(detail) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDeletePlaylist) { Text("Cancel") }
            },
        )
    }

    state.addToPlaylistTrack?.let { track ->
        AddToPlaylistDialog(
            headerLabel = "${track.title} Ã¢â‚¬â€ ${track.artists}",
            playlists = state.playlistsState.data.orEmpty(),
            isLoading = state.playlistsState.isLoading,
            onDismiss = viewModel::dismissAddToPlaylist,
            onSelectPlaylist = { pl -> viewModel.addTrackToPlaylist(pl, track) },
            onCreateNewPlaylist = { viewModel.openCreatePlaylistDialog(seedTrack = track) },
        )
    }

    state.addTracksToPlaylistTarget?.let { (label, tracks) ->
        AddToPlaylistDialog(
            headerLabel = "$label (${tracks.size} tracks)",
            playlists = state.playlistsState.data.orEmpty(),
            isLoading = state.playlistsState.isLoading,
            onDismiss = viewModel::dismissAddTracksToPlaylist,
            onSelectPlaylist = { pl -> viewModel.saveTracksBatchToPlaylist(pl, tracks) },
            onCreateNewPlaylist = {
                viewModel.dismissAddTracksToPlaylist()
                viewModel.openCreatePlaylistDialog(seedTrack = tracks.firstOrNull())
            },
        )
    }

    state.activePlaylistMenu?.let { detail ->
        val tracks = remember(detail.tracks) { detail.tracks.map { it.track } }
        val isPinned = state.pinnedSpeedDialIds.contains(detail.id)
        val downloadedTrackCount = remember(tracks, downloadsSnapshot.downloadedTrackIds) {
            tracks.count { it.id in downloadsSnapshot.downloadedTrackIds }
        }
        val shareUrl = if (detail.isAlbum) {
            "https://music.youtube.com/browse/${detail.id}"
        } else {
            "https://music.youtube.com/playlist?list=${detail.id}"
        }
        PlaylistOverflowBottomSheet(
            detail = detail,
            isPinnedToSpeedDial = isPinned,
            hasTracks = tracks.isNotEmpty(),
            downloadedTrackCount = downloadedTrackCount,
            isDownloadingPlaylist = downloadsSnapshot.activeJob != null,
            onDismiss = viewModel::dismissPlaylistMenu,
            onEditPlaylist = { viewModel.openEditPlaylist(detail) },
            onPlayNext = { viewModel.playTracksNext(tracks, detail.title) },
            onShare = { sharePlainText(appContext, detail.title, shareUrl) },
            onDownloadPlaylist = { viewModel.downloadPlaylist(detail) },
            onRemoveDownloadedPlaylist = { viewModel.removeDownloadedPlaylist(detail.id) },
            onShufflePlay = { viewModel.shuffleTrackList(tracks) },
            onOpenSortPicker = { viewModel.openPlaylistSortPicker(detail) },
            onFindInPlaylist = viewModel::showPlaylistFindBar,
            onStartMix = {
                viewModel.startMix(
                    videoId = tracks.firstOrNull()?.id.orEmpty(),
                    mixId = detail.mixId,
                    label = detail.title,
                )
            },
            onAddToQueue = { viewModel.addTracksToQueue(tracks, detail.title) },
            onSaveToPlaylist = { viewModel.openAddPlaylistTracksToPlaylist(detail) },
            onDeletePlaylist = { viewModel.requestDeletePlaylist(detail) },
            onUnpinSpeedDial = { viewModel.setPinnedToSpeedDial(detail.id, false) },
        )
    }

    state.sortPickerPlaylist?.let { detail ->
        PlaylistSortDialog(
            sorts = detail.sorts,
            onDismiss = viewModel::dismissPlaylistSortPicker,
            onSelectSort = { sort -> viewModel.applyPlaylistSort(detail, sort) },
        )
    }

    state.activeSongMenu?.let { target ->
        val track = target.track
        val isPinned = state.pinnedSpeedDialIds.contains(track.id)
        val isDownloaded = track.id in downloadsSnapshot.downloadedTrackIds
        val isDownloading = track.id in downloadsSnapshot.downloadingTrackIds
        val downloadedFormat = downloadsSnapshot.trackFormatById[track.id]
        SongOverflowBottomSheet(
            track = track,
            isLiked = state.activeSongMenuLiked,
            isSignedIn = state.account != null,
            isPinnedToSpeedDial = isPinned,
            isDownloaded = isDownloaded,
            isDownloading = isDownloading,
            downloadedFormat = downloadedFormat,
            onDismiss = viewModel::dismissSongMenu,
            onToggleLike = { viewModel.toggleSongMenuLike(track) },
            onPlayNext = { viewModel.playNext(track) },
            onSaveToPlaylist = { viewModel.openAddToPlaylist(track) },
            onShare = {
                sharePlainText(
                    appContext,
                    "${track.title} Ã¢â‚¬â€ ${track.artists}",
                    "https://music.youtube.com/watch?v=${track.id}",
                )
            },
            onStartMix = { viewModel.startMix(track.id, null, track.title) },
            onAddToQueue = { viewModel.addToQueue(track) },
            onSaveToLibrary = { viewModel.saveTrackToLibrary(track) },
            onDownload = { viewModel.downloadOrRemoveTrack(track) },
            onGoToAlbum = {
                track.albumId?.let { id ->
                    viewModel.dismissNowPlaying()
                    viewModel.openAlbum(id)
                }
            },
            onGoToArtist = {
                track.artistId?.let { id ->
                    viewModel.dismissNowPlaying()
                    viewModel.openArtist(id)
                }
            },
            onViewCredits = { viewModel.openSongCredits(track) },
            onTogglePinSpeedDial = { viewModel.setPinnedToSpeedDial(track.id, !isPinned) },
            onRemoveFromPlaylist = target.removeFromPlaylist,
        )
    }

    state.creditsDialog?.let { credits ->
        SongCreditsDialog(
            trackTitle = credits.trackTitle,
            isLoading = credits.isLoading,
            error = credits.error,
            credits = credits.credits,
            onDismiss = viewModel::dismissCreditsDialog,
        )
    }

    if (state.showQueueSheet) {
        QueueBottomSheet(
            queue = state.queue,
            repeatMode = state.repeatMode,
            shuffleEnabled = state.shuffleEnabled,
            onDismiss = viewModel::dismissQueueSheet,
            onJumpToIndex = viewModel::jumpToQueueIndex,
            onMoveItem = viewModel::moveQueueItem,
            onRemoveItem = viewModel::removeQueueItem,
            onToggleRepeat = viewModel::toggleRepeatMode,
            onToggleShuffle = viewModel::toggleShuffleMode,
            onClearUpcoming = viewModel::clearUpcomingQueue,
        )
    }

    state.account?.takeIf { state.showAccountDialog }?.let { account ->
        AlertDialog(
            onDismissRequest = viewModel::dismissAccountDialog,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (account.avatarUrl != null) {
                        AsyncImage(
                            model = account.avatarUrl,
                            contentDescription = account.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                    Column {
                        Text(account.name ?: "Google Account")
                        Text(
                            text = if (account.isPremium) "YouTube Music Premium" else "Signed in",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            text = {
                Text("Your session is stored locally on this device for library sync and Premium streams.")
            },
            confirmButton = {
                TextButton(onClick = viewModel::signOut) {
                    Text("Sign out", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissAccountDialog) {
                    Text("Close")
                }
            },
        )
    }

    val songPalette = rememberAnimatedSongPalette(state.currentTrack?.thumbnailUrl)
    val isLightBg = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val isExpandedWidth = LocalConfiguration.current.screenWidthDp >= 600
    val rootBrush = when {
        isLightBg -> Brush.verticalGradient(
            listOf(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.background)
        )
        state.settings.amoledBlack -> Brush.verticalGradient(listOf(Color.Black, Color.Black))
        else -> Brush.verticalGradient(
            0.0f to songPalette.topColor,
            0.36f to songPalette.midColor,
            0.72f to YtmPalette.CanvasBase,
            1.0f to YtmPalette.CanvasBase,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(rootBrush)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isExpandedWidth) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    Spacer(Modifier.height(12.dp))
                    NavigationRailItem(
                        selected = state.currentTab == AppTab.HOME && state.detailStack.isEmpty(),
                        onClick = { viewModel.selectTab(AppTab.HOME) },
                        icon = { Icon(Icons.Default.Home, contentDescription = stringResource(R.string.nav_home)) },
                        label = { Text(stringResource(R.string.nav_home), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                    NavigationRailItem(
                        selected = state.currentTab == AppTab.SEARCH && state.detailStack.isEmpty(),
                        onClick = { viewModel.selectTab(AppTab.SEARCH) },
                        icon = { Icon(Icons.Default.Search, contentDescription = stringResource(R.string.nav_search)) },
                        label = { Text(stringResource(R.string.nav_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                    NavigationRailItem(
                        selected = state.currentTab == AppTab.LIBRARY && state.detailStack.isEmpty(),
                        onClick = { viewModel.selectTab(AppTab.LIBRARY) },
                        icon = { Icon(Icons.Default.LibraryMusic, contentDescription = stringResource(R.string.nav_library)) },
                        label = { Text(stringResource(R.string.nav_library), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        Scaffold(
            modifier = Modifier.weight(1f),
            containerColor = Color.Transparent,
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    state.currentTrack?.let { track ->
                        MiniPlayerBar(
                            track = track,
                            isPlaying = state.isPlaying,
                            isLoading = state.isResolvingStream || state.isBuffering,
                            positionMsFlow = viewModel.positionMsFlow,
                            durationMs = state.durationMs,
                            gradientPalette = songPalette,
                            onExpandPlayer = viewModel::openNowPlaying,
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onPrevious = viewModel::skipPrevious,
                            onNext = viewModel::skipNext,
                            onSeek = viewModel::seekTo,
                        )
                    }
                    if (!isExpandedWidth) {
                        HorizontalDivider(thickness = 0.5.dp, color = YtmPalette.Hairline)
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            NavigationBarItem(
                                selected = state.currentTab == AppTab.HOME && state.detailStack.isEmpty(),
                                onClick = { viewModel.selectTab(AppTab.HOME) },
                                icon = { Icon(Icons.Default.Home, contentDescription = stringResource(R.string.nav_home)) },
                                label = { Text(stringResource(R.string.nav_home), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                            NavigationBarItem(
                                selected = state.currentTab == AppTab.SEARCH && state.detailStack.isEmpty(),
                                onClick = { viewModel.selectTab(AppTab.SEARCH) },
                                icon = { Icon(Icons.Default.Search, contentDescription = stringResource(R.string.nav_search)) },
                                label = { Text(stringResource(R.string.nav_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                            NavigationBarItem(
                                selected = state.currentTab == AppTab.LIBRARY && state.detailStack.isEmpty(),
                                onClick = { viewModel.selectTab(AppTab.LIBRARY) },
                                icon = { Icon(Icons.Default.LibraryMusic, contentDescription = stringResource(R.string.nav_library)) },
                                label = { Text(stringResource(R.string.nav_library), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { viewModel.selectTab(AppTab.HOME) },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(YtmPalette.RedAccent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = "Music",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            color = YtmPalette.TextPrimary,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box {
                            IconButton(
                                onClick = viewModel::openJamSheet,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Group,
                                    contentDescription = "Jam (listen together)",
                                    tint = if (state.jamState.isActive) YtmPalette.RedAccent else YtmPalette.TextPrimary,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                            if (state.jamState.unreadChatCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 2.dp, end = 2.dp)
                                        .clip(CircleShape)
                                        .background(YtmPalette.RedAccent)
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (state.jamState.unreadChatCount > 9) "9+" else state.jamState.unreadChatCount.toString(),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                            } else if (state.jamState.isActive) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 5.dp, end = 4.dp)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF4ADE80))
                                )
                            }
                        }
                        AccountPill(
                            account = state.account,
                            isSigningIn = state.isSigningIn,
                            onSignInClick = viewModel::openLogin,
                            onAccountClick = viewModel::openAccountDialog,
                        )
                        IconButton(
                            onClick = viewModel::openSettings,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Settings",
                                tint = YtmPalette.TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                if (state.isSigningIn || state.detailLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color.White,
                        trackColor = YtmPalette.GlassChip,
                    )
                }

                if (!state.notificationPermissionGranted && !state.notificationBannerDismissed) {
                    Surface(
                        color = YtmPalette.GlassChip,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsOff,
                                contentDescription = null,
                                tint = YtmPalette.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Allow notifications for lock-screen & background controls",
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onRequestNotifications) {
                                Text("Allow")
                            }
                            IconButton(
                                onClick = viewModel::dismissNotificationBanner,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss notification banner",
                                    tint = YtmPalette.TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                state.error?.let { err ->
                    val offlineErr = isNetworkErrorMessage(err)
                    val displayErr = friendlyErrorMessage(err)
                    Surface(
                        color = if (offlineErr) YtmPalette.SurfaceElevated else Color(0xFF281A1A),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .border(
                                1.dp,
                                if (offlineErr) YtmPalette.GlassChipBorder else Color(0x55FFB4AB),
                                RoundedCornerShape(14.dp),
                            ),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (offlineErr) Icons.Default.WifiOff else Icons.Default.Close,
                                    contentDescription = null,
                                    tint = if (offlineErr) YtmPalette.TextPrimary else Color(0xFFFFB4AB),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = if (offlineErr) "No internet connection" else "Something went wrong",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = YtmPalette.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = viewModel::clearError,
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                        tint = YtmPalette.TextSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = displayErr,
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                            if (offlineErr) {
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = viewModel::openDownloadsInLibrary,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text("Open Downloads")
                                    }
                                    TextButton(onClick = viewModel::clearError) {
                                        Text("Dismiss", color = YtmPalette.TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }

                val routeKey: String = when {
                    state.showSettings -> "settings"
                    state.detailStack.isNotEmpty() -> {
                        val top = state.detailStack.last()
                        when (top) {
                            is DetailPage.Collection -> "col:${top.detail.id}"
                            is DetailPage.Artist -> "art:${top.detail.channelId ?: top.detail.name}"
                        }
                    }
                    else -> "tab:${state.currentTab.name}"
                }
                AnimatedContent(
                    targetState = routeKey,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
                    },
                    modifier = Modifier.weight(1f),
                    label = "main_route_transition",
                ) { _ ->
                if (state.showSettings) {
                    SettingsScreen(
                        settings = state.settings,
                        account = state.account,
                        cdDeck = state.homeCdDeck,
                        downloadsSnapshot = downloadsSnapshot,
                        updateState = state.updateState,
                        onBack = viewModel::dismissSettings,
                        onUpdateSettings = viewModel::updateSettings,
                        onRestoreBackup = viewModel::restoreBackup,
                        onClearCaches = viewModel::clearAllCaches,
                        onClearAllDownloads = viewModel::clearAllDownloads,
                        onCheckForUpdates = viewModel::checkForUpdates,
                        onDownloadUpdate = viewModel::downloadAppUpdate,
                        onInstallUpdate = viewModel::installDownloadedUpdate,
                        onSignInClick = viewModel::openLogin,
                        onSignOutClick = viewModel::signOut,
                    )
                } else when (val topDetail = state.detailStack.lastOrNull()) {
                    is DetailPage.Collection -> CollectionDetailScreen(
                        detail = topDetail.detail,
                        currentTrackId = state.currentTrack?.id,
                        isLoading = state.detailLoading,
                        isLoadingMore = state.isLoadingMorePlaylist,
                        error = state.detailError,
                        onBack = viewModel::popDetail,
                        onPlayTracks = viewModel::playTrackList,
                        onShuffleTracks = viewModel::shuffleTrackList,
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onLoadMore = viewModel::loadMoreCollectionDetail,
                        onEditPlaylist = { viewModel.openEditPlaylist(topDetail.detail) },
                        onDeletePlaylist = { viewModel.requestDeletePlaylist(topDetail.detail) },
                        isSavedInLibrary = viewModel.isCollectionSaved(topDetail.detail),
                        isSavingToLibrary = viewModel.isCollectionSaving(topDetail.detail),
                        onSaveCollection = viewModel::toggleSaveCollection,
                        onAddToPlaylist = viewModel::openAddToPlaylist,
                        onRemoveFromPlaylist = { item ->
                            viewModel.removeTrackFromPlaylist(topDetail.detail, item)
                        },
                        onLikeTrack = { track -> viewModel.setTrackLike(track, true) },
                        onOpenSongMenu = { track, removeCb ->
                            viewModel.openSongMenu(track, removeCb)
                        },
                        showFindBar = state.playlistFindVisible,
                        findQuery = state.playlistFindQuery,
                        onFindQueryChange = viewModel::updatePlaylistFindQuery,
                        onCloseFindBar = viewModel::closePlaylistFindBar,
                        onOpenPlaylistMenu = { viewModel.openPlaylistMenu(topDetail.detail) },
                        onSwapPlaylistTracks = { fromIdx, toIdx ->
                            viewModel.swapPlaylistTracks(topDetail.detail.id, fromIdx, toIdx)
                        },
                        onCommitPlaylistTrackMove = { fromIdx, toIdx ->
                            viewModel.commitPlaylistTrackMove(topDetail.detail, fromIdx, toIdx)
                        },
                    )

                    is DetailPage.Artist -> ArtistDetailScreen(
                        detail = topDetail.detail,
                        currentTrackId = state.currentTrack?.id,
                        isLoading = state.detailLoading,
                        isSignedIn = state.account != null,
                        onBack = viewModel::popDetail,
                        onToggleSubscribe = viewModel::toggleSubscribeArtist,
                        onPlayTracks = viewModel::playTrackList,
                        onShuffleTracks = viewModel::shuffleTrackList,
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onOpenCard = viewModel::openCard,
                        onAddToPlaylist = viewModel::openAddToPlaylist,
                        onLikeTrack = { track -> viewModel.setTrackLike(track, true) },
                        onOpenSongMenu = { track -> viewModel.openSongMenu(track) },
                    )

                    null -> when (state.currentTab) {
                        AppTab.HOME -> if (state.settings.homeRecommendationsFeed) {
                            YtmRecommendationsHomeScreen(
                                state = state.homeState,
                                currentTrackId = state.currentTrack?.id,
                                onEnsureLoaded = viewModel::ensureHomeFeedLoaded,
                                onRefresh = viewModel::refreshHome,
                                onLoadMore = viewModel::loadMoreHome,
                                onOpenCard = viewModel::openCard,
                                onPlayTracks = viewModel::playTrackList,
                                onOpenSongMenu = { track -> viewModel.openSongMenu(track) },
                                onOpenDownloads = viewModel::openDownloadsInLibrary,
                            )
                        } else {
                            HomeScreen(
                                cdDeck = state.homeCdDeck,
                                libraryPlaylistsState = state.playlistsState,
                                libraryAlbumsState = state.albumsState,
                                isSignedIn = state.account != null,
                                gradientPalette = songPalette,
                                playingPlaylistId = state.playingDeckPlaylistId,
                                onOpenPlaylist = viewModel::openPlaylist,
                                onOpenDeckItem = viewModel::openDeckItem,
                                onPlayPlaylist = viewModel::playDeckPlaylist,
                                onPlayDeckItem = viewModel::playDeckItem,
                                onEnsureLibraryPlaylists = viewModel::ensureLibraryPlaylistsForPicker,
                                onEnsureLibraryAlbums = viewModel::ensureLibraryAlbumsForPicker,
                                onTogglePlaylistInDeck = viewModel::togglePlaylistInCdDeck,
                                onRemoveFromDeck = viewModel::removeFromCdDeck,
                                onMoveInDeck = viewModel::moveCdDeckItem,
                                onSignInClick = viewModel::openLogin,
                            )
                        }

                        AppTab.SEARCH -> Column(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Spacer(Modifier.height(4.dp))
                            Surface(
                                color = YtmPalette.GlassChip,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .border(1.dp, YtmPalette.GlassChipBorder, RoundedCornerShape(24.dp)),
                            ) {
                                TextField(
                                    value = state.query,
                                    onValueChange = viewModel::updateQuery,
                                    modifier = Modifier.fillMaxWidth(),
                                    placeholder = {
                                        Text(
                                            "Search songs, albums, artists",
                                            color = YtmPalette.TextSecondary,
                                        )
                                    },
                                    singleLine = true,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Search,
                                            contentDescription = "Search",
                                            tint = YtmPalette.TextSecondary,
                                        )
                                    },
                                    trailingIcon = {
                                        if (state.query.isNotEmpty()) {
                                            IconButton(onClick = { viewModel.updateQuery("") }) {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = "Clear",
                                                    tint = YtmPalette.TextSecondary,
                                                )
                                            }
                                        }
                                    },
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = Color.Transparent,
                                        unfocusedContainerColor = Color.Transparent,
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent,
                                        focusedTextColor = YtmPalette.TextPrimary,
                                        unfocusedTextColor = YtmPalette.TextPrimary,
                                    ),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = {
                                        keyboard?.hide()
                                        viewModel.search()
                                    }),
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                items(SEARCH_FILTER_CHIPS, key = { it.first.name }) { (filter, label) ->
                                    GlassFilterChip(
                                        text = label,
                                        selected = state.searchFilter == filter,
                                        onClick = {
                                            keyboard?.hide()
                                            viewModel.selectSearchFilter(filter)
                                        },
                                    )
                                }
                            }

                            if (state.isSearching) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    color = Color.White,
                                    trackColor = YtmPalette.GlassChip,
                                )
                            }

                            Spacer(Modifier.height(8.dp))

                            val res = state.searchResponse
                            val hasContent = res != null && !res.isEmptyFor(state.searchFilter)
                            val suggestions = state.searchSuggestions
                            val showingSuggestions = state.showSuggestions &&
                                state.query.isNotBlank() &&
                                suggestions != null &&
                                (suggestions.queries.isNotEmpty() || suggestions.hits.isNotEmpty())

                            if (showingSuggestions) {
                                SearchSuggestionsList(
                                    suggestions = checkNotNull(suggestions),
                                    onQueryClick = { q ->
                                        keyboard?.hide()
                                        viewModel.selectSuggestionQuery(q)
                                    },
                                    onFillQuery = { q -> viewModel.updateQuery(q) },
                                    onHitClick = { card ->
                                        keyboard?.hide()
                                        val song = card.song
                                        if (song != null) {
                                            viewModel.playTrack(song)
                                        } else {
                                            viewModel.openCard(card)
                                        }
                                    },
                                    onOpenSongMenu = { track -> viewModel.openSongMenu(track) },
                                )
                            } else if (state.isSearching) {
                                TrackListSkeleton(count = 8)
                            } else if (!hasContent) {
                                EmptyStateView(
                                    icon = Icons.Default.Search,
                                    title = state.statusNote ?: "Search YouTube Music",
                                    subtitle = if (state.statusNote != null) {
                                        "Try another keyword or switch filters above"
                                    } else {
                                        "Find songs, albums, artists, and playlists"
                                    },
                                )
                            } else if (res != null) {
                                SearchResultsContent(
                                    filter = state.searchFilter,
                                    response = res,
                                    currentTrackId = state.currentTrack?.id,
                                    onPlayTrack = viewModel::playTrack,
                                    onOpenCard = viewModel::openCard,
                                    onSelectFilter = viewModel::selectSearchFilter,
                                    onOpenSongMenu = { track -> viewModel.openSongMenu(track) },
                                )
                            }
                        }

                        AppTab.LIBRARY -> LibraryScreen(
                            isSignedIn = state.account != null,
                            selectedSubTab = state.libraryTab,
                            playlistsState = state.playlistsState,
                            likedState = state.likedState,
                            albumsState = state.albumsState,
                            artistsState = state.artistsState,
                            downloadsSnapshot = downloadsSnapshot,
                            currentTrackId = state.currentTrack?.id,
                            isLoadingMoreLiked = state.isLoadingMoreLiked,
                            onSelectSubTab = viewModel::selectLibrarySubTab,
                            onRefreshCurrentTab = viewModel::refreshCurrentLibraryTab,
                            onSignInClick = viewModel::openLogin,
                            onCreatePlaylistClick = { viewModel.openCreatePlaylistDialog() },
                            onOpenCard = viewModel::openCard,
                            onPlayTracks = viewModel::playTrackList,
                            onShuffleTracks = viewModel::shuffleTrackList,
                            onPlayNext = viewModel::playNext,
                            onAddToQueue = viewModel::addToQueue,
                            onLoadMoreLiked = viewModel::loadMoreLiked,
                            onAddToPlaylist = viewModel::openAddToPlaylist,
                            onToggleLike = viewModel::setTrackLike,
                            onOpenSongMenu = { track -> viewModel.openSongMenu(track) },
                            onCancelDownload = viewModel::cancelActiveDownload,
                            onRemoveDownloadedPlaylist = viewModel::removeDownloadedPlaylist,
                            onRemoveDownloadedTrack = viewModel::removeDownloadedTrack,
                            onOpenDownloads = viewModel::openDownloadsInLibrary,
                            canHandleDownloadsBack = !state.showNowPlaying &&
                                !state.showLyricsSheet &&
                                !state.showSettings &&
                                state.detailStack.isEmpty(),
                            pendingPlaylistTitle = state.pendingPlaylistTitle,
                            onResumePendingDownload = viewModel::resumePendingDownload,
                            onDismissPendingDownload = viewModel::dismissPendingDownload,
                        )
                    }
                }
                }
            }
        }
        }

        AnimatedVisibility(
            visible = state.showNowPlaying && state.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        ) {
            state.currentTrack?.let { track ->
                NowPlayingOverlay(
                    track = track,
                    isPlaying = state.isPlaying,
                    isLoading = state.isResolvingStream || state.isBuffering,
                    positionMsFlow = viewModel.positionMsFlow,
                    durationMs = state.durationMs,
                    gradientPalette = songPalette,
                    statusNote = state.statusNote,
                    canRate = state.account != null,
                    isLiked = state.currentTrackRating == TrackRatingValue.LIKE,
                    shuffleEnabled = state.shuffleEnabled,
                    repeatMode = state.repeatMode,
                    queueCount = state.queue.size,
                    ambilightEnabled = state.settings.ambilightEnabled,
                    ambilightIntensity = state.settings.ambilightIntensity,
                    onDismiss = viewModel::dismissNowPlaying,
                    onToggleLike = viewModel::toggleCurrentTrackLike,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onPrevious = viewModel::skipPrevious,
                    onNext = viewModel::skipNext,
                    onSeek = viewModel::seekTo,
                    onToggleShuffle = viewModel::toggleShuffleMode,
                    onToggleRepeat = viewModel::toggleRepeatMode,
                    onOpenSongMenu = { viewModel.openSongMenu(track) },
                    onAddToPlaylist = { viewModel.openAddToPlaylist(track) },
                    onOpenQueue = viewModel::openQueueSheet,
                    onOpenLyrics = viewModel::openLyricsSheet,
                    onArtistClick = { viewModel.openTrackArtist(track) },
                    isCasting = castState.isCasting,
                    isCastConnecting = castState.isConnecting,
                    castDeviceName = castState.connectedDevice?.name,
                    onOpenCast = viewModel::openCastSheet,
                )
            }
        }

        AnimatedVisibility(
            visible = state.showLyricsSheet && state.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        ) {
            AppleMusicLyricsOverlay(
                track = state.currentTrack,
                lyricsState = state.lyricsState,
                positionMs = viewModel.currentPlaybackPositionMs(),
                readLivePositionMs = viewModel::currentPlaybackPositionMs,
                durationMs = state.durationMs,
                gradientPalette = songPalette,
                isPlaying = state.isPlaying,
                isLoadingPlayback = state.isResolvingStream || state.isBuffering,
                focusBlurEnabled = state.settings.lyricsBlurEnabled,
                karaokeWordSyncEnabled = state.settings.karaokeWordSyncEnabled,
                translationEnabled = state.settings.lyricsTranslationEnabled,
                romanizationEnabled = state.settings.lyricsRomanizationEnabled,
                lyricsSize = state.settings.lyricsSize,
                onDismiss = viewModel::dismissLyricsSheet,
                onRetry = viewModel::retryLyrics,
                onSeekTo = viewModel::seekTo,
                onTogglePlayPause = viewModel::togglePlayPause,
                onPrevious = viewModel::skipPrevious,
                onNext = viewModel::skipNext,
            )
        }

        if (state.jamState.showSheet) {
            JamBottomSheet(
                state = state.jamState,
                onDismiss = viewModel::dismissJamSheet,
                onSelectTab = viewModel::selectJamTab,
                onUpdateDisplayName = viewModel::updateJamDisplayName,
                onHostJam = viewModel::hostJam,
                onJoinJam = viewModel::joinJam,
                onSetGuestControl = viewModel::setJamGuestControl,
                onSetGuestQueue = viewModel::setJamGuestQueue,
                onLeaveOrEnd = viewModel::leaveOrEndJam,
                onSendChatMessage = viewModel::sendJamChatMessage,
                onReactChatMessage = viewModel::reactJamChatMessage,
                onTypingChanged = viewModel::notifyJamTyping,
            )
        }

        if (castState.showSheet) {
            CastBottomSheet(
                state = castState,
                onDismiss = viewModel::dismissCastSheet,
                onRefresh = viewModel::refreshCastDevices,
                onSelectDevice = viewModel::selectCastDevice,
                onDisconnect = viewModel::disconnectCast,
                onVolumeChange = viewModel::setCastVolume,
            )
        }
    }
}

@Composable
private fun AccountPill(
    account: AccountInfo?,
    isSigningIn: Boolean,
    onSignInClick: () -> Unit,
    onAccountClick: () -> Unit,
) {
    if (account == null) {
        FilledTonalButton(
            onClick = onSignInClick,
            enabled = !isSigningIn,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Icon(
                imageVector = Icons.Default.AccountCircle,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(if (isSigningIn) "Signing in..." else "Sign in")
        }
    } else {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onAccountClick)
        ) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (account.avatarUrl != null) {
                    AsyncImage(
                        model = account.avatarUrl,
                        contentDescription = account.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Text(
                    text = account.name ?: "Signed in",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp),
                )
                if (account.isPremium) {
                    Text(
                        text = "PRO",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniPlayerProgressTrack(
    trackId: String,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onScrubPreviewChanged: (String?) -> Unit,
) {
    val positionMs by positionMsFlow.collectAsState()
    val density = LocalDensity.current
    val pxPerFiveSeconds = with(density) { 30.dp.toPx() }.coerceAtLeast(1f)
    val msPerPx = 5_000f / pxPerFiveSeconds

    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragPreviewMs by remember(trackId) { mutableStateOf<Long?>(null) }

    val latestPos by rememberUpdatedState(positionMs)
    val latestDur by rememberUpdatedState(durationMs)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestPreviewChanged by rememberUpdatedState(onScrubPreviewChanged)

    val safeDur = durationMs.coerceAtLeast(1L)
    val shownPos = (dragPreviewMs ?: positionMs).coerceIn(0L, safeDur)
    val progress = if (durationMs > 0L) (shownPos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f) else 0f
    val isDragging = dragPreviewMs != null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(trackId, durationMs > 0L) {
                if (durationMs <= 0L) return@pointerInput
                detectTapGestures { offset ->
                    val dur = latestDur
                    if (dur <= 0L) return@detectTapGestures
                    val fraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                    latestOnSeek((fraction * dur).toLong())
                }
            }
            .pointerInput(trackId, durationMs > 0L) {
                if (durationMs <= 0L) return@pointerInput
                var anchorPosMs = 0L
                var cumulativeDx = 0f

                detectHorizontalDragGestures(
                    onDragStart = {
                        val dur = latestDur.coerceAtLeast(1L)
                        anchorPosMs = latestPos.coerceIn(0L, dur)
                        cumulativeDx = 0f
                        dragPreviewMs = anchorPosMs
                        latestPreviewChanged("${formatSecs(anchorPosMs / 1000L)} (0s)")
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val dur = latestDur.coerceAtLeast(1L)
                        cumulativeDx += dragAmount
                        val deltaMs = Math.round(cumulativeDx * msPerPx).toLong()
                        val target = (anchorPosMs + deltaMs).coerceIn(0L, dur)
                        dragPreviewMs = target
                        val deltaSec = (target - anchorPosMs) / 1000L
                        val sign = if (deltaSec >= 0L) "+${deltaSec}s" else "${deltaSec}s"
                        latestPreviewChanged("${formatSecs(target / 1000L)} ($sign)")
                    },
                    onDragCancel = {
                        dragPreviewMs = null
                        latestPreviewChanged(null)
                    },
                    onDragEnd = {
                        val target = dragPreviewMs
                        val dur = latestDur
                        dragPreviewMs = null
                        latestPreviewChanged(null)
                        if (target != null && dur > 0L) {
                            latestOnSeek(target.coerceIn(0L, dur))
                        }
                    },
                )
            },
        contentAlignment = Alignment.TopStart,
    ) {
        val barHeight = if (isDragging) 4.dp else 2.dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .background(Color.White.copy(alpha = 0.16f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(YtmPalette.RedAccent)
            )
        }
        if (isDragging) {
            val thumbSize = 11.dp
            val thumbSizePx = with(density) { thumbSize.toPx() }
            val thumbOffsetX = ((progress * trackWidthPx) - (thumbSizePx / 2f))
                .coerceIn(0f, (trackWidthPx - thumbSizePx).coerceAtLeast(0f))
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = thumbOffsetX
                        translationY = with(density) { -3.5.dp.toPx() }
                    }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(
    track: TrackItem,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    gradientPalette: DynamicGradientPalette = DefaultGradientPalette,
    onExpandPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val barBg = lerp(YtmPalette.MiniPlayer, gradientPalette.topColor, 0.34f)
    val swipeOffset = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val swipeThresholdPx = with(LocalDensity.current) { 64.dp.toPx() }
    val currentOnNext by rememberUpdatedState(onNext)
    val currentOnPrevious by rememberUpdatedState(onPrevious)
    var scrubPreviewLabel by remember(track.id) { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(barBg),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(track.id) {
                    var totalDrag = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { totalDrag = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            totalDrag += dragAmount
                            coroutineScope.launch {
                                swipeOffset.snapTo((totalDrag * 0.65f).coerceIn(-220f, 220f))
                            }
                        },
                        onDragCancel = {
                            totalDrag = 0f
                            coroutineScope.launch {
                                swipeOffset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                            }
                        },
                        onDragEnd = {
                            val dist = totalDrag
                            totalDrag = 0f
                            if (dist <= -swipeThresholdPx) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnNext()
                            } else if (dist >= swipeThresholdPx) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnPrevious()
                            }
                            coroutineScope.launch {
                                swipeOffset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                            }
                        },
                    )
                }
                .clickable(onClick = onExpandPlayer)
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer {
                        translationX = swipeOffset.value
                        alpha = (1f - kotlin.math.abs(swipeOffset.value) / 360f).coerceIn(0.45f, 1f)
                    },
            ) {
                AsyncImage(
                    model = highResArtworkUrl(track.thumbnailUrl, 240),
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(YtmPalette.SurfaceElevated),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = YtmPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = scrubPreviewLabel ?: track.artists,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (scrubPreviewLabel != null) Color.White else YtmPalette.TextSecondary,
                        fontWeight = if (scrubPreviewLabel != null) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onPrevious, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = Icons.Default.SkipPrevious,
                    contentDescription = "Previous",
                    tint = YtmPalette.TextPrimary,
                )
            }
            if (isLoading) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier
                        .padding(7.dp)
                        .size(24.dp),
                    strokeWidth = 2.5.dp,
                )
            } else {
                IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                    )
                }
            }
            IconButton(onClick = onNext, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = "Next",
                    tint = YtmPalette.TextPrimary,
                )
            }
        }
        MiniPlayerProgressTrack(
            trackId = track.id,
            positionMsFlow = positionMsFlow,
            durationMs = durationMs,
            onSeek = onSeek,
            onScrubPreviewChanged = { scrubPreviewLabel = it },
        )
    }
}

private fun formatSecs(totalSecs: Long): String {
    val s = totalSecs.coerceAtLeast(0)
    val m = s / 60
    val rem = s % 60
    return "%d:%02d".format(m, rem)
}


internal const val NO_INTERNET_MESSAGE =
    "Connect to the internet, or open the Downloads tab in Library to play offline music."

internal fun isNetworkErrorMessage(raw: String?): Boolean {
    if (raw.isNullOrBlank()) return false
    val lower = raw.lowercase()
    return lower.contains("dns error") ||
        lower.contains("failed to lookup address") ||
        lower.contains("unable to resolve host") ||
        lower.contains("no address associated with hostname") ||
        lower.contains("client error (connect)") ||
        lower.contains("error sending request for url") ||
        lower.contains("unknownhost") ||
        lower.contains("network_connection_failed") ||
        lower.contains("network_connection_timeout") ||
        lower.contains("network is unreachable") ||
        lower.contains("software caused connection abort") ||
        lower.contains("connection refused") ||
        lower.contains("connection reset") ||
        lower.contains("timed out") ||
        lower.contains("no internet connection") ||
        lower.contains("connect to the internet")
}

internal fun friendlyErrorMessage(raw: String?): String {
    if (isNetworkErrorMessage(raw)) {
        return NO_INTERNET_MESSAGE
    }
    return raw.orEmpty()
        .removePrefix("detail=")
        .trim()
        .ifBlank { "Something went wrong. Please try again." }
}
