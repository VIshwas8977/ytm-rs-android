package com.grapedjuice.ytmrs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import uniffi.ytm_android_bindings.CardItem
import uniffi.ytm_android_bindings.CardKind
import uniffi.ytm_android_bindings.SearchFilterValue
import uniffi.ytm_android_bindings.SearchResponseInfo
import uniffi.ytm_android_bindings.SearchSuggestionItem
import uniffi.ytm_android_bindings.SearchSuggestionsInfo
import uniffi.ytm_android_bindings.TrackItem

internal val SEARCH_FILTER_CHIPS = listOf(
    SearchFilterValue.EVERYTHING to "Everything",
    SearchFilterValue.SONGS to "Songs",
    SearchFilterValue.ALBUMS to "Albums",
    SearchFilterValue.ARTISTS to "Artists",
    SearchFilterValue.PLAYLISTS to "Playlists",
    SearchFilterValue.COMMUNITY to "Community playlists",
)

internal fun SearchResponseInfo.isEmptyFor(filter: SearchFilterValue): Boolean = when (filter) {
    SearchFilterValue.EVERYTHING -> {
        top == null &&
            tracks.isEmpty() &&
            albums.isEmpty() &&
            artists.isEmpty() &&
            playlists.isEmpty() &&
            community.isEmpty()
    }
    SearchFilterValue.SONGS -> tracks.isEmpty()
    SearchFilterValue.ALBUMS,
    SearchFilterValue.ARTISTS,
    SearchFilterValue.PLAYLISTS,
    SearchFilterValue.COMMUNITY -> cards.isEmpty()
}

@Composable
internal fun SearchSuggestionsList(
    suggestions: SearchSuggestionsInfo,
    onQueryClick: (String) -> Unit,
    onFillQuery: (String) -> Unit,
    onHitClick: (CardItem) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 2.dp, bottom = 20.dp),
    ) {
        val topQueries = suggestions.queries.take(2)
        val restQueries = suggestions.queries.drop(2)

        itemsIndexed(
            items = topQueries,
            key = { idx, item -> "sq_top_${idx}_${item.text}" },
        ) { _, item ->
            SuggestionQueryRow(
                item = item,
                onClick = { onQueryClick(item.text) },
                onFill = { onFillQuery(item.text) },
            )
        }

        itemsIndexed(
            items = suggestions.hits,
            key = { idx, card -> "sq_hit_${idx}_${card.kind}_${card.id}" },
        ) { _, card ->
            SuggestionHitRow(
                card = card,
                onClick = { onHitClick(card) },
                onOpenSongMenu = onOpenSongMenu,
            )
        }

        itemsIndexed(
            items = restQueries,
            key = { idx, item -> "sq_rest_${idx}_${item.text}" },
        ) { _, item ->
            SuggestionQueryRow(
                item = item,
                onClick = { onQueryClick(item.text) },
                onFill = { onFillQuery(item.text) },
            )
        }
    }
}

@Composable
private fun SuggestionQueryRow(
    item: SearchSuggestionItem,
    onClick: () -> Unit,
    onFill: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (item.isHistory) Icons.Default.History else Icons.Default.Search,
            contentDescription = null,
            tint = YtmPalette.TextSecondary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(18.dp))
        Text(
            text = item.text,
            style = MaterialTheme.typography.bodyLarge,
            color = YtmPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onFill) {
            Icon(
                imageVector = Icons.Default.NorthWest,
                contentDescription = "Fill search",
                tint = YtmPalette.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SuggestionHitRow(
    card: CardItem,
    onClick: () -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
) {
    val thumbShape = if (card.isRound || card.kind == CardKind.ARTIST) CircleShape else RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = rememberSizedImageRequest(card.thumbnailUrl, 144),
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(thumbShape)
                .background(YtmPalette.SurfaceElevated),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = card.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = YtmPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.subtitle.isNotBlank()) {
                Text(
                    text = card.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = YtmPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val song = card.song
        if (song != null) {
            IconButton(onClick = { onOpenSongMenu(song) }) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "Song options",
                    tint = YtmPalette.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}

@Composable
internal fun SearchResultsContent(
    filter: SearchFilterValue,
    response: SearchResponseInfo,
    currentTrackId: String?,
    onPlayTrack: (TrackItem) -> Unit,
    onOpenCard: (CardItem) -> Unit,
    onSelectFilter: (SearchFilterValue) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        if (filter == SearchFilterValue.EVERYTHING) {
            response.top?.let { topCard ->
                item(key = "search_top_hdr") {
                    SearchSectionHeader(title = "Top result", onSeeAll = null)
                }
                item(key = "search_top_card") {
                    Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                        CardListRow(card = topCard, onClick = { onOpenCard(topCard) })
                    }
                }
            }

            if (response.tracks.isNotEmpty()) {
                item(key = "search_songs_hdr") {
                    SearchSectionHeader(
                        title = "Songs",
                        onSeeAll = if (response.tracks.size > 5) {
                            { onSelectFilter(SearchFilterValue.SONGS) }
                        } else null,
                    )
                }
                itemsIndexed(
                    response.tracks.take(5),
                    key = { idx, t -> "top_song_${idx}_${t.id}" },
                ) { _, track ->
                    Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                        LibraryTrackRow(
                            track = track,
                            active = currentTrackId == track.id,
                            onClick = { onPlayTrack(track) },
                            onMoreClick = { onOpenSongMenu(track) },
                        )
                    }
                }
            }

            if (response.albums.isNotEmpty()) {
                item(key = "search_albums_hdr") {
                    SearchSectionHeader(
                        title = "Albums",
                        onSeeAll = { onSelectFilter(SearchFilterValue.ALBUMS) },
                    )
                }
                item(key = "search_albums_row") {
                    SearchCardCarousel(cards = response.albums, onOpenCard = onOpenCard)
                }
            }

            if (response.artists.isNotEmpty()) {
                item(key = "search_artists_hdr") {
                    SearchSectionHeader(
                        title = "Artists",
                        onSeeAll = { onSelectFilter(SearchFilterValue.ARTISTS) },
                    )
                }
                item(key = "search_artists_row") {
                    SearchCardCarousel(cards = response.artists, onOpenCard = onOpenCard)
                }
            }

            if (response.playlists.isNotEmpty()) {
                item(key = "search_playlists_hdr") {
                    SearchSectionHeader(
                        title = "Playlists",
                        onSeeAll = { onSelectFilter(SearchFilterValue.PLAYLISTS) },
                    )
                }
                item(key = "search_playlists_row") {
                    SearchCardCarousel(cards = response.playlists, onOpenCard = onOpenCard)
                }
            }

            if (response.community.isNotEmpty()) {
                item(key = "search_community_hdr") {
                    SearchSectionHeader(
                        title = "Community playlists",
                        onSeeAll = { onSelectFilter(SearchFilterValue.COMMUNITY) },
                    )
                }
                item(key = "search_community_row") {
                    SearchCardCarousel(cards = response.community, onOpenCard = onOpenCard)
                }
            }
        } else if (filter == SearchFilterValue.SONGS) {
            itemsIndexed(
                response.tracks,
                key = { idx, t -> "song_${idx}_${t.id}" },
            ) { _, track ->
                Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                    LibraryTrackRow(
                        track = track,
                        active = currentTrackId == track.id,
                        onClick = { onPlayTrack(track) },
                        onMoreClick = { onOpenSongMenu(track) },
                    )
                }
            }
        } else {
            itemsIndexed(
                response.cards,
                key = { idx, card -> "card_${idx}_${card.kind}_${card.id}" },
            ) { _, card ->
                Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                    CardListRow(card = card, onClick = { onOpenCard(card) })
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    onSeeAll: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = YtmPalette.TextPrimary,
        )
        if (onSeeAll != null) {
            Text(
                text = "See all",
                style = MaterialTheme.typography.labelLarge,
                color = YtmPalette.TextSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onSeeAll)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun SearchCardCarousel(
    cards: List<CardItem>,
    onOpenCard: (CardItem) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(
            cards,
            key = { idx, card -> "${idx}_${card.kind}_${card.id}" },
            contentType = { _, _ -> "search_card" },
        ) { _, card ->
            CompactCardTile(card = card, onClick = { onOpenCard(card) })
        }
    }
}
