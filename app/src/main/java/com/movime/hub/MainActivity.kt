package com.movime.hub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.anime.MovimeStreamResolverPolicy
import com.movime.hub.data.local.MovimeLocalStore
import com.movime.hub.ui.MovimeFloatingLiquidNavBar
import com.movime.hub.ui.MovimeInstantSearchOverlay
import com.movime.hub.ui.MovimeLibraryScreen
import com.movime.hub.ui.MovimeNotesScreen
import com.movime.hub.ui.MovimeSettingsScreen
import com.movime.hub.ui.MovimeSlimSearchBar
import com.movime.hub.ui.MovimeTab
import com.movime.hub.ui.MovimeUpdateDialog
import com.movime.hub.ui.MovimeViewModel
import com.movime.hub.ui.anime.AnimeDetailOverlay
import com.movime.hub.ui.anime.AnimeHeroBannerCarousel
import com.movime.hub.ui.anime.AnimePosterCard
import com.movime.hub.ui.rememberNavbarCollapseConnection
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.MovimeHubTheme
import com.movime.hub.ui.theme.PureWhite
import com.movime.hub.ui.theme.TextSecondary
import com.movime.hub.ui.theme.ambientGlassBackdrop
import com.movime.hub.ui.theme.liquidGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MovimeHubTheme {
                MovimeRootHost()
            }
        }
    }
}

@Composable
private fun MovimeRootHost(vm: MovimeViewModel = viewModel()) {
    val context = LocalContext.current
    val localStore = remember(context) { MovimeLocalStore.getInstance(context) }
    val downloadController = remember(context) { AnimeDownloadController.getInstance(context) }

    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val detailState by vm.detailState.collectAsStateWithLifecycle()
    val pendingUpdate by vm.pendingUpdate.collectAsStateWithLifecycle()
    val activeDomains by vm.activeDomains.collectAsStateWithLifecycle()
    val recentSearches by localStore.recentSearches.collectAsStateWithLifecycle()
    val settings by localStore.settings.collectAsStateWithLifecycle()

    LaunchedEffect(settings.enableDohIpv4Dns) {
        MovimeStreamResolverPolicy.isDohEnabled = settings.enableDohIpv4Dns
    }

    var selectedTab by remember { mutableStateOf(MovimeTab.HOME) }
    var isNavCollapsed by remember { mutableStateOf(false) }
    var showInstantSearch by remember { mutableStateOf(false) }

    val collapseScrollConn = rememberNavbarCollapseConnection { collapsed ->
        if (selectedTab == MovimeTab.HOME) isNavCollapsed = collapsed
    }

    BackHandler(enabled = uiState.isShowingSearchOrCategoryGrid || showInstantSearch) {
        showInstantSearch = false
        vm.clearSearch()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (selectedTab) {
            MovimeTab.HOME -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .ambientGlassBackdrop()
                        .statusBarsPadding()
                        .nestedScroll(collapseScrollConn)
                ) {
                    // MovieBox-style Top Header + Slim 40.dp Pill Search Bar
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Movime Hub",
                                color = PureWhite,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "ANIME • MOVIES • SERIES",
                                color = TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        MovimeSlimSearchBar(
                            query = uiState.searchInput,
                            onQueryChange = {
                                vm.onSearchInputChanged(it)
                                showInstantSearch = it.isBlank()
                            },
                            onSearch = {
                                showInstantSearch = false
                                vm.submitUnifiedSearch()
                            },
                            onClear = {
                                showInstantSearch = false
                                vm.clearSearch()
                            },
                            onFocusClick = { showInstantSearch = true }
                        )
                    }

                    when {
                        showInstantSearch && uiState.activeSearchQuery.isBlank() && uiState.activeCategoryView == null -> {
                            MovimeInstantSearchOverlay(
                                recentSearches = recentSearches,
                                onSelectQuery = {
                                    showInstantSearch = false
                                    vm.submitUnifiedSearch(it)
                                },
                                onClearRecent = { localStore.clearRecentSearches() },
                                onDismiss = { showInstantSearch = false },
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                        }

                        uiState.isShowingSearchOrCategoryGrid -> {
                            val activeCat = uiState.activeCategoryView
                            val heading = if (uiState.activeSearchQuery.isNotBlank()) {
                                "Search: \"${uiState.activeSearchQuery}\""
                            } else {
                                activeCat?.title.orEmpty()
                            }
                            val entries = if (uiState.activeSearchQuery.isNotBlank()) {
                                uiState.searchResults
                            } else {
                                activeCat?.entries.orEmpty()
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { vm.clearSearch() }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = PureWhite)
                                }
                                Text(
                                    text = heading,
                                    color = PureWhite,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (uiState.isSearching) "Searching…" else "${entries.size} titles",
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }

                            if (uiState.isSearching) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = PureWhite)
                                }
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(minSize = 106.dp),
                                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 110.dp),
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(entries, key = { "grid_${it.item.stableId}" }) { entry ->
                                        AnimePosterCard(
                                            entry = entry,
                                            onClick = { vm.openDetail(entry) },
                                            cardWidth = null,
                                            categoryAspectRatio = activeCat?.cardRatio ?: "2:3",
                                            categoryFocusX = activeCat?.focusX ?: 50
                                        )
                                    }
                                }
                            }
                        }

                        uiState.isHomeLoading -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = PureWhite)
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 112.dp)
                            ) {
                                if (uiState.heroSlides.isNotEmpty()) {
                                    item(key = "hero") {
                                        AnimeHeroBannerCarousel(
                                            slides = uiState.heroSlides,
                                            onWatchClick = { vm.openDetail(it) }
                                        )
                                        Spacer(modifier = Modifier.height(16.dp))
                                    }
                                }
                                items(uiState.categories, key = { it.id }) { cat ->
                                    Column(modifier = Modifier.padding(bottom = 22.dp)) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = cat.title,
                                                color = PureWhite,
                                                fontSize = 16.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Row(
                                                modifier = Modifier
                                                    .liquidGlassSurface(RoundedCornerShape(50), fillColor = GlassChipFill)
                                                    .liquidGlassTouchFeedback()
                                                    .clickable { vm.selectCategorySeeAll(cat) }
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("See All", color = PureWhite, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                                    contentDescription = "See all",
                                                    tint = PureWhite,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 14.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            items(cat.entries, key = { "${cat.id}_${it.item.stableId}" }) { entry ->
                                                AnimePosterCard(
                                                    entry = entry,
                                                    onClick = { vm.openDetail(entry) },
                                                    categoryAspectRatio = cat.cardRatio,
                                                    categoryFocusX = cat.focusX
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

            MovimeTab.LIBRARY -> {
                MovimeLibraryScreen(
                    localStore = localStore,
                    downloadController = downloadController,
                    onOpenSavedOrHistory = { entry, s, e, pos -> vm.openDetail(entry, s, e, pos) },
                    onOpenOfflineRecord = { rec, sibs -> vm.openOfflineDownload(rec, sibs) }
                )
            }

            MovimeTab.NOTES -> {
                MovimeNotesScreen(localStore = localStore)
            }

            MovimeTab.SETTINGS -> {
                MovimeSettingsScreen(
                    localStore = localStore,
                    downloadController = downloadController,
                    activeDomainsSummary = activeDomains,
                    onManualSync = { vm.syncHomeAndRemoteConfig(showUpdateEvenIfCurrent = false) },
                    onCheckUpdates = { vm.syncHomeAndRemoteConfig(showUpdateEvenIfCurrent = true) }
                )
            }
        }

        // Floating N-Zik Liquid Glass Bottom Nav Bar
        if (!detailState.isOpen) {
            MovimeFloatingLiquidNavBar(
                selectedTab = selectedTab,
                isCollapsed = isNavCollapsed && selectedTab == MovimeTab.HOME,
                onSelectTab = {
                    selectedTab = it
                    isNavCollapsed = false
                },
                onExpandFromCollapsed = { isNavCollapsed = false },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // Sticky Player & Detail Overlay
        AnimeDetailOverlay(
            detailState = detailState,
            onClose = { vm.closeDetail() },
            onSelectSeason = { vm.selectSeason(it) },
            onSelectEpisode = { vm.selectEpisode(it) },
            onStepEpisode = { vm.stepEpisode(it) },
            onSelectStream = { vm.selectStream(it) },
            onSelectAudioTrack = { vm.selectAudioTrack(it) },
            onOpenPicker = { vm.openPicker(it) },
            onClosePicker = { vm.closePicker() },
            onOpenRelated = { vm.openDetail(it) },
            onPlaybackProgressChanged = { pos, dur -> vm.updatePlaybackProgress(pos, dur) },
            onEmbeddedAudioTracksChanged = { tracks, active -> vm.onEmbeddedAudioTracksDetected(tracks, active) }
        )

        // In-App Update Popup from Live GitHub Gist
        pendingUpdate?.let { info ->
            MovimeUpdateDialog(
                updateInfo = info,
                onDismiss = { vm.dismissUpdateDialog() }
            )
        }
    }
}
