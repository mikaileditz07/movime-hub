package com.movime.hub

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movime.hub.model.AnimeLibraryTab
import com.movime.hub.model.AppUpdateInfo
import com.movime.hub.model.MovimeBottomTab
import com.movime.hub.ui.anime.AnimeDetailOverlay
import com.movime.hub.ui.anime.AnimeHubScreen
import com.movime.hub.ui.anime.AnimeHubViewModel
import com.movime.hub.ui.anime.AnimeTextPrimary
import com.movime.hub.ui.anime.AnimeTextSecondary
import com.movime.hub.ui.anime.applyAnimeFullscreenMode
import com.movime.hub.ui.anime.findActivity
import com.movime.hub.ui.library.LibraryScreen
import com.movime.hub.ui.notes.NotesScreen
import com.movime.hub.ui.settings.SettingsScreen
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.GlassNavFill
import com.movime.hub.ui.theme.MovimeHubTheme
import com.movime.hub.ui.theme.PitchBlack
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            MovimeHubTheme {
                MovimeHubRoot()
            }
        }
    }
}

@Composable
private fun MovimeHubRoot(
    animeViewModel: AnimeHubViewModel = viewModel()
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val uiState by animeViewModel.uiState.collectAsStateWithLifecycle()
    val detailState by animeViewModel.detailState.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(MovimeBottomTab.HOME) }
    var libraryTab by remember { mutableStateOf(AnimeLibraryTab.SAVED) }
    var isNavCollapsed by remember { mutableStateOf(false) }
    var homeScrollToTopSignal by remember { mutableIntStateOf(0) }
    var pipOffsetX by remember { mutableFloatStateOf(0f) }
    var pipOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(detailState.isPlayerExpanded) {
        if (detailState.isPlayerExpanded) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        applyAnimeFullscreenMode(activity, detailState.isPlayerExpanded)
    }

    DisposableEffect(Unit) {
        onDispose {
            applyAnimeFullscreenMode(activity, false)
        }
    }

    BackHandler(enabled = detailState.isPlayerExpanded) {
        animeViewModel.collapsePlayer()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PitchBlack)
    ) {
        when (currentTab) {
            MovimeBottomTab.HOME -> {
                AnimeHubScreen(
                    animeViewModel = animeViewModel,
                    onOpenDownloads = {
                        libraryTab = AnimeLibraryTab.DOWNLOADS
                        currentTab = MovimeBottomTab.LIBRARY
                        isNavCollapsed = false
                    },
                    scrollToTopSignal = homeScrollToTopSignal,
                    onScrollCollapsedChange = { collapsed ->
                        isNavCollapsed = collapsed
                    }
                )
            }

            MovimeBottomTab.LIBRARY -> {
                LibraryScreen(
                    selectedTab = libraryTab,
                    onSelectTab = { libraryTab = it },
                    onOpenSavedOrSearch = { entry -> animeViewModel.openDetail(entry) },
                    onResumeHistory = { history -> animeViewModel.openDetailFromHistory(history) },
                    onPlayOfflineEpisode = { record, folderEpisodes ->
                        animeViewModel.openOfflineDownload(record, folderEpisodes)
                    }
                )
            }

            MovimeBottomTab.NOTES -> {
                NotesScreen()
            }

            MovimeBottomTab.SETTINGS -> {
                SettingsScreen(
                    viewModel = animeViewModel,
                    scraperDomains = uiState.scraperDomains
                )
            }
        }

        // Floating Liquid Glass Pill Bottom Navigation Bar (4 Tabs + N-Zik Scroll-Collapse Morph)
        if (!detailState.isOpen && !detailState.isPlayerExpanded && !uiState.isSearchOverlayOpen) {
            FloatingLiquidGlassNavbar(
                currentTab = currentTab,
                isCollapsed = isNavCollapsed && currentTab == MovimeBottomTab.HOME,
                onSelectTab = { tab ->
                    if (tab == MovimeBottomTab.HOME && currentTab == MovimeBottomTab.HOME) {
                        homeScrollToTopSignal += 1
                    }
                    currentTab = tab
                    isNavCollapsed = false
                },
                onExpandFromCollapse = {
                    isNavCollapsed = false
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 14.dp, start = 18.dp, end = 18.dp)
            )
        }

        // Clean Details Landing Overlay (hidden while fullscreen player is active)
        if (detailState.isOpen && !detailState.isPlayerExpanded) {
            AnimeDetailOverlay(
                detailState = detailState,
                onClose = { animeViewModel.closeDetail() },
                onSelectSeason = { animeViewModel.selectSeason(it) },
                onSelectEpisode = { animeViewModel.selectEpisode(it) },
                onStepEpisode = { animeViewModel.stepEpisode(it) },
                onSelectStream = { animeViewModel.selectStream(it) },
                onSelectAudioTrack = { animeViewModel.selectAudioTrack(it) },
                onOpenPicker = { animeViewModel.openPicker(it) },
                onClosePicker = { animeViewModel.closePicker() },
                onOpenRelated = { animeViewModel.openDetail(it) },
                onPlaybackPositionChanged = { animeViewModel.updatePlaybackPosition(it) },
                onPlaybackProgressChanged = { pos, dur -> animeViewModel.updatePlaybackProgress(pos, dur) },
                onEmbeddedAudioTracksChanged = { tracks, active ->
                    animeViewModel.onEmbeddedAudioTracksDetected(tracks, active)
                },
                onRescueWithHiAnime = { animeViewModel.rescueActiveEpisodeWithHiAnime() },
                onOpenPlaySourceSheet = { animeViewModel.openPlaySourceSheet() },
                onOpenPlaySourceSheetForEpisode = { epIdx -> animeViewModel.openPlaySourceSheetForEpisode(epIdx) },
                onRetryStreams = { animeViewModel.retryActiveEpisode() },
                onDismissPlaySourceSheet = { animeViewModel.dismissPlaySourceSheet() },
                onPlaySelectedSource = { idx, variantUrl, streamUrl ->
                    animeViewModel.playSelectedSource(idx, variantUrl, streamUrl)
                },
                onCollapsePlayer = { animeViewModel.collapsePlayer() },
                onLaunchDirectPlayback = { epIdx -> animeViewModel.launchDirectPlayback(epIdx) }
            )
        }

        // Single Hoisted Root Player Stage (never unmounts across Fullscreen <-> PiP <-> Home/Search/Details)
        val shouldMountPlayer = detailState.isPlayerExpanded ||
            (detailState.isPipMinimized && (detailState.streams.isNotEmpty() || detailState.isResolvingStream))
        if (shouldMountPlayer) {
            val isPip = !detailState.isPlayerExpanded && detailState.isPipMinimized
            androidx.compose.runtime.key("root_hoisted_player_stage") {
                val playerContainerModifier = if (isPip) {
                    Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 14.dp, bottom = 84.dp)
                        .offset {
                            androidx.compose.ui.unit.IntOffset(
                                pipOffsetX.roundToInt(),
                                pipOffsetY.roundToInt()
                            )
                        }
                        .size(width = 224.dp, height = 126.dp)
                        .shadow(14.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                pipOffsetX += dragAmount.x
                                pipOffsetY += dragAmount.y
                            }
                        }
                } else {
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                }

                Box(modifier = playerContainerModifier) {
                    androidx.compose.foundation.text.selection.DisableSelection {
                        com.movime.hub.ui.anime.AnimePlayerStage(
                            detailState = detailState,
                            isFullscreen = !isPip,
                            isPipMode = isPip,
                            onToggleFullscreen = {
                                if (isPip) animeViewModel.expandPlayer() else animeViewModel.collapsePlayer()
                            },
                            onMinimizeToPip = { animeViewModel.collapsePlayer() },
                            onExpandFromPip = { animeViewModel.expandPlayer() },
                            onClosePip = { animeViewModel.closePip() },
                            onEpisodeEnded = { animeViewModel.stepEpisode(1) },
                            onPositionChanged = { animeViewModel.updatePlaybackPosition(it) },
                            onProgressUpdated = { pos, dur -> animeViewModel.updatePlaybackProgress(pos, dur) },
                            onSelectStream = { animeViewModel.selectStream(it) },
                            onSelectAudioTrack = { animeViewModel.selectAudioTrack(it) },
                            onEmbeddedAudioTracksChanged = { tracks, active ->
                                animeViewModel.onEmbeddedAudioTracksDetected(tracks, active)
                            },
                            onRescueWithHiAnime = { animeViewModel.rescueActiveEpisodeWithHiAnime() },
                            onSelectSeason = { animeViewModel.selectSeason(it) },
                            onSelectEpisode = { sNum, epIdx -> animeViewModel.selectEpisodeFromDrawer(sNum, epIdx) },
                            onRetryStream = { animeViewModel.retryActiveEpisode() },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        // In-App Update Popup Modal
        val updateInfo = uiState.updateInfo
        if (uiState.showUpdateDialog && updateInfo != null) {
            InAppUpdateDialog(
                updateInfo = updateInfo,
                onLater = { animeViewModel.dismissUpdateDialog() },
                onUpdateNow = {
                    val apk = updateInfo.apkUrl.trim()
                    if (apk.startsWith("http", ignoreCase = true)) {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apk))
                            context.startActivity(intent)
                        }
                    }
                }
            )
        }
    }
}

/**
 * Floating Liquid Glass 4-Tab Pill Navbar with smooth sliding indicator pill
 * and exact N-Zik scroll-collapse animation into a compact circular Home button.
 */
@Composable
private fun FloatingLiquidGlassNavbar(
    currentTab: MovimeBottomTab,
    isCollapsed: Boolean,
    onSelectTab: (MovimeBottomTab) -> Unit,
    onExpandFromCollapse: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillWidth by animateDpAsState(
        targetValue = if (isCollapsed) 58.dp else 332.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "navbar_collapse_width"
    )

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = GlassNavFill,
            border = BorderStroke(1.dp, SpecularGlassBorderBrush),
            modifier = Modifier
                .width(pillWidth)
                .height(60.dp)
                .shadow(16.dp, CircleShape)
        ) {
            if (isCollapsed) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .liquidGlassTouchFeedback()
                        .clickable { onExpandFromCollapse() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Home,
                        contentDescription = "Expand navigation",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                val tabs = MovimeBottomTab.entries
                val selectedIdx = tabs.indexOf(currentTab).coerceAtLeast(0)
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    val slotWidth = maxWidth / tabs.size
                    val indicatorOffset by animateDpAsState(
                        targetValue = slotWidth * selectedIdx,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioLowBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "nav_pill_offset"
                    )

                    // Liquid sliding white glass indicator pill
                    Box(
                        modifier = Modifier
                            .offset(x = indicatorOffset)
                            .width(slotWidth)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(Color(0x26FFFFFF))
                            .border(0.75.dp, Color.White.copy(alpha = 0.42f), CircleShape)
                    )

                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEach { tab ->
                            val isSelected = tab == currentTab
                            val icon = when (tab) {
                                MovimeBottomTab.HOME -> Icons.Default.Home
                                MovimeBottomTab.LIBRARY -> Icons.Default.Bookmarks
                                MovimeBottomTab.NOTES -> Icons.Default.EditNote
                                MovimeBottomTab.SETTINGS -> Icons.Default.Settings
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .liquidGlassTouchFeedback(pressedScale = 0.94f)
                                    .clickable { onSelectTab(tab) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = tab.label,
                                    tint = if (isSelected) Color.White else AnimeTextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = tab.label,
                                    color = if (isSelected) Color.White else AnimeTextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InAppUpdateDialog(
    updateInfo: AppUpdateInfo,
    onLater: () -> Unit,
    onUpdateNow: () -> Unit
) {
    Dialog(
        onDismissRequest = { if (!updateInfo.forceUpdate) onLater() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xF50E0E13),
            border = BorderStroke(1.dp, SpecularGlassBorderBrush),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 420.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = Color.Black,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "New Update Available",
                            color = AnimeTextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0x26FFFFFF)
                        ) {
                            Text(
                                text = "${updateInfo.latestVersionName} (Build ${updateInfo.latestVersionCode})",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                if (updateInfo.releaseNotes.isNotBlank()) {
                    Text(
                        text = updateInfo.releaseNotes,
                        color = AnimeTextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!updateInfo.forceUpdate) {
                        Button(
                            onClick = onLater,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GlassChipFill,
                                contentColor = AnimeTextPrimary
                            )
                        ) {
                            Text("Later")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Button(
                        onClick = onUpdateNow,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color.Black
                        )
                    ) {
                        Text("Update Now", fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }
    }
}
