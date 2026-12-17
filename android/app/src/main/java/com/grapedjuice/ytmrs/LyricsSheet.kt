package com.grapedjuice.ytmrs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val selectedSourceIndex: Int = 0,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsBottomSheet(
    track: TrackItem?,
    lyricsState: LyricsUiState,
    positionMs: Long,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSelectSource: (Int) -> Unit,
    onSeekTo: (Long) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 340.dp, max = 600.dp)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track?.title ?: "Lyrics",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    track?.artists?.takeIf { it.isNotBlank() }?.let { artist ->
                        Text(
                            text = artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onRetry) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh lyrics")
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            val sources = lyricsState.data?.sources.orEmpty()
            val selectedSource: LyricsSourceItem? =
                sources.getOrNull(lyricsState.selectedSourceIndex) ?: sources.firstOrNull()

            if (sources.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(sources, key = { idx, s -> "${idx}_${s.provider}" }) { idx, source ->
                        val syncTag = when (source.sync) {
                            LyricsSyncModeValue.WORD -> "Word"
                            LyricsSyncModeValue.LINE -> "Synced"
                            LyricsSyncModeValue.NONE -> "Plain"
                        }
                        FilterChip(
                            selected = idx == lyricsState.selectedSourceIndex,
                            onClick = { onSelectSource(idx) },
                            label = { Text("${source.provider} · $syncTag") },
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            when {
                lyricsState.isLoading && selectedSource == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                lyricsState.error != null && selectedSource == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = lyricsState.error,
                                color = Color(0xFFFFB4AB),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            OutlinedButton(onClick = onRetry) { Text("Retry") }
                        }
                    }
                }

                selectedSource == null || selectedSource.lines.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No lyrics found for this track.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LyricsLinesList(
                        source = selectedSource,
                        positionMs = positionMs,
                        onSeekTo = onSeekTo,
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsLinesList(
    source: LyricsSourceItem,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
) {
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

    val listState = rememberLazyListState()
    LaunchedEffect(activeIndex, source.provider) {
        if (isSynced && activeIndex >= 0) {
            listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(source.lines, key = { idx, line -> "${idx}_${line.startMs}" }) { idx, line ->
            val isActive = isSynced && idx == activeIndex
            val isPast = isSynced && idx < activeIndex
            LyricsLineRow(
                line = line,
                isSynced = isSynced,
                isActive = isActive,
                isPast = isPast,
                positionMs = posMs,
                onClick = {
                    if (isSynced && line.startMs >= 0) {
                        onSeekTo(line.startMs.toLong())
                    }
                },
            )
        }

        if (source.songwriters.isNotEmpty()) {
            item(key = "songwriters_footer") {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Written by: ${source.songwriters.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun LyricsLineRow(
    line: LyricsLineItem,
    isSynced: Boolean,
    isActive: Boolean,
    isPast: Boolean,
    positionMs: Int,
    onClick: () -> Unit,
) {
    val activeColor = MaterialTheme.colorScheme.onSurface
    val accentColor = MaterialTheme.colorScheme.primary
    val dimColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isPast) 0.55f else 0.78f)
    val rowBg = if (isActive) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f) else Color.Transparent

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(rowBg)
            .clickable(enabled = isSynced && line.startMs >= 0, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (line.instrumental) {
            Text(
                text = "♪  •  •  •",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = if (isActive) accentColor else dimColor,
            )
        } else if (isActive && line.parts.isNotEmpty()) {
            val mainParts = line.parts.filter { !it.isBg }
            val bgParts = line.parts.filter { it.isBg }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val annotatedMain = buildAnnotatedString {
                    for (part in (if (mainParts.isNotEmpty()) mainParts else line.parts)) {
                        val reached = positionMs >= part.startMs
                        withStyle(
                            SpanStyle(
                                color = if (reached) activeColor else dimColor,
                                fontWeight = if (reached) FontWeight.Bold else FontWeight.SemiBold,
                            )
                        ) {
                            append(part.text)
                        }
                    }
                }
                Text(
                    text = annotatedMain,
                    fontSize = 20.sp,
                    lineHeight = 27.sp,
                )
                if (bgParts.isNotEmpty() && mainParts.isNotEmpty()) {
                    val annotatedBg = buildAnnotatedString {
                        for (part in bgParts) {
                            val reached = positionMs >= part.startMs
                            withStyle(
                                SpanStyle(
                                    color = if (reached) activeColor.copy(alpha = 0.9f) else dimColor,
                                )
                            ) {
                                append(part.text)
                            }
                        }
                    }
                    Text(
                        text = annotatedBg,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                    )
                }
            }
        } else {
            Text(
                text = line.text,
                fontSize = if (isActive) 20.sp else 17.sp,
                lineHeight = if (isActive) 27.sp else 23.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                color = when {
                    !isSynced -> activeColor
                    isActive -> activeColor
                    else -> dimColor
                },
            )
        }
    }
}
