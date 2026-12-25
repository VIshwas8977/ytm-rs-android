package com.grapedjuice.ytmrs

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.LibraryAddCheck
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import uniffi.ytm_android_bindings.ArtistDetailInfo
import uniffi.ytm_android_bindings.CardItem
import uniffi.ytm_android_bindings.CardKind
import uniffi.ytm_android_bindings.CollectionDetailInfo
import uniffi.ytm_android_bindings.CollectionTrackItem
import uniffi.ytm_android_bindings.TrackItem

enum class AppTab(val label: String) {
    HOME("Home"),
    SEARCH("Search"),
    LIBRARY("Library"),
}

enum class LibrarySubTab(val label: String) {
    PLAYLISTS("Playlists"),
    LIKED("Liked"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    DOWNLOADS("Downloads"),
    HISTORY("History"),
}

enum class LibraryCardSortOption(val label: String, val shortLabel: String) {
    DEFAULT("Date added / Default", "Default"),
    TITLE_ASC("Title (A–Z)", "A–Z"),
    TITLE_DESC("Title (Z–A)", "Z–A"),
    TRACK_COUNT_DESC("Most tracks", "Most tracks"),
    TRACK_COUNT_ASC("Fewest tracks", "Fewest tracks"),
    ARTIST_ASC("Artist (A–Z)", "Artist"),
    YEAR_DESC("Year (Newest)", "Newest"),
    YEAR_ASC("Year (Oldest)", "Oldest"),
}

enum class TrackSortOption(val label: String, val shortLabel: String) {
    DEFAULT("Date added (Newest)", "Date added"),
    REVERSE("Date added (Oldest)", "Oldest"),
    TITLE_ASC("Title (A–Z)", "A–Z"),
    TITLE_DESC("Title (Z–A)", "Z–A"),
    ARTIST_ASC("Artist (A–Z)", "Artist"),
    DURATION_ASC("Duration (Shortest)", "Shortest"),
    DURATION_DESC("Duration (Longest)", "Longest"),
}

private enum class DownloadArtistSortOption(val label: String, val shortLabel: String) {
    DEFAULT("Default", "Default"),
    TITLE_ASC("Name (A–Z)", "A–Z"),
    TITLE_DESC("Name (Z–A)", "Z–A"),
    TRACK_COUNT_DESC("Most tracks", "Most tracks"),
    TRACK_COUNT_ASC("Fewest tracks", "Fewest tracks"),
}

private enum class DownloadPlaylistSortOption(val label: String, val shortLabel: String) {
    NEWEST("Date added (Newest)", "Newest"),
    OLDEST("Date added (Oldest)", "Oldest"),
    TITLE_ASC("Title (A–Z)", "A–Z"),
    TITLE_DESC("Title (Z–A)", "Z–A"),
    TRACK_COUNT_DESC("Most tracks", "Most tracks"),
    TRACK_COUNT_ASC("Fewest tracks", "Fewest tracks"),
}

private object LibrarySortPrefs {
    private const val PREFS = "ytm_library_sort"

    fun load(context: Context, key: String, fallback: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, fallback) ?: fallback

    fun save(context: Context, key: String, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }
}

private val TRACK_COUNT_REGEX = Regex("(\\d[\\d,]*)\\s+(?:tracks?|songs?|videos?|episodes?)", RegexOption.IGNORE_CASE)
private val ALBUM_YEAR_REGEX = Regex("\\b(19\\d{2}|20\\d{2})\\b")

private fun parseCardTrackCount(subtitle: String): Int? =
    TRACK_COUNT_REGEX.find(subtitle)?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()

private fun parseCardYear(subtitle: String): Int? =
    ALBUM_YEAR_REGEX.find(subtitle)?.groupValues?.getOrNull(1)?.toIntOrNull()

private fun sortCards(items: List<CardItem>, option: LibraryCardSortOption): List<CardItem> = when (option) {
    LibraryCardSortOption.DEFAULT -> items
    LibraryCardSortOption.TITLE_ASC -> items.sortedBy { it.title.lowercase() }
    LibraryCardSortOption.TITLE_DESC -> items.sortedByDescending { it.title.lowercase() }
    LibraryCardSortOption.TRACK_COUNT_DESC -> items.sortedWith(
        compareByDescending<CardItem> { parseCardTrackCount(it.subtitle) ?: -1 }
            .thenBy { it.title.lowercase() }
    )
    LibraryCardSortOption.TRACK_COUNT_ASC -> items.sortedWith(
        compareBy<CardItem> { parseCardTrackCount(it.subtitle) ?: Int.MAX_VALUE }
            .thenBy { it.title.lowercase() }
    )
    LibraryCardSortOption.ARTIST_ASC -> items.sortedWith(
        compareBy<CardItem> { it.subtitle.lowercase() }.thenBy { it.title.lowercase() }
    )
    LibraryCardSortOption.YEAR_DESC -> items.sortedWith(
        compareByDescending<CardItem> { parseCardYear(it.subtitle) ?: -1 }
            .thenBy { it.title.lowercase() }
    )
    LibraryCardSortOption.YEAR_ASC -> items.sortedWith(
        compareBy<CardItem> { parseCardYear(it.subtitle) ?: Int.MAX_VALUE }
            .thenBy { it.title.lowercase() }
    )
}

private fun sortCollectionTracks(
    items: List<CollectionTrackItem>,
    option: TrackSortOption,
): List<CollectionTrackItem> = when (option) {
    TrackSortOption.DEFAULT -> items
    TrackSortOption.REVERSE -> items.asReversed()
    TrackSortOption.TITLE_ASC -> items.sortedBy { it.track.title.lowercase() }
    TrackSortOption.TITLE_DESC -> items.sortedByDescending { it.track.title.lowercase() }
    TrackSortOption.ARTIST_ASC -> items.sortedWith(
        compareBy<CollectionTrackItem> { it.track.artists.lowercase() }
            .thenBy { it.track.title.lowercase() }
    )
    TrackSortOption.DURATION_ASC -> items.sortedWith(
        compareBy<CollectionTrackItem> { it.track.durationSecs?.toLong() ?: Long.MAX_VALUE }
            .thenBy { it.track.title.lowercase() }
    )
    TrackSortOption.DURATION_DESC -> items.sortedWith(
        compareByDescending<CollectionTrackItem> { it.track.durationSecs?.toLong() ?: -1L }
            .thenBy { it.track.title.lowercase() }
    )
}

private fun sortDownloadedTracks(
    items: List<DownloadedTrackEntry>,
    option: TrackSortOption,
): List<DownloadedTrackEntry> = when (option) {
    TrackSortOption.DEFAULT -> items.sortedByDescending { it.downloadedAtMs }
    TrackSortOption.REVERSE -> items.sortedBy { it.downloadedAtMs }
    TrackSortOption.TITLE_ASC -> items.sortedBy { it.track.title.lowercase() }
    TrackSortOption.TITLE_DESC -> items.sortedByDescending { it.track.title.lowercase() }
    TrackSortOption.ARTIST_ASC -> items.sortedWith(
        compareBy<DownloadedTrackEntry> { it.track.artists.lowercase() }
            .thenBy { it.track.title.lowercase() }
    )
    TrackSortOption.DURATION_ASC -> items.sortedWith(
        compareBy<DownloadedTrackEntry> { it.track.durationSecs?.toLong() ?: Long.MAX_VALUE }
            .thenBy { it.track.title.lowercase() }
    )
    TrackSortOption.DURATION_DESC -> items.sortedWith(
        compareByDescending<DownloadedTrackEntry> { it.track.durationSecs?.toLong() ?: -1L }
            .thenBy { it.track.title.lowercase() }
    )
}

@Composable
private fun <T> SortMenuChip(
    selectedLabel: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            color = YtmPalette.GlassChip,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, YtmPalette.GlassChipBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Sort,
                    contentDescription = "Sort",
                    tint = YtmPalette.TextPrimary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = YtmPalette.TextPrimary,
                    maxLines = 1,
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = YtmPalette.SurfaceElevated,
        ) {
            options.forEach { (value, label) ->
                val isSelected = value == selected
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label,
                            color = if (isSelected) Color.White else YtmPalette.TextPrimary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = YtmPalette.RedAccent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

enum class DownloadsFilterTab(val label: String) {
    ARTISTS("Artists"),
    PLAYLISTS("Playlists"),
    SONGS("Songs"),
}

sealed interface DetailPage {
    data class Collection(val detail: CollectionDetailInfo) : DetailPage
    data class Artist(val detail: ArtistDetailInfo) : DetailPage
}

data class LibrarySectionState<T>(
    val isLoading: Boolean = false,
    val error: String? = null,
    val loaded: Boolean = false,
    val data: T? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    isSignedIn: Boolean,
    selectedSubTab: LibrarySubTab,
    playlistsState: LibrarySectionState<List<CardItem>>,
    likedState: LibrarySectionState<CollectionDetailInfo>,
    albumsState: LibrarySectionState<List<CardItem>>,
    artistsState: LibrarySectionState<List<CardItem>>,
    downloadsSnapshot: DownloadsSnapshot = DownloadsSnapshot(),
    currentTrackId: String?,
    isLoadingMoreLiked: Boolean,
    onSelectSubTab: (LibrarySubTab) -> Unit,
    onRefreshCurrentTab: () -> Unit,
    onSignInClick: () -> Unit,
    onCreatePlaylistClick: () -> Unit,
    onOpenCard: (CardItem) -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onShuffleTracks: (List<TrackItem>) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onLoadMoreLiked: () -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onToggleLike: (TrackItem, Boolean) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
    onCancelDownload: () -> Unit = {},
    onRemoveDownloadedPlaylist: (String) -> Unit = {},
    onRemoveDownloadedTrack: (String) -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    canHandleDownloadsBack: Boolean = true,
    pendingPlaylistTitle: String? = null,
    onResumePendingDownload: () -> Unit = {},
    onDismissPendingDownload: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibrarySubTab.entries.forEach { tab ->
                GlassFilterChip(
                    text = tab.label,
                    selected = selectedSubTab == tab,
                    onClick = { onSelectSubTab(tab) },
                )
            }
        }

        if (!isSignedIn && selectedSubTab != LibrarySubTab.DOWNLOADS) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.LibraryMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                    Text(
                        text = "Sign in to access your library",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "Your playlists, liked songs, saved albums, and subscribed artists require a Google sign-in. Offline Downloads are always available.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onSignInClick) {
                        Text("Sign in")
                    }
                }
            }
            return@Column
        }

        val context = LocalContext.current
        var playlistSort by remember {
            val saved = LibrarySortPrefs.load(context, "playlists_sort", LibraryCardSortOption.DEFAULT.name)
            mutableStateOf(LibraryCardSortOption.entries.firstOrNull { it.name == saved } ?: LibraryCardSortOption.DEFAULT)
        }
        var albumSort by remember {
            val saved = LibrarySortPrefs.load(context, "albums_sort", LibraryCardSortOption.DEFAULT.name)
            mutableStateOf(LibraryCardSortOption.entries.firstOrNull { it.name == saved } ?: LibraryCardSortOption.DEFAULT)
        }
        var artistSort by remember {
            val saved = LibrarySortPrefs.load(context, "artists_sort", LibraryCardSortOption.DEFAULT.name)
            mutableStateOf(LibraryCardSortOption.entries.firstOrNull { it.name == saved } ?: LibraryCardSortOption.DEFAULT)
        }
        var likedSort by remember {
            val saved = LibrarySortPrefs.load(context, "liked_sort", TrackSortOption.DEFAULT.name)
            mutableStateOf(TrackSortOption.entries.firstOrNull { it.name == saved } ?: TrackSortOption.DEFAULT)
        }

        if (selectedSubTab != LibrarySubTab.DOWNLOADS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectedSubTab == LibrarySubTab.PLAYLISTS) {
                        Surface(
                            onClick = onCreatePlaylistClick,
                            color = YtmPalette.GlassChip,
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = YtmPalette.TextPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "New playlist",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = YtmPalette.TextPrimary,
                                )
                            }
                        }
                    }
                    when (selectedSubTab) {
                        LibrarySubTab.PLAYLISTS -> SortMenuChip(
                            selectedLabel = playlistSort.shortLabel,
                            options = listOf(
                                LibraryCardSortOption.DEFAULT to LibraryCardSortOption.DEFAULT.label,
                                LibraryCardSortOption.TITLE_ASC to LibraryCardSortOption.TITLE_ASC.label,
                                LibraryCardSortOption.TITLE_DESC to LibraryCardSortOption.TITLE_DESC.label,
                                LibraryCardSortOption.TRACK_COUNT_DESC to LibraryCardSortOption.TRACK_COUNT_DESC.label,
                                LibraryCardSortOption.TRACK_COUNT_ASC to LibraryCardSortOption.TRACK_COUNT_ASC.label,
                            ),
                            selected = playlistSort,
                            onSelect = {
                                playlistSort = it
                                LibrarySortPrefs.save(context, "playlists_sort", it.name)
                            },
                        )

                        LibrarySubTab.LIKED -> SortMenuChip(
                            selectedLabel = likedSort.shortLabel,
                            options = TrackSortOption.entries.map { it to it.label },
                            selected = likedSort,
                            onSelect = {
                                likedSort = it
                                LibrarySortPrefs.save(context, "liked_sort", it.name)
                            },
                        )

                        LibrarySubTab.ALBUMS -> SortMenuChip(
                            selectedLabel = albumSort.shortLabel,
                            options = listOf(
                                LibraryCardSortOption.DEFAULT to LibraryCardSortOption.DEFAULT.label,
                                LibraryCardSortOption.TITLE_ASC to LibraryCardSortOption.TITLE_ASC.label,
                                LibraryCardSortOption.TITLE_DESC to LibraryCardSortOption.TITLE_DESC.label,
                                LibraryCardSortOption.ARTIST_ASC to LibraryCardSortOption.ARTIST_ASC.label,
                                LibraryCardSortOption.YEAR_DESC to LibraryCardSortOption.YEAR_DESC.label,
                                LibraryCardSortOption.YEAR_ASC to LibraryCardSortOption.YEAR_ASC.label,
                            ),
                            selected = albumSort,
                            onSelect = {
                                albumSort = it
                                LibrarySortPrefs.save(context, "albums_sort", it.name)
                            },
                        )

                        LibrarySubTab.ARTISTS -> SortMenuChip(
                            selectedLabel = artistSort.shortLabel,
                            options = listOf(
                                LibraryCardSortOption.DEFAULT to LibraryCardSortOption.DEFAULT.label,
                                LibraryCardSortOption.TITLE_ASC to LibraryCardSortOption.TITLE_ASC.label,
                                LibraryCardSortOption.TITLE_DESC to LibraryCardSortOption.TITLE_DESC.label,
                            ),
                            selected = artistSort,
                            onSelect = {
                                artistSort = it
                                LibrarySortPrefs.save(context, "artists_sort", it.name)
                            },
                        )

                        LibrarySubTab.DOWNLOADS, LibrarySubTab.HISTORY -> Unit
                    }
                }
                IconButton(onClick = onRefreshCurrentTab, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh",
                        tint = YtmPalette.TextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        when (selectedSubTab) {
            LibrarySubTab.PLAYLISTS -> LibraryCardListSection(
                state = playlistsState,
                sortOption = playlistSort,
                emptyMessage = "No playlists in your library yet.",
                onRetry = onRefreshCurrentTab,
                onCardClick = onOpenCard,
                onOpenDownloads = onOpenDownloads,
            )

            LibrarySubTab.LIKED -> LikedSongsSection(
                state = likedState,
                sortOption = likedSort,
                currentTrackId = currentTrackId,
                isLoadingMore = isLoadingMoreLiked,
                onRetry = onRefreshCurrentTab,
                onOpenDownloads = onOpenDownloads,
                onPlayTracks = onPlayTracks,
                onShuffleTracks = onShuffleTracks,
                onPlayNext = onPlayNext,
                onAddToQueue = onAddToQueue,
                onLoadMore = onLoadMoreLiked,
                onAddToPlaylist = onAddToPlaylist,
                onUnlikeTrack = { track -> onToggleLike(track, false) },
                onOpenSongMenu = onOpenSongMenu,
            )

            LibrarySubTab.ALBUMS -> LibraryCardListSection(
                state = albumsState,
                sortOption = albumSort,
                emptyMessage = "No saved albums yet.",
                onRetry = onRefreshCurrentTab,
                onCardClick = onOpenCard,
                onOpenDownloads = onOpenDownloads,
            )

            LibrarySubTab.ARTISTS -> LibraryCardListSection(
                state = artistsState,
                sortOption = artistSort,
                emptyMessage = "No subscribed artists yet.",
                onRetry = onRefreshCurrentTab,
                onCardClick = onOpenCard,
                onOpenDownloads = onOpenDownloads,
            )

            LibrarySubTab.DOWNLOADS -> DownloadsLibrarySection(
                snapshot = downloadsSnapshot,
                currentTrackId = currentTrackId,
                canHandleBack = canHandleDownloadsBack,
                pendingPlaylistTitle = pendingPlaylistTitle,
                onResumePendingDownload = onResumePendingDownload,
                onDismissPendingDownload = onDismissPendingDownload,
                onPlayTracks = onPlayTracks,
                onShuffleTracks = onShuffleTracks,
                onOpenSongMenu = onOpenSongMenu,
                onCancelDownload = onCancelDownload,
                onRemovePlaylist = onRemoveDownloadedPlaylist,
                onRemoveTrack = onRemoveDownloadedTrack,
            )

            LibrarySubTab.HISTORY -> HistoryTabContent(
                currentTrackId = currentTrackId,
                onPlayTracks = onPlayTracks,
                onOpenSongMenu = onOpenSongMenu,
            )
        }
    }
}

@Composable
private fun LibraryCardListSection(
    state: LibrarySectionState<List<CardItem>>,
    sortOption: LibraryCardSortOption = LibraryCardSortOption.DEFAULT,
    emptyMessage: String,
    onRetry: () -> Unit,
    onCardClick: (CardItem) -> Unit,
    onOpenDownloads: () -> Unit = {},
) {
    when {
        state.isLoading && state.data.isNullOrEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        state.error != null && state.data.isNullOrEmpty() -> {
            ErrorRetryBox(
                message = state.error,
                onRetry = onRetry,
                onOpenDownloads = onOpenDownloads,
            )
        }

        state.data.isNullOrEmpty() -> {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(emptyMessage, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        else -> {
            val sortedItems = remember(state.data, sortOption) {
                sortCards(state.data, sortOption)
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(sortedItems, key = { "${it.kind}_${it.id}_${it.title}" }) { card ->
                    CardListRow(card = card, onClick = { onCardClick(card) })
                }
            }
        }
    }
}

@Composable
private fun LikedSongsSection(
    state: LibrarySectionState<CollectionDetailInfo>,
    sortOption: TrackSortOption = TrackSortOption.DEFAULT,
    currentTrackId: String?,
    isLoadingMore: Boolean,
    onRetry: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onShuffleTracks: (List<TrackItem>) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onLoadMore: () -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onUnlikeTrack: (TrackItem) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
) {
    val detail = state.data
    when {
        state.isLoading && detail == null -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        state.error != null && detail == null -> {
            ErrorRetryBox(
                message = state.error,
                onRetry = onRetry,
                onOpenDownloads = onOpenDownloads,
            )
        }

        detail == null || detail.tracks.isEmpty() -> {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("No liked songs yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        else -> {
            val sortedEntries = remember(detail.tracks, sortOption) {
                sortCollectionTracks(detail.tracks, sortOption)
            }
            val allTracks = remember(sortedEntries) { sortedEntries.map { it.track } }
            val listState = rememberLazyListState()
            InfiniteScrollEffect(
                listState = listState,
                hasMore = detail.continuation != null,
                isLoadingMore = isLoadingMore,
                onLoadMore = onLoadMore,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "liked_actions") {
                    PlayShuffleRow(
                        trackCount = allTracks.size,
                        onPlay = { onPlayTracks(allTracks, 0) },
                        onShuffle = { onShuffleTracks(allTracks) },
                    )
                }
                itemsIndexed(
                    sortedEntries,
                    key = { idx, item -> "${item.track.id}_${item.setId ?: idx}" }
                ) { idx, item ->
                    LibraryTrackRow(
                        track = item.track,
                        active = currentTrackId == item.track.id,
                        onClick = { onPlayTracks(allTracks, idx) },
                        onMoreClick = { onOpenSongMenu(item.track) },
                    )
                }
                if (detail.continuation != null) {
                    item(key = "liked_more") {
                        LoadMoreFooter(isLoading = isLoadingMore)
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionDetailScreen(
    detail: CollectionDetailInfo,
    currentTrackId: String?,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    onBack: () -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onShuffleTracks: (List<TrackItem>) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onLoadMore: () -> Unit,
    onEditPlaylist: () -> Unit,
    onDeletePlaylist: () -> Unit,
    isSavedInLibrary: Boolean = false,
    isSavingToLibrary: Boolean = false,
    onSaveCollection: (CollectionDetailInfo, Boolean) -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onRemoveFromPlaylist: (CollectionTrackItem) -> Unit,
    onLikeTrack: (TrackItem) -> Unit,
    onOpenSongMenu: (TrackItem, (() -> Unit)?) -> Unit,
    showFindBar: Boolean,
    findQuery: String,
    onFindQueryChange: (String) -> Unit,
    onCloseFindBar: () -> Unit,
    onOpenPlaylistMenu: () -> Unit,
    onSwapPlaylistTracks: (Int, Int) -> Unit = { _, _ -> },
    onCommitPlaylistTrackMove: (Int, Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var trackSort by remember(detail.id) {
        val saved = LibrarySortPrefs.load(context, "collection_sort_${if (detail.isAlbum) "album" else "playlist"}", TrackSortOption.DEFAULT.name)
        mutableStateOf(TrackSortOption.entries.firstOrNull { it.name == saved } ?: TrackSortOption.DEFAULT)
    }
    val visibleEntries = remember(detail.tracks, showFindBar, findQuery, trackSort) {
        val q = findQuery.trim()
        val filtered = if (!showFindBar || q.isEmpty()) {
            detail.tracks
        } else {
            detail.tracks.filter { item ->
                item.track.title.contains(q, ignoreCase = true) ||
                    item.track.artists.contains(q, ignoreCase = true) ||
                    (item.track.album?.contains(q, ignoreCase = true) == true)
            }
        }
        sortCollectionTracks(filtered, trackSort)
    }
    val tracks = remember(visibleEntries) { visibleEntries.map { it.track } }
    val canSaveToLibrary = !detail.owned && (detail.saveId != null || !detail.isAlbum)

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = detail.title.ifBlank { if (detail.isAlbum) "Album" else "Playlist" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (detail.owned) {
                IconButton(onClick = onEditPlaylist) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit playlist")
                }
            } else if (canSaveToLibrary) {
                IconButton(
                    enabled = !isSavingToLibrary,
                    onClick = { onSaveCollection(detail, !isSavedInLibrary) },
                ) {
                    if (isSavingToLibrary) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    } else {
                        Icon(
                            imageVector = if (isSavedInLibrary) {
                                Icons.Default.LibraryAddCheck
                            } else {
                                Icons.Default.LibraryAdd
                            },
                            contentDescription = if (isSavedInLibrary) {
                                "Remove from library"
                            } else {
                                "Add to library"
                            },
                            tint = if (isSavedInLibrary) YtmPalette.RedAccent else Color.White,
                        )
                    }
                }
            }
            IconButton(onClick = onOpenPlaylistMenu) {
                Icon(Icons.Default.MoreVert, contentDescription = "Playlist options")
            }
        }

        if (showFindBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(YtmPalette.GlassChip),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = findQuery,
                    onValueChange = onFindQueryChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Find in playlist", color = YtmPalette.TextSecondary) },
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = YtmPalette.TextSecondary,
                        )
                    },
                    trailingIcon = {
                        IconButton(onClick = onCloseFindBar) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Close find",
                                tint = YtmPalette.TextSecondary,
                            )
                        }
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = YtmPalette.TextPrimary,
                        unfocusedTextColor = YtmPalette.TextPrimary,
                    ),
                )
            }
        }

        if (isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        error?.let {
            Text(
                text = friendlyErrorMessage(it),
                color = if (isNetworkErrorMessage(it)) YtmPalette.TextSecondary else Color(0xFFFFB4AB),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        val listState = rememberLazyListState()
        InfiniteScrollEffect(
            listState = listState,
            hasMore = detail.continuation != null,
            isLoadingMore = isLoadingMore,
            onLoadMore = onLoadMore,
        )

        val canDragReorder = detail.owned && !detail.isAlbum && trackSort == TrackSortOption.DEFAULT && !showFindBar
        val density = LocalDensity.current
        val haptics = LocalHapticFeedback.current
        val rowStepPx = with(density) { 64.dp.toPx() }
        val latestEntries by rememberUpdatedState(visibleEntries)
        var draggedKey by remember { mutableStateOf<String?>(null) }
        var dragStartIdx by remember { mutableStateOf<Int?>(null) }
        var dragCurrentIdx by remember { mutableStateOf<Int?>(null) }
        var dragAccumY by remember { mutableFloatStateOf(0f) }

        LazyColumn(
            state = listState,
            userScrollEnabled = draggedKey == null,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "collection_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = detail.thumbnailUrl,
                        contentDescription = detail.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(92.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = detail.artists.ifBlank { detail.subtitle }
                        if (meta.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        detail.description?.takeIf { it.isNotBlank() }?.let { desc ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                PlayShuffleRow(
                    trackCount = tracks.size,
                    onPlay = { onPlayTracks(tracks, 0) },
                    onShuffle = { onShuffleTracks(tracks) },
                )
                if (canSaveToLibrary) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        enabled = !isSavingToLibrary,
                        onClick = { onSaveCollection(detail, !isSavedInLibrary) },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isSavedInLibrary) {
                                Color.White.copy(alpha = 0.14f)
                            } else {
                                Color.Transparent
                            },
                            contentColor = Color.White,
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isSavedInLibrary) Color.White.copy(alpha = 0.45f) else YtmPalette.GlassChipBorder,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isSavingToLibrary) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Saving to library…")
                        } else {
                            Icon(
                                imageVector = if (isSavedInLibrary) {
                                    Icons.Default.LibraryAddCheck
                                } else {
                                    Icons.Default.LibraryAdd
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (isSavedInLibrary) {
                                    if (detail.isAlbum) "Album in library" else "Playlist in library"
                                } else {
                                    if (detail.isAlbum) "Add album to library" else "Add playlist to library"
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${tracks.size} track${if (tracks.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = YtmPalette.TextSecondary,
                    )
                    SortMenuChip(
                        selectedLabel = trackSort.shortLabel,
                        options = TrackSortOption.entries.map { it to it.label },
                        selected = trackSort,
                        onSelect = {
                            trackSort = it
                            LibrarySortPrefs.save(context, "collection_sort_${if (detail.isAlbum) "album" else "playlist"}", it.name)
                        },
                    )
                }
            }

            if (isLoading && detail.tracks.isEmpty()) {
                item(key = "collection_skeleton") {
                    TrackListSkeleton(count = 8)
                }
            }

            itemsIndexed(
                visibleEntries,
                key = { idx, item -> "${item.track.id}_${item.setId ?: idx}" }
            ) { idx, item ->
                val itemKey = "${item.track.id}_${item.setId ?: idx}"
                val isDragged = draggedKey == itemKey
                val onStartDrag: () -> Unit = {
                    if (canDragReorder) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        draggedKey = itemKey
                        dragStartIdx = idx
                        dragCurrentIdx = idx
                        dragAccumY = 0f
                    }
                }
                val onEndDrag: () -> Unit = {
                    val start = dragStartIdx
                    val end = dragCurrentIdx
                    draggedKey = null
                    dragStartIdx = null
                    dragCurrentIdx = null
                    dragAccumY = 0f
                    if (start != null && end != null && start != end) {
                        onCommitPlaylistTrackMove(start, end)
                    }
                }
                val onDeltaDrag: (Float) -> Unit = { deltaY ->
                    val cur = latestEntries
                    val curPos = cur.indexOfFirst { "${it.track.id}_${it.setId ?: -1}" == itemKey }
                        .takeIf { it >= 0 } ?: dragCurrentIdx ?: idx
                    dragAccumY += deltaY
                    if (dragAccumY > rowStepPx && curPos < cur.lastIndex) {
                        onSwapPlaylistTracks(curPos, curPos + 1)
                        dragCurrentIdx = curPos + 1
                        dragAccumY -= rowStepPx
                    } else if (dragAccumY < -rowStepPx && curPos > 0) {
                        onSwapPlaylistTracks(curPos, curPos - 1)
                        dragCurrentIdx = curPos - 1
                        dragAccumY += rowStepPx
                    }
                }
                LibraryTrackRow(
                    track = item.track,
                    active = currentTrackId == item.track.id,
                    onClick = { onPlayTracks(tracks, idx) },
                    showDragHandle = canDragReorder,
                    dragKey = itemKey,
                    isDragged = isDragged,
                    dragOffsetY = if (isDragged) dragAccumY else 0f,
                    onDragStart = onStartDrag,
                    onDragEnd = onEndDrag,
                    onDragDelta = onDeltaDrag,
                    onMoreClick = {
                        val removeCb = if (detail.owned) {
                            { onRemoveFromPlaylist(item) }
                        } else null
                        onOpenSongMenu(item.track, removeCb)
                    },
                )
            }

            if (detail.continuation != null) {
                item(key = "collection_more") {
                    LoadMoreFooter(isLoading = isLoadingMore)
                }
            }
        }
    }
}

@Composable
fun ArtistDetailScreen(
    detail: ArtistDetailInfo,
    currentTrackId: String?,
    isLoading: Boolean,
    isSignedIn: Boolean,
    onBack: () -> Unit,
    onToggleSubscribe: (String, Boolean) -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onShuffleTracks: (List<TrackItem>) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onAddToQueue: (TrackItem) -> Unit,
    onOpenCard: (CardItem) -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onLikeTrack: (TrackItem) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = detail.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            detail.channelId?.takeIf { isSignedIn }?.let { chId ->
                FilledTonalButton(
                    onClick = { onToggleSubscribe(chId, !detail.subscribed) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(if (detail.subscribed) "Subscribed" else "Subscribe")
                }
            }
        }

        if (isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "artist_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = detail.bannerUrl,
                        contentDescription = detail.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(84.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = detail.name,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        val stats = listOfNotNull(
                            detail.subscribers?.let { "${formatCompactCount(it)} subscribers" },
                            detail.monthlyAudience?.let { "${formatCompactCount(it)} monthly listeners" },
                        ).joinToString(" · ")
                        if (stats.isNotBlank()) {
                            Text(
                                text = stats,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (detail.topTracks.isNotEmpty()) {
                item(key = "artist_top_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Top songs",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onPlayTracks(detail.topTracks, 0) }) { Text("Play") }
                            TextButton(onClick = { onShuffleTracks(detail.topTracks) }) { Text("Shuffle") }
                        }
                    }
                }
                itemsIndexed(detail.topTracks, key = { idx, t -> "top_${idx}_${t.id}" }) { idx, track ->
                    LibraryTrackRow(
                        track = track,
                        active = currentTrackId == track.id,
                        onClick = { onPlayTracks(detail.topTracks, idx) },
                        onMoreClick = { onOpenSongMenu(track) },
                    )
                }
            }

            detail.releases.forEachIndexed { groupIndex, group ->
                if (group.cards.isNotEmpty()) {
                    item(key = "release_group_$groupIndex") {
                        Text(
                            text = group.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(group.cards, key = { "${it.kind}_${it.id}_${it.title}" }) { card ->
                                CompactCardTile(card = card, onClick = { onOpenCard(card) })
                            }
                        }
                    }
                }
            }

            if (detail.similar.isNotEmpty()) {
                item(key = "artist_similar") {
                    Text(
                        text = "Fans might also like",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(detail.similar, key = { "sim_${it.id}_${it.title}" }) { card ->
                            CompactCardTile(card = card, onClick = { onOpenCard(card) })
                        }
                    }
                }
            }
        }
    }
}

data class TrackMenuAction(val label: String, val onClick: () -> Unit)

@Composable
fun LibraryTrackRow(
    track: TrackItem,
    active: Boolean,
    onClick: () -> Unit,
    menuActions: List<TrackMenuAction> = emptyList(),
    onMoreClick: (() -> Unit)? = null,
    showDragHandle: Boolean = false,
    dragKey: String = track.id,
    isDragged: Boolean = false,
    dragOffsetY: Float = 0f,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragDelta: (Float) -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragged) 2f else 0f)
            .graphicsLayer {
                if (isDragged) {
                    translationY = dragOffsetY
                    scaleX = 1.02f
                    scaleY = 1.02f
                }
            }
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    isDragged -> YtmPalette.SurfaceElevated
                    active -> YtmPalette.GlassChip
                    else -> Color.Transparent
                }
            )
            .then(
                if (showDragHandle) {
                    Modifier.pointerInput(dragKey) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { onDragStart() },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                onDragDelta(dragAmount.y)
                            },
                        )
                    }
                } else Modifier
            )
            .clickable(onClick = onClick)
            .padding(start = if (showDragHandle) 2.dp else 6.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDragHandle) {
            Icon(
                imageVector = Icons.Default.DragHandle,
                contentDescription = "Drag to reorder",
                tint = YtmPalette.TextSecondary,
                modifier = Modifier
                    .size(40.dp)
                    .padding(8.dp)
                    .pointerInput(dragKey) {
                        detectDragGestures(
                            onDragStart = { onDragStart() },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                onDragDelta(dragAmount.y)
                            },
                        )
                    },
            )
        }
        AsyncImage(
            model = rememberSizedImageRequest(track.thumbnailUrl, 144),
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(YtmPalette.SurfaceElevated),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) YtmPalette.CoralAccent else YtmPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.isExplicit) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "E",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = YtmPalette.CanvasBase,
                        modifier = Modifier
                            .background(YtmPalette.TextSecondary, RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 0.5.dp)
                    )
                }
            }
            val playText = formatPlayCount(track.plays)
            val meta = buildString {
                append(track.artists)
                if (playText != null) {
                    append(" · $playText")
                } else {
                    track.album?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                    track.durationSecs?.let { append(" · ${formatDurationSecs(it.toLong())}") }
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = YtmPalette.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (active) {
            Icon(
                imageVector = Icons.Default.GraphicEq,
                contentDescription = "Playing",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
        if (onMoreClick != null) {
            IconButton(onClick = onMoreClick) {
                Icon(Icons.Default.MoreVert, contentDescription = "More options")
            }
        } else if (menuActions.isNotEmpty()) {
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More options")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    menuActions.forEach { action ->
                        DropdownMenuItem(
                            text = { Text(action.label) },
                            onClick = {
                                menuExpanded = false
                                action.onClick()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CardListRow(card: CardItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = rememberSizedImageRequest(card.thumbnailUrl, 420),
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(54.dp)
                .clip(if (card.isRound) CircleShape else RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = card.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.subtitle.isNotBlank()) {
                Text(
                    text = card.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun CompactCardTile(card: CardItem, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(142.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = rememberSizedImageRequest(card.thumbnailUrl, 420),
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(142.dp)
                .clip(if (card.isRound || card.kind == CardKind.ARTIST) CircleShape else RoundedCornerShape(10.dp))
                .background(YtmPalette.SurfaceElevated),
        )
        Spacer(Modifier.height(7.dp))
        Text(
            text = card.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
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
}

@Composable
private fun PlayShuffleRow(
    trackCount: Int,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onPlay,
            enabled = trackCount > 0,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White,
                contentColor = YtmPalette.CanvasBase,
            ),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Play", fontWeight = FontWeight.SemiBold)
        }
        FilledTonalButton(
            onClick = onShuffle,
            enabled = trackCount > 0,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = YtmPalette.GlassChip,
                contentColor = YtmPalette.TextPrimary,
            ),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Shuffle")
        }
    }
}

@Composable
internal fun InfiniteScrollEffect(
    listState: LazyListState,
    hasMore: Boolean,
    isLoadingMore: Boolean,
    bufferItems: Int = 3,
    onLoadMore: () -> Unit,
) {
    val currentHasMore by rememberUpdatedState(hasMore)
    val currentLoading by rememberUpdatedState(isLoadingMore)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(listState) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            layout.totalItemsCount > 0 && lastVisible >= (layout.totalItemsCount - 1 - bufferItems)
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (currentHasMore && !currentLoading) {
                    currentOnLoadMore()
                }
            }
    }
}

@Composable
internal fun LoadMoreFooter(isLoading: Boolean) {
    if (!isLoading) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(26.dp),
            strokeWidth = 2.5.dp,
            color = Color.White,
        )
    }
}

@Composable
internal fun ErrorRetryBox(
    message: String,
    onRetry: () -> Unit,
    onOpenDownloads: (() -> Unit)? = null,
) {
    val offlineErr = isNetworkErrorMessage(message)
    val displayText = friendlyErrorMessage(message)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (offlineErr) {
                Icon(
                    imageVector = Icons.Default.WifiOff,
                    contentDescription = null,
                    tint = YtmPalette.TextSecondary,
                    modifier = Modifier.size(40.dp),
                )
                Text(
                    text = "No internet connection",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = YtmPalette.TextPrimary,
                    textAlign = TextAlign.Center,
                )
            }
            Text(
                text = displayText,
                color = if (offlineErr) YtmPalette.TextSecondary else Color(0xFFFFB4AB),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onRetry) { Text("Retry") }
                if (offlineErr && onOpenDownloads != null) {
                    FilledTonalButton(onClick = onOpenDownloads) {
                        Text("Open Downloads")
                    }
                }
            }
        }
    }
}

@Composable
fun CreatePlaylistDialog(
    initialTrack: TrackItem?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (initialTrack != null) {
                    Text(
                        text = "First track: ${initialTrack.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title.trim()) },
                enabled = title.trim().isNotEmpty(),
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun EditPlaylistDialog(
    detail: CollectionDetailInfo,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var title by remember(detail.id) { mutableStateOf(detail.title) }
    var description by remember(detail.id) { mutableStateOf(detail.description.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title.trim(), description.trim()) },
                enabled = title.trim().isNotEmpty(),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun AddToPlaylistDialog(
    headerLabel: String,
    playlists: List<CardItem>,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onSelectPlaylist: (CardItem) -> Unit,
    onCreateNewPlaylist: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to playlist") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = headerLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = onCreateNewPlaylist) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Create new playlist")
                }
                if (isLoading && playlists.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(playlists, key = { it.id }) { pl ->
                            CardListRow(card = pl, onClick = { onSelectPlaylist(pl) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

private fun formatDurationSecs(totalSecs: Long): String {
    val s = totalSecs.coerceAtLeast(0)
    val m = s / 60
    val rem = s % 60
    return "%d:%02d".format(m, rem)
}

private fun formatCompactCount(n: ULong): String {
    val v = n.toDouble()
    return when {
        v >= 1_000_000.0 -> String.format("%.1fM", v / 1_000_000.0)
        v >= 1_000.0 -> String.format("%.1fK", v / 1_000.0)
        else -> n.toString()
    }
}

@Composable
private fun DownloadsLibrarySection(
    snapshot: DownloadsSnapshot,
    currentTrackId: String?,
    canHandleBack: Boolean = true,
    pendingPlaylistTitle: String? = null,
    onResumePendingDownload: () -> Unit = {},
    onDismissPendingDownload: () -> Unit = {},
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onShuffleTracks: (List<TrackItem>) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
    onCancelDownload: () -> Unit,
    onRemovePlaylist: (String) -> Unit,
    onRemoveTrack: (String) -> Unit,
) {
    val context = LocalContext.current
    var filterTab by remember { mutableStateOf(DownloadsFilterTab.ARTISTS) }
    var selectedArtistName by remember { mutableStateOf<String?>(null) }
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    var artistSort by remember {
        val saved = LibrarySortPrefs.load(context, "dl_artists_sort", DownloadArtistSortOption.DEFAULT.name)
        mutableStateOf(DownloadArtistSortOption.entries.firstOrNull { it.name == saved } ?: DownloadArtistSortOption.DEFAULT)
    }
    var playlistSort by remember {
        val saved = LibrarySortPrefs.load(context, "dl_playlists_sort", DownloadPlaylistSortOption.NEWEST.name)
        mutableStateOf(DownloadPlaylistSortOption.entries.firstOrNull { it.name == saved } ?: DownloadPlaylistSortOption.NEWEST)
    }
    var songSort by remember {
        val saved = LibrarySortPrefs.load(context, "dl_songs_sort", TrackSortOption.DEFAULT.name)
        mutableStateOf(TrackSortOption.entries.firstOrNull { it.name == saved } ?: TrackSortOption.DEFAULT)
    }

    val selectedArtist = remember(snapshot.artists, selectedArtistName) {
        selectedArtistName?.let { name -> snapshot.artists.firstOrNull { it.artistName == name } }
    }
    val selectedPlaylist = remember(snapshot.playlists, selectedPlaylistId) {
        selectedPlaylistId?.let { id -> snapshot.playlists.firstOrNull { it.id == id } }
    }

    // Intercept system back / swipe-back so closing a downloaded playlist or artist
    // returns to the Downloads list instead of exiting the entire app.
    androidx.activity.compose.BackHandler(
        enabled = canHandleBack && (selectedPlaylist != null || selectedArtist != null)
    ) {
        when {
            selectedPlaylist != null -> selectedPlaylistId = null
            selectedArtist != null -> selectedArtistName = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (snapshot.activeJob == null && !pendingPlaylistTitle.isNullOrBlank()) {
            Surface(
                color = YtmPalette.SurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Interrupted download",
                            style = MaterialTheme.typography.labelLarge,
                            color = YtmPalette.TextPrimary,
                        )
                        Text(
                            text = pendingPlaylistTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = onDismissPendingDownload) {
                        Text("Dismiss", color = YtmPalette.TextSecondary)
                    }
                    FilledTonalButton(onClick = onResumePendingDownload) {
                        Text("Resume")
                    }
                }
            }
        }
        snapshot.activeJob?.let { job ->
            Surface(
                color = YtmPalette.SurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${job.label} (${job.completedCount + 1}/${job.totalCount})",
                                style = MaterialTheme.typography.labelLarge,
                                color = YtmPalette.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = job.currentTrackTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = YtmPalette.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = onCancelDownload) {
                            Text("Cancel", color = YtmPalette.CoralAccent)
                        }
                    }
                    if (job.totalBytes > 0L) {
                        LinearProgressIndicator(
                            progress = { (job.bytesRead.toFloat() / job.totalBytes.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            color = Color.White,
                            trackColor = Color.White.copy(alpha = 0.16f),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            color = Color.White,
                            trackColor = Color.White.copy(alpha = 0.16f),
                        )
                    }
                }
            }
        }

        if (selectedArtist != null) {
            val sortedEntries = remember(selectedArtist, songSort) {
                sortDownloadedTracks(selectedArtist.tracks, songSort)
            }
            val artistTracks = remember(sortedEntries) { sortedEntries.map { it.track } }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { selectedArtistName = null }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = YtmPalette.TextPrimary,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedArtist.artistName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = YtmPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${artistTracks.size} downloaded track${if (artistTracks.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                    )
                }
                SortMenuChip(
                    selectedLabel = songSort.shortLabel,
                    options = TrackSortOption.entries.map { it to it.label },
                    selected = songSort,
                    onSelect = {
                        songSort = it
                        LibrarySortPrefs.save(context, "dl_songs_sort", it.name)
                    },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "dl_artist_actions") {
                    PlayShuffleRow(
                        trackCount = artistTracks.size,
                        onPlay = { onPlayTracks(artistTracks, 0) },
                        onShuffle = { onShuffleTracks(artistTracks) },
                    )
                }
                itemsIndexed(sortedEntries, key = { _, e -> e.track.id }) { idx, entry ->
                    DownloadedSongRow(
                        entry = entry,
                        active = currentTrackId == entry.track.id,
                        onClick = { onPlayTracks(artistTracks, idx) },
                        onMoreClick = { onOpenSongMenu(entry.track) },
                    )
                }
            }
            return@Column
        }

        if (selectedPlaylist != null) {
            val entries = remember(selectedPlaylist, snapshot.tracks, songSort) {
                val byId = snapshot.tracks.associateBy { it.track.id }
                val raw = selectedPlaylist.trackIds.mapNotNull { byId[it] }
                sortDownloadedTracks(raw, songSort)
            }
            val playlistTracks = remember(entries) { entries.map { it.track } }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { selectedPlaylistId = null }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = YtmPalette.TextPrimary,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedPlaylist.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = YtmPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${playlistTracks.size} offline tracks · Folder: ${selectedPlaylist.folderName}/",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SortMenuChip(
                    selectedLabel = songSort.shortLabel,
                    options = TrackSortOption.entries.map { it to it.label },
                    selected = songSort,
                    onSelect = {
                        songSort = it
                        LibrarySortPrefs.save(context, "dl_songs_sort", it.name)
                    },
                )
                IconButton(
                    onClick = {
                        onRemovePlaylist(selectedPlaylist.id)
                        selectedPlaylistId = null
                    },
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Remove playlist download",
                        tint = YtmPalette.TextSecondary,
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "dl_pl_actions") {
                    PlayShuffleRow(
                        trackCount = playlistTracks.size,
                        onPlay = { onPlayTracks(playlistTracks, 0) },
                        onShuffle = { onShuffleTracks(playlistTracks) },
                    )
                }
                itemsIndexed(entries, key = { _, e -> e.track.id }) { idx, entry ->
                    DownloadedSongRow(
                        entry = entry,
                        active = currentTrackId == entry.track.id,
                        onClick = { onPlayTracks(playlistTracks, idx) },
                        onMoreClick = { onOpenSongMenu(entry.track) },
                    )
                }
            }
            return@Column
        }

        // Top Downloads sub-filter row (Artists / Playlists / Songs) + storage info + Sort chip
        val sizeMb = remember(snapshot.totalSizeBytes) {
            String.format("%.1f MB", snapshot.totalSizeBytes / (1024f * 1024f))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadsFilterTab.entries.forEach { tab ->
                    GlassFilterChip(
                        text = tab.label,
                        selected = filterTab == tab,
                        onClick = { filterTab = tab },
                    )
                }
            }
            Text(
                text = sizeMb,
                style = MaterialTheme.typography.labelMedium,
                color = YtmPalette.TextSecondary,
            )
        }
        if (snapshot.tracks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                when (filterTab) {
                    DownloadsFilterTab.ARTISTS -> SortMenuChip(
                        selectedLabel = artistSort.shortLabel,
                        options = DownloadArtistSortOption.entries.map { it to it.label },
                        selected = artistSort,
                        onSelect = {
                            artistSort = it
                            LibrarySortPrefs.save(context, "dl_artists_sort", it.name)
                        },
                    )

                    DownloadsFilterTab.PLAYLISTS -> SortMenuChip(
                        selectedLabel = playlistSort.shortLabel,
                        options = DownloadPlaylistSortOption.entries.map { it to it.label },
                        selected = playlistSort,
                        onSelect = {
                            playlistSort = it
                            LibrarySortPrefs.save(context, "dl_playlists_sort", it.name)
                        },
                    )

                    DownloadsFilterTab.SONGS -> SortMenuChip(
                        selectedLabel = songSort.shortLabel,
                        options = TrackSortOption.entries.map { it to it.label },
                        selected = songSort,
                        onSelect = {
                            songSort = it
                            LibrarySortPrefs.save(context, "dl_songs_sort", it.name)
                        },
                    )
                }
            }
        }

        if (snapshot.tracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = YtmPalette.TextSecondary,
                        modifier = Modifier.size(46.dp),
                    )
                    Text(
                        text = "No offline downloads yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = YtmPalette.TextPrimary,
                    )
                    Text(
                        text = "Tap the three-dot menu on any song or playlist to save it in AAC or FLAC into Artist / Playlist folders.",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            return@Column
        }

        when (filterTab) {
            DownloadsFilterTab.ARTISTS -> {
                val sortedArtists = remember(snapshot.artists, artistSort) {
                    when (artistSort) {
                        DownloadArtistSortOption.DEFAULT -> snapshot.artists
                        DownloadArtistSortOption.TITLE_ASC -> snapshot.artists.sortedBy { it.artistName.lowercase() }
                        DownloadArtistSortOption.TITLE_DESC -> snapshot.artists.sortedByDescending { it.artistName.lowercase() }
                        DownloadArtistSortOption.TRACK_COUNT_DESC -> snapshot.artists.sortedWith(
                            compareByDescending<DownloadedArtistGroup> { it.tracks.size }
                                .thenBy { it.artistName.lowercase() }
                        )
                        DownloadArtistSortOption.TRACK_COUNT_ASC -> snapshot.artists.sortedWith(
                            compareBy<DownloadedArtistGroup> { it.tracks.size }
                                .thenBy { it.artistName.lowercase() }
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(sortedArtists, key = { it.artistName }) { group ->
                        val groupMb = String.format("%.1f MB", group.totalSizeBytes / (1024f * 1024f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { selectedArtistName = group.artistName }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (group.thumbnailUrl != null) {
                                AsyncImage(
                                    model = group.thumbnailUrl,
                                    contentDescription = group.artistName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(CircleShape)
                                        .background(YtmPalette.SurfaceElevated),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(CircleShape)
                                        .background(YtmPalette.SurfaceElevated),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = YtmPalette.TextSecondary,
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group.artistName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = YtmPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${group.tracks.size} track${if (group.tracks.size == 1) "" else "s"} · $groupMb",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = YtmPalette.TextSecondary,
                                )
                            }
                            IconButton(
                                onClick = {
                                    val tracks = group.tracks.map { it.track }
                                    onPlayTracks(tracks, 0)
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Play artist downloads",
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                }
            }

            DownloadsFilterTab.PLAYLISTS -> {
                if (snapshot.playlists.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No full playlists downloaded yet.\nOpen a playlist's three-dot menu and tap Download full playlist.",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    val sortedPlaylists = remember(snapshot.playlists, playlistSort) {
                        when (playlistSort) {
                            DownloadPlaylistSortOption.NEWEST -> snapshot.playlists.sortedByDescending { it.downloadedAtMs }
                            DownloadPlaylistSortOption.OLDEST -> snapshot.playlists.sortedBy { it.downloadedAtMs }
                            DownloadPlaylistSortOption.TITLE_ASC -> snapshot.playlists.sortedBy { it.title.lowercase() }
                            DownloadPlaylistSortOption.TITLE_DESC -> snapshot.playlists.sortedByDescending { it.title.lowercase() }
                            DownloadPlaylistSortOption.TRACK_COUNT_DESC -> snapshot.playlists.sortedWith(
                                compareByDescending<DownloadedPlaylistEntry> { it.trackIds.size }
                                    .thenBy { it.title.lowercase() }
                            )
                            DownloadPlaylistSortOption.TRACK_COUNT_ASC -> snapshot.playlists.sortedWith(
                                compareBy<DownloadedPlaylistEntry> { it.trackIds.size }
                                    .thenBy { it.title.lowercase() }
                            )
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(sortedPlaylists, key = { it.id }) { pl ->
                            val byId = remember(snapshot.tracks) { snapshot.tracks.associateBy { it.track.id } }
                            val tracks = remember(pl, byId) { pl.trackIds.mapNotNull { byId[it]?.track } }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedPlaylistId = pl.id }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AsyncImage(
                                    model = pl.thumbnailUrl,
                                    contentDescription = pl.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(YtmPalette.SurfaceElevated),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pl.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = YtmPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${tracks.size} tracks · ${pl.folderName}/",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = YtmPalette.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = { if (tracks.isNotEmpty()) onPlayTracks(tracks, 0) },
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Play downloaded playlist",
                                        tint = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            DownloadsFilterTab.SONGS -> {
                val sortedSongs = remember(snapshot.tracks, songSort) {
                    sortDownloadedTracks(snapshot.tracks, songSort)
                }
                val allTracks = remember(sortedSongs) { sortedSongs.map { it.track } }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "dl_all_actions") {
                        PlayShuffleRow(
                            trackCount = allTracks.size,
                            onPlay = { onPlayTracks(allTracks, 0) },
                            onShuffle = { onShuffleTracks(allTracks) },
                        )
                    }
                    itemsIndexed(sortedSongs, key = { _, e -> e.track.id }) { idx, entry ->
                        DownloadedSongRow(
                            entry = entry,
                            active = currentTrackId == entry.track.id,
                            onClick = { onPlayTracks(allTracks, idx) },
                            onMoreClick = { onOpenSongMenu(entry.track) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadedSongRow(
    entry: DownloadedTrackEntry,
    active: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val track = entry.track
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) YtmPalette.GlassChip else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = rememberSizedImageRequest(track.thumbnailUrl, 144),
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(YtmPalette.SurfaceElevated),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) YtmPalette.CoralAccent else YtmPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = entry.formatLabel,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = YtmPalette.CanvasBase,
                    modifier = Modifier
                        .background(Color(0xFFD9E6EB), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            Text(
                text = "${track.artists} · ${entry.folderName}/",
                style = MaterialTheme.typography.bodySmall,
                color = YtmPalette.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onMoreClick) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = "More options",
                tint = YtmPalette.TextSecondary,
            )
        }
    }
}
