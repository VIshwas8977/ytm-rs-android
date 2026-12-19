package com.grapedjuice.ytmrs

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import uniffi.ytm_android_bindings.LyricsLineItem
import uniffi.ytm_android_bindings.LyricsSourceItem
import uniffi.ytm_android_bindings.LyricsSyncModeValue
import uniffi.ytm_android_bindings.TrackItem
import uniffi.ytm_android_bindings.TrackLyricsInfo

data class LyricsUiState(
    val trackId: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val data: TrackLyricsInfo? = null,
)

@Composable
fun AppleMusicLyricsOverlay(
    track: TrackItem?,
    lyricsState: LyricsUiState,
    positionMs: Long,
    readLivePositionMs: () -> Long,
    durationMs: Long,
    gradientPalette: DynamicGradientPalette = DefaultGradientPalette,
    isPlaying: Boolean,
    isLoadingPlayback: Boolean,
    focusBlurEnabled: Boolean = true,
    karaokeWordSyncEnabled: Boolean = true,
    translationEnabled: Boolean = true,
    romanizationEnabled: Boolean = true,
    lyricsSize: LyricsSizeOption = LyricsSizeOption.STANDARD,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    var livePositionMs by remember(track?.id) { mutableLongStateOf(positionMs) }
    LaunchedEffect(positionMs) {
        if (abs(livePositionMs - positionMs) > 250L || !isPlaying) {
            livePositionMs = positionMs
        }
    }
    LaunchedEffect(isPlaying, track?.id) {
        if (!isPlaying) {
            livePositionMs = readLivePositionMs()
            return@LaunchedEffect
        }
        while (isActive) {
            withFrameNanos {
                livePositionMs = readLivePositionMs()
            }
        }
    }

    val bestSource: LyricsSourceItem? = remember(lyricsState.data) {
        val sources = lyricsState.data?.sources.orEmpty()
        sources.firstOrNull { it.sync == LyricsSyncModeValue.WORD }
            ?: sources.firstOrNull { it.sync == LyricsSyncModeValue.LINE }
            ?: sources.firstOrNull()
    }

    val backdropTop = gradientPalette.accentColor
    val backdropMid = gradientPalette.midColor
    val backdropBottom = YtmPalette.CanvasBase
    val backdropBrush = remember(backdropTop, backdropMid, backdropBottom) {
        Brush.verticalGradient(
            0.0f to backdropTop,
            0.52f to backdropMid,
            1.0f to backdropBottom,
        )
    }
    val topEdgeColor = remember(backdropTop, backdropMid) { lerp(backdropTop, backdropMid, 0.25f) }
    val bottomEdgeColor = remember(backdropMid, backdropBottom) { lerp(backdropMid, backdropBottom, 0.72f) }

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
            .navigationBarsPadding(),
    ) {
        val lyricsSwipeOffset = remember { Animatable(0f) }
        val coroutineScope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        val swipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
        val currentOnNext by rememberUpdatedState(onNext)
        val currentOnPrevious by rememberUpdatedState(onPrevious)

        val horizontalTrackSwipeModifier = Modifier.pointerInput(track?.id) {
            var totalDrag = 0f
            detectHorizontalDragGestures(
                onDragStart = { totalDrag = 0f },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    totalDrag += dragAmount
                    coroutineScope.launch {
                        lyricsSwipeOffset.snapTo((totalDrag * 0.38f).coerceIn(-150f, 150f))
                    }
                },
                onDragCancel = {
                    totalDrag = 0f
                    coroutineScope.launch {
                        lyricsSwipeOffset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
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
                        lyricsSwipeOffset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                    }
                },
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(horizontalTrackSwipeModifier)
                .graphicsLayer { translationX = lyricsSwipeOffset.value * 0.6f }
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = highResArtworkUrl(track?.thumbnailUrl, 240),
                contentDescription = track?.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(YtmPalette.SurfaceElevated),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track?.title ?: "Lyrics",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                track?.artists?.takeIf { it.isNotBlank() }?.let { artist ->
                    Text(
                        text = artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close lyrics",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(horizontalTrackSwipeModifier)
                .graphicsLayer {
                    translationX = lyricsSwipeOffset.value
                    alpha = (1f - abs(lyricsSwipeOffset.value) / 480f).coerceIn(0.65f, 1f)
                }
        ) {
            when {
                lyricsState.isLoading && bestSource == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }

                lyricsState.error != null && bestSource == null -> {
                    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Couldn't load lyrics",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = lyricsState.error,
                                color = Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedButton(onClick = onRetry) { Text("Try again") }
                        }
                    }
                }

                bestSource == null || bestSource.lines.isEmpty() -> {
                    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No lyrics available",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.55f),
                        )
                    }
                }

                else -> {
                    AppleMusicLyricsBody(
                        trackId = track?.id,
                        source = bestSource,
                        positionMs = livePositionMs,
                        focusBlurEnabled = focusBlurEnabled,
                        karaokeWordSyncEnabled = karaokeWordSyncEnabled,
                        translationEnabled = translationEnabled,
                        romanizationEnabled = romanizationEnabled,
                        lyricsSize = lyricsSize,
                        onSeekTo = { target ->
                            livePositionMs = target
                            onSeekTo(target)
                        },
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to topEdgeColor,
                            1.0f to Color.Transparent,
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            1.0f to bottomEdgeColor,
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
        ) {
            SwipeSeekTimeline(
                trackKey = track?.id,
                positionMs = livePositionMs,
                durationMs = durationMs,
                onSeekTo = { target ->
                    livePositionMs = target
                    onSeekTo(target)
                },
                secondaryLabelColor = Color.White.copy(alpha = 0.6f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(Modifier.width(18.dp))
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { if (!isLoadingPlayback) onTogglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isLoadingPlayback) {
                        CircularProgressIndicator(
                            color = YtmPalette.CanvasBase,
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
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
                Spacer(Modifier.width(18.dp))
                IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleMusicLyricsBody(
    trackId: String?,
    source: LyricsSourceItem,
    positionMs: Long,
    focusBlurEnabled: Boolean,
    karaokeWordSyncEnabled: Boolean,
    translationEnabled: Boolean,
    romanizationEnabled: Boolean,
    lyricsSize: LyricsSizeOption,
    onSeekTo: (Long) -> Unit,
) {
    val context = LocalContext.current
    val enhancements by produceState(
        initialValue = LyricsEnhancements(),
        key1 = trackId,
        key2 = source.provider,
        key3 = Triple(source.lines.size, translationEnabled, romanizationEnabled),
    ) {
        value = if (translationEnabled || romanizationEnabled) {
            LyricsTranslator.enhanceLyrics(
                context = context,
                trackId = trackId,
                source = source,
                wantTranslation = translationEnabled,
                wantRomanization = romanizationEnabled,
            )
        } else {
            LyricsEnhancements()
        }
    }

    val isSynced = source.sync != LyricsSyncModeValue.NONE
    val posMs = positionMs.coerceAtLeast(0L).toInt()

    val activeIndex = remember(source, posMs) {
        if (!isSynced) {
            -1
        } else {
            var best = -1
            for (i in source.lines.indices) {
                if (source.lines[i].startMs <= posMs) {
                    best = i
                } else {
                    break
                }
            }
            best
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val centerPadTop = if (isSynced) (maxHeight * 0.45f).coerceAtLeast(110.dp) else 24.dp
        val centerPadBottom = if (isSynced) (maxHeight * 0.45f).coerceAtLeast(140.dp) else 100.dp

        val listState = rememberLazyListState()
        LaunchedEffect(activeIndex, source.provider, isSynced) {
            if (isSynced && activeIndex >= 0) {
                listState.animateScrollToItem(
                    index = activeIndex,
                    scrollOffset = 0,
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = centerPadTop, bottom = centerPadBottom),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            itemsIndexed(source.lines, key = { idx, line -> "${idx}_${line.startMs}" }) { idx, line ->
                val distance = if (isSynced && activeIndex >= 0) abs(idx - activeIndex) else 0
                AppleMusicLyricLine(
                    line = line,
                    romanization = if (romanizationEnabled) enhancements.romanizations[idx] else null,
                    translationEn = if (translationEnabled) enhancements.translations[idx] else null,
                    isSynced = isSynced,
                    isActive = isSynced && idx == activeIndex,
                    isPast = isSynced && idx < activeIndex,
                    distanceFromActive = distance,
                    positionMs = posMs,
                    focusBlurEnabled = focusBlurEnabled,
                    karaokeWordSyncEnabled = karaokeWordSyncEnabled,
                    lyricsSize = lyricsSize,
                    onClick = {
                        if (isSynced && line.startMs >= 0) {
                            onSeekTo(line.startMs.toLong())
                        }
                    },
                )
            }

            if (source.songwriters.isNotEmpty()) {
                item(key = "songwriters_footer") {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Written by ${source.songwriters.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleMusicLyricLine(
    line: LyricsLineItem,
    romanization: String?,
    translationEn: String?,
    isSynced: Boolean,
    isActive: Boolean,
    isPast: Boolean,
    distanceFromActive: Int,
    positionMs: Int,
    focusBlurEnabled: Boolean,
    karaokeWordSyncEnabled: Boolean,
    lyricsSize: LyricsSizeOption,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = when {
            !isSynced -> 1.0f
            isActive -> 1.03f
            distanceFromActive == 1 -> 0.96f
            else -> 0.92f
        },
        animationSpec = tween(durationMillis = 320),
        label = "lyric_scale",
    )
    val targetAlpha = when {
        !isSynced -> 0.92f
        isActive -> 1.0f
        distanceFromActive == 1 -> if (isPast) 0.36f else 0.48f
        distanceFromActive == 2 -> if (isPast) 0.22f else 0.30f
        distanceFromActive == 3 -> if (isPast) 0.14f else 0.19f
        distanceFromActive == 4 -> 0.10f
        else -> 0.06f
    }
    val lineColor by animateColorAsState(
        targetValue = Color.White.copy(alpha = targetAlpha),
        animationSpec = tween(durationMillis = 300),
        label = "lyric_color",
    )

    val blurRadius = if (focusBlurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isSynced && !isActive) {
        when (distanceFromActive) {
            1 -> 0.dp
            2 -> 0.9.dp
            3 -> 1.6.dp
            else -> 2.4.dp
        }
    } else {
        0.dp
    }

    val activeSp = lyricsSize.activeSp + 3f
    val inactiveSp = if (!isSynced) (lyricsSize.inactiveSp - 4f) else (lyricsSize.inactiveSp - 3f)
    val activeGlowShadow = remember {
        Shadow(
            color = Color.White.copy(alpha = 0.58f),
            offset = Offset.Zero,
            blurRadius = 20f,
        )
    }

    val rowModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 4.dp)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0.5f)
        }
        .let { m -> if (blurRadius > 0.dp) m.blur(blurRadius) else m }
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = isSynced && line.startMs >= 0,
            onClick = onClick,
        )

    val showSubLines = !line.instrumental && (!romanization.isNullOrBlank() || !translationEn.isNullOrBlank())

    Box(modifier = rowModifier) {
        if (line.instrumental) {
            if (isActive) {
                InstrumentalPulseDots()
            } else {
                Text(
                    text = "•  •  •",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = lineColor,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (karaokeWordSyncEnabled && isActive && line.parts.isNotEmpty()) {
                    val mainParts = line.parts.filter { !it.isBg }
                    val bgParts = line.parts.filter { it.isBg }
                    val activeParts = if (mainParts.isNotEmpty()) mainParts else line.parts

                    val annotatedMain = buildAnnotatedString {
                        for (part in activeParts) {
                            appendSweptPart(
                                text = part.text,
                                posMs = positionMs,
                                startMs = part.startMs,
                                durMs = part.durMs,
                                bgScale = 1.0f,
                            )
                        }
                    }
                    Text(
                        text = annotatedMain,
                        fontSize = activeSp.sp,
                        lineHeight = (activeSp + 7f).sp,
                        letterSpacing = (-0.3).sp,
                    )
                    if (bgParts.isNotEmpty() && mainParts.isNotEmpty()) {
                        val annotatedBg = buildAnnotatedString {
                            for (part in bgParts) {
                                appendSweptPart(
                                    text = part.text,
                                    posMs = positionMs,
                                    startMs = part.startMs,
                                    durMs = part.durMs,
                                    bgScale = 0.85f,
                                )
                            }
                        }
                        Text(
                            text = annotatedBg,
                            fontSize = (activeSp - 8f).sp,
                            lineHeight = (activeSp - 2f).sp,
                        )
                    }
                } else {
                    val lineSp = if (isActive) activeSp else inactiveSp
                    Text(
                        text = line.text,
                        fontSize = lineSp.sp,
                        lineHeight = (lineSp + 7f).sp,
                        letterSpacing = (-0.3).sp,
                        fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                        color = lineColor,
                        style = if (isActive) TextStyle(shadow = activeGlowShadow) else LocalTextStyle.current,
                    )
                }

                if (showSubLines) {
                    val romAlpha = if (!isSynced) 0.78f else (targetAlpha * 0.86f).coerceIn(0.08f, 0.90f)
                    val tlAlpha = if (!isSynced) 0.66f else (targetAlpha * 0.70f).coerceIn(0.06f, 0.78f)
                    val romColor by animateColorAsState(
                        targetValue = Color.White.copy(alpha = romAlpha),
                        animationSpec = tween(durationMillis = 300),
                        label = "lyric_rom_color",
                    )
                    val tlColor by animateColorAsState(
                        targetValue = Color.White.copy(alpha = tlAlpha),
                        animationSpec = tween(durationMillis = 300),
                        label = "lyric_tl_color",
                    )
                    if (!romanization.isNullOrBlank()) {
                        Text(
                            text = romanization,
                            fontSize = if (isActive) 13.5.sp else 12.sp,
                            lineHeight = if (isActive) 18.sp else 16.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                            fontStyle = FontStyle.Italic,
                            color = romColor,
                            letterSpacing = 0.1.sp,
                        )
                    }
                    if (!translationEn.isNullOrBlank()) {
                        Text(
                            text = translationEn,
                            fontSize = if (isActive) 13.sp else 11.5.sp,
                            lineHeight = if (isActive) 17.sp else 15.sp,
                            fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                            color = tlColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstrumentalPulseDots() {
    val transition = rememberInfiniteTransition(label = "instrumental_dots")
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 8.dp),
    ) {
        repeat(3) { index ->
            val phase by transition.animateFloat(
                initialValue = 0.35f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 650, delayMillis = index * 180),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot_$index",
            )
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .graphicsLayer {
                        val s = 0.8f + phase * 0.35f
                        scaleX = s
                        scaleY = s
                        alpha = phase
                    }
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

private val JOINING_SCRIPTS = Regex("[\\u0600-\\u08FF\\uFB50-\\uFEFF]")

private fun AnnotatedString.Builder.appendSweptPart(
    text: String,
    posMs: Int,
    startMs: Int,
    durMs: Int,
    bgScale: Float,
) {
    if (text.isEmpty()) return
    val baseAlpha = 0.36f * bgScale
    val maxAlpha = 1.0f * bgScale
    val fontWeight = if (bgScale < 1f) FontWeight.SemiBold else FontWeight.ExtraBold

    if (durMs <= 0 || posMs >= startMs + durMs) {
        val lit = posMs >= startMs
        val alpha = if (lit) maxAlpha else baseAlpha
        withStyle(
            SpanStyle(
                color = Color.White.copy(alpha = alpha),
                fontWeight = fontWeight,
                shadow = if (lit) lyricTextGlow(1.0f, bgScale) else null,
            )
        ) {
            append(text)
        }
        return
    }
    if (posMs <= startMs) {
        withStyle(
            SpanStyle(
                color = Color.White.copy(alpha = baseAlpha),
                fontWeight = fontWeight,
            )
        ) {
            append(text)
        }
        return
    }
    if (JOINING_SCRIPTS.containsMatchIn(text)) {
        val fraction = ((posMs - startMs).toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
        val alpha = baseAlpha + (maxAlpha - baseAlpha) * fraction
        withStyle(
            SpanStyle(
                color = Color.White.copy(alpha = alpha),
                fontWeight = fontWeight,
                shadow = lyricTextGlow(fraction, bgScale),
            )
        ) {
            append(text)
        }
        return
    }

    val len = text.length
    val p = ((posMs - startMs).toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
    val feather = (1.35f / len.toFloat()).coerceIn(0.22f, 0.75f)
    val head = p * (1f + feather)
    for (i in 0 until len) {
        val ch = text[i]
        if (ch.isWhitespace()) {
            append(ch)
            continue
        }
        val charMid = (i + 0.5f) / len.toFloat()
        val raw = ((head - charMid) / feather + 0.5f).coerceIn(0f, 1f)
        val smooth = raw * raw * (3f - 2f * raw)
        val charAlpha = baseAlpha + (maxAlpha - baseAlpha) * smooth
        withStyle(
            SpanStyle(
                color = Color.White.copy(alpha = charAlpha),
                fontWeight = fontWeight,
                shadow = lyricTextGlow(smooth, bgScale),
            )
        ) {
            append(ch)
        }
    }
}

private fun lyricTextGlow(litFraction: Float, bgScale: Float): Shadow? {
    val clamped = litFraction.coerceIn(0f, 1f)
    if (clamped <= 0.12f) return null
    val glowAlpha = clamped * 0.58f * bgScale
    return Shadow(
        color = Color.White.copy(alpha = glowAlpha),
        offset = Offset.Zero,
        blurRadius = 18f * (0.5f + 0.5f * clamped),
    )
}
