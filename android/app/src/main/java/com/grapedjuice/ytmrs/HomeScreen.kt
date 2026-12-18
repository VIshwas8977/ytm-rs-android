package com.grapedjuice.ytmrs

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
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

private val SpeedDialScrimBrush = Brush.verticalGradient(
    0.45f to Color.Transparent,
    1.0f to Color.Black.copy(alpha = 0.85f),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    currentTrackId: String?,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenCard: (CardItem) -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onLikeTrack: (TrackItem) -> Unit,
) {
    PullToRefreshBox(
        isRefreshing = state.isLoading && state.shelves.isNotEmpty(),
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        when {
            state.isLoading && state.shelves.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            }

            state.error != null && state.shelves.isEmpty() -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorRetryBox(message = state.error, onRetry = onRefresh)
                }
            }

            state.shelves.isEmpty() -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "No home shelves available yet.",
                            color = YtmPalette.TextSecondary,
                        )
                        OutlinedButton(onClick = onRefresh) { Text("Load Home") }
                    }
                }
            }

            else -> {
                val listState = rememberLazyListState()
                InfiniteScrollEffect(
                    listState = listState,
                    hasMore = state.continuation != null,
                    isLoadingMore = state.isLoadingMore,
                    bufferItems = 2,
                    onLoadMore = onLoadMore,
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    itemsIndexed(
                        items = state.shelves,
                        key = { idx, shelf -> "${idx}_${shelf.title}" },
                        contentType = { _, shelf ->
                            when {
                                shelf.isSpeedDial -> "speed_dial"
                                shelf.isSongs -> "songs"
                                else -> "cards"
                            }
                        },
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
                        item(key = "home_load_more", contentType = "load_more") {
                            LoadMoreFooter(isLoading = state.isLoadingMore)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GlassFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Color.White else YtmPalette.GlassChip)
            .border(
                width = 1.dp,
                color = if (selected) Color.White else YtmPalette.GlassChipBorder,
                shape = shape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) YtmPalette.CanvasBase else YtmPalette.TextPrimary,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
        )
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
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            shelf.strapline?.takeIf { it.isNotBlank() }?.let { strap ->
                Text(
                    text = strap.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 0.8.sp,
                    color = YtmPalette.TextSecondary,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = shelf.title,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = YtmPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (shelf.isSongs && shelf.songs.isNotEmpty()) {
                    val pillShape = RoundedCornerShape(16.dp)
                    Box(
                        modifier = Modifier
                            .clip(pillShape)
                            .background(YtmPalette.GlassChip)
                            .border(1.dp, YtmPalette.GlassChipBorder, pillShape)
                            .clickable { onPlayTracks(shelf.songs, 0) },
                    ) {
                        Text(
                            text = "Play all",
                            style = MaterialTheme.typography.labelMedium,
                            color = YtmPalette.TextPrimary,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when {
            shelf.isSpeedDial && shelf.cards.isNotEmpty() -> {
                SpeedDialPagerGrid(
                    cards = shelf.cards,
                    onOpenCard = onOpenCard,
                )
            }

            shelf.isSongs -> {
                MultiColumnSongShelf(
                    songs = shelf.songs,
                    rowsPerColumn = shelf.rows.toInt().coerceIn(3, 5),
                    currentTrackId = currentTrackId,
                    onPlayTracks = onPlayTracks,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onAddToPlaylist = onAddToPlaylist,
                    onLikeTrack = onLikeTrack,
                )
            }

            else -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(
                        items = shelf.cards,
                        key = { idx, card -> "${idx}_${card.kind}_${card.id}" },
                        contentType = { _, _ -> "card" },
                    ) { _, card ->
                        CompactCardTile(card = card, onClick = { onOpenCard(card) })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpeedDialPagerGrid(
    cards: List<CardItem>,
    onOpenCard: (CardItem) -> Unit,
) {
    val pages = remember(cards) { cards.chunked(9) }
    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { pageIndex ->
            val pageCards = pages[pageIndex]
            val rows = pageCards.chunked(3)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                rows.forEach { rowCards ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        for (col in 0 until 3) {
                            val card = rowCards.getOrNull(col)
                            if (card != null) {
                                SpeedDialTile(
                                    card = card,
                                    onClick = { onOpenCard(card) },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        if (pages.size > 1) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pages.size) { i ->
                    val active = pagerState.currentPage == i
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (active) 7.dp else 5.dp)
                            .clip(CircleShape)
                            .background(
                                if (active) Color.White else Color.White.copy(alpha = 0.35f)
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedDialTile(
    card: CardItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(8.dp))
            .background(YtmPalette.SurfaceElevated)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = card.thumbnailUrl,
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SpeedDialScrimBrush)
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 7.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = card.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun MultiColumnSongShelf(
    songs: List<TrackItem>,
    rowsPerColumn: Int,
    currentTrackId: String?,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onLikeTrack: (TrackItem) -> Unit,
) {
    val columns = remember(songs, rowsPerColumn) {
        songs.withIndex().chunked(rowsPerColumn)
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(
            items = columns,
            key = { colIdx, _ -> "song_col_$colIdx" },
            contentType = { _, _ -> "song_col" },
        ) { _, columnEntries ->
            Column(
                modifier = Modifier.width(308.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                columnEntries.forEach { indexedTrack ->
                    val track = indexedTrack.value
                    val menuActions = remember(track.id) {
                        listOf(
                            TrackMenuAction("Play next") { onPlayNext(track) },
                            TrackMenuAction("Add to queue") { onAddToQueue(track) },
                            TrackMenuAction("Like song") { onLikeTrack(track) },
                            TrackMenuAction("Add to playlist") { onAddToPlaylist(track) },
                        )
                    }
                    LibraryTrackRow(
                        track = track,
                        active = currentTrackId == track.id,
                        onClick = { onPlayTracks(songs, indexedTrack.index) },
                        menuActions = menuActions,
                    )
                }
            }
        }
    }
}
