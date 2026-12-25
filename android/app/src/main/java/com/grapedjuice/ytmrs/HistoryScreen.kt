package com.grapedjuice.ytmrs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import uniffi.ytm_android_bindings.TrackItem
import java.time.YearMonth

private enum class HistorySubSection(val label: String) {
    RECENT("Recently Played"),
    TOP_SONGS("Top Songs"),
    TOP_ARTISTS("Top Artists"),
}

@Composable
fun HistoryTabContent(
    currentTrackId: String?,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        ListeningHistoryStore.ensureLoaded(context)
    }
    val events by ListeningHistoryStore.events.collectAsState()
    var section by remember { mutableStateOf(HistorySubSection.RECENT) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val availableMonths = remember(events) { HistoryAggregator.availableMonths(events) }
    var selectedMonth by remember(availableMonths) {
        mutableStateOf(availableMonths.firstOrNull() ?: YearMonth.now())
    }
    val recap = remember(events, selectedMonth) {
        HistoryAggregator.monthlyRecap(events, selectedMonth)
    }
    val recent = remember(events) { HistoryAggregator.recentlyPlayed(events) }
    val topSongs = remember(events) { HistoryAggregator.topSongs(events) }
    val topArtists = remember(events) { HistoryAggregator.topArtists(events) }

    if (events.isEmpty()) {
        EmptyStateView(
            icon = Icons.Default.History,
            title = "No listening history yet",
            subtitle = "Songs you play are stored privately on this device. Incognito mode does not record history.",
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "recap_card") {
            MonthlyRecapCard(
                recap = recap,
                availableMonths = availableMonths,
                selectedMonth = selectedMonth,
                onSelectMonth = { selectedMonth = it },
                onClearClick = { showClearConfirm = true },
            )
        }

        item(key = "history_section_chips") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HistorySubSection.entries.forEach { tab ->
                    FilterChip(
                        selected = section == tab,
                        onClick = { section = tab },
                        label = { Text(tab.label) },
                    )
                }
            }
        }

        when (section) {
            HistorySubSection.RECENT -> {
                val tracks = recent.map { it.toTrackItem() }
                itemsIndexed(recent, key = { _, ev -> "rec_${ev.trackId}_${ev.playedAtMs}" }) { idx, ev ->
                    val track = tracks[idx]
                    LibraryTrackRow(
                        track = track,
                        active = currentTrackId == track.id,
                        onClick = { onPlayTracks(tracks, idx) },
                        onMoreClick = { onOpenSongMenu(track) },
                    )
                }
            }

            HistorySubSection.TOP_SONGS -> {
                val tracks = topSongs.map { it.track }
                itemsIndexed(topSongs, key = { _, st -> "top_${st.track.id}" }) { idx, stat ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${idx + 1}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = YtmPalette.TextSecondary,
                            modifier = Modifier.width(26.dp),
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            LibraryTrackRow(
                                track = stat.track,
                                active = currentTrackId == stat.track.id,
                                onClick = { onPlayTracks(tracks, idx) },
                                onMoreClick = { onOpenSongMenu(stat.track) },
                            )
                        }
                        Text(
                            text = "${stat.playCount}x",
                            style = MaterialTheme.typography.labelMedium,
                            color = YtmPalette.TextSecondary,
                            modifier = Modifier.padding(start = 4.dp, end = 4.dp),
                        )
                    }
                }
            }

            HistorySubSection.TOP_ARTISTS -> {
                itemsIndexed(topArtists, key = { _, a -> "art_${a.artistName}" }) { idx, artist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(YtmPalette.GlassChip.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${idx + 1}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = YtmPalette.TextSecondary,
                            modifier = Modifier.width(26.dp),
                        )
                        if (artist.thumbnailUrl != null) {
                            AsyncImage(
                                model = rememberSizedImageRequest(artist.thumbnailUrl, 144),
                                contentDescription = artist.artistName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(YtmPalette.SurfaceElevated),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(YtmPalette.SurfaceElevated),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Person, contentDescription = null, tint = YtmPalette.TextSecondary)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = artist.artistName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = YtmPalette.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${artist.playCount} plays · ${artist.uniqueSongs} songs",
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = Color(0xFF1A1D22),
            titleContentColor = Color.White,
            textContentColor = YtmPalette.TextPrimary,
            title = { Text("Clear listening history?") },
            text = { Text("This deletes all locally stored play counts, recently played tracks, and monthly recaps from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        ListeningHistoryStore.clearHistory(context)
                    },
                ) {
                    Text("Clear", color = YtmPalette.CoralAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel", color = Color.White)
                }
            },
        )
    }
}

@Composable
private fun MonthlyRecapCard(
    recap: MonthlyRecap,
    availableMonths: List<YearMonth>,
    selectedMonth: YearMonth,
    onSelectMonth: (YearMonth) -> Unit,
    onClearClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(YtmPalette.SurfaceElevated.copy(alpha = 0.85f))
            .border(1.dp, YtmPalette.Hairline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${recap.label} Recap",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = YtmPalette.TextPrimary,
                )
                Text(
                    text = "Stored on device only",
                    style = MaterialTheme.typography.labelSmall,
                    color = YtmPalette.TextSecondary,
                )
            }
            TextButton(onClick = onClearClick) {
                Icon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = "Clear history",
                    tint = YtmPalette.CoralAccent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("Clear history", color = YtmPalette.CoralAccent)
            }
        }

        if (availableMonths.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                availableMonths.forEach { ym ->
                    FilterChip(
                        selected = ym == selectedMonth,
                        onClick = { onSelectMonth(ym) },
                        label = { Text(ym.toString()) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            RecapStatPill(label = "Plays", value = "${recap.totalPlays}", modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            RecapStatPill(label = "Minutes", value = "${recap.totalMinutes}", modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            RecapStatPill(label = "Songs", value = "${recap.uniqueTracks}", modifier = Modifier.weight(1f))
        }

        recap.topSong?.let { top ->
            Text(
                text = "Top song: ${top.track.title} (${top.playCount}x)",
                style = MaterialTheme.typography.bodySmall,
                color = YtmPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        recap.topArtist?.let { art ->
            Text(
                text = "Top artist: ${art.artistName} (${art.playCount} plays)",
                style = MaterialTheme.typography.bodySmall,
                color = YtmPalette.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecapStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(YtmPalette.GlassChip)
            .padding(vertical = 8.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = YtmPalette.TextPrimary,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = YtmPalette.TextSecondary,
        )
    }
}
