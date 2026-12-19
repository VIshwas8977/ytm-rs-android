package com.grapedjuice.ytmrs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.flow.StateFlow
import uniffi.ytm_android_bindings.TrackItem

@Composable
fun NowPlayingOverlay(
    track: TrackItem,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    gradientPalette: DynamicGradientPalette = DefaultGradientPalette,
    statusNote: String?,
    canRate: Boolean,
    isLiked: Boolean,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    queueCount: Int,
    onDismiss: () -> Unit,
    onToggleLike: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onOpenSongMenu: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onArtistClick: () -> Unit = {},
) {
    val backdropBrush = remember(gradientPalette) {
        Brush.verticalGradient(
            0.0f to gradientPalette.accentColor,
            0.48f to gradientPalette.midColor,
            1.0f to YtmPalette.CanvasBase,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(backdropBrush)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Minimize player",
                        tint = YtmPalette.TextPrimary,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "NOW PLAYING",
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.2.sp,
                        color = YtmPalette.TextSecondary,
                    )
                    statusNote?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = YtmPalette.TextSecondary.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onOpenSongMenu) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Song options",
                        tint = YtmPalette.TextPrimary,
                    )
                }
            }

            Spacer(Modifier.weight(0.6f))

            Box(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(YtmPalette.SurfaceElevated)
                    .border(1.dp, YtmPalette.Hairline, RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                val context = LocalContext.current
                val coverCandidates = remember(track.thumbnailUrl) {
                    artworkCandidateUrls(track.thumbnailUrl, 1200)
                }
                var candidateIdx by remember(track.thumbnailUrl) { mutableIntStateOf(0) }
                val activeCoverUrl = coverCandidates.getOrNull(candidateIdx) ?: track.thumbnailUrl
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(activeCoverUrl)
                        .size(Size.ORIGINAL)
                        .crossfade(true)
                        .build(),
                    onError = {
                        if (candidateIdx + 1 < coverCandidates.size) {
                            candidateIdx += 1
                        }
                    },
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Spacer(Modifier.weight(0.6f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = YtmPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = track.artists,
                        style = MaterialTheme.typography.bodyLarge,
                        color = YtmPalette.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                enabled = track.artists.isNotBlank(),
                                onClick = onArtistClick,
                            )
                            .padding(vertical = 2.dp),
                    )
                }
                if (canRate) {
                    IconButton(onClick = onToggleLike) {
                        Icon(
                            imageVector = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (isLiked) "Unlike" else "Like",
                            tint = if (isLiked) YtmPalette.RedAccent else YtmPalette.TextPrimary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            val positionMs by positionMsFlow.collectAsState()
            var dragging by remember(track.id) { mutableStateOf<Float?>(null) }
            val safeDur = durationMs.coerceAtLeast(1L)
            val progress = dragging ?: (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)

            Slider(
                value = progress,
                enabled = durationMs > 0L,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { onSeek((it * durationMs).toLong()) }
                    dragging = null
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val displayPos = dragging?.let { (it * durationMs).toLong() } ?: positionMs
                Text(
                    text = formatTrackSecs(displayPos / 1000L),
                    style = MaterialTheme.typography.labelSmall,
                    color = YtmPalette.TextSecondary,
                )
                Text(
                    text = if (durationMs > 0L) formatTrackSecs(durationMs / 1000L) else "--:--",
                    style = MaterialTheme.typography.labelSmall,
                    color = YtmPalette.TextSecondary,
                )
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (shuffleEnabled) Color.White else YtmPalette.TextSecondary,
                    )
                }
                IconButton(onClick = onPrevious, modifier = Modifier.size(52.dp)) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        tint = YtmPalette.TextPrimary,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Surface(
                    onClick = { if (!isLoading) onTogglePlayPause() },
                    shape = CircleShape,
                    color = Color.White,
                    modifier = Modifier.size(68.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                color = YtmPalette.CanvasBase,
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 3.dp,
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = YtmPalette.CanvasBase,
                                modifier = Modifier.size(36.dp),
                            )
                        }
                    }
                }
                IconButton(onClick = onNext, modifier = Modifier.size(52.dp)) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = YtmPalette.TextPrimary,
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(onClick = onToggleRepeat) {
                    val icon = if (repeatMode == Player.REPEAT_MODE_ONE) {
                        Icons.Default.RepeatOne
                    } else {
                        Icons.Default.Repeat
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = "Repeat",
                        tint = if (repeatMode == Player.REPEAT_MODE_OFF) YtmPalette.TextSecondary else Color.White,
                    )
                }
            }

            Spacer(Modifier.weight(0.4f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val pillShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .background(YtmPalette.GlassChip)
                        .border(1.dp, YtmPalette.GlassChipBorder, pillShape)
                        .clickable(onClick = onOpenQueue),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = YtmPalette.TextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (queueCount > 0) "Up next ($queueCount)" else "Up next",
                            style = MaterialTheme.typography.labelLarge,
                            color = YtmPalette.TextPrimary,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .background(YtmPalette.GlassChip)
                        .border(1.dp, YtmPalette.GlassChipBorder, pillShape)
                        .clickable(onClick = onOpenLyrics),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lyrics,
                            contentDescription = null,
                            tint = YtmPalette.TextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Lyrics",
                            style = MaterialTheme.typography.labelLarge,
                            color = YtmPalette.TextPrimary,
                        )
                    }
                }
            }
        }
}
