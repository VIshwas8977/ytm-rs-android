package com.grapedjuice.ytmrs

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import uniffi.ytm_android_bindings.CardItem
import uniffi.ytm_android_bindings.HomeChipItem
import uniffi.ytm_android_bindings.HomeShelfItem
import uniffi.ytm_android_bindings.TrackItem
import kotlin.math.abs
import kotlin.math.roundToInt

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

private val AcrylicSheenBrush = Brush.linearGradient(
    0.0f to Color.White.copy(alpha = 0.20f),
    0.34f to Color.White.copy(alpha = 0.04f),
    0.58f to Color.Transparent,
)

private val AcrylicRimFocused = Color(0xAA7DD3FC)
private val AcrylicRimIdle = Color(0x40FFFFFF)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    cdDeck: List<HomeCdPlaylist>,
    libraryPlaylistsState: LibrarySectionState<List<CardItem>>,
    libraryAlbumsState: LibrarySectionState<List<CardItem>> = LibrarySectionState(),
    isSignedIn: Boolean,
    gradientPalette: DynamicGradientPalette = DefaultGradientPalette,
    playingPlaylistId: String? = null,
    onOpenPlaylist: (String) -> Unit,
    onOpenDeckItem: (HomeCdPlaylist) -> Unit = { onOpenPlaylist(it.id) },
    onPlayPlaylist: (String) -> Unit,
    onPlayDeckItem: (HomeCdPlaylist) -> Unit = { onPlayPlaylist(it.id) },
    onEnsureLibraryPlaylists: (Boolean) -> Unit,
    onEnsureLibraryAlbums: (Boolean) -> Unit = {},
    onTogglePlaylistInDeck: (CardItem) -> Unit,
    onRemoveFromDeck: (String) -> Unit,
    onMoveInDeck: (Int, Int) -> Unit,
    onSignInClick: () -> Unit,
) {
    var showAddSheet by remember { mutableStateOf(false) }
    var showReorderSheet by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val safeDeck = remember(cdDeck) { cdDeck.filter { it.id.isNotBlank() }.distinctBy { it.id } }
    val latestDeck by rememberUpdatedState(safeDeck)

    Box(modifier = Modifier.fillMaxSize()) {
        if (safeDeck.isEmpty()) {
            CdDeckEmptyState(
                onAddClick = {
                    if (isSignedIn) {
                        onEnsureLibraryPlaylists(false)
                        onEnsureLibraryAlbums(false)
                    }
                    showAddSheet = true
                },
            )
        } else {
            val pagerState = rememberPagerState(
                initialPage = 0,
                pageCount = { latestDeck.size },
            )
            LaunchedEffect(safeDeck.size) {
                if (safeDeck.isNotEmpty() && pagerState.currentPage >= safeDeck.size) {
                    pagerState.scrollToPage(safeDeck.lastIndex)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(312.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val caseSize = 232.dp.coerceAtMost(maxWidth * 0.61f).coerceAtLeast(1.dp)
                    val sidePad = ((maxWidth - caseSize) / 2f).coerceAtLeast(16.dp)
                    val density = LocalDensity.current
                    val caseSizePx = with(density) { caseSize.toPx() }
                    val camDist = 14f * density.density
                    val flingBehavior = PagerDefaults.flingBehavior(
                        state = pagerState,
                        pagerSnapDistance = PagerSnapDistance.atMost(5),
                        snapAnimationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                        snapPositionalThreshold = 0.26f,
                    )

                    HorizontalPager(
                        state = pagerState,
                        key = { idx -> latestDeck.getOrNull(idx)?.id ?: "cd_slot_$idx" },
                        pageSize = PageSize.Fixed(caseSize),
                        contentPadding = PaddingValues(horizontal = sidePad),
                        beyondViewportPageCount = (safeDeck.size - 1).coerceIn(0, 3),
                        flingBehavior = flingBehavior,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        val item = latestDeck.getOrNull(page) ?: return@HorizontalPager
                        val zOrder by remember(page, pagerState) {
                            derivedStateOf {
                                val dist = abs((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                (10 - (dist + 0.5f).toInt()).toFloat()
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(caseSize)
                                .zIndex(zOrder)
                                .graphicsLayer {
                                    val pageOffset = (pagerState.currentPage - page) +
                                        pagerState.currentPageOffsetFraction
                                    val absOff = abs(pageOffset).coerceIn(0f, 2.2f)
                                    val sign = if (pageOffset >= 0f) 1f else -1f

                                    // Smooth C1 quadratic ease so side cases glide half-behind center without velocity kinks
                                    val t = absOff.coerceAtMost(2.15f)
                                    val desiredFromCenterPx = caseSizePx * (0.69f * t - 0.15f * t * t)
                                    val shiftPx = pageOffset * caseSizePx - sign * desiredFromCenterPx

                                    cameraDistance = camDist
                                    rotationY = (sign * (52f * t - 10f * t * t)).coerceIn(-68f, 68f)
                                    val s = (1f - 0.18f * t + 0.02f * t * t).coerceAtLeast(0.68f)
                                    scaleX = s
                                    scaleY = s
                                    translationX = shiftPx
                                    alpha = if (absOff > 1.85f) {
                                        (1f - (absOff - 1.85f) * 2.85f).coerceIn(0f, 1f)
                                    } else {
                                        1f
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            SmokedAcrylicCdCase(
                                item = item,
                                offsetProvider = {
                                    (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                },
                                onClick = {
                                    val off = (pagerState.currentPage - page) +
                                        pagerState.currentPageOffsetFraction
                                    if (abs(off) < 0.25f) {
                                        onOpenDeckItem(item)
                                    } else {
                                        scope.launch {
                                            pagerState.animateScrollToPage(
                                                page = page,
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = 360f,
                                                ),
                                            )
                                        }
                                    }
                                },
                                onLongClick = { showReorderSheet = true },
                            )
                        }
                    }
                }

                // Diffused frosted floor bloom under the arc
                FrostedDeckFloorBloom(
                    accentColor = gradientPalette.accentColor,
                    modifier = Modifier
                        .width(270.dp)
                        .height(34.dp)
                        .offset(y = (-8).dp),
                )

                // Slim horizontal position scrubber bar
                CdDeckScrubber(
                    pagerState = pagerState,
                    total = safeDeck.size,
                )
            }

            // Bottom-left circular Play button for the centered CD playlist
            val activePlaylist = safeDeck.getOrNull(pagerState.currentPage)
            val isLoadingActivePlay = activePlaylist != null && playingPlaylistId == activePlaylist.id
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 18.dp, bottom = 18.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(enabled = activePlaylist != null && !isLoadingActivePlay) {
                        activePlaylist?.let { onPlayDeckItem(it) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (isLoadingActivePlay) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = YtmPalette.CanvasBase,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play playlist",
                        tint = YtmPalette.CanvasBase,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            // Floating bottom-right circular icon dock (Concept 3)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(YtmPalette.GlassChip)
                        .border(1.dp, YtmPalette.GlassChipBorder, CircleShape)
                        .clickable { showReorderSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.SwapVert,
                        contentDescription = "Reorder CD deck",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable {
                            if (isSignedIn) {
                                onEnsureLibraryPlaylists(false)
                                onEnsureLibraryAlbums(false)
                            }
                            showAddSheet = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add playlists or albums",
                        tint = YtmPalette.CanvasBase,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }

    if (showAddSheet) {
        AddPlaylistsToCdSheet(
            isSignedIn = isSignedIn,
            playlistsState = libraryPlaylistsState,
            albumsState = libraryAlbumsState,
            deckIds = remember(safeDeck) { safeDeck.map { it.id }.toSet() },
            onDismiss = { showAddSheet = false },
            onRefreshPlaylists = { onEnsureLibraryPlaylists(true) },
            onRefreshAlbums = { onEnsureLibraryAlbums(true) },
            onEnsureAlbumsLoaded = { if (isSignedIn) onEnsureLibraryAlbums(false) },
            onSignInClick = {
                showAddSheet = false
                onSignInClick()
            },
            onToggleCard = onTogglePlaylistInDeck,
        )
    }

    if (showReorderSheet) {
        ReorderCdDeckSheet(
            cdDeck = safeDeck,
            onDismiss = { showReorderSheet = false },
            onMove = onMoveInDeck,
            onRemove = onRemoveFromDeck,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SmokedAcrylicCdCase(
    item: HomeCdPlaylist,
    offsetProvider: () -> Float,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val coverUrl = remember(item.thumbnailUrl) { highResArtworkUrl(item.thumbnailUrl, 900) }
    val countLabel = remember(item.subtitle) { extractTrackCountBadge(item.subtitle) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Color(0xFF141A20))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // Thick smoked acrylic left spine with vertical rotated title
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(24.dp)
                    .background(Color(0xEB0B0E12))
                    .border(0.5.dp, Color.White.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.title.uppercase(),
                    fontSize = 8.5.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.76f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .requiredWidth(190.dp)
                        .rotate(-90f),
                )
            }

            // Front acrylic cover window + bottom frosted lip
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(YtmPalette.SurfaceElevated),
            ) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // Subtle acrylic bevel glare
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AcrylicSheenBrush)
                )
                // Frosted bottom lip banner sealed inside lower case edge
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xC40A0E12))
                        .border(0.5.dp, Color.White.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = item.title.uppercase(),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (countLabel.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = countLabel,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.4.sp,
                            color = YtmPalette.TextSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Draw dim scrim + dynamic acrylic rim in DrawScope so scrolling causes zero recomposition
        Canvas(modifier = Modifier.fillMaxSize()) {
            val absOff = abs(offsetProvider()).coerceIn(0f, 2.2f)
            val dimFraction = (absOff * 0.48f).coerceIn(0f, 0.72f)
            if (dimFraction > 0.005f) {
                drawRect(color = Color.Black.copy(alpha = dimFraction))
            }
            val focusStrength = (1f - absOff).coerceIn(0f, 1f)
            val rimColor = lerp(AcrylicRimIdle, AcrylicRimFocused, focusStrength)
            val strokePx = 1.5.dp.toPx()
            val halfStroke = strokePx * 0.5f
            val cornerPx = (12.dp.toPx() - halfStroke).coerceAtLeast(0f)
            drawRoundRect(
                color = rimColor,
                topLeft = Offset(halfStroke, halfStroke),
                size = Size(
                    (size.width - strokePx).coerceAtLeast(0f),
                    (size.height - strokePx).coerceAtLeast(0f),
                ),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
                style = Stroke(width = strokePx),
            )
        }
    }
}

@Composable
private fun FrostedDeckFloorBloom(
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val bloomColor0 = remember(accentColor) { accentColor.copy(alpha = 0.42f) }
    val bloomColor1 = remember(accentColor) { accentColor.copy(alpha = 0.16f) }
    Canvas(modifier = modifier) {
        drawOval(
            brush = Brush.radialGradient(
                0.0f to bloomColor0,
                0.55f to bloomColor1,
                1.0f to Color.Transparent,
                center = Offset(size.width / 2f, size.height / 2f),
                radius = size.width * 0.52f,
            )
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CdDeckScrubber(
    pagerState: PagerState,
    total: Int,
) {
    if (total <= 1) {
        Spacer(Modifier.height(16.dp))
        return
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val thumbFraction = remember(total) { (1f / total.toFloat()).coerceIn(0.18f, 0.40f) }
    val trackWidthDp = 196.dp
    val maxTravelPx = remember(density, thumbFraction) {
        with(density) { (trackWidthDp * (1f - thumbFraction)).toPx() }.coerceAtLeast(0f)
    }

    Box(
        modifier = Modifier
            .padding(top = 12.dp)
            .width(trackWidthDp)
            .height(22.dp)
            .pointerInput(total, pagerState) {
                detectTapGestures { offset ->
                    val pct = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val target = (pct * (total - 1)).roundToInt().coerceIn(0, total - 1)
                    scope.launch {
                        pagerState.animateScrollToPage(
                            page = target,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = 360f,
                            ),
                        )
                    }
                }
            }
            .pointerInput(total, pagerState) {
                val snapBack: () -> Unit = {
                    scope.launch {
                        val nearest = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                            .roundToInt()
                            .coerceIn(0, total - 1)
                        pagerState.animateScrollToPage(
                            page = nearest,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = 360f,
                            ),
                        )
                    }
                }
                detectHorizontalDragGestures(
                    onDragEnd = snapBack,
                    onDragCancel = snapBack,
                ) { change, _ ->
                    change.consume()
                    val pct = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val continuous = pct * (total - 1).coerceAtLeast(1)
                    val nearest = continuous.roundToInt().coerceIn(0, total - 1)
                    val frac = (continuous - nearest).coerceIn(-0.5f, 0.5f)
                    scope.launch {
                        pagerState.scrollToPage(nearest, frac)
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.14f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(thumbFraction)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val rawPos = ((pagerState.currentPage + pagerState.currentPageOffsetFraction) /
                            (total - 1).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        translationX = rawPos * maxTravelPx
                    }
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun CdDeckEmptyState(
    onAddClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(124.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x9E141A20))
                .border(1.5.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Album,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(54.dp),
            )
        }
        Spacer(Modifier.height(22.dp))
        Text(
            text = "Your CD deck is empty",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = YtmPalette.TextPrimary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Add playlists from your YouTube Music library to display them as 3D cases on your shelf.",
            style = MaterialTheme.typography.bodyMedium,
            color = YtmPalette.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onAddClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White,
                contentColor = YtmPalette.CanvasBase,
            ),
            shape = RoundedCornerShape(24.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add playlists or albums", fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPlaylistsToCdSheet(
    isSignedIn: Boolean,
    playlistsState: LibrarySectionState<List<CardItem>>,
    albumsState: LibrarySectionState<List<CardItem>>,
    deckIds: Set<String>,
    onDismiss: () -> Unit,
    onRefreshPlaylists: () -> Unit,
    onRefreshAlbums: () -> Unit,
    onEnsureAlbumsLoaded: () -> Unit,
    onSignInClick: () -> Unit,
    onToggleCard: (CardItem) -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Playlists, 1 = Albums
    val activeState = if (selectedTab == 0) playlistsState else albumsState

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF121417),
        contentColor = YtmPalette.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Add to CD deck",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (isSignedIn) {
                    IconButton(onClick = {
                        if (selectedTab == 0) onRefreshPlaylists() else onRefreshAlbums()
                    }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh library",
                            tint = YtmPalette.TextSecondary,
                        )
                    }
                }
            }
            if (isSignedIn) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassFilterChip(
                        text = "Playlists",
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                    )
                    GlassFilterChip(
                        text = "Albums",
                        selected = selectedTab == 1,
                        onClick = {
                            selectedTab = 1
                            onEnsureAlbumsLoaded()
                        },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            when {
                !isSignedIn -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Sign in to pick playlists and albums from your YouTube Music library.",
                            color = YtmPalette.TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onSignInClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = YtmPalette.CanvasBase,
                            ),
                        ) {
                            Text("Sign in")
                        }
                    }
                }

                activeState.isLoading && activeState.data == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }

                activeState.error != null && activeState.data == null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = friendlyErrorMessage(activeState.error),
                            color = if (isNetworkErrorMessage(activeState.error)) YtmPalette.TextSecondary else Color(0xFFFFB4AB),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = {
                            if (selectedTab == 0) onRefreshPlaylists() else onRefreshAlbums()
                        }) { Text("Retry") }
                    }
                }

                else -> {
                    val itemsList = remember(activeState.data) {
                        activeState.data.orEmpty()
                            .filter { it.id.isNotBlank() }
                            .distinctBy { it.id }
                    }
                    if (itemsList.isEmpty()) {
                        Text(
                            text = if (selectedTab == 0) {
                                "No library playlists found."
                            } else {
                                "No saved albums yet. Open an album and tap \"Add album to library\" to add it here."
                            },
                            color = YtmPalette.TextSecondary,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                        ) {
                            itemsIndexed(itemsList, key = { _, p -> "${p.kind}_${p.id}" }) { _, card ->
                                val added = deckIds.contains(card.id)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (added) YtmPalette.GlassChip else Color.Transparent)
                                        .clickable { onToggleCard(card) }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AsyncImage(
                                        model = highResArtworkUrl(card.thumbnailUrl, 240),
                                        contentDescription = card.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(YtmPalette.SurfaceElevated),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = card.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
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
                                    Spacer(Modifier.width(8.dp))
                                    if (added) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Added",
                                            tint = Color.White,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = "Add",
                                            tint = YtmPalette.TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReorderCdDeckSheet(
    cdDeck: List<HomeCdPlaylist>,
    onDismiss: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (String) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF121417),
        contentColor = YtmPalette.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Manage CD deck",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Drag handle or tap arrows to reorder",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("Done", color = Color.White)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (cdDeck.isEmpty()) {
                Text(
                    text = "No playlists on your shelf.",
                    color = YtmPalette.TextSecondary,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            } else {
                val density = LocalDensity.current
                val rowStepPx = with(density) { 64.dp.toPx() }
                var draggedId by remember { mutableStateOf<String?>(null) }
                var dragAccumY by remember { mutableFloatStateOf(0f) }
                val latestDeck by rememberUpdatedState(cdDeck)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    itemsIndexed(cdDeck, key = { _, item -> item.id }) { idx, item ->
                        val isDragged = draggedId == item.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(if (isDragged) 2f else 0f)
                                .graphicsLayer {
                                    if (isDragged) {
                                        translationY = dragAccumY
                                        scaleX = 1.02f
                                        scaleY = 1.02f
                                    }
                                }
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isDragged) Color(0xFF232830) else YtmPalette.GlassChip)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.DragHandle,
                                contentDescription = "Drag to reorder",
                                tint = YtmPalette.TextSecondary,
                                modifier = Modifier
                                    .size(28.dp)
                                    .padding(4.dp)
                                    .pointerInput(item.id) {
                                        detectDragGestures(
                                            onDragStart = {
                                                draggedId = item.id
                                                dragAccumY = 0f
                                            },
                                            onDragEnd = {
                                                draggedId = null
                                                dragAccumY = 0f
                                            },
                                            onDragCancel = {
                                                draggedId = null
                                                dragAccumY = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                val currentDeck = latestDeck
                                                val curIndex = currentDeck.indexOfFirst { it.id == item.id }
                                                if (curIndex < 0) return@detectDragGestures
                                                dragAccumY += dragAmount.y
                                                if (dragAccumY > rowStepPx && curIndex < currentDeck.lastIndex) {
                                                    onMove(curIndex, curIndex + 1)
                                                    dragAccumY -= rowStepPx
                                                } else if (dragAccumY < -rowStepPx && curIndex > 0) {
                                                    onMove(curIndex, curIndex - 1)
                                                    dragAccumY += rowStepPx
                                                }
                                            },
                                        )
                                    },
                            )
                            Spacer(Modifier.width(8.dp))
                            AsyncImage(
                                model = highResArtworkUrl(item.thumbnailUrl, 160),
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(YtmPalette.SurfaceElevated),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.subtitle.isNotBlank()) {
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = YtmPalette.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            IconButton(
                                onClick = { if (idx > 0) onMove(idx, idx - 1) },
                                enabled = idx > 0,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowUpward,
                                    contentDescription = "Move up",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            IconButton(
                                onClick = { if (idx < cdDeck.lastIndex) onMove(idx, idx + 1) },
                                enabled = idx < cdDeck.lastIndex,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowDownward,
                                    contentDescription = "Move down",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            IconButton(
                                onClick = { onRemove(item.id) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove from shelf",
                                    tint = YtmPalette.CoralAccent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun extractTrackCountBadge(subtitle: String): String {
    if (subtitle.isBlank()) return ""
    val parts = subtitle.split("•", "·").map { it.trim() }
    return parts.firstOrNull { p ->
        p.contains("track", ignoreCase = true) || p.contains("song", ignoreCase = true)
    }?.uppercase() ?: ""
}

private val SpeedDialScrimBrush = Brush.verticalGradient(
    0.45f to Color.Transparent,
    1.0f to Color.Black.copy(alpha = 0.85f),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YtmRecommendationsHomeScreen(
    state: HomeUiState,
    currentTrackId: String?,
    onEnsureLoaded: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenCard: (CardItem) -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
    onOpenDownloads: () -> Unit,
) {
    LaunchedEffect(Unit) {
        if (!state.loaded && !state.isLoading && state.error == null) {
            onEnsureLoaded()
        }
    }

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
                    ErrorRetryBox(
                        message = state.error,
                        onRetry = onRefresh,
                        onOpenDownloads = onOpenDownloads,
                    )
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
                            onOpenSongMenu = onOpenSongMenu,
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
private fun HomeShelfBlock(
    shelf: HomeShelfItem,
    currentTrackId: String?,
    onOpenCard: (CardItem) -> Unit,
    onPlayTracks: (List<TrackItem>, Int) -> Unit,
    onOpenSongMenu: (TrackItem) -> Unit,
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
                    onOpenSongMenu = onOpenSongMenu,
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
    val latestPages by rememberUpdatedState(pages)
    val pagerState = rememberPagerState(pageCount = { latestPages.size.coerceAtLeast(1) })

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = (pages.size - 1).coerceIn(0, 1),
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { pageIndex ->
            val pageCards = latestPages.getOrNull(pageIndex) ?: return@HorizontalPager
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
    onOpenSongMenu: (TrackItem) -> Unit,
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
                    LibraryTrackRow(
                        track = track,
                        active = currentTrackId == track.id,
                        onClick = { onPlayTracks(songs, indexedTrack.index) },
                        onMoreClick = { onOpenSongMenu(track) },
                    )
                }
            }
        }
    }
}
