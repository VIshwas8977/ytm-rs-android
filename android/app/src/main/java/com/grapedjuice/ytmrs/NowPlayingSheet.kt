package com.grapedjuice.ytmrs

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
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
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong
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
    ambilightEnabled: Boolean = true,
    ambilightIntensity: AmbilightIntensity = AmbilightIntensity.MEDIUM,
    onDismiss: () -> Unit,
    onToggleLike: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onOpenSongMenu: () -> Unit,
    onAddToPlaylist: () -> Unit = {},
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onArtistClick: () -> Unit = {},
    isCasting: Boolean = false,
    isCastConnecting: Boolean = false,
    castDeviceName: String? = null,
    onOpenCast: () -> Unit = {},
) {
    val context = LocalContext.current
    val coverCandidates = remember(track.thumbnailUrl) {
        artworkCandidateUrls(track.thumbnailUrl, 1200)
    }
    var candidateIdx by remember(track.thumbnailUrl) { mutableIntStateOf(0) }
    val activeCoverUrl = coverCandidates.getOrNull(candidateIdx) ?: track.thumbnailUrl
    val ambilightUrl = remember(track.thumbnailUrl) {
        highResArtworkUrl(track.thumbnailUrl, 240) ?: track.thumbnailUrl
    }

    val backdropBrush = remember(gradientPalette) {
        Brush.verticalGradient(
            0.0f to gradientPalette.accentColor,
            0.48f to gradientPalette.midColor,
            1.0f to YtmPalette.CanvasBase,
        )
    }
    val scrimBrush = remember {
        Brush.verticalGradient(
            0.0f to Color.Black.copy(alpha = 0.28f),
            0.38f to Color.Black.copy(alpha = 0.14f),
            0.72f to Color.Black.copy(alpha = 0.52f),
            1.0f to YtmPalette.CanvasBase.copy(alpha = 0.90f),
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(backdropBrush)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        val isLandscape = maxWidth > maxHeight
        // Full-bleed edge-to-edge Ambilight backdrop across the entire Now Playing page.
        if (ambilightEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !ambilightUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(ambilightUrl)
                        .size(160, 160)
                        .crossfade(true)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = ambilightIntensity.scale
                            scaleY = ambilightIntensity.scale
                            alpha = ambilightIntensity.alpha
                        }
                        .blur(
                            radius = (ambilightIntensity.blurDp + 24f).dp,
                            edgeTreatment = BlurredEdgeTreatment.Rectangle,
                        ),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                0.0f to gradientPalette.accentColor.copy(alpha = ambilightIntensity.alpha),
                                0.65f to gradientPalette.topColor.copy(alpha = ambilightIntensity.alpha * 0.6f),
                                1.0f to YtmPalette.CanvasBase,
                            )
                        )
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimBrush)
            )
        }

        if (isLandscape) {
            // Side-by-side landscape layout: cover on the left, all controls on the right.
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(0.44f)
                        .fillMaxHeight()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(18.dp))
                            .background(YtmPalette.SurfaceElevated)
                            .border(1.dp, YtmPalette.Hairline, RoundedCornerShape(18.dp)),
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(activeCoverUrl)
                                .size(Size.ORIGINAL)
                                .crossfade(true)
                                .build(),
                            onError = {
                                if (candidateIdx + 1 < coverCandidates.size) candidateIdx += 1
                            },
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.42f)),
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Minimize player",
                            tint = Color.White,
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(0.56f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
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
                            Text(
                                text = track.artists,
                                style = MaterialTheme.typography.bodyMedium,
                                color = YtmPalette.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = onAddToPlaylist) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                contentDescription = "Add to playlist",
                                tint = YtmPalette.TextPrimary,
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
                        com.grapedjuice.ytmrs.cast.CastIconButton(
                            isCasting = isCasting,
                            isConnecting = isCastConnecting,
                            onClick = onOpenCast,
                        )
                        IconButton(onClick = onOpenSongMenu) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Song options",
                                tint = YtmPalette.TextPrimary,
                            )
                        }
                    }

                    val positionMs by positionMsFlow.collectAsState()
                    SwipeSeekTimeline(
                        trackKey = track.id,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        onSeekTo = onSeek,
                        secondaryLabelColor = YtmPalette.TextSecondary,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onToggleShuffle) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = "Shuffle",
                                tint = if (shuffleEnabled) Color.White else YtmPalette.TextSecondary,
                            )
                        }
                        IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Default.SkipPrevious,
                                contentDescription = "Previous",
                                tint = YtmPalette.TextPrimary,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        Surface(
                            onClick = { if (!isLoading) onTogglePlayPause() },
                            shape = CircleShape,
                            color = Color.White,
                            modifier = Modifier.size(58.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        color = YtmPalette.CanvasBase,
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 3.dp,
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = YtmPalette.CanvasBase,
                                        modifier = Modifier.size(32.dp),
                                    )
                                }
                            }
                        }
                        IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "Next",
                                tint = YtmPalette.TextPrimary,
                                modifier = Modifier.size(32.dp),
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val pillShape = RoundedCornerShape(16.dp)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(pillShape)
                                .background(YtmPalette.GlassChip)
                                .border(1.dp, YtmPalette.GlassChipBorder, pillShape)
                                .clickable(onClick = onOpenQueue)
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (queueCount > 0) "Up next ($queueCount)" else "Up next",
                                style = MaterialTheme.typography.labelLarge,
                                color = YtmPalette.TextPrimary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(pillShape)
                                .background(YtmPalette.GlassChip)
                                .border(1.dp, YtmPalette.GlassChipBorder, pillShape)
                                .clickable(onClick = onOpenLyrics)
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Lyrics",
                                style = MaterialTheme.typography.labelLarge,
                                color = YtmPalette.TextPrimary,
                            )
                        }
                    }
                }
            }
            return@BoxWithConstraints
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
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
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (isCasting && !castDeviceName.isNullOrBlank()) {
                            "CASTING TO ${castDeviceName.uppercase()}"
                        } else {
                            "NOW PLAYING"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.2.sp,
                        color = if (isCasting) YtmPalette.RedAccent else YtmPalette.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.grapedjuice.ytmrs.cast.CastIconButton(
                        isCasting = isCasting,
                        isConnecting = isCastConnecting,
                        onClick = onOpenCast,
                    )
                    IconButton(onClick = onOpenSongMenu) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Song options",
                            tint = YtmPalette.TextPrimary,
                        )
                    }
                }
            }

            Spacer(Modifier.weight(0.6f))

            val artworkSwipeOffset = remember { Animatable(0f) }
            val coroutineScope = rememberCoroutineScope()
            val haptic = LocalHapticFeedback.current
            val swipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
            val currentOnNext by rememberUpdatedState(onNext)
            val currentOnPrevious by rememberUpdatedState(onPrevious)

            Box(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .aspectRatio(1f),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(track.id) {
                            var totalDrag = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { totalDrag = 0f },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    totalDrag += dragAmount
                                    coroutineScope.launch {
                                        artworkSwipeOffset.snapTo((totalDrag * 0.48f).coerceIn(-180f, 180f))
                                    }
                                },
                                onDragCancel = {
                                    totalDrag = 0f
                                    coroutineScope.launch {
                                        artworkSwipeOffset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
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
                                        artworkSwipeOffset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                                    }
                                },
                            )
                        }
                        .graphicsLayer {
                            translationX = artworkSwipeOffset.value
                            rotationZ = (artworkSwipeOffset.value / 55f).coerceIn(-4f, 4f)
                            alpha = (1f - abs(artworkSwipeOffset.value) / 520f).coerceIn(0.65f, 1f)
                        }
                        .clip(RoundedCornerShape(18.dp))
                        .background(YtmPalette.SurfaceElevated)
                        .border(1.dp, YtmPalette.Hairline, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center,
                ) {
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
                IconButton(onClick = onAddToPlaylist) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                        contentDescription = "Add to playlist",
                        tint = YtmPalette.TextPrimary,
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
            SwipeSeekTimeline(
                trackKey = track.id,
                positionMs = positionMs,
                durationMs = durationMs,
                onSeekTo = onSeek,
                secondaryLabelColor = YtmPalette.TextSecondary,
            )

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
}

/**
 * Sleek timeline scrubber supporting:
 * - Tap anywhere to jump directly to that timestamp.
 * - Drag directly on the thumb for exact absolute scrubbing across the track.
 * - Swipe left/right anywhere else on the timeline to seek relatively (~5s per 30dp).
 */
@Composable
internal fun SwipeSeekTimeline(
    trackKey: String?,
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    secondaryLabelColor: Color = Color.White.copy(alpha = 0.6f),
) {
    val density = LocalDensity.current
    val thumbGrabRadiusPx = with(density) { 26.dp.toPx() }
    val pxPerFiveSeconds = with(density) { 30.dp.toPx() }.coerceAtLeast(1f)
    val msPerPx = 5_000f / pxPerFiveSeconds

    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragPreviewMs by remember(trackKey) { mutableStateOf<Long?>(null) }
    var dragDeltaLabel by remember(trackKey) { mutableStateOf<String?>(null) }

    val latestPos by rememberUpdatedState(positionMs)
    val latestDur by rememberUpdatedState(durationMs)
    val latestOnSeek by rememberUpdatedState(onSeekTo)

    val safeDur = durationMs.coerceAtLeast(1L)
    val shownPos = (dragPreviewMs ?: positionMs).coerceIn(0L, safeDur)
    val progress = if (durationMs > 0L) (shownPos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f) else 0f
    val isDragging = dragPreviewMs != null

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(trackKey, durationMs > 0L) {
                    if (durationMs <= 0L) return@pointerInput
                    detectTapGestures { offset ->
                        val dur = latestDur
                        if (dur <= 0L) return@detectTapGestures
                        val fraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                        latestOnSeek((fraction * dur).toLong())
                    }
                }
                .pointerInput(trackKey, durationMs > 0L) {
                    if (durationMs <= 0L) return@pointerInput
                    var anchorPosMs = 0L
                    var cumulativeDx = 0f
                    var absoluteMode = false
                    var lastX = 0f

                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            val dur = latestDur.coerceAtLeast(1L)
                            anchorPosMs = latestPos.coerceIn(0L, dur)
                            cumulativeDx = 0f
                            lastX = startOffset.x
                            val thumbX = (anchorPosMs.toFloat() / dur.toFloat()) * trackWidthPx
                            absoluteMode = abs(startOffset.x - thumbX) <= thumbGrabRadiusPx
                            dragPreviewMs = anchorPosMs
                            dragDeltaLabel = if (absoluteMode) null else "0s"
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val dur = latestDur.coerceAtLeast(1L)
                            if (absoluteMode) {
                                lastX = (lastX + dragAmount).coerceIn(0f, trackWidthPx)
                                val target = ((lastX / trackWidthPx) * dur).toLong().coerceIn(0L, dur)
                                dragPreviewMs = target
                                dragDeltaLabel = null
                            } else {
                                cumulativeDx += dragAmount
                                val deltaMs = (cumulativeDx * msPerPx).roundToLong()
                                val target = (anchorPosMs + deltaMs).coerceIn(0L, dur)
                                dragPreviewMs = target
                                val shownSec = ((target - anchorPosMs) / 1000L)
                                dragDeltaLabel = if (shownSec >= 0L) "+${shownSec}s" else "${shownSec}s"
                            }
                        },
                        onDragCancel = {
                            dragPreviewMs = null
                            dragDeltaLabel = null
                        },
                        onDragEnd = {
                            val target = dragPreviewMs
                            val dur = latestDur
                            dragPreviewMs = null
                            dragDeltaLabel = null
                            if (target != null && dur > 0L) {
                                latestOnSeek(target.coerceIn(0L, dur))
                            }
                        },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val barHeight = if (isDragging) 6.dp else 4.dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.22f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(Color.White)
                )
            }
            val thumbSize = if (isDragging) 18.dp else 13.dp
            val thumbSizePx = with(density) { thumbSize.toPx() }
            val thumbOffsetX = ((progress * trackWidthPx) - (thumbSizePx / 2f))
                .coerceIn(0f, (trackWidthPx - thumbSizePx).coerceAtLeast(0f))
            Box(
                modifier = Modifier
                    .graphicsLayer { translationX = thumbOffsetX }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatTrackSecs(shownPos / 1000L),
                style = MaterialTheme.typography.labelSmall,
                color = if (isDragging) Color.White else secondaryLabelColor,
            )
            if (isDragging && !dragDeltaLabel.isNullOrBlank()) {
                Text(
                    text = dragDeltaLabel!!,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }
            Text(
                text = if (durationMs > 0L) formatTrackSecs(durationMs / 1000L) else "--:--",
                style = MaterialTheme.typography.labelSmall,
                color = secondaryLabelColor,
            )
        }
    }
}
