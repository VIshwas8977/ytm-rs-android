package com.grapedjuice.ytmrs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import uniffi.ytm_android_bindings.CollectionDetailInfo
import uniffi.ytm_android_bindings.CreditSectionItem
import uniffi.ytm_android_bindings.PlaylistSortItem
import uniffi.ytm_android_bindings.TrackItem

internal val SheetSurfaceColor = Color(0xFF121212)
internal val SheetTileColor = Color(0xFF212124)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongOverflowBottomSheet(
    track: TrackItem,
    isLiked: Boolean,
    isSignedIn: Boolean,
    isPinnedToSpeedDial: Boolean,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    downloadedFormat: String? = null,
    onDismiss: () -> Unit,
    onToggleLike: () -> Unit,
    onPlayNext: () -> Unit,
    onSaveToPlaylist: () -> Unit,
    onShare: () -> Unit,
    onStartMix: () -> Unit,
    onAddToQueue: () -> Unit,
    onSaveToLibrary: () -> Unit,
    onDownload: () -> Unit = {},
    onGoToAlbum: () -> Unit,
    onGoToArtist: () -> Unit,
    onViewCredits: () -> Unit,
    onTogglePinSpeedDial: () -> Unit,
    onRemoveFromPlaylist: (() -> Unit)? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SheetSurfaceColor,
        contentColor = Color.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 8.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (track.artists.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = track.artists,
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onToggleLike) {
                    Icon(
                        imageVector = if (isLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                        contentDescription = if (isLiked) "Unlike" else "Like",
                        tint = if (isLiked) Color.White else YtmPalette.TextPrimary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = YtmPalette.TextPrimary,
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OverflowActionTile(
                    icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                    label = "Play next",
                    onClick = {
                        onDismiss()
                        onPlayNext()
                    },
                    modifier = Modifier.weight(1f),
                )
                OverflowActionTile(
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                    label = "Save to playlist",
                    onClick = {
                        onDismiss()
                        onSaveToPlaylist()
                    },
                    modifier = Modifier.weight(1f),
                )
                OverflowActionTile(
                    icon = Icons.Default.Share,
                    label = "Share",
                    onClick = {
                        onDismiss()
                        onShare()
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            OverflowMenuRow(
                icon = Icons.Default.Radio,
                label = "Start mix",
                onClick = {
                    onDismiss()
                    onStartMix()
                },
            )
            OverflowMenuRow(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                label = "Add to queue",
                onClick = {
                    onDismiss()
                    onAddToQueue()
                },
            )
            OverflowMenuRow(
                icon = Icons.Default.BookmarkBorder,
                label = "Save to library",
                enabled = isSignedIn,
                onClick = {
                    onDismiss()
                    onSaveToLibrary()
                },
            )
            OverflowMenuRow(
                icon = if (isDownloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                label = when {
                    isDownloading -> "Downloading..."
                    isDownloaded -> "Downloaded (${downloadedFormat ?: "AAC"}) · Remove"
                    else -> "Download"
                },
                enabled = !isDownloading,
                onClick = {
                    onDismiss()
                    onDownload()
                },
            )
            OverflowMenuRow(
                icon = Icons.Default.Album,
                label = "Go to album",
                enabled = !track.albumId.isNullOrBlank(),
                onClick = {
                    onDismiss()
                    onGoToAlbum()
                },
            )
            OverflowMenuRow(
                icon = Icons.Default.Person,
                label = "Go to artist",
                enabled = !track.artistId.isNullOrBlank(),
                onClick = {
                    onDismiss()
                    onGoToArtist()
                },
            )
            OverflowMenuRow(
                icon = Icons.Default.Groups,
                label = "View song credits",
                onClick = {
                    onDismiss()
                    onViewCredits()
                },
            )
            OverflowMenuRow(
                icon = if (isPinnedToSpeedDial) Icons.Default.Bookmark else Icons.Default.PushPin,
                label = if (isPinnedToSpeedDial) "Unpin from Speed dial" else "Pin to Speed dial",
                onClick = {
                    onDismiss()
                    onTogglePinSpeedDial()
                },
            )
            OverflowMenuRow(
                icon = Icons.Default.Block,
                label = "Not interested",
                enabled = false,
                onClick = {},
            )
            OverflowMenuRow(
                icon = Icons.Default.VisibilityOff,
                label = "Hide artist recommendations",
                enabled = false,
                onClick = {},
            )
            if (onRemoveFromPlaylist != null) {
                OverflowMenuRow(
                    icon = Icons.Default.DeleteOutline,
                    label = "Remove from playlist",
                    onClick = {
                        onDismiss()
                        onRemoveFromPlaylist()
                    },
                )
            }
        }
    }
}

@Composable
internal fun OverflowActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(
        modifier = modifier.alpha(if (enabled) 1f else 0.42f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(SheetTileColor)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = YtmPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun OverflowMenuRow(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .alpha(if (enabled) 1f else 0.38f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(18.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontSize = 15.5.sp,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SongCreditsDialog(
    trackTitle: String,
    isLoading: Boolean,
    error: String?,
    credits: List<CreditSectionItem>?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetSurfaceColor,
        titleContentColor = Color.White,
        textContentColor = YtmPalette.TextPrimary,
        title = {
            Text(
                text = "Song credits",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }

                error != null -> {
                    Text(
                        text = friendlyErrorMessage(error),
                        color = if (isNetworkErrorMessage(error)) YtmPalette.TextSecondary else Color(0xFFFFB4AB),
                    )
                }

                credits.isNullOrEmpty() -> {
                    Text("No credits listed for \"$trackTitle\".", color = YtmPalette.TextSecondary)
                }

                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        credits.forEach { sec ->
                            Column {
                                Text(
                                    text = sec.role,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = YtmPalette.TextSecondary,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = sec.names.joinToString(", "),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color.White)
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistOverflowBottomSheet(
    detail: CollectionDetailInfo,
    isPinnedToSpeedDial: Boolean,
    hasTracks: Boolean,
    downloadedTrackCount: Int = 0,
    isDownloadingPlaylist: Boolean = false,
    onDismiss: () -> Unit,
    onEditPlaylist: () -> Unit,
    onPlayNext: () -> Unit,
    onShare: () -> Unit,
    onDownloadPlaylist: () -> Unit = {},
    onRemoveDownloadedPlaylist: () -> Unit = {},
    onShufflePlay: () -> Unit,
    onOpenSortPicker: () -> Unit,
    onFindInPlaylist: () -> Unit,
    onStartMix: () -> Unit,
    onAddToQueue: () -> Unit,
    onSaveToPlaylist: () -> Unit,
    onDeletePlaylist: () -> Unit,
    onUnpinSpeedDial: () -> Unit,
) {
    val activeSortLabel = remember(detail.sorts) {
        detail.sorts.firstOrNull { it.selected }?.name ?: "Manual ordering"
    }
    val canSort = detail.owned && detail.sorts.isNotEmpty()
    val canStartMix = !detail.mixId.isNullOrBlank() || hasTracks
    val metaLine = remember(detail) {
        val countNum = detail.count?.toInt() ?: detail.tracks.size
        val parts = mutableListOf<String>()
        if (detail.artists.isNotBlank()) parts += detail.artists
        if (detail.subtitle.isNotBlank() &&
            !detail.subtitle.equals(detail.artists, ignoreCase = true) &&
            !detail.subtitle.equals("Playlist", ignoreCase = true)
        ) {
            parts += detail.subtitle
        }
        val trackText = "$countNum track${if (countNum == 1) "" else "s"}"
        if (parts.none { it.contains("track", ignoreCase = true) || it.contains("song", ignoreCase = true) }) {
            parts += trackText
        }
        parts.distinct().joinToString(" · ")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SheetSurfaceColor,
        contentColor = Color.White,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 14.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(modifier = Modifier.size(156.dp)) {
                    AsyncImage(
                        model = highResArtworkUrl(detail.thumbnailUrl, 600),
                        contentDescription = detail.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(14.dp))
                            .background(YtmPalette.SurfaceElevated),
                    )
                    if (detail.owned) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xD92B2B2E))
                                .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                                .clickable {
                                    onDismiss()
                                    onEditPlaylist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit playlist",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = detail.title.ifBlank { if (detail.isAlbum) "Album" else "Playlist" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (metaLine.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = metaLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = YtmPalette.TextPrimary,
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OverflowActionTile(
                    icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                    label = "Play next",
                    enabled = hasTracks,
                    onClick = {
                        onDismiss()
                        onPlayNext()
                    },
                    modifier = Modifier.weight(1f),
                )
                OverflowActionTile(
                    icon = Icons.Default.Share,
                    label = "Share",
                    onClick = {
                        onDismiss()
                        onShare()
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            OverflowMenuRow(
                icon = Icons.Default.Shuffle,
                label = "Shuffle play",
                enabled = hasTracks,
                onClick = {
                    onDismiss()
                    onShufflePlay()
                },
            )
            val totalTracks = (detail.count?.toInt() ?: detail.tracks.size).coerceAtLeast(detail.tracks.size)
            val allDownloaded = totalTracks > 0 && downloadedTrackCount >= totalTracks
            OverflowMenuRow(
                icon = if (allDownloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                label = when {
                    isDownloadingPlaylist -> "Downloading playlist..."
                    allDownloaded -> "Downloaded ($downloadedTrackCount/$totalTracks) · Remove"
                    downloadedTrackCount > 0 -> "Download playlist ($downloadedTrackCount/$totalTracks saved)"
                    detail.isAlbum -> "Download album"
                    else -> "Download full playlist"
                },
                enabled = hasTracks && !isDownloadingPlaylist,
                onClick = {
                    onDismiss()
                    if (allDownloaded) onRemoveDownloadedPlaylist() else onDownloadPlaylist()
                },
            )
            OverflowMenuRow(
                icon = Icons.AutoMirrored.Filled.Sort,
                label = "Sort: $activeSortLabel",
                enabled = canSort,
                onClick = {
                    onDismiss()
                    onOpenSortPicker()
                },
            )
            OverflowMenuRow(
                icon = Icons.Default.Search,
                label = "Find in playlist",
                enabled = hasTracks,
                onClick = {
                    onDismiss()
                    onFindInPlaylist()
                },
            )
            OverflowMenuRow(
                icon = Icons.Default.Radio,
                label = "Start mix",
                enabled = canStartMix,
                onClick = {
                    onDismiss()
                    onStartMix()
                },
            )
            OverflowMenuRow(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                label = "Add to queue",
                enabled = hasTracks,
                onClick = {
                    onDismiss()
                    onAddToQueue()
                },
            )
            OverflowMenuRow(
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                label = "Save to playlist",
                enabled = hasTracks,
                onClick = {
                    onDismiss()
                    onSaveToPlaylist()
                },
            )
            if (detail.owned) {
                OverflowMenuRow(
                    icon = Icons.Default.DeleteOutline,
                    label = "Delete playlist",
                    onClick = {
                        onDismiss()
                        onDeletePlaylist()
                    },
                )
            }
            if (isPinnedToSpeedDial) {
                OverflowMenuRow(
                    icon = Icons.Default.PushPin,
                    label = "Unpin from Speed dial",
                    onClick = {
                        onDismiss()
                        onUnpinSpeedDial()
                    },
                )
            }
            OverflowMenuRow(
                icon = Icons.AutoMirrored.Filled.HelpOutline,
                label = "Help & feedback",
                enabled = false,
                onClick = {},
            )
        }
    }
}

@Composable
fun PlaylistSortDialog(
    sorts: List<PlaylistSortItem>,
    onDismiss: () -> Unit,
    onSelectSort: (PlaylistSortItem) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetSurfaceColor,
        titleContentColor = Color.White,
        textContentColor = YtmPalette.TextPrimary,
        title = { Text("Sort playlist", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                sorts.forEach { sort ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onDismiss()
                                onSelectSort(sort)
                            }
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = sort.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        if (sort.selected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color.White)
            }
        },
    )
}
