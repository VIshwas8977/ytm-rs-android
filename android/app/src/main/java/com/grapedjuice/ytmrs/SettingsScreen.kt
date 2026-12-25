package com.grapedjuice.ytmrs

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import coil.imageLoader
import java.io.File
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import uniffi.ytm_android_bindings.AccountInfo
import uniffi.ytm_android_bindings.AudioPreferenceValue

@Composable
fun SettingsScreen(
    settings: AppSettings,
    account: AccountInfo?,
    cdDeck: List<HomeCdPlaylist> = emptyList(),
    downloadsSnapshot: DownloadsSnapshot = DownloadsSnapshot(),
    updateState: AppUpdateState = AppUpdateState(),
    onBack: () -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onRestoreBackup: (AppBackupPayload) -> Unit = {},
    onClearCaches: () -> Unit,
    onClearAllDownloads: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onDownloadUpdate: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onSignInClick: () -> Unit,
    onSignOutClick: () -> Unit,
) {
    val context = LocalContext.current
    var showClearDownloadsConfirm by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var showEqualizerSheet by remember { mutableStateOf(false) }
    var showPlaylistImporter by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    BackupRestoreManager.writeToUri(context, uri, settings, cdDeck)
                }.onSuccess {
                    android.widget.Toast.makeText(context, "Backup exported (no cookies or tokens included)", android.widget.Toast.LENGTH_SHORT).show()
                }.onFailure { e ->
                    android.widget.Toast.makeText(context, "Export failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    BackupRestoreManager.readFromUri(context, uri, settings)
                }.onSuccess { payload ->
                    onRestoreBackup(payload)
                    android.widget.Toast.makeText(
                        context,
                        "Restored settings, ${payload.cdDeck.size} CDs & ${payload.history.size} plays",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }.onFailure { e ->
                    android.widget.Toast.makeText(context, "Import failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val label = DocumentFile.fromTreeUri(context, treeUri)?.name
                ?: treeUri.lastPathSegment
                ?: "Selected folder"
            onUpdateSettings(
                settings.copy(
                    downloadTreeUri = treeUri.toString(),
                    downloadFolderLabel = label,
                )
            )
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = YtmPalette.TextPrimary,
                )
            }
            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = YtmPalette.TextPrimary,
                modifier = Modifier.weight(1f),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "privacy_card") {
                SettingsSectionCard(
                    title = "Privacy & data",
                    subtitle = "Incognito mode, local caches & listening history",
                    icon = Icons.Default.Lock,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0E2B22))
                            .border(1.dp, Color(0xFF1F5B48), RoundedCornerShape(10.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = Color(0xFF69F0AE),
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Zero Telemetry Active",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFDCFFE9),
                            )
                            Text(
                                text = "No analytics SDKs, no watchtime pings, no crash trackers, and cloud backup is disabled.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFA7DFC6),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    SettingsSwitchRow(
                        title = "Private listening (Incognito)",
                        subtitle = "Search, browse Home, and stream without sending Google account cookies.",
                        checked = settings.privateMode,
                        onCheckedChange = { onUpdateSettings(settings.copy(privateMode = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "External synced lyrics",
                        subtitle = "Use Better Lyrics, Unison, and LRCLib. Turn off to request YouTube Music lyrics only.",
                        checked = settings.externalLyrics,
                        onCheckedChange = { onUpdateSettings(settings.copy(externalLyrics = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClearCaches)
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.CleaningServices,
                            contentDescription = null,
                            tint = YtmPalette.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Clear all local caches",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = "Remove cached lyrics, translations, stream URLs, and album artwork.",
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showClearHistoryConfirm = true }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = YtmPalette.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Clear listening history",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = "Delete locally stored play counts, recently played tracks, and monthly recaps.",
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Column(
                        modifier = Modifier.padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Backup & restore",
                            style = MaterialTheme.typography.bodyLarge,
                            color = YtmPalette.TextPrimary,
                        )
                        Text(
                            text = "Export or import settings, CD deck, and history as a JSON file. Cookies and login tokens are never included.",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { exportBackupLauncher.launch("ytm-rs-backup.json") },
                            ) {
                                Text("Export backup")
                            }
                            OutlinedButton(
                                onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/*")) },
                            ) {
                                Text("Import backup")
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    val scope = rememberCoroutineScope()
                    var cacheRevision by remember { mutableIntStateOf(0) }
                    var audioBytes by remember { mutableStateOf(0L) }
                    var imageBytes by remember { mutableStateOf(0L) }
                    var lyricsTlBytes by remember { mutableStateOf(0L) }
                    LaunchedEffect(cacheRevision) {
                        withContext(Dispatchers.IO) {
                            audioBytes = dirSizeBytes(File(context.cacheDir, "audio_chunks")) +
                                dirSizeBytes(File(context.cacheDir, "stream_cache"))
                            imageBytes = dirSizeBytes(File(context.cacheDir, "image_cache"))
                            lyricsTlBytes = dirSizeBytes(File(context.filesDir, "lyrics_tl_cache"))
                        }
                    }
                    Column(
                        modifier = Modifier.padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Cache storage breakdown",
                            style = MaterialTheme.typography.labelLarge,
                            color = YtmPalette.TextSecondary,
                        )
                        SelectiveCacheRow(
                            label = "Audio chunks",
                            bytes = audioBytes,
                            onClear = {
                                scope.launch(Dispatchers.IO) {
                                    GooglevideoRangedDataSource.clearAllCaches()
                                    StreamFileCache.clear(context)
                                    cacheRevision += 1
                                }
                            },
                        )
                        SelectiveCacheRow(
                            label = "Album artwork",
                            bytes = imageBytes,
                            onClear = {
                                scope.launch(Dispatchers.IO) {
                                    runCatching { context.imageLoader.memoryCache?.clear() }
                                    runCatching { context.imageLoader.diskCache?.clear() }
                                    runCatching { File(context.cacheDir, "image_cache").deleteRecursively() }
                                    cacheRevision += 1
                                }
                            },
                        )
                        SelectiveCacheRow(
                            label = "Lyrics translations",
                            bytes = lyricsTlBytes,
                            onClear = {
                                scope.launch(Dispatchers.IO) {
                                    LyricsTranslator.clearCache(context)
                                    cacheRevision += 1
                                }
                            },
                        )
                    }
                }
            }

            item(key = "playback_card") {
                SettingsSectionCard(
                    title = "Playback & audio",
                    subtitle = "Codec quality, equalizer, ListenBrainz & sleep timer",
                    icon = Icons.Default.GraphicEq,
                ) {
                    SettingsSwitchRow(
                        title = "Sound Check",
                        subtitle = "Apple Music-style loudness normalization across songs.",
                        checked = settings.soundCheckEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(soundCheckEnabled = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Text(
                            text = "Audio codec preference",
                            style = MaterialTheme.typography.bodyLarge,
                            color = YtmPalette.TextPrimary,
                        )
                        Text(
                            text = "Choose YouTube Music stream format priority.",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val prefs = listOf(
                                AudioPreferenceValue.AUTO to "Auto",
                                AudioPreferenceValue.OPUS to "Opus",
                                AudioPreferenceValue.AAC to "AAC",
                            )
                            prefs.forEach { (value, label) ->
                                GlassFilterChip(
                                    text = label,
                                    selected = settings.audioPreference == value,
                                    onClick = { onUpdateSettings(settings.copy(audioPreference = value)) },
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Skip silence",
                        subtitle = "Trim silent sections automatically during playback.",
                        checked = settings.skipSilenceEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(skipSilenceEnabled = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Text(
                            text = "Playback speed",
                            style = MaterialTheme.typography.bodyLarge,
                            color = YtmPalette.TextPrimary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0.75f, 1.0f, 1.1f, 1.25f, 1.5f).forEach { speed ->
                                val label = if (speed == 1.0f) "1x" else "${speed}x"
                                GlassFilterChip(
                                    text = label,
                                    selected = settings.playbackSpeed == speed,
                                    onClick = { onUpdateSettings(settings.copy(playbackSpeed = speed)) },
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showEqualizerSheet = true }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Equalizer & Bass Boost",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = "Built-in Android audio effects with presets and band sliders.",
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                        Text(
                            text = "Open",
                            style = MaterialTheme.typography.labelLarge,
                            color = YtmPalette.TextSecondary,
                        )
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Restore last song on launch",
                        subtitle = "Keep your last song and position ready (paused) after closing the app.",
                        checked = settings.restoreLastTrackOnLaunch,
                        onCheckedChange = { onUpdateSettings(settings.copy(restoreLastTrackOnLaunch = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    var lbToken by remember { mutableStateOf(ListenBrainzTokenStore.loadToken(context)) }
                    var lbStatus by remember { mutableStateOf<String?>(null) }
                    var lbTesting by remember { mutableStateOf(false) }

                    SettingsSwitchRow(
                        title = "ListenBrainz scrobbling",
                        subtitle = "Optional scrobbling to ListenBrainz (off by default; paused in Incognito).",
                        checked = settings.listenBrainzEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(listenBrainzEnabled = it)) },
                    )
                    AnimatedVisibility(visible = settings.listenBrainzEnabled) {
                        Column(
                            modifier = Modifier.padding(bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = lbToken,
                                onValueChange = {
                                    lbToken = it
                                    lbStatus = null
                                },
                                label = { Text("ListenBrainz user token") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    onClick = {
                                        ListenBrainzTokenStore.saveToken(context, lbToken)
                                        lbStatus = "Token saved locally"
                                    },
                                ) {
                                    Text("Save token")
                                }
                                OutlinedButton(
                                    enabled = !lbTesting && lbToken.isNotBlank(),
                                    onClick = {
                                        ListenBrainzTokenStore.saveToken(context, lbToken)
                                        lbTesting = true
                                        lbStatus = null
                                        scope.launch {
                                            ListenBrainzClient.validateToken(lbToken)
                                                .onSuccess { user -> lbStatus = "Connected as $user" }
                                                .onFailure { err -> lbStatus = err.message ?: "Validation failed" }
                                            lbTesting = false
                                        }
                                    },
                                ) {
                                    Text(if (lbTesting) "Testing..." else "Test token")
                                }
                            }
                            lbStatus?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = YtmPalette.TextSecondary,
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    val activeSleepLabel by PlaybackSleepTimer.label.collectAsState()
                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Sleep timer",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = activeSleepLabel ?: "Off",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (activeSleepLabel != null) YtmPalette.RedAccent else YtmPalette.TextSecondary,
                            )
                        }
                        Text(
                            text = "Fades out smoothly over the last 10 seconds before pausing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassFilterChip(
                                text = "Off",
                                selected = activeSleepLabel == null,
                                onClick = { PlaybackSleepTimer.cancel() },
                            )
                            listOf(15, 30, 45, 60).forEach { mins ->
                                GlassFilterChip(
                                    text = "${mins}m",
                                    selected = activeSleepLabel == "${mins}m",
                                    onClick = { PlaybackSleepTimer.setMinutes(mins) },
                                )
                            }
                            GlassFilterChip(
                                text = "End of song",
                                selected = activeSleepLabel == "End of song",
                                onClick = { PlaybackSleepTimer.setEndOfTrack() },
                            )
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Show music videos on Home",
                        subtitle = "Include music video shelves on the YouTube Music Home feed.",
                        checked = settings.includeVideos,
                        onCheckedChange = { onUpdateSettings(settings.copy(includeVideos = it)) },
                    )
                }
            }

            item(key = "downloads_card") {
                SettingsSectionCard(
                    title = "Downloads & storage",
                    subtitle = "Save folder, FLAC/AAC/Opus format & Wi-Fi only",
                    icon = Icons.Default.Download,
                ) {
                    val destSubtitle = remember(settings.downloadTreeUri, settings.downloadFolderLabel, context) {
                        if (settings.downloadTreeUri != null) {
                            "${settings.downloadFolderLabel} (Custom folder)"
                        } else {
                            DownloadsStore.defaultFolderDisplayPath(context)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = YtmPalette.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Download destination",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = destSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { folderPickerLauncher.launch(null) },
                        ) {
                            Text("Choose folder")
                        }
                        if (settings.downloadTreeUri != null) {
                            TextButton(
                                onClick = {
                                    onUpdateSettings(
                                        settings.copy(
                                            downloadTreeUri = null,
                                            downloadFolderLabel = "App Music / ytm-rs",
                                        )
                                    )
                                },
                            ) {
                                Text("Use default", color = YtmPalette.TextSecondary)
                            }
                        }
                    }

                    Text(
                        text = "Single songs save under <Destination>/<Artist>/; playlists save under <Destination>/<Playlist>/.",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Text(
                            text = "Download audio format",
                            style = MaterialTheme.typography.bodyLarge,
                            color = YtmPalette.TextPrimary,
                        )
                        Text(
                            text = settings.downloadFormat.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DownloadAudioFormat.entries.forEach { fmt ->
                                GlassFilterChip(
                                    text = fmt.shortLabel,
                                    selected = settings.downloadFormat == fmt,
                                    onClick = { onUpdateSettings(settings.copy(downloadFormat = fmt)) },
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Download on Wi-Fi only",
                        subtitle = "Skip offline downloads when connected via mobile data.",
                        checked = settings.downloadWifiOnly,
                        onCheckedChange = { onUpdateSettings(settings.copy(downloadWifiOnly = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    val sizeMb = remember(downloadsSnapshot.totalSizeBytes) {
                        String.format("%.1f MB", downloadsSnapshot.totalSizeBytes / (1024f * 1024f))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = downloadsSnapshot.tracks.isNotEmpty()) {
                                showClearDownloadsConfirm = true
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = null,
                            tint = if (downloadsSnapshot.tracks.isNotEmpty()) YtmPalette.CoralAccent else YtmPalette.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Remove all downloaded songs",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = "${downloadsSnapshot.tracks.size} tracks • ${downloadsSnapshot.playlists.size} playlists • $sizeMb",
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                    }
                }
            }

            item(key = "lyrics_appearance_card") {
                SettingsSectionCard(
                    title = "Lyrics & appearance",
                    subtitle = "Translations, romanization, Ambilight & Home layout",
                    icon = Icons.Default.Lyrics,
                ) {
                    SettingsSwitchRow(
                        title = "Lyrics focus blur",
                        subtitle = "Softly blur distant lines while following active lyrics (Android 12+).",
                        checked = settings.lyricsBlurEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(lyricsBlurEnabled = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Word-by-word karaoke sync",
                        subtitle = "Animate syllable/word glow smoothly when word-timed lyrics exist.",
                        checked = settings.karaokeWordSyncEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(karaokeWordSyncEnabled = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Translate non-English lyrics",
                        subtitle = "Show a small English translation line below Bengali, Japanese, Korean, and other non-English lyrics.",
                        checked = settings.lyricsTranslationEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(lyricsTranslationEnabled = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Romanize Japanese & Korean lyrics",
                        subtitle = "Show singable English-letter pronunciation below Japanese and Korean lyric lines.",
                        checked = settings.lyricsRomanizationEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(lyricsRomanizationEnabled = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Text(
                            text = "Lyrics text size",
                            style = MaterialTheme.typography.bodyLarge,
                            color = YtmPalette.TextPrimary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LyricsSizeOption.entries.forEach { size ->
                                GlassFilterChip(
                                    text = size.label,
                                    selected = settings.lyricsSize == size,
                                    onClick = { onUpdateSettings(settings.copy(lyricsSize = size)) },
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Ambilight glow",
                        subtitle = "Project real edge-matched blurred album art colors around Now Playing cover art (youtube-ambilight style).",
                        checked = settings.ambilightEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(ambilightEnabled = it)) },
                    )

                    if (settings.ambilightEnabled) {
                        Row(
                            modifier = Modifier.padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AmbilightIntensity.entries.forEach { level ->
                                GlassFilterChip(
                                    text = level.label,
                                    selected = settings.ambilightIntensity == level,
                                    onClick = { onUpdateSettings(settings.copy(ambilightIntensity = level)) },
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Pure AMOLED black canvas",
                        subtitle = "Use #000000 pure black instead of the teal atmospheric backdrop.",
                        checked = settings.amoledBlack,
                        onCheckedChange = { onUpdateSettings(settings.copy(amoledBlack = it)) },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Text(
                            text = "App theme",
                            style = MaterialTheme.typography.bodyLarge,
                            color = YtmPalette.TextPrimary,
                        )
                        Text(
                            text = "Switch between Dark, Light, or follow your system theme.",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppThemeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.themeMode == mode,
                                    onClick = { onUpdateSettings(settings.copy(themeMode = mode)) },
                                    label = { Text(mode.label) },
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "Material You (Dynamic color)",
                        subtitle = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            "Adapt accent and surface colors from your wallpaper."
                        } else {
                            "Requires Android 12 or newer."
                        },
                        checked = settings.dynamicColorEnabled,
                        onCheckedChange = {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                                onUpdateSettings(settings.copy(dynamicColorEnabled = it))
                            }
                        },
                    )

                    HorizontalDivider(color = YtmPalette.Hairline)

                    SettingsSwitchRow(
                        title = "YouTube Music recommendations Home",
                        subtitle = "Switch Home from the 3D CD carousel to YouTube Music Speed Dial, Song Mixes, and shelves.",
                        checked = settings.homeRecommendationsFeed,
                        onCheckedChange = { onUpdateSettings(settings.copy(homeRecommendationsFeed = it)) },
                    )
                }
            }

            item(key = "account_about_card") {
                SettingsSectionCard(
                    title = "Account & about",
                    subtitle = "Google account, app updates & debug log",
                    icon = Icons.Default.AccountCircle,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = account?.name ?: "Signed out",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = when {
                                    account == null -> "Sign in for playlists, liked songs, and Premium streams."
                                    account.isPremium -> "YouTube Music Premium active locally"
                                    else -> "Google session stored locally only"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                        if (account == null) {
                            FilledTonalButton(onClick = onSignInClick) { Text("Sign in") }
                        } else {
                            TextButton(onClick = onSignOutClick) {
                                Text("Sign out", color = YtmPalette.CoralAccent)
                            }
                        }
                    }

                    HorizontalDivider(color = YtmPalette.Hairline)

                    val appVersion = remember(context) {
                        runCatching {
                            @Suppress("DEPRECATION")
                            context.packageManager.getPackageInfo(context.packageName, 0).versionName
                        }.getOrNull() ?: "0.4.2-android.10"
                    }
                    Text(
                        text = "ytm-rs Android v$appVersion (GPL-3.0-only)",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    TextButton(
                        onClick = { LocalPersistence.copyScrubbedDiagnostics(context) },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                    ) {
                        Text("Copy debug log (cookies scrubbed)", color = YtmPalette.TextSecondary)
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = YtmPalette.Hairline)
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = YtmPalette.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "App updates",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = when {
                                    updateState.isChecking -> "Checking GitHub releases..."
                                    updateState.isDownloading -> {
                                        val readMb = updateState.bytesRead / (1024f * 1024f)
                                        val totalMb = updateState.totalBytes / (1024f * 1024f)
                                        if (updateState.totalBytes > 0L) {
                                            String.format("Downloading update... %.1f / %.1f MB", readMb, totalMb)
                                        } else {
                                            String.format("Downloading update... %.1f MB", readMb)
                                        }
                                    }
                                    updateState.availableUpdate != null -> {
                                        val rel = updateState.availableUpdate
                                        val sizeLabel = if (rel.apkSizeBytes > 0L) {
                                            String.format(" (%.1f MB)", rel.apkSizeBytes / (1024f * 1024f))
                                        } else ""
                                        "New version ${rel.tagName} available$sizeLabel"
                                    }
                                    updateState.error != null -> friendlyErrorMessage(updateState.error)
                                    updateState.checkedOnce -> "Up to date ($appVersion)"
                                    else -> "Check VIshwas8977/ytm-rs-android releases"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                        if (updateState.isChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                        } else if (!updateState.isDownloading) {
                            FilledTonalButton(onClick = onCheckForUpdates) {
                                Text(if (updateState.checkedOnce) "Check again" else "Check for updates")
                            }
                        }
                    }

                    if (updateState.isDownloading) {
                        Spacer(Modifier.height(8.dp))
                        if (updateState.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = {
                                    (updateState.bytesRead.toFloat() / updateState.totalBytes.toFloat()).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.16f),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.16f),
                            )
                        }
                    }

                    val avail = updateState.availableUpdate
                    if (avail != null && !updateState.isDownloading) {
                        if (avail.notes.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = avail.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (updateState.needsInstallPermission) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Allow installing apps from this source in Settings, then tap Install APK.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFE082),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        if (updateState.downloadedApkPath != null) {
                            Button(
                                onClick = onInstallUpdate,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = YtmPalette.CanvasBase,
                                ),
                            ) {
                                Text("Install APK (${avail.tagName})", fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            Button(
                                onClick = onDownloadUpdate,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = YtmPalette.CanvasBase,
                                ),
                            ) {
                                Text("Download ${avail.tagName}", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            item(key = "playlist_transfer_card") {
                SettingsSectionCard(
                    title = "Playlist transfer",
                    subtitle = "Import playlists from Spotify, Apple Music & CSV",
                    icon = Icons.Default.PlaylistAdd,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showPlaylistImporter = true }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlaylistAdd,
                            contentDescription = null,
                            tint = YtmPalette.TextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Import from Spotify, Apple Music & CSV",
                                style = MaterialTheme.typography.bodyLarge,
                                color = YtmPalette.TextPrimary,
                            )
                            Text(
                                text = "Paste a public playlist link or CSV/track list to match and save it to YouTube Music.",
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                    }
                }
            }

            item(key = "settings_bottom_spacer") {
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showEqualizerSheet) {
        EqualizerSheet(onDismiss = { showEqualizerSheet = false })
    }

    if (showPlaylistImporter) {
        PlaylistImporterSheet(
            isSignedIn = account != null,
            onSignInClick = {
                showPlaylistImporter = false
                onSignInClick()
            },
            onDismiss = { showPlaylistImporter = false },
        )
    }

    if (showClearDownloadsConfirm) {
        AlertDialog(
            onDismissRequest = { showClearDownloadsConfirm = false },
            containerColor = SheetSurfaceColor,
            titleContentColor = Color.White,
            textContentColor = YtmPalette.TextPrimary,
            title = { Text("Delete all downloads?") },
            text = {
                Text("This deletes all ${downloadsSnapshot.tracks.size} downloaded tracks from ${settings.downloadFolderLabel}.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDownloadsConfirm = false
                        onClearAllDownloads()
                    },
                ) {
                    Text("Delete all", color = YtmPalette.CoralAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDownloadsConfirm = false }) {
                    Text("Cancel", color = Color.White)
                }
            },
        )
    }

    if (showClearHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            containerColor = SheetSurfaceColor,
            titleContentColor = Color.White,
            textContentColor = YtmPalette.TextPrimary,
            title = { Text("Clear listening history?") },
            text = { Text("This deletes all locally stored play counts, recently played tracks, and monthly recaps from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearHistoryConfirm = false
                        ListeningHistoryStore.clearHistory(context)
                    },
                ) {
                    Text("Clear", color = YtmPalette.CoralAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text("Cancel", color = Color.White)
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(YtmPalette.Surface.copy(alpha = 0.92f))
            .border(1.dp, YtmPalette.Hairline, RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = YtmPalette.TextPrimary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = YtmPalette.TextPrimary,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = YtmPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = YtmPalette.TextSecondary,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(160)) + fadeIn(animationSpec = tween(140)),
            exit = shrinkVertically(animationSpec = tween(130)) + fadeOut(animationSpec = tween(90)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            ) {
                HorizontalDivider(color = YtmPalette.Hairline)
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = YtmPalette.TextPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = YtmPalette.TextSecondary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = YtmPalette.CanvasBase,
                checkedTrackColor = Color.White,
                uncheckedThumbColor = YtmPalette.TextSecondary,
                uncheckedTrackColor = YtmPalette.GlassChip,
            ),
        )
    }
}

@Composable
private fun SelectiveCacheRow(
    label: String,
    bytes: Long,
    onClear: () -> Unit,
) {
    val sizeText = remember(bytes) {
        val mb = bytes / (1024f * 1024f)
        if (mb < 0.1f && bytes > 0L) "< 0.1 MB" else String.format("%.1f MB", mb)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = YtmPalette.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = sizeText,
            style = MaterialTheme.typography.labelMedium,
            color = YtmPalette.TextSecondary,
        )
        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = onClear,
            enabled = bytes > 0L,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = "Clear",
                style = MaterialTheme.typography.labelMedium,
                color = if (bytes > 0L) YtmPalette.CoralAccent else YtmPalette.TextSecondary.copy(alpha = 0.5f),
            )
        }
    }
}

private fun dirSizeBytes(dir: File): Long {
    if (!dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    var total = 0L
    dir.listFiles()?.forEach { child ->
        total += dirSizeBytes(child)
    }
    return total
}
