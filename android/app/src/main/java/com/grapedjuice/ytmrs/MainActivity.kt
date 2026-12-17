package com.grapedjuice.ytmrs

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import uniffi.ytm_android_bindings.ResolvedStreamInfo
import uniffi.ytm_android_bindings.TrackItem
import uniffi.ytm_android_bindings.YtmBridge
import java.io.File

data class PlayerUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val isResolvingStream: Boolean = false,
    val results: List<TrackItem> = emptyList(),
    val currentTrack: TrackItem? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
    val statusNote: String? = null,
)

class MainViewModel(
    private val dataDir: File,
    private val player: ExoPlayer,
    private val okHttpClient: OkHttpClient,
) : ViewModel() {

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val bridge: YtmBridge by lazy {
        YtmBridge(dataDir.absolutePath)
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update {
                    it.copy(
                        isBuffering = playbackState == Player.STATE_BUFFERING,
                        durationMs = player.duration.coerceAtLeast(0L)
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        error = "Playback error: ${error.errorCodeName} (${error.message ?: "unknown"})"
                    )
                }
            }
        })

        viewModelScope.launch {
            while (true) {
                delay(400)
                if (player.isPlaying || player.playbackState == Player.STATE_READY) {
                    _state.update {
                        it.copy(
                            positionMs = player.currentPosition.coerceAtLeast(0L),
                            durationMs = player.duration.coerceAtLeast(it.durationMs)
                        )
                    }
                }
            }
        }
    }

    fun updateQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun search(autoplayFirst: Boolean = false) {
        val q = _state.value.query.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(isSearching = true, error = null) }
            try {
                val items = withContext(Dispatchers.IO) { bridge.search(q) }
                android.util.Log.i("ytm-rs", "search($q) -> ${items.size} tracks")
                _state.update {
                    it.copy(
                        isSearching = false,
                        results = items,
                        statusNote = if (items.isEmpty()) "No songs found for \"$q\"" else null
                    )
                }
                if (autoplayFirst && items.isNotEmpty()) {
                    playTrack(items.first())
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

    fun playTrack(track: TrackItem) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    currentTrack = track,
                    isResolvingStream = true,
                    error = null,
                    statusNote = "Resolving stream..."
                )
            }
            try {
                val resolved: ResolvedStreamInfo = withContext(Dispatchers.IO) {
                    bridge.resolveStream(track.id)
                }
                android.util.Log.i("ytm-rs", "resolveStream(${track.id}) -> ${resolved.mimeType}, hls=${resolved.isHls}, dur=${resolved.durationMs}ms")
                startExoPlayer(resolved)
                val kbps = resolved.bitrateBps?.div(1000uL)
                _state.update {
                    it.copy(
                        isResolvingStream = false,
                        durationMs = if (resolved.durationMs > 0UL) resolved.durationMs.toLong() else 0L,
                        statusNote = buildString {
                            append(resolved.mimeType.substringBefore(";"))
                            if (kbps != null && kbps > 0uL) append(" · $kbps kbps")
                        }
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        isResolvingStream = false,
                        error = "Stream error: ${e.message ?: e.javaClass.simpleName}",
                        statusNote = null
                    )
                }
            }
        }
    }

    private fun startExoPlayer(resolved: ResolvedStreamInfo) {
        val dsFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(resolved.userAgent)
            .apply {
                if (resolved.headers.isNotEmpty()) {
                    setDefaultRequestProperties(resolved.headers)
                }
            }
        val mediaSourceFactory = DefaultMediaSourceFactory(dsFactory)
        val mediaItem = MediaItem.Builder()
            .setUri(resolved.url)
            .setMimeType(resolved.mimeType)
            .build()
        player.stop()
        player.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
        player.prepare()
        player.playWhenReady = true
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
        _state.update { it.copy(positionMs = positionMs) }
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }

    class Factory(
        private val dataDir: File,
        private val player: ExoPlayer,
        private val okHttpClient: OkHttpClient,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(dataDir, player, okHttpClient) as T
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val dataDir = File(filesDir, "ytm-rs").apply { mkdirs() }
        val okHttpClient = OkHttpClient.Builder().build()
        val player = ExoPlayer.Builder(applicationContext).build()
        val viewModel = ViewModelProvider(
            this,
            MainViewModel.Factory(dataDir, player, okHttpClient)
        )[MainViewModel::class.java]

        intent?.getStringExtra("query")?.takeIf { it.isNotBlank() }?.let { q ->
            viewModel.updateQuery(q)
            viewModel.search(autoplayFirst = intent.getBooleanExtra("autoplay", false))
        }

        setContent {
            val darkColors = darkColorScheme(
                primary = Color(0xFFFF4E45),
                onPrimary = Color.White,
                background = Color(0xFF0E0E11),
                surface = Color(0xFF18181D),
                surfaceVariant = Color(0xFF23232A),
                onBackground = Color(0xFFF3F3F6),
                onSurface = Color(0xFFF3F3F6),
                onSurfaceVariant = Color(0xFFA0A0AE),
            )
            MaterialTheme(colorScheme = darkColors) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    YtmScreen(viewModel = viewModel)
                }
            }
        }
    }
}

@Composable
fun YtmScreen(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            state.currentTrack?.let { track ->
                MiniPlayerBar(
                    track = track,
                    isPlaying = state.isPlaying,
                    isLoading = state.isResolvingStream || state.isBuffering,
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    statusNote = state.statusNote,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onSeek = viewModel::seekTo,
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "ytm-rs",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::updateQuery,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search songs on YouTube Music") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        keyboard?.hide()
                        viewModel.search()
                    }),
                )
                FilledIconButton(
                    onClick = {
                        keyboard?.hide()
                        viewModel.search()
                    },
                    modifier = Modifier.size(52.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Default.Search, contentDescription = "Search")
                }
            }

            if (state.isSearching) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            state.error?.let { err ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = Color(0xFF3A1818),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        color = Color(0xFFFFB4AB),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (state.results.isEmpty() && !state.isSearching) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = state.statusNote ?: "Search for any song to play",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(state.results, key = { it.id }) { track ->
                        val active = state.currentTrack?.id == track.id
                        TrackRow(
                            track = track,
                            active = active,
                            onClick = { viewModel.playTrack(track) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: TrackItem,
    active: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = track.thumbnailUrl,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.isExplicit) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "E",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            val meta = buildString {
                append(track.artists)
                track.album?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                track.durationSecs?.let { append(" · ${formatSecs(it.toLong())}") }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (active) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.GraphicEq,
                contentDescription = "Playing",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(
    track: TrackItem,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMs: Long,
    durationMs: Long,
    statusNote: String?,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                AsyncImage(
                    model = track.thumbnailUrl,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusNote?.let { "${track.artists} · $it" } ?: track.artists,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(8.dp)
                            .size(28.dp),
                        strokeWidth = 2.5.dp,
                    )
                } else {
                    IconButton(onClick = onTogglePlayPause) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                        )
                    }
                }
            }

            if (durationMs > 0L) {
                var dragging by remember { mutableStateOf<Float?>(null) }
                val progress = dragging ?: (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                Slider(
                    value = progress,
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let { onSeek((it * durationMs).toLong()) }
                        dragging = null
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatSecs(positionMs / 1000),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = formatSecs(durationMs / 1000),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun formatSecs(totalSecs: Long): String {
    val s = totalSecs.coerceAtLeast(0)
    val m = s / 60
    val rem = s % 60
    return "%d:%02d".format(m, rem)
}
