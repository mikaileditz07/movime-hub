package com.movime.hub.ui.anime

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.movime.hub.R
import com.movime.hub.model.AnimeCharacterCast
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimePickerMode
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.ambientEmeraldBackdrop
import com.movime.hub.ui.theme.emeraldGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AnimeDetailOverlay(
    detailState: AnimeDetailUiState,
    onClose: () -> Unit,
    onSelectSeason: (Int) -> Unit,
    onSelectEpisode: (Int) -> Unit,
    onStepEpisode: (Int) -> Unit,
    onSelectStream: (Int) -> Unit,
    onSelectAudioTrack: (String) -> Unit,
    onOpenPicker: (AnimePickerMode) -> Unit,
    onClosePicker: () -> Unit,
    onOpenRelated: (EnrichedAnimeEntry) -> Unit,
    onPlaybackPositionChanged: (Long) -> Unit = {},
    onPlaybackProgressChanged: (Long, Long) -> Unit = { _, _ -> },
    onEmbeddedAudioTracksChanged: (List<String>, String) -> Unit = { _, _ -> },
    onRescueWithHiAnime: () -> Unit = {},
    onOpenPlaySourceSheet: () -> Unit = {},
    onDismissPlaySourceSheet: () -> Unit = {},
    onPlaySelectedSource: (Int, String?) -> Unit = { idx, _ -> onSelectStream(idx) },
    onCollapsePlayer: () -> Unit = onClose,
    modifier: Modifier = Modifier
) {
    if (!detailState.isOpen) return

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val libraryRepo = remember(context) { com.movime.hub.data.anime.AnimeLibraryRepository.getInstance(context) }
    val savedItems by libraryRepo.savedItems.collectAsStateWithLifecycle()
    val currentAnimeId = detailState.entry?.item?.stableId.orEmpty()
    val isSaved = remember(savedItems, currentAnimeId) {
        currentAnimeId.isNotBlank() && savedItems.any { it.animeId == currentAnimeId }
    }
    var isFullscreen by remember { mutableStateOf(false) }
    var showSeasonMenu by remember { mutableStateOf(false) }
    var showDetailsSheet by remember { mutableStateOf(false) }
    var showDownloadSheet by remember { mutableStateOf(false) }
    var showQuickNoteDialog by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    // Always clear any focused TextField/BasicTextField behind the overlay (prevents stray Paste | Select all popup)
    LaunchedEffect(detailState.isOpen, detailState.isPlayerExpanded, isFullscreen) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    // Scroll back to top and close sheets whenever a new anime entry is opened
    LaunchedEffect(detailState.entry?.item?.stableId) {
        showDetailsSheet = false
        showDownloadSheet = false
        scrollState.scrollTo(0)
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    // Apply orientation & immersive bars for fullscreen playback
    LaunchedEffect(detailState.isPlayerExpanded) {
        if (detailState.isPlayerExpanded) {
            isFullscreen = true
        }
    }

    LaunchedEffect(isFullscreen) {
        applyAnimeFullscreenMode(activity, isFullscreen)
    }

    DisposableEffect(Unit) {
        onDispose {
            applyAnimeFullscreenMode(activity, false)
        }
    }

    BackHandler(enabled = true) {
        when {
            detailState.isPlayerExpanded -> {
                isFullscreen = false
                onCollapsePlayer()
            }
            isFullscreen -> isFullscreen = false
            detailState.showPlaySourceSheet -> onDismissPlaySourceSheet()
            showQuickNoteDialog -> showQuickNoteDialog = false
            showDownloadSheet -> showDownloadSheet = false
            showDetailsSheet -> showDetailsSheet = false
            showSeasonMenu -> showSeasonMenu = false
            detailState.pickerMode != AnimePickerMode.NONE -> onClosePicker()
            else -> onClose()
        }
    }

    if (!detailState.isPlayerExpanded && !isFullscreen) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF07070A))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            MovieDetailsLandingView(
                detailState = detailState,
                isSaved = isSaved,
                onBack = onClose,
                onToggleSave = {
                    val entry = detailState.entry ?: return@MovieDetailsLandingView
                    val nowSaved = libraryRepo.toggleSaved(
                        entry = entry,
                        cleanTitle = detailState.cleanTitle,
                        isMovie = detailState.isMovie
                    )
                    android.widget.Toast.makeText(
                        context,
                        if (nowSaved) "Saved to My Library" else "Removed from Saved",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                onPlayClick = { onOpenPlaySourceSheet() },
                onDownloadClick = { showDownloadSheet = true },
                onSelectSeason = onSelectSeason,
                onSelectEpisodeForPlay = { epIdx ->
                    onSelectEpisode(epIdx)
                    onOpenPlaySourceSheet()
                },
                onEpisodeDownloadClick = { _ -> showDownloadSheet = true },
                onOpenRelated = onOpenRelated
            )
        }

        if (detailState.showPlaySourceSheet) {
            PlaySourceBottomSheet(
                title = detailState.cleanTitle,
                subtitle = detailState.nowPlayingLabel,
                streams = detailState.streams,
                isLoading = detailState.isResolvingStream || detailState.isLoadingSeasons,
                isDownloadMode = false,
                onSelectOption = { opt ->
                    onPlaySelectedSource(opt.streamIndex, opt.variant?.url)
                },
                onDismiss = onDismissPlaySourceSheet
            )
        }

        if (showDownloadSheet) {
            AnimeDownloadBottomSheet(
                detailState = detailState,
                onSelectSeasonForDownload = onSelectSeason,
                onDismiss = { showDownloadSheet = false }
            )
        }
        return
    }

    val rootModifier = if (isFullscreen) {
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    } else {
        modifier
            .fillMaxSize()
            .background(AnimeBgDark)
            .ambientEmeraldBackdrop()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    }

    Box(
        modifier = rootModifier,
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = if (isFullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .widthIn(max = 980.dp)
                    .fillMaxSize()
            }
        ) {
            // Sticky Top Bar: Back button + Now Playing label (hidden in fullscreen)
            key("anime_detail_top_bar_slot") {
                if (!isFullscreen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AnimeGhostButton(
                            onClick = onClose,
                            testTag = "anime_detail_back_btn"
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = AnimeTextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Back",
                                color = AnimeTextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Text(
                            text = detailState.nowPlayingLabel,
                            color = AnimeTextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Single Stationary Player Stage Node (never unmounts when toggling fullscreen/rotation)
            key("anime_player_stage_slot") {
                Box(
                    modifier = if (isFullscreen) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.fillMaxWidth()
                    }
                ) {
                    androidx.compose.foundation.text.selection.DisableSelection {
                        AnimePlayerStage(
                            detailState = detailState,
                            isFullscreen = isFullscreen,
                            onToggleFullscreen = { isFullscreen = !isFullscreen },
                            onEpisodeEnded = { onStepEpisode(1) },
                            onPositionChanged = onPlaybackPositionChanged,
                            onProgressUpdated = onPlaybackProgressChanged,
                            onSelectStream = onSelectStream,
                            onSelectAudioTrack = onSelectAudioTrack,
                            onEmbeddedAudioTracksChanged = onEmbeddedAudioTracksChanged,
                            onRescueWithHiAnime = onRescueWithHiAnime,
                            modifier = if (isFullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Scrollable Episode List & Details Underneath Sticky Player (hidden in fullscreen)
            if (!isFullscreen) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(scrollState)
                        .padding(bottom = 44.dp)
                        .testTag("anime_detail_scroll_body")
                ) {
                    Spacer(modifier = Modifier.height(14.dp))

            // MovieBox-style Compact Title + "Info >" + Metadata Line
            val displayTitle = if (detailState.isMovie) {
                detailState.rawPostTitle.ifBlank { detailState.cleanTitle }
            } else {
                detailState.cleanTitle
            }
            val meta = detailState.entry?.meta
            val score = meta?.score.orEmpty()
            val year = meta?.year.orEmpty()
            val seasonCount = detailState.seasonsMap.size.coerceAtLeast(1)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = displayTitle,
                        color = AnimeTextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Box(
                        modifier = Modifier
                            .emeraldGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassChipFill)
                            .liquidGlassTouchFeedback()
                            .clickable { showQuickNoteDialog = true }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                            .testTag("anime_quick_note_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.EditNote,
                            contentDescription = "Add Note",
                            tint = AnimeTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    Row(
                        modifier = Modifier
                            .emeraldGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassChipFill)
                            .liquidGlassTouchFeedback()
                            .clickable { showDetailsSheet = true }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("anime_info_details_btn"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Info",
                            color = AnimeTextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "More details",
                            tint = AnimeTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Compact metadata line: [TV/Movie icon] | ★ 8.2 | 2024 | Japan | Anime | X seasons
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (detailState.isMovie) Icons.Default.Movie else Icons.Default.LiveTv,
                        contentDescription = null,
                        tint = AnimeTextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    if (score.isNotBlank()) {
                        Text(text = "|", color = AnimeTextMuted, fontSize = 12.sp)
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = AnimeGoldStar,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = score,
                            color = AnimeGoldStar,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    val isWebSeries = detailState.entry?.isWebSeries == true
                    val metaSegments = buildList {
                        if (year.isNotBlank()) add(year)
                        add(
                            when {
                                detailState.isMovie -> "Movie"
                                isWebSeries -> "Web-Series"
                                else -> "Anime"
                            }
                        )
                        if (!detailState.isMovie) {
                            add(if (seasonCount == 1) "1 season" else "$seasonCount seasons")
                        }
                    }
                    Text(
                        text = "| ${metaSegments.joinToString(" | ")}",
                        color = AnimeTextSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Clean Action Pills: Save, Download, Audio & Server / Dub
            AnimePlayerDeck(
                detailState = detailState,
                onOpenAudioPicker = { onOpenPicker(AnimePickerMode.AUDIO_TRACK) },
                onOpenServerPicker = { onOpenPicker(AnimePickerMode.SERVER_DUB) },
                isSaved = isSaved,
                onToggleSave = {
                    val entry = detailState.entry ?: return@AnimePlayerDeck
                    val nowSaved = libraryRepo.toggleSaved(
                        entry = entry,
                        cleanTitle = detailState.cleanTitle,
                        isMovie = detailState.isMovie
                    )
                    android.widget.Toast.makeText(
                        context,
                        if (nowSaved) "Saved to My Library" else "Removed from Saved",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                onOpenDownloadSheet = { showDownloadSheet = true },
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            // Fallback External Links bar if no direct embed was found
            if (detailState.fallbackExternalLinks.isNotEmpty() && detailState.streams.isEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                AnimeServerBar(
                    detailState = detailState,
                    onSelectStream = onSelectStream,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // MovieBox-style Resources section: Header -> Season dropdown chip -> single horizontal LazyRow episode scroller
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.anime_resources),
                    color = AnimeTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                if (!detailState.isMovie && detailState.browsingEpisodes.isNotEmpty()) {
                    Text(
                        text = "${detailState.browsingEpisodes.size} episode(s)",
                        color = AnimeTextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (detailState.isMovie) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AnimeEmeraldGlow,
                    border = BorderStroke(1.dp, AnimeEmerald),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.anime_full_movie),
                        color = AnimeEmerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            } else {
                // Season dropdown chip directly below "Resources" (does NOT interrupt current playback)
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    val activeLabel = detailState.browsingSeason?.label
                        ?: if (detailState.isLoadingSeasons) "Loading…" else "Season 01"
                    Box(
                        modifier = Modifier
                            .emeraldGlassSurface(shape = RoundedCornerShape(12.dp), fillColor = GlassChipFill)
                            .liquidGlassTouchFeedback()
                            .clickable(enabled = detailState.sortedSeasonNumbers.isNotEmpty()) {
                                showSeasonMenu = true
                            }
                            .testTag("anime_season_dropdown")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = activeLabel,
                                color = AnimeTextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Select Season",
                                tint = AnimeTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if ((detailState.isLoadingSeasons || detailState.isLoadingBrowsingSeason) &&
                    detailState.browsingEpisodes.isEmpty()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = AnimeEmerald,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                } else {
                    EpisodeHorizontalScroller(
                        detailState = detailState,
                        onSelectEpisode = onSelectEpisode
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider(
                color = AnimeBorderSubtle,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))

            // More Like This + Same-Genre Badges
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.anime_more_like_this),
                    color = AnimeTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                if (detailState.recommendationGenres.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        detailState.recommendationGenres.forEach { genre ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = AnimeEmeraldGlow,
                                border = BorderStroke(1.dp, AnimeEmerald.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = genre,
                                    color = AnimeEmerald,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (detailState.recommendations.isEmpty()) {
                Text(
                    text = "Browse more categories to build same-genre recommendations.",
                    color = AnimeTextSecondary,
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            } else {
                RelatedAnimeGrid(
                    recommendations = detailState.recommendations,
                    onOpenRelated = onOpenRelated,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
                }
            }
        }
    }

    // "More details" Modal Bottom Sheet (triggered by tapping "Info >")
    if (showDetailsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showDetailsSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xEB0D0D12),
            contentColor = AnimeTextPrimary,
            dragHandle = null
        ) {
            AnimeMoreDetailsSheetContent(
                detailState = detailState,
                onDismiss = { showDetailsSheet = false }
            )
        }
    }

    // MovieBox-Style Multi-Episode Download Bottom Sheet
    if (showDownloadSheet) {
        AnimeDownloadBottomSheet(
            detailState = detailState,
            onSelectSeasonForDownload = onSelectSeason,
            onDismiss = { showDownloadSheet = false }
        )
    }

    // Audio Track / Server-Dub Picker Modal Dialog
    if (detailState.pickerMode != AnimePickerMode.NONE) {
        AnimePickerDialog(
            detailState = detailState,
            onSelectAudio = onSelectAudioTrack,
            onSelectStream = onSelectStream,
            onDismiss = onClosePicker
        )
    }

    // MovieBox-Style Season Picker Box Modal
    if (showSeasonMenu && detailState.sortedSeasonNumbers.isNotEmpty()) {
        Dialog(
            onDismissRequest = { showSeasonMenu = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xF00D0D12),
                border = BorderStroke(1.dp, SpecularGlassBorderBrush),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
                    .testTag("anime_season_picker_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Select Season",
                            color = AnimeTextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        IconButton(
                            onClick = { showSeasonMenu = false },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close",
                                tint = AnimeTextSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        detailState.sortedSeasonNumbers.forEach { sNum ->
                            val sObj = detailState.seasonsMap[sNum] ?: return@forEach
                            PickerOptionItem(
                                label = sObj.label,
                                isSelected = sNum == detailState.browsingSeasonNum,
                                onClick = {
                                    showSeasonMenu = false
                                    onSelectSeason(sNum)
                                },
                                testTag = "anime_season_opt_$sNum"
                            )
                        }
                    }
                }
            }
        }
    }

    // Quick Personal Note Dialog from Detail Screen
    if (showQuickNoteDialog) {
        val entryTitle = detailState.cleanTitle.ifBlank { detailState.rawPostTitle }
        val mediaTypeLabel = when {
            detailState.isMovie -> "Movie"
            detailState.entry?.isWebSeries == true -> "Web-Series"
            else -> "Anime"
        }
        var noteText by remember(entryTitle) { mutableStateOf("") }
        var tagText by remember(detailState.nowPlayingLabel) {
            mutableStateOf(detailState.nowPlayingLabel.takeIf { it != "Select Episode" }.orEmpty())
        }
        Dialog(
            onDismissRequest = { showQuickNoteDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xF50E0E13),
                border = BorderStroke(1.dp, SpecularGlassBorderBrush),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 440.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Add Note • $entryTitle",
                        color = AnimeTextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    OutlinedTextField(
                        value = tagText,
                        onValueChange = { tagText = it },
                        label = { Text("Episode / Timestamp", color = AnimeTextSecondary, fontSize = 12.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = AnimeTextPrimary,
                            unfocusedTextColor = AnimeTextPrimary,
                            focusedBorderColor = Color.White,
                            unfocusedBorderColor = AnimeBorderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        label = { Text("Write watch order, theory, or reminder…", color = AnimeTextSecondary, fontSize = 12.sp) },
                        minLines = 3,
                        maxLines = 6,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = AnimeTextPrimary,
                            unfocusedTextColor = AnimeTextPrimary,
                            focusedBorderColor = Color.White,
                            unfocusedBorderColor = AnimeBorderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { showQuickNoteDialog = false },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GlassChipFill,
                                contentColor = AnimeTextPrimary
                            )
                        ) {
                            Text("Cancel")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (noteText.isNotBlank()) {
                                    com.movime.hub.data.notes.NotesRepository.getInstance(context).upsertNote(
                                        mediaTitle = entryTitle,
                                        mediaType = mediaTypeLabel,
                                        episodeOrTimestamp = tagText,
                                        noteBody = noteText
                                    )
                                    android.widget.Toast.makeText(
                                        context,
                                        "Note saved",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                    showQuickNoteDialog = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color.Black
                            )
                        ) {
                            Text("Save Note", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnimeMoreDetailsSheetContent(
    detailState: AnimeDetailUiState,
    onDismiss: () -> Unit
) {
    val entry = detailState.entry
    val meta = entry?.meta
    val displayTitle = if (detailState.isMovie) {
        detailState.rawPostTitle.ifBlank { detailState.cleanTitle }
    } else {
        detailState.cleanTitle
    }
    val seasonCount = detailState.seasonsMap.size.coerceAtLeast(1)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .testTag("anime_more_details_sheet")
    ) {
        // Sheet header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "More details",
                color = AnimeTextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("anime_details_sheet_close_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close details",
                    tint = AnimeTextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Top Row: 2:3 Poster Thumbnail + Title, Rating, Year, Seasons, Genres
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .width(92.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, AnimeBorderSubtle, RoundedCornerShape(10.dp))
            ) {
                AnimePosterArtwork(
                    title = displayTitle,
                    imageUrl = entry?.resolvedPoster.orEmpty(),
                    aspectRatio = "2:3",
                    focusX = 50,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = displayTitle,
                    color = AnimeTextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 22.sp
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!meta?.score.isNullOrBlank()) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = AnimeGoldStar,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "${meta?.score} / 10",
                            color = AnimeGoldStar,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (!meta?.year.isNullOrBlank()) {
                        Text(text = "•", color = AnimeTextMuted, fontSize = 12.sp)
                        Text(
                            text = meta?.year.orEmpty(),
                            color = AnimeTextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(text = "•", color = AnimeTextMuted, fontSize = 12.sp)
                    Text(
                        text = if (detailState.isMovie) {
                            "Movie"
                        } else if (seasonCount == 1) {
                            "1 season"
                        } else {
                            "$seasonCount seasons"
                        },
                        color = AnimeTextSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (!meta?.genres.isNullOrEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        meta?.genres.orEmpty().forEach { genre ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = AnimeSurfaceElevated,
                                border = BorderStroke(1.dp, AnimeBorderSubtle)
                            ) {
                                Text(
                                    text = genre,
                                    color = AnimeTextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Info / Synopsis Section
        val overview = meta?.overview.orEmpty()
        if (overview.isNotBlank()) {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Info",
                color = AnimeTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = overview,
                color = AnimeTextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.5.sp
            )
        }

        // Voice Cast / Characters Section (when available from AniList)
        val cast = meta?.cast.orEmpty()
        if (cast.isNotEmpty()) {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Cast & Characters",
                color = AnimeTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(10.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(cast, key = { "${it.characterName}_${it.voiceActorName}" }, contentType = { "anime_cast_card" }) { member ->
                    CastMemberCard(member = member)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun CastMemberCard(member: AnimeCharacterCast) {
    val avatarUrl = member.characterImageUrl.ifBlank { member.voiceActorImageUrl }
    Column(
        modifier = Modifier.width(74.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(CircleShape)
                .background(AnimeSurfaceElevated)
                .border(1.dp, AnimeBorderSubtle, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (avatarUrl.isNotBlank()) {
                com.movime.hub.ui.components.OptimizedAsyncImage(
                    imageUrl = avatarUrl,
                    contentDescription = member.characterName,
                    contentScale = ContentScale.Crop,
                    maxDecodeSizePx = 180,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = AnimeTextSecondary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = member.characterName,
            color = AnimeTextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        if (member.voiceActorName.isNotBlank()) {
            Text(
                text = member.voiceActorName,
                color = AnimeTextSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun EpisodeHorizontalScroller(
    detailState: AnimeDetailUiState,
    onSelectEpisode: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val episodes = detailState.browsingEpisodes
    if (episodes.isEmpty()) return
    val listState = rememberLazyListState()

    // Scroll to active playing episode when viewing the currently playing season, else start at 0
    LaunchedEffect(detailState.browsingSeasonNum, detailState.playingSeasonNum, detailState.playingEpIndex, episodes.size) {
        val targetIndex = if (detailState.browsingSeasonNum == detailState.playingSeasonNum &&
            detailState.playingEpIndex in episodes.indices
        ) {
            (detailState.playingEpIndex - 1).coerceAtLeast(0)
        } else {
            0
        }
        listState.animateScrollToItem(targetIndex)
    }

    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("anime_ep_horizontal_scroller")
    ) {
        itemsIndexed(
            items = episodes,
            key = { idx, ep -> "s${detailState.browsingSeasonNum}_ep_${ep.epNum}_$idx" }
        ) { idx, ep ->
            val isPlayingThisEp = detailState.isEpisodeCurrentlyPlaying(idx)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .emeraldGlassSurface(
                        shape = RoundedCornerShape(12.dp),
                        fillColor = GlassChipFill,
                        isSelected = isPlayingThisEp
                    )
                    .liquidGlassTouchFeedback()
                    .clickable { onSelectEpisode(idx) }
                    .testTag("anime_ep_num_btn_${ep.epNum}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = String.format(Locale.US, "%02d", ep.epNum),
                    color = if (isPlayingThisEp) AnimeEmerald else AnimeTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
internal fun RelatedAnimeGrid(
    recommendations: List<EnrichedAnimeEntry>,
    onOpenRelated: (EnrichedAnimeEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 700.dp -> 4
            else -> 3
        }
        val rows = recommendations.chunked(columns)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    rowItems.forEach { rec ->
                        AnimePosterCard(
                            entry = rec,
                            onClick = { onOpenRelated(rec) },
                            cardWidth = null,
                            categoryAspectRatio = "2:3",
                            categoryFocusX = 50,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimePickerDialog(
    detailState: AnimeDetailUiState,
    onSelectAudio: (String) -> Unit,
    onSelectStream: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val isAudio = detailState.pickerMode == AnimePickerMode.AUDIO_TRACK
    val title = if (isAudio) {
        stringResource(R.string.anime_select_audio)
    } else {
        stringResource(R.string.anime_select_server)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xF00D0D12),
            border = BorderStroke(1.dp, SpecularGlassBorderBrush),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 440.dp)
                .testTag("anime_picker_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        color = AnimeTextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("anime_picker_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = AnimeTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isAudio) {
                        detailState.audioTracks.forEach { lang ->
                            val isSelected = lang == detailState.selectedAudioTrack
                            PickerOptionItem(
                                label = lang,
                                isSelected = isSelected,
                                onClick = { onSelectAudio(lang) },
                                testTag = "anime_audio_opt_$lang"
                            )
                        }
                    } else {
                        if (detailState.streams.isEmpty()) {
                            Text(
                                text = "No servers available for this episode.",
                                color = AnimeTextSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        } else {
                            detailState.streams.forEachIndexed { idx, st ->
                                val isSelected = idx == detailState.activeStreamIndex
                                PickerOptionItem(
                                    label = st.displayLabel,
                                    isSelected = isSelected,
                                    onClick = { onSelectStream(idx) },
                                    testTag = "anime_server_opt_$idx"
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
private fun PickerOptionItem(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val textColor = if (isSelected) AnimeEmerald else AnimeTextPrimary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .emeraldGlassSurface(
                shape = RoundedCornerShape(14.dp),
                fillColor = GlassChipFill,
                isSelected = isSelected
            )
            .liquidGlassTouchFeedback()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        if (isSelected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Selected",
                tint = AnimeEmerald,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
