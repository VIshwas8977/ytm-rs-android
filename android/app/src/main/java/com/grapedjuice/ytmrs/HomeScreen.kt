package com.grapedjuice.ytmrs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uniffi.ytm_android_bindings.CardItem
import uniffi.ytm_android_bindings.HomeChipItem
import uniffi.ytm_android_bindings.HomeShelfItem
import uniffi.ytm_android_bindings.TrackItem

data class HomeUiState(
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val selectedParams: String? = null,
    val chips: List<HomeChipItem> = emptyList(),
    val shelves: List<HomeShelfItem> = emptyList(),
    val continuation: String? = null,
)

@Composable
fun HomeScreen(
    state: HomeUiState,
    currentTrackId: String?,
    onSelectChip: (HomeChipItem) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenCard: (CardItem) -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onLikeTrack: (TrackItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (state.chips.isNotEmpty() || state.loaded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(state.chips, key = { idx, c -> "${idx}_${c.title}" }) { _, chip ->
                        FilterChip(
                            selected = chip.selected,
                            onClick = { onSelectChip(chip) },
                            label = { Text(chip.title) },
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh home feed")
                }
            }
        }

        when {
            state.isLoading && state.shelves.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            state.error != null && state.shelves.isEmpty() -> {
                ErrorRetryBox(message = state.error, onRetry = onRefresh)
            }

            state.shelves.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "No home shelves available yet.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onRefresh) { Text("Load Home") }
                    }
                }
            }

            else -> {
                if (state.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    itemsIndexed(
                        state.shelves,
                        key = { idx, shelf -> "${idx}_${shelf.title}" }
                    ) { _, shelf ->
                        HomeShelfBlock(
                            shelf = shelf,
                            currentTrackId = currentTrackId,
                            onOpenCard = onOpenCard,
                            onPlayTracks = onPlayTracks,
                            onPlayNext = onPlayNext,
                            onAddToQueue = onAddToQueue,
                            onAddToPlaylist = onAddToPlaylist,
                            onLikeTrack = onLikeTrack,
                        )
                    }

                    if (state.continuation != null) {
                        item(key = "home_load_more") {
                            LoadMoreFooter(
                                isLoading = state.isLoadingMore,
                                onLoadMore = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeShelfBlock(
    shelf: HomeShelfItem,
    currentTrackId: String?,
    onOpenCard: (CardItem) -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onLikeTrack: (TrackItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        shelf.strapline?.takeIf { it.isNotBlank() }?.let { strap ->
            Text(
                text = strap.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = shelf.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (shelf.isSongs && shelf.songs.isNotEmpty()) {
                TextButton(onClick = { onPlayTracks(shelf.songs, 0) }) {
                    Text("Play all")
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        if (shelf.isSongs) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                shelf.songs.forEachIndexed { idx, track ->
                    LibraryTrackRow(
                        track = track,
                        active = currentTrackId == track.id,
                        onClick = { onPlayTracks(shelf.songs, idx) },
                        menuActions = listOf(
                            TrackMenuAction("Play next") { onPlayNext(track) },
                            TrackMenuAction("Add to queue") { onAddToQueue(track) },
                            TrackMenuAction("Like song") { onLikeTrack(track) },
                            TrackMenuAction("Add to playlist") { onAddToPlaylist(track) },
                        ),
                    )
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(
                    shelf.cards,
                    key = { idx, card -> "${idx}_${card.kind}_${card.id}" }
                ) { _, card ->
                    CompactCardTile(card = card, onClick = { onOpenCard(card) })
                }
            }
        }
    }
}
