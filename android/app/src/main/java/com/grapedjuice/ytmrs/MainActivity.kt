package com.grapedjuice.ytmrs

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import uniffi.ytm_android_bindings.AccountInfo
import uniffi.ytm_android_bindings.ResolvedStreamInfo
import uniffi.ytm_android_bindings.TrackItem
import uniffi.ytm_android_bindings.YtmBridge
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

private const val GOOGLE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
private const val YTM_HOME_URL = "https://music.youtube.com/"
private const val YT_HOME_URL = "https://www.youtube.com/"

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
    val account: AccountInfo? = null,
    val isSigningIn: Boolean = false,
    val showLoginWebView: Boolean = false,
    val showAccountDialog: Boolean = false,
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
            val savedAccount = withContext(Dispatchers.IO) {
                if (bridge.isSignedIn()) {
                    runCatching { bridge.accountInfo() }.getOrNull()
                } else {
                    null
                }
            }
            if (savedAccount != null) {
                _state.update { it.copy(account = savedAccount) }
            }
        }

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
                        statusNote = "Signed in${account.name?.let { n -> " as $n" } ?: ""}"
                    )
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
                    statusNote = "Signed out"
                )
            }
        }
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
                android.util.Log.i(
                    "ytm-rs",
                    "resolveStream(${track.id}) -> ${resolved.mimeType}, hls=${resolved.isHls}, dur=${resolved.durationMs}ms"
                )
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

    if (state.showLoginWebView) {
        GoogleLoginDialog(
            onDismiss = viewModel::dismissLogin,
            onCookiesCaptured = viewModel::completeLogin,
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "ytm-rs",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                AccountPill(
                    account = state.account,
                    isSigningIn = state.isSigningIn,
                    onSignInClick = viewModel::openLogin,
                    onAccountClick = viewModel::openAccountDialog,
                )
            }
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

            if (state.isSearching || state.isSigningIn) {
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GoogleLoginDialog(
    onDismiss: () -> Unit,
    onCookiesCaptured: (String) -> Unit,
) {
    val captured = remember { AtomicBoolean(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Sign in to YouTube Music",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        ) { padding ->
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                factory = { context ->
                    clearWebViewCookies()
                    WebView(context).apply {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        webViewClient = object : WebViewClient() {
                            private fun checkLanding(url: String?) {
                                if (url != null && url.startsWith(YTM_HOME_URL) && !captured.get()) {
                                    val merged = readMergedYouTubeCookies()
                                    if (hasAuthCookie(merged) && captured.compareAndSet(false, true)) {
                                        clearWebViewCookies()
                                        onCookiesCaptured(merged)
                                    }
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                checkLanding(url)
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                checkLanding(url)
                            }
                        }
                        loadUrl(GOOGLE_LOGIN_URL)
                    }
                },
                onRelease = { webView ->
                    webView.stopLoading()
                    webView.destroy()
                }
            )
        }
    }
}

private fun readMergedYouTubeCookies(): String {
    val cm = CookieManager.getInstance()
    cm.flush()
    val jar = linkedMapOf<String, String>()
    for (url in listOf(YT_HOME_URL, YTM_HOME_URL)) {
        val raw = cm.getCookie(url) ?: continue
        for (part in raw.split(';')) {
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                val name = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (name.isNotEmpty()) {
                    jar[name] = value
                }
            }
        }
    }
    return jar.entries.joinToString("; ") { (k, v) -> "$k=$v" }
}

private fun hasAuthCookie(cookieHeader: String): Boolean {
    return cookieHeader.split(';').any { part ->
        val kv = part.trim()
        val eq = kv.indexOf('=')
        if (eq <= 0) return@any false
        val name = kv.substring(0, eq).trim()
        val value = kv.substring(eq + 1).trim()
        (name == "SAPISID" || name == "__Secure-1PAPISID") && value.isNotEmpty()
    }
}

private fun clearWebViewCookies() {
    val cm = CookieManager.getInstance()
    cm.removeAllCookies(null)
    cm.flush()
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
