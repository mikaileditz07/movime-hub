package com.movime.hub.ui.anime

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movime.hub.R
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.model.AnimeCategorySection
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.SearchFilterType
import com.movime.hub.model.normalizeAnimeAspectRatio
import com.movime.hub.ui.components.OptimizedAsyncImage
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.GlassInputFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.ambientMonochromeBackdrop
import com.movime.hub.ui.theme.liquidGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnimeHubScreen(
    animeViewModel: AnimeHubViewModel,
    onOpenDownloads: () -> Unit = {},
    scrollToTopSignal: Int = 0,
    onScrollCollapsedChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val downloadController = remember(context) { AnimeDownloadController.getInstance(context) }
    val activeDownloadCount by downloadController.activeDownloadCount.collectAsStateWithLifecycle()
    val providerManager = remember(context) { com.movime.hub.data.providers.JsProviderManager.getInstance(context) }
    var showAddProvidersDialog by remember { androidx.compose.runtime.mutableStateOf(!providerManager.isSetupCompleted()) }
    if (showAddProvidersDialog) {
        com.movime.hub.ui.settings.AddProvidersWelcomeDialog(
            onComplete = {
                showAddProvidersDialog = false
                animeViewModel.loadHomeFeed(isRefresh = true)
            },
            onDismiss = { showAddProvidersDialog = false }
        )
    }
    val uiState by animeViewModel.uiState.collectAsStateWithLifecycle()
    val homeListState = rememberLazyListState()
    val gridListState = rememberLazyGridState()

    // Track scroll direction for N-Zik floating navbar collapse
    var lastHomeIdx by remember { mutableIntStateOf(0) }
    var lastHomeOffset by remember { mutableIntStateOf(0) }
    LaunchedEffect(homeListState, uiState.isShowingSearchOrCategoryGrid, uiState.isSearchOverlayOpen) {
        if (uiState.isShowingSearchOrCategoryGrid || uiState.isSearchOverlayOpen) {
            onScrollCollapsedChange(false)
            return@LaunchedEffect
        }
        snapshotFlow { homeListState.firstVisibleItemIndex to homeListState.firstVisibleItemScrollOffset }
            .collect { (idx, offset) ->
                val scrollingDown = idx > lastHomeIdx || (idx == lastHomeIdx && offset > lastHomeOffset + 22)
                val scrollingUp = idx < lastHomeIdx || (idx == lastHomeIdx && offset < lastHomeOffset - 18)
                when {
                    idx == 0 && offset < 28 -> onScrollCollapsedChange(false)
                    scrollingDown -> onScrollCollapsedChange(true)
                    scrollingUp -> onScrollCollapsedChange(false)
                }
                lastHomeIdx = idx
                lastHomeOffset = offset
            }
    }

    var lastGridIdx by remember { mutableIntStateOf(0) }
    var lastGridOffset by remember { mutableIntStateOf(0) }
    LaunchedEffect(gridListState, uiState.isShowingSearchOrCategoryGrid) {
        if (!uiState.isShowingSearchOrCategoryGrid) return@LaunchedEffect
        snapshotFlow { gridListState.firstVisibleItemIndex to gridListState.firstVisibleItemScrollOffset }
            .collect { (idx, offset) ->
                val scrollingDown = idx > lastGridIdx || (idx == lastGridIdx && offset > lastGridOffset + 22)
                val scrollingUp = idx < lastGridIdx || (idx == lastGridIdx && offset < lastGridOffset - 18)
                when {
                    idx == 0 && offset < 28 -> onScrollCollapsedChange(false)
                    scrollingDown -> onScrollCollapsedChange(true)
                    scrollingUp -> onScrollCollapsedChange(false)
                }
                lastGridIdx = idx
                lastGridOffset = offset
            }
    }

    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0) {
            onScrollCollapsedChange(false)
            if (uiState.isShowingSearchOrCategoryGrid) {
                gridListState.animateScrollToItem(0)
            } else {
                homeListState.animateScrollToItem(0)
            }
        }
    }

    BackHandler(enabled = uiState.isSearchOverlayOpen || uiState.isShowingSearchOrCategoryGrid) {
        keyboardController?.hide()
        focusManager.clearFocus()
        animeViewModel.selectHomeChip()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AnimeBgDark)
            .ambientMonochromeBackdrop()
            .statusBarsPadding()
    ) {
        // MovieBox-Style Top Header + Slim 40.dp Pill Search Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0x940B0B0E))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (uiState.isSearchOverlayOpen || uiState.isShowingSearchOrCategoryGrid) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .liquidGlassSurface(shape = CircleShape, fillColor = GlassChipFill)
                            .liquidGlassTouchFeedback()
                            .clickable {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                animeViewModel.selectHomeChip()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Home",
                            tint = AnimeTextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Image(
                        painter = painterResource(id = R.drawable.movime_logo),
                        contentDescription = stringResource(R.string.app_name),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                    )
                }

                Text(
                    text = stringResource(R.string.app_name),
                    color = AnimeTextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp
                )

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = AnimeEmeraldGlow,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                    modifier = Modifier.clip(RoundedCornerShape(6.dp))
                ) {
                    Text(
                        text = stringResource(R.string.anime_hub_badge),
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .liquidGlassSurface(shape = CircleShape, fillColor = GlassChipFill)
                        .liquidGlassTouchFeedback()
                        .clickable { onOpenDownloads() }
                        .testTag("anime_hub_library_btn"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = stringResource(R.string.anime_my_library),
                        tint = AnimeTextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    if (activeDownloadCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 3.dp, end = 3.dp)
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = activeDownloadCount.coerceAtMost(9).toString(),
                                color = Color.Black,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }

            // Sleek Slim Pill-Shaped Search Bar (height = 40.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .liquidGlassSurface(
                            shape = RoundedCornerShape(50),
                            fillColor = GlassInputFill
                        )
                        .clickable { animeViewModel.openSearchOverlay() }
                        .testTag("anime_hub_top_search_bar")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = AnimeTextSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (uiState.searchInput.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.anime_search_placeholder),
                                    color = AnimeTextSecondary,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = uiState.searchInput,
                                onValueChange = {
                                    if (!uiState.isSearchOverlayOpen) animeViewModel.openSearchOverlay()
                                    animeViewModel.onSearchInputChanged(it)
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        keyboardController?.hide()
                                        animeViewModel.submitSearch()
                                    }
                                ),
                                textStyle = TextStyle(
                                    color = AnimeTextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                cursorBrush = SolidColor(Color.White),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused) {
                                            animeViewModel.openSearchOverlay()
                                        }
                                    }
                                    .testTag("anime_hub_search_input")
                            )
                        }
                        if (uiState.searchInput.isNotEmpty() || uiState.activeSearchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                    animeViewModel.clearSearch()
                                },
                                modifier = Modifier
                                    .size(28.dp)
                                    .testTag("anime_hub_clear_search_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    tint = AnimeTextSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        animeViewModel.submitSearch()
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = 15.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .liquidGlassTouchFeedback()
                        .testTag("anime_hub_search_btn")
                ) {
                    Text(
                        text = stringResource(R.string.anime_search_button),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        HorizontalDivider(color = AnimeBorderSubtle)

        when {
            uiState.isSearchOverlayOpen && uiState.activeSearchQuery.isBlank() -> {
                InstantSearchDiscoveryOverlay(
                    recentSearches = uiState.recentSearches,
                    trendingSearches = uiState.trendingSearches,
                    onClickChip = { q ->
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        animeViewModel.submitSearch(q)
                    },
                    onRemoveRecent = { animeViewModel.removeRecentSearch(it) },
                    onClearRecents = { animeViewModel.clearRecentSearches() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }

            uiState.isShowingSearchOrCategoryGrid -> {
                val isSearchMode = uiState.activeSearchQuery.isNotBlank()
                val heading = if (isSearchMode) {
                    "Results for \"${uiState.activeSearchQuery}\""
                } else {
                    uiState.activeCategoryView?.title.orEmpty()
                }
                val activeCat = uiState.activeCategoryView
                val entries = if (isSearchMode) {
                    uiState.filteredSearchResults
                } else {
                    activeCat?.entries.orEmpty()
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    if (isSearchMode) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(SearchFilterType.entries) { filter ->
                                val selected = uiState.searchFilter == filter
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (selected) Color.White else GlassChipFill,
                                    border = BorderStroke(
                                        0.85.dp,
                                        if (selected) Color.White else AnimeBorderSubtle
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .liquidGlassTouchFeedback()
                                        .clickable { animeViewModel.setSearchFilter(filter) }
                                ) {
                                    Text(
                                        text = filter.label,
                                        color = if (selected) Color.Black else AnimeTextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    AnimeGridView(
                        heading = heading,
                        entries = entries,
                        isLoading = uiState.isSearching,
                        defaultAspectRatio = activeCat?.cardRatio ?: "2:3",
                        defaultFocusX = activeCat?.focusX ?: 50,
                        gridState = gridListState,
                        onAnimeClick = { animeViewModel.openDetail(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }

            uiState.isHomeLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.anime_status_syncing),
                            color = AnimeTextSecondary,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            else -> {
                LazyColumn(
                    state = homeListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("anime_hub_home_list"),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 108.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    if (uiState.heroSlides.isNotEmpty()) {
                        item(key = "anime_hero_carousel", contentType = "anime_hero") {
                            AnimeHeroBannerCarousel(
                                slides = uiState.heroSlides,
                                onWatchClick = { animeViewModel.openDetail(it) }
                            )
                        }
                    }

                    if (uiState.categories.isEmpty()) {
                        item(key = "anime_empty_home") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = uiState.errorMessage
                                        ?: "No media loaded. Check your connection or search above.",
                                    color = AnimeTextSecondary,
                                    fontSize = 13.5.sp
                                )
                                Button(
                                    onClick = { animeViewModel.refreshHomeFeed() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.White,
                                        contentColor = Color.Black
                                    )
                                ) {
                                    Text(text = "Retry Sync", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        items(uiState.categories, key = { "cat_${it.id}" }, contentType = { "anime_category_row" }) { cat ->
                            AnimeCarouselSection(
                                category = cat,
                                onSeeAll = { animeViewModel.selectCategory(cat) },
                                onAnimeClick = { animeViewModel.openDetail(it) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstantSearchDiscoveryOverlay(
    recentSearches: List<String>,
    trendingSearches: List<String>,
    onClickChip: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearRecents: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        if (recentSearches.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = AnimeTextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Recent Searches",
                            color = AnimeTextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    Text(
                        text = "Clear",
                        color = AnimeTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClearRecents)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    recentSearches.forEach { term ->
                        Row(
                            modifier = Modifier
                                .liquidGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassChipFill)
                                .liquidGlassTouchFeedback()
                                .clickable { onClickChip(term) }
                                .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = term,
                                color = AnimeTextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove $term",
                                tint = AnimeTextSecondary,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onRemoveRecent(term) }
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.LocalFireDepartment,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Trending Searches",
                    color = AnimeTextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                trendingSearches.forEach { term ->
                    Box(
                        modifier = Modifier
                            .liquidGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassChipFill)
                            .liquidGlassTouchFeedback()
                            .clickable { onClickChip(term) }
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = term,
                            color = AnimeTextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimeHeroBannerCarousel(
    slides: List<EnrichedAnimeEntry>,
    onWatchClick: (EnrichedAnimeEntry) -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { slides.size })

    LaunchedEffect(slides.size) {
        if (slides.size > 1) {
            while (true) {
                delay(5000L)
                val nextPage = (pagerState.currentPage + 1) % slides.size
                pagerState.animateScrollToPage(nextPage)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(0.dp),
            pageSpacing = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp))
                .border(0.85.dp, SpecularGlassBorderBrush, RoundedCornerShape(16.dp))
                .testTag("anime_hero_banner_pager")
        ) { page ->
            val slide = slides[page]
            val isMov = slide.isMovie
            val cleanTitle = slide.cleanTitleText
            val backdropUrl = slide.resolvedBackdrop
            val posterUrl = slide.resolvedPoster
            val biasX = ((slide.item.focusX.coerceIn(0, 100) - 50f) / 50f).coerceIn(-1f, 1f)
            val langTag = slide.langTag
            val yearText = slide.meta?.year?.takeIf { it.isNotBlank() } ?: if (isMov) "Movie" else "Series"
            val genreText = slide.meta?.genres?.take(2)?.joinToString(" • ")?.takeIf { it.isNotBlank() }
                ?: if (isMov) "Movie" else if (slide.isWebSeries) "Web-Series" else "Anime"

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AnimeSurfaceCard)
                    .clickable { onWatchClick(slide) }
                    .testTag("anime_hero_slide_$page")
            ) {
                if (backdropUrl.isNotBlank()) {
                    OptimizedAsyncImage(
                        imageUrl = backdropUrl,
                        contentDescription = cleanTitle,
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(horizontalBias = biasX, verticalBias = -0.3f),
                        maxDecodeSizePx = 720,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    AnimeBgDark.copy(alpha = 0.55f),
                                    AnimeBgDark.copy(alpha = 0.94f)
                                )
                            )
                        )
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (posterUrl.isNotBlank()) {
                        OptimizedAsyncImage(
                            imageUrl = posterUrl,
                            contentDescription = cleanTitle,
                            contentScale = ContentScale.Crop,
                            maxDecodeSizePx = 180,
                            modifier = Modifier
                                .width(44.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(8.dp))
                                .border(0.75.dp, SpecularGlassBorderBrush, RoundedCornerShape(8.dp))
                                .background(AnimeSurfaceElevated)
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = cleanTitle,
                            color = AnimeTextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$yearText • $genreText • $langTag",
                            color = AnimeTextSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier
                            .size(40.dp)
                            .liquidGlassTouchFeedback()
                            .clickable { onWatchClick(slide) }
                            .testTag("anime_hero_watch_btn_$page")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Watch Now",
                                tint = Color.Black,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }

        if (slides.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(slides.size) { index ->
                    val active = pagerState.currentPage == index
                    val dotWidth by animateDpAsState(
                        targetValue = if (active) 20.dp else 6.dp,
                        label = "hero_dot_width"
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .height(6.dp)
                            .width(dotWidth)
                            .clip(CircleShape)
                            .background(if (active) Color.White else AnimeTextSecondary.copy(alpha = 0.35f))
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimeCarouselSection(
    category: AnimeCategorySection,
    onSeeAll: () -> Unit,
    onAnimeClick: (EnrichedAnimeEntry) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = category.title,
                color = AnimeTextPrimary,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                modifier = Modifier
                    .liquidGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassChipFill)
                    .liquidGlassTouchFeedback()
                    .clickable(onClick = onSeeAll)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("anime_cat_see_all_${category.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.anime_see_all),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "See all ${category.title}",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            items(
                items = category.entries,
                key = { "${category.id}_${it.item.stableId}" },
                contentType = { "anime_poster_card" }
            ) { entry ->
                AnimePosterCard(
                    entry = entry,
                    onClick = { onAnimeClick(entry) },
                    cardWidth = 114.dp,
                    categoryAspectRatio = category.cardRatio,
                    categoryFocusX = category.focusX,
                    categoryFocusY = category.focusY,
                    categoryZoom = category.backdropZoom
                )
            }
        }
    }
}

@Composable
private fun AnimeGridView(
    heading: String,
    entries: List<EnrichedAnimeEntry>,
    isLoading: Boolean,
    defaultAspectRatio: String,
    defaultFocusX: Int,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    onAnimeClick: (EnrichedAnimeEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = heading,
                color = AnimeTextPrimary,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isLoading) "Searching…" else "${entries.size} titles",
                color = AnimeTextSecondary,
                fontSize = 12.sp
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            entries.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No titles found. Try another search or filter.",
                        color = AnimeTextSecondary,
                        fontSize = 13.5.sp
                    )
                }
            }

            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 106.dp),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 108.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("anime_grid_list")
                ) {
                    items(
                        items = entries,
                        key = { "grid_${it.item.stableId}" },
                        contentType = { "anime_grid_card" },
                        span = { entry ->
                            val ratio = normalizeAnimeAspectRatio(
                                entry.item.aspectRatio.ifBlank { defaultAspectRatio },
                                defaultAspectRatio
                            )
                            GridItemSpan(if (ratio == "16:9") minOf(2, maxLineSpan) else 1)
                        }
                    ) { entry ->
                        AnimePosterCard(
                            entry = entry,
                            onClick = { onAnimeClick(entry) },
                            cardWidth = null,
                            categoryAspectRatio = defaultAspectRatio,
                            categoryFocusX = defaultFocusX
                        )
                    }
                }
            }
        }
    }
}
