package com.movime.hub.ui.anime

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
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
import com.movime.hub.model.normalizeAnimeAspectRatio
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.GlassInputFill
import com.movime.hub.ui.theme.SpotifyBlack
import com.movime.hub.ui.theme.SpotifyGreen
import com.movime.hub.ui.theme.ambientEmeraldBackdrop
import com.movime.hub.ui.theme.emeraldGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback

@Composable
fun AnimeHubScreen(
    animeViewModel: AnimeHubViewModel,
    onOpenProfile: () -> Unit,
    onOpenLibrary: () -> Unit = {},
    scrollToTopSignal: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val downloadController = remember(context) { AnimeDownloadController.getInstance(context) }
    val activeDownloadCount by downloadController.activeDownloadCount.collectAsStateWithLifecycle()
    val uiState by animeViewModel.uiState.collectAsStateWithLifecycle()
    val homeListState = rememberLazyListState()
    val gridListState = rememberLazyGridState()

    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0) {
            if (uiState.isShowingSearchOrCategoryGrid) {
                gridListState.animateScrollToItem(0)
            } else {
                homeListState.animateScrollToItem(0)
            }
        }
    }

    BackHandler(enabled = uiState.isShowingSearchOrCategoryGrid) {
        animeViewModel.selectHomeChip()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AnimeBgDark)
            .ambientEmeraldBackdrop()
            .statusBarsPadding()
    ) {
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
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .liquidGlassTouchFeedback()
                        .clickable { onOpenProfile() }
                        .testTag("anime_hub_profile_btn"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(SpotifyGreen),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "M",
                            color = SpotifyBlack,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = AnimeEmerald,
                    modifier = Modifier.size(20.dp)
                )

                Text(
                    text = stringResource(R.string.app_name),
                    color = AnimeTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.2).sp
                )

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = AnimeEmeraldGlow,
                    border = BorderStroke(1.dp, AnimeEmerald.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .testTag("anime_hub_badge")
                ) {
                    Text(
                        text = stringResource(R.string.anime_hub_badge).uppercase(),
                        color = AnimeEmerald,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .emeraldGlassSurface(shape = CircleShape, fillColor = GlassChipFill)
                        .liquidGlassTouchFeedback()
                        .clickable { onOpenLibrary() }
                        .testTag("anime_hub_library_btn"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = stringResource(R.string.anime_my_library),
                        tint = AnimeTextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    if (activeDownloadCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 5.dp, end = 5.dp)
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = activeDownloadCount.coerceAtMost(9).toString(),
                                color = Color.Black,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .emeraldGlassSurface(
                            shape = RoundedCornerShape(12.dp),
                            fillColor = GlassInputFill
                        )
                        .testTag("anime_hub_top_search_bar")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search Anime",
                            tint = AnimeTextSecondary,
                            modifier = Modifier.size(18.dp)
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
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = uiState.searchInput,
                                onValueChange = animeViewModel::onSearchInputChanged,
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
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                cursorBrush = SolidColor(AnimeEmerald),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("anime_hub_search_input")
                            )
                        }
                        if (uiState.searchInput.isNotEmpty() || uiState.activeSearchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    keyboardController?.hide()
                                    animeViewModel.clearSearch()
                                },
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("anime_hub_clear_search_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    tint = AnimeTextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        keyboardController?.hide()
                        animeViewModel.submitSearch()
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AnimeEmerald,
                        contentColor = AnimeEmeraldDark
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .height(44.dp)
                        .liquidGlassTouchFeedback()
                        .testTag("anime_hub_search_btn")
                ) {
                    Text(
                        text = stringResource(R.string.anime_search_button),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        HorizontalDivider(color = AnimeBorderSubtle)

        when {
            uiState.isShowingSearchOrCategoryGrid -> {
                val heading = if (uiState.activeSearchQuery.isNotBlank()) {
                    "Search: \"${uiState.activeSearchQuery}\""
                } else {
                    uiState.activeCategoryView?.title.orEmpty()
                }
                val activeCat = uiState.activeCategoryView
                val entries = if (uiState.activeSearchQuery.isNotBlank()) {
                    uiState.searchResults
                } else {
                    activeCat?.entries.orEmpty()
                }
                val isLoading = uiState.isSearching

                AnimeGridView(
                    heading = heading,
                    entries = entries,
                    isLoading = isLoading,
                    defaultAspectRatio = activeCat?.cardRatio ?: "2:3",
                    defaultFocusX = activeCat?.focusX ?: 50,
                    gridState = gridListState,
                    onAnimeClick = { animeViewModel.openDetail(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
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
                            color = AnimeEmerald,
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
                    contentPadding = PaddingValues(top = 2.dp, bottom = 104.dp),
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
                                        ?: "No anime loaded. Check your connection or search above.",
                                    color = AnimeTextSecondary,
                                    fontSize = 13.5.sp
                                )
                                Button(
                                    onClick = { animeViewModel.refreshHomeFeed() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AnimeEmerald,
                                        contentColor = AnimeEmeraldDark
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
                    .emeraldGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassChipFill)
                    .liquidGlassTouchFeedback()
                    .clickable(onClick = onSeeAll)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("anime_cat_see_all_${category.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.anime_see_all),
                    color = AnimeEmerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "See all ${category.title}",
                    tint = AnimeEmerald,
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
                    categoryFocusX = category.focusX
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
                .padding(horizontal = 14.dp, vertical = 4.dp),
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
                text = if (isLoading) "Loading…" else "${entries.size} titles",
                color = AnimeTextSecondary,
                fontSize = 12.sp
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = AnimeEmerald,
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
                        text = "No titles found. Try another search.",
                        color = AnimeTextSecondary,
                        fontSize = 13.5.sp
                    )
                }
            }

            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 106.dp),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 104.dp),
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
